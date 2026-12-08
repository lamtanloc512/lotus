package lotus.pad;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.pad.Pad.Model;
import lotus.pad.files.Disk;
import lotus.pad.files.Globs;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.Chars;
import lotus.pad.text.Memo;
import lotus.pad.text.Search;

/**
 * What the settings of the General, Search \& Files, Window \& Layout and Panels pages ({@link
 * WorkbenchSettings}) do, as pure functions of the model: whether quitting asks, what find starts
 * with, which entries the folder panel and Go to File leave out and in what order, which tab shows
 * after a close, how many tabs stay, and the folder panel following the shown file. The views and
 * the update call them; none keeps state but the last answer of {@link #exclusions} and {@link
 * #index}, which never changes an answer.
 */
final class Workbench {

  private Workbench() {}

  /** What closing a tab does when none is open. */
  enum NoTabs {
    PLATFORM_DEFAULT,
    CLOSE_WINDOW,
    KEEP_WINDOW_OPEN
  }

  /** What opening find puts in its field. */
  enum Seed {
    ALWAYS,
    SELECTION,
    NEVER
  }

  /** When the status bar shows the file's encoding. */
  enum Encoding {
    NON_UTF8,
    ALWAYS,
    NEVER
  }

  /** How the folder panel orders a folder's entries. */
  enum Sort {
    DIRECTORIES_FIRST,
    MIXED,
    FILES_FIRST
  }

  /** Which tab shows when the shown one closes. */
  enum OnClose {
    NEIGHBOUR,
    LEFT_NEIGHBOUR
  }

  static Options options(Model m) {
    return m.prefs().options();
  }

  static boolean on(Model m, String key) {
    return options(m).bool(key);
  }

  // ---- closing ----------------------------------------------------------------------------------

  /** Whether closing a tab with none open closes the window (and so quits) on {@code platform}. */
  static boolean closesWindow(Model m, Platform platform) {
    return switch (options(m).choice("when_closing_with_no_tabs", NoTabs.class)) {
      case CLOSE_WINDOW -> true;
      case KEEP_WINDOW_OPEN -> false;
      case PLATFORM_DEFAULT -> platform != Platform.MAC;
    };
  }

  /** Messages of these settings. */
  sealed interface Msg extends Pad.Msg permits Gone {}

  /** Whether the file of tab {@code id} is gone from the disk, asked after its folder changed. */
  record Gone(int id, boolean gone) implements Msg {}

  /**
   * With {@code close_on_file_delete}, a command per open file in {@code folders} that asks whether
   * it is gone.
   */
  static Cmd<Pad.Msg> askGone(Model m, Set<Path> folders) {
    if (!on(m, "close_on_file_delete")) {
      return Cmd.none();
    }
    Cmd<Pad.Msg> all = Cmd.none();
    for (var d : m.docs()) {
      if (d.path().isPresent() && folders.contains(d.path().get().getParent())) {
        var file = d.path().get();
        all =
            all.combine(
                Cmd.perform(
                    () -> Files.notExists(file),
                    r -> new Gone(d.id(), r.fold(b -> b, e -> false))));
      }
    }
    return all;
  }

  static Next<Model, Pad.Msg> update(Model m, Msg msg) {
    return switch (msg) {
      case Gone(var id, var gone) -> {
        if (!gone || !on(m, "close_on_file_delete")) {
          yield Next.of(m);
        }
        for (int i = 0; i < m.docs().size(); i++) {
          var d = m.docs().get(i);
          if (d.id() == id && !d.dirty()) {
            yield Next.of(Pad.drop(m, i));
          }
        }
        yield Next.of(m);
      }
    };
  }

  // ---- search -----------------------------------------------------------------------------------

  /** The options find and project search start with. */
  static Search.Options searchDefaults(Model m) {
    return new Search.Options(
        on(m, "search.regex"),
        on(m, "search.case_sensitive"),
        on(m, "search.whole_word"),
        Optional.empty());
  }

  /** {@code find} as it runs: with smart case on, a query holding a capital letter matches case. */
  static Search.Find effective(Model m, Search.Find find) {
    if (!on(m, "use_smartcase_search")
        || find.options().matchCase()
        || find.text().chars().noneMatch(Character::isUpperCase)) {
      return find;
    }
    return find.options(find.options().matchCase(true));
  }

