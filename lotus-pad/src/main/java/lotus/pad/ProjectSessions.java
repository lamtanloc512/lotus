package lotus.pad;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lotus.agent.SessionCodec;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.SessionList;
import lotus.pad.text.Memo;

/**
 * The sessions under each project in the Agent view's sidebar (ADR 0114): those of this run and
 * those kept from earlier runs, the ones History lists, newest first, each a row with its title and
 * its age. A project shows its latest {@link #SHOWN}, and up to {@link #MORE} when the user asks;
 * History reaches the rest. Pure: the kept ones are worked out once per listing, the rows once per
 * title, age and selection.
 */
final class ProjectSessions {

  private ProjectSessions() {}

  /** How many sessions a project shows until the user asks for more. */
  static final int SHOWN = 8;

  /** The most sessions a project shows. */
  static final int MORE = 40;

  /** A row's height in the sidebar, before the workbench's text scale, and its corners. */
  static final float ROW_HEIGHT = 32, ROW_RADIUS = 12;

  /** {@code row} as tall and as round as a row of the sidebar. */
  static Node.Box<Pad.Msg> shaped(Node.Box<Pad.Msg> row, Kit<Pad.Msg> k) {
    return row.height(ROW_HEIGHT * k.theme().textScale()).radius(ROW_RADIUS);
  }

  /** The size of a session's age. */
  static final float AGE_SIZE = 11;

  /**
   * One session of a project.
   *
   * @param key what tells it apart among the project's rows: its id in this run, else its file
   * @param title its title
   * @param at when it was last written (milliseconds since 1970); {@link Long#MAX_VALUE} for one of
   *     this run not written yet, which is the newest
   * @param open what pressing it sends
   * @param live its index among the harness's sessions, or {@code -1} for one kept on disk
   */
  record Entry(String key, String title, long at, Pad.Msg open, int live) {}

  /**
   * What is kept on disk and not open in this run: by project, newest first, and when each file was
   * written.
   */
  record Kept(Map<Path, List<Entry>> byProject, Map<String, Long> written) {}

  private record KeptKey(
      HarnessView.Same stored,
      HarnessView.Same files,
      HarnessView.Same roots,
      HarnessView.Same git) {}

  private static final Memo<KeptKey, Kept> KEPT = new Memo<>(4, 4, k -> 1);

  /** {@link #kept(Harness.Library, Projects.State)}, worked out once per listing. */
  static Kept kept(Pad.Model m) {
    var lib = m.harness().library();
    var p = m.projects();
    return KEPT.get(
        new KeptKey(
            new HarnessView.Same(lib.stored()),
            new HarnessView.Same(lib.files()),
            new HarnessView.Same(p.roots()),
            new HarnessView.Same(p.git())),
        x -> kept(lib, p));
  }

  /**
   * The sessions {@code library} lists from earlier runs and not open in this one, under the
   * project of {@code projects} each worked in, newest first. A file that cannot be read, or one of
   * no project on the list, is left to History.
   */
  static Kept kept(Harness.Library library, Projects.State projects) {
    var open = new HashSet<>(library.files().values());
    var byProject = new HashMap<Path, List<Entry>>();
    var written = new HashMap<String, Long>();
    for (var e : SessionList.newestFirst(library.stored())) {
      if (!(e.summary() instanceof Result.Ok<SessionCodec.Summary>(var x))) {
        continue;
      }
      written.put(e.file(), x.saved());
      if (open.contains(e.file())) {
        continue;
      }
      Path root;
      try {
        root = Path.of(x.root());
      } catch (InvalidPathException bad) {
        continue;
      }
      projects
          .owner(root)
          .ifPresent(project ->
              byProject
                  .computeIfAbsent(project, k -> new ArrayList<>())
                  .add(
                      new Entry(e.file(), x.title(), x.saved(), new Harness.Reopen(e.file()), -1)));
    }
    byProject.replaceAll((k, v) -> List.copyOf(v));
    return new Kept(Map.copyOf(byProject), Map.copyOf(written));
  }

  /**
   * Project {@code project}'s sessions, newest first: those of this run that work in it or in one
   * of its worktrees, then with them those kept from earlier runs; all of them, unbounded.
   */
  static List<Entry> of(Pad.Model m, Path project) {
    var h = m.harness();
    var lib = h.library();
    var kept = kept(m);
    var live = new ArrayList<Entry>();
    var sessions = h.sessions();
    for (int i = 0; i < sessions.size(); i++) {
      var s = sessions.get(i);
      var root = h.layout().root(s.id(), m.root());
      if (!m.projects().owner(root).orElse(root).equals(project)) {
        continue;
      }
      var at = lib.keptAt().get(s.id());
      if (at == null) {
        var file = lib.files().get(s.id());
        at = file == null ? null : kept.written().get(file);
      }
      live.add(
          new Entry(
              s.id(), s.title(), at == null ? Long.MAX_VALUE : at, new Harness.PickSession(i), i));
    }
    live.sort(Comparator.comparingLong(Entry::at).reversed());
    var earlier = kept.byProject().getOrDefault(project, List.of());
    var out = new ArrayList<Entry>(live.size() + earlier.size());
    int a = 0;
    int b = 0;
    while (a < live.size() || b < earlier.size()) {
      if (b >= earlier.size() || a < live.size() && live.get(a).at() >= earlier.get(b).at()) {
        out.add(live.get(a++));
      } else {
        out.add(earlier.get(b++));
      }
    }
    return out;
  }

  /** How many of {@code all} sessions a project shows, {@code more} when the user asked. */
  static int shown(int all, boolean more) {
    return Math.min(all, more ? MORE : SHOWN);
  }

  /** What a session's row shows: the same key draws the same node. */
  private record RowKey(Entry entry, String age, boolean selected, HarnessView.Hashed look) {}

  private static final Memo<RowKey, Node.Box<Pad.Msg>> ROWS = new Memo<>(512, 512, r -> 1);

  /**
   * Project {@code project}'s session rows: the latest {@link #SHOWN} (or {@link #MORE}), the one
   * shown selected, then "Show more" or "Show less" when there are more than {@link #SHOWN}.
   */
  static List<Node.Keyed<Pad.Msg>> rows(Pad.Model m, Path project, Kit<Pad.Msg> k) {
    var h = m.harness();
    var all = of(m, project);
    var flip = Chat.sessions(project);
    boolean more = h.layout().chat().open(flip, false);
    int n = shown(all.size(), more);
    long now = h.library().listedAt();
    var current = h.session().id();
    var look = new HarnessView.Hashed(k.theme());
    var out = new ArrayList<Node.Keyed<Pad.Msg>>(n + 1);
    for (int i = 0; i < n; i++) {
      var e = all.get(i);
      var age = e.at() == Long.MAX_VALUE ? "" : SessionList.age(now, e.at());
      var key = new RowKey(e, age, e.live() >= 0 && e.key().equals(current), look);
      out.add(ROWS.get(key, x -> row(x, k)).key("session:" + project + ":" + e.key()));
    }
    if (all.size() > SHOWN) {
      var t = k.theme();
      var label = more ? "Show less" : "Show more";
      out.add(
          shaped(
                  k.item(
                      Kit.Size.DEFAULT,
                      false,
                      List.of(
                          k.slot(k.ui().row()),
                          k.text(label, Type.SM).color(ChatLook.of(t).muted()).maxLines(1))),
                  k)
              .onPress(new Harness.Flip(flip))
              .key("more:" + project));
    }
    return out;
  }

  private static Node.Box<Pad.Msg> row(RowKey r, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var e = r.entry();
    var age =
        k.text(r.age(), Type.XS).fontSize(AGE_SIZE * t.textScale()).color(look.muted()).noWrap();
    var row =
        shaped(
                k.item(
                    Kit.Size.DEFAULT,
                    false,
                    List.of(
                        k.slot(ui.row()),
                        k.text(e.title(), Type.SM).color(look.ink()).maxLines(1).grow(1),
                        age)),
                k)
            .onPress(e.open());
    if (e.live() >= 0) {
      row = row.onContextMenu(a -> new Menus.ShowMenu(new Menus.Session(e.live()), a));
    }
    if (!r.selected()) {
      return row;
    }
    return row.background(look.selected())
        .hover(Style.empty().background(Colors.over(k.hover(), look.selected())))
        .active(Style.empty().background(Colors.over(k.pressed(), look.selected())));
  }
}