  /**
   * What opening find puts in its field: the selection on one line, else (when {@code always}) the
   * word at the caret.
   */
  static Optional<String> seed(Model m) {
    var how = options(m).choice("seed_search_query_from_cursor", Seed.class);
    if (how == Seed.NEVER) {
      return Optional.empty();
    }
    return m.doc()
        .flatMap(d -> {
          var c = d.caret();
          if (c.selected() > 0) {
            var text = Chars.substring(d.text(), c.start(), c.end());
            return text.indexOf('\n') < 0 ? Optional.of(text) : Optional.empty();
          }
          if (how == Seed.SELECTION) {
            return Optional.empty();
          }
          return Lsp.wordAt(d.text(), c.index())
              .or(() -> Lsp.wordAt(d.text(), c.index() - 1))
              .map(r -> Chars.substring(d.text(), r.start(), r.end()));
        });
  }

  // ---- files ------------------------------------------------------------------------------------

  private record Compiled(String list, Globs globs) {}

  private static final AtomicReference<Compiled> GLOBS =
      new AtomicReference<>(new Compiled("", Globs.NONE));

  /** The globs of {@code file_scan_exclusions}, compiled once while the setting stays the same. */
  static Globs exclusions(Model m) {
    var list = options(m).text("file_scan_exclusions");
    var last = GLOBS.get();
    if (last.list().equals(list)) {
      return last.globs();
    }
    var globs = Globs.of(list);
    GLOBS.set(new Compiled(list, globs));
    return globs;
  }

  /**
   * Whether {@code path}, under the open folder or a project's, is left out by {@code
   * file_scan_exclusions}.
   */
  static boolean excluded(Model m, Path path) {
    if (path.startsWith(m.root())) {
      return !path.equals(m.root()) && exclusions(m).excludes(m.root().relativize(path).toString());
    }
    for (var r : m.projects().roots()) {
      if (path.startsWith(r)) {
        return !path.equals(r) && exclusions(m).excludes(r.relativize(path).toString());
      }
    }
    return false;
  }

  private record Indexed(List<Path> index, Globs globs, List<Path> kept) {}

  private static final AtomicReference<Indexed> INDEX = new AtomicReference<>();

  /**
   * The folder's index less what {@code file_scan_exclusions} leaves out: what Go to File and
   * project search see.
   */
  static List<Path> index(Model m) {
    var globs = exclusions(m);
    var last = INDEX.get();
    if (last != null && last.index() == m.index() && last.globs() == globs) {
      return last.kept();
    }
    var kept = m.index().stream().filter(p -> !excluded(m, p)).toList();
    INDEX.set(new Indexed(m.index(), globs, kept));
    return kept;
  }

  /**
   * The entries of a folder the panel shows: without hidden ones when {@code
   * project_panel.hide_hidden} says so and without those {@code file_scan_exclusions} leaves out,
   * in the order {@code project_panel.sort_mode} says.
   */
  static List<Disk.Entry> shown(Model m, List<Disk.Entry> entries) {
    boolean hide = on(m, "project_panel.hide_hidden");
    var sort = options(m).choice("project_panel.sort_mode", Sort.class);
    var key = new Shown(entries, hide, sort, exclusions(m), m.root(), m.projects().roots());
    return SHOWN.get(key, k -> filtered(m, entries, hide, sort));
  }

  /**
   * What {@link #shown} answers from: the folder's listing, the roots and the compiled exclusions
   * by identity (each is kept as it is while it does not change), the settings by value.
   */
  private static final class Shown {
    private final List<Disk.Entry> entries;
    private final boolean hide;
    private final Sort sort;
    private final Globs globs;
    private final Path root;
    private final List<Path> roots;

    Shown(
        List<Disk.Entry> entries,
        boolean hide,
        Sort sort,
        Globs globs,
        Path root,
        List<Path> roots) {
      this.entries = entries;
      this.hide = hide;
      this.sort = sort;
      this.globs = globs;
      this.root = root;
      this.roots = roots;
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Shown k
          && k.entries == entries
          && k.hide == hide
          && k.sort == sort
          && k.globs == globs
          && k.roots == roots
          && k.root.equals(root);
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(entries) * 31 + root.hashCode();
    }
  }

  /** The open folders' shown entries, at most 2,048 folders and 400,000 entries kept. */
  private static final Memo<Shown, List<Disk.Entry>> SHOWN =
      new Memo<>(2048, 400_000, k -> k.entries.size());

  private static List<Disk.Entry> filtered(
      Model m, List<Disk.Entry> entries, boolean hide, Sort sort) {
    var out = new ArrayList<Disk.Entry>(entries.size());
    for (var e : entries) {
      if (hide && e.name().startsWith(".") || excluded(m, e.path())) {
        continue;
      }
      out.add(e);
    }
    Comparator<Disk.Entry> byName = Comparator.comparing(e -> e.name().toLowerCase(Locale.ROOT));
    var order =
        switch (sort) {
          case DIRECTORIES_FIRST ->
              Comparator.comparing((Disk.Entry e) -> !e.folder()).thenComparing(byName);
          case FILES_FIRST -> Comparator.comparing(Disk.Entry::folder).thenComparing(byName);
          case MIXED -> byName;
        };
    out.sort(order);
    return List.copyOf(out);
  }

  // ---- tabs -------------------------------------------------------------------------------------

  /**
   * Whether a file opened with one click is a preview: never with {@code preview_tabs.enabled} off.
   */
  static boolean keeps(Model m, boolean keep) {
    return keep || !on(m, "preview_tabs.enabled");
  }

  /** Whether a file opened from Go to File stays, or is a preview. */
  static boolean keepsFromFinder(Model m) {
    return !(on(m, "preview_tabs.enabled")
        && on(m, "preview_tabs.enable_preview_from_file_finder"));
  }

  /**
   * The tab that shows after tab {@code closed}, the shown one, closes; {@code size} tabs are left,
   * indices as they are after the close.
   */
  static int afterClose(Model m, int closed, int size) {
    return switch (options(m).choice("tabs.activate_on_close", OnClose.class)) {
      case NEIGHBOUR -> Math.min(closed, size - 1);
      case LEFT_NEIGHBOUR -> Math.max(0, Math.min(closed - 1, size - 1));
    };
  }

  /**
   * {@code m} with no more than {@code max_tabs} tabs: the leftmost saved tabs that are neither
   * pinned nor shown close until it fits or none is left to close. 0 is no limit.
   */
  static Model limited(Model m) {
    int max = options(m).integer("max_tabs");
    var out = m;
    while (max > 0 && out.docs().size() > max) {
      int victim = -1;
      for (int i = 0; i < out.docs().size(); i++) {
        var d = out.docs().get(i);
        if (i != out.active() && !d.pinned() && !d.dirty()) {
          victim = i;
          break;
        }
      }
      if (victim < 0) {
        return out;
      }
      out = Pad.drop(out, victim);
    }
    return out;
  }

  // ---- the folder panel following the shown file
  // --------------------------------------------------

  /**
   * {@code next} with the folders of its shown file opened in the panel when the shown file changed
   * from {@code before}'s and {@code project_panel.auto_reveal_entries} is on; folders not listed
   * yet are listed.
   */
  static Next<Model, Pad.Msg> reveal(Model before, Next<Model, Pad.Msg> next) {
    var m = next.state();
    var file = m.tab().flatMap(Pad.Tab::path);
    if (file.equals(before.tab().flatMap(Pad.Tab::path))) {
      return next;
    }
    var projects = m.projects();
    if (projects.picked().reveal().isPresent()) {
      m = m.projects(projects.picked(projects.picked().withoutReveal()));
      next = Next.of(m, next.cmd());
    }
    if (file.isEmpty()
        || !on(m, "project_panel.auto_reveal_entries")
        || !file.get().startsWith(m.root())) {
      return next;
    }
    var expanded = new HashSet<>(m.expanded());
    Cmd<Pad.Msg> lists = Cmd.none();
    for (var p = file.get().getParent(); p != null && p.startsWith(m.root()); p = p.getParent()) {
      if (expanded.add(p) && !m.listings().containsKey(p)) {
        lists = lists.combine(Pad.list(m, p));
      }
    }
    if (expanded.size() == m.expanded().size()) {
      return next;
    }
    return Next.of(m.tree(m.listings(), expanded), next.cmd().combine(lists));
  }
}
