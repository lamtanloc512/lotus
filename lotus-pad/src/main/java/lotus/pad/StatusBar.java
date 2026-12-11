package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Color;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspPolicy;

/**
 * The status bar: one quiet line, as Zed draws it. On the left the toggles of the sidebar's pages,
 * the problems (counts, the open file's own, the message at the caret's line), what the language
 * servers are doing (a spinner and their own words while they work, a name with a dot only when one
 * is in trouble) and the notice of the last command. On the right the selection, the caret, the
 * language and what a file says of itself that is not the usual (an encoding other than UTF-8,
 * Windows line ends), its indent, then the toggles of the terminal and the right panel.
 *
 * <p>What it says is worked out by the pure functions below from the model; {@link #view} only
 * draws it. When the window narrows the items leave in the order of their give-up ranks, the first
 * listed here first: what the servers are doing, the message at the caret, the notice, the open
 * file's own problems, the selection, the encoding, the line ends, the indent, the language, a
 * server in trouble, "Read-only", the right-hand toggles, the sidebar's. The problem counts and the
 * caret never leave.
 */
final class StatusBar {

  private StatusBar() {}

  // ---- what the bar says
  // -------------------------------------------------------------------------

  /** The ranks: the highest leaves first. */
  static final int ACTIVITY = 14,
      MESSAGE = 13,
      NOTICE = 12,
      IN_FILE = 11,
      SELECTION = 10,
      ENCODING = 9,
      ENDS = 8,
      INDENT = 7,
      LANGUAGE = 6,
      TROUBLE = 5,
      READ_ONLY = 4,
      RIGHT_TOGGLES = 3,
      LEFT_TOGGLES = 2;

  /** Errors and warnings. */
  record Counts(int errors, int warnings) {

    static final Counts NONE = new Counts(0, 0);

    boolean any() {
      return errors > 0 || warnings > 0;
    }
  }

  /** How many problems were counted: a test reads it to see that a view works nothing out again. */
  private static final AtomicLong COUNTED = new AtomicLong();

  /**
   * The problems of the project last counted, and the count: the map is immutable, so the same map
   * is the same count.
   */
  private record Tally(Map<Path, List<Lsp.Diagnostic>> of, Counts project) {}

  private static final AtomicReference<Tally> TALLY = new AtomicReference<>();

  /** How many times the project's problems have been counted since the program started. */
  static long counted() {
    return COUNTED.get();
  }

  /**
   * Errors and warnings in every file, counted again only when the problems are not the ones
   * counted last.
   */
  static Counts project(Pad.Model m) {
    var problems = m.code().problems();
    var last = TALLY.get();
    if (last != null && last.of() == problems) {
      return last.project();
    }
    COUNTED.incrementAndGet();
    int errors = 0;
    int warnings = 0;
    for (var list : problems.values()) {
      var c = count(list);
      errors += c.errors();
      warnings += c.warnings();
    }
    var counts = new Counts(errors, warnings);
    TALLY.set(new Tally(problems, counts));
    return counts;
  }

  /** Errors and warnings in {@code file}. */
  static Counts file(Pad.Model m, Path file) {
    return count(m.code().problems().getOrDefault(file, List.of()));
  }

  private static Counts count(List<Lsp.Diagnostic> list) {
    int errors = 0;
    int warnings = 0;
    for (var p : list) {
      if (p.severity() == Lsp.Severity.ERROR) {
        errors++;
      } else if (p.severity() == Lsp.Severity.WARNING) {
        warnings++;
      }
    }
    return new Counts(errors, warnings);
  }

  /**
   * The most severe problem on the caret's line (the first of them in the line): what the bar tells
   * beside the counts.
   */
  static Optional<Lsp.Diagnostic> atCaret(Pad.Model m, Pad.Doc d) {
    var list = d.path().map(p -> m.code().problems().get(p)).orElse(null);
    if (list == null) {
      return Optional.empty();
    }
    int line = d.caret().line() - 1;
    return list.stream()
        .filter(p -> p.severity() != Lsp.Severity.HINT)
        .filter(p -> p.span().start().line() <= line && line <= p.span().end().line())
        .min(Comparator.comparing(Lsp.Diagnostic::severity));
  }

  /**
   * What the language servers are doing that takes a while, in their own words: the question the
   * user asked for and waits on (Escape cancels it), else a server starting, loading its project or
   * being installed (its status says "Installing JDT LS: Downloading 40%" as the fetch goes),
   * nothing when all is well.
   */
  static Optional<String> activity(Pad.Model m) {
    if (LspPolicy.waiting(m.notice())) { // a question the user asked for: Escape cancels it
      return Optional.of(m.notice());
    }
    return servers(m).stream().filter(e -> busy(e.getValue())).map(Map.Entry::getValue).findFirst();
  }

  private static boolean busy(String text) {
    var state = Lsp.Status.stateOf(text);
    return state == Lsp.ServerState.STARTING || state == Lsp.ServerState.LOADING;
  }

  /** The servers' statuses, those of the shown file's language first, then by language. */
  private static List<Map.Entry<String, String>> servers(Pad.Model m) {
    var mine = m.doc().flatMap(d -> Code.serverFor(m, d)).map(Map.Entry::getKey).orElse("");
    return m.code().status().entrySet().stream()
        .sorted(
            Comparator.comparing((Map.Entry<String, String> e) -> !e.getKey().equals(mine))
                .thenComparing(Map.Entry::getKey))
        .toList();
  }

  /** A language server that is not well: its name for the bar and what it said. */
  record Trouble(String label, String text, boolean failed) {}

  /**
   * A server that failed or stopped for good (any language), or one that is missing for the shown
   * file's language; a server missing for a language nobody is editing is not the bar's business (a
   * toast said so once).
   */
  static Optional<Trouble> trouble(Pad.Model m) {
    var mine = m.doc().flatMap(d -> Code.serverFor(m, d)).map(Map.Entry::getKey).orElse("");
    for (var e : servers(m)) {
      var state = Lsp.Status.stateOf(e.getValue());
      if (state == Lsp.ServerState.FAILED
          || state == Lsp.ServerState.MISSING && e.getKey().equals(mine)) {
        return Optional.of(
            new Trouble(
                Servers.title(e.getKey()) + " server",
                e.getValue(),
                state == Lsp.ServerState.FAILED));
      }
    }
    return Optional.empty();
  }

  /** Whether a server is serving the shown file: it runs, or is loading, and is not in trouble. */
  static boolean served(Pad.Model m, Pad.Doc d) {
    return Code.serverFor(m, d)
        .map(e -> Lsp.Status.stateOf(e.getValue()))
        .filter(s -> s == Lsp.ServerState.READY || s == Lsp.ServerState.LOADING)
        .isPresent();
  }

  /**
   * {@link #selection(Pad.Doc)}, or as {@code line_indicator_format} {@code short} says: "3, 120"
   * and "120".
   */
  static String selection(Pad.Model m, Pad.Doc d) {
    var full = selection(d);
    if (full.isEmpty() || !m.prefs().options().text("line_indicator_format").equals("short")) {
      return full;
    }
    return full.replace(" lines", "").replace(" chars", "").replace(" char", "");
  }

  /**
   * "3 lines, 120 chars" for a selection over lines, "120 chars" within one, {@code ""} for a bare
   * caret.
   */
  static String selection(Pad.Doc d) {
    var c = d.caret();
    if (c.selected() == 0) {
      return "";
    }
    var text = d.text();
    int start = Math.clamp(c.start(), 0, text.length());
    int end = Math.clamp(c.end(), start, text.length());
    int last =
        end > start && text.charAt(end - 1) == '\n'
            ? end - 1
            : end; // ending at a line's start: not that line
    int lines = text.lineOf(last) - text.lineOf(start) + 1;
    var chars = c.selected() + (c.selected() == 1 ? " char" : " chars");
    return lines > 1 ? lines + " lines, " + chars : chars;
  }

  /** The caret as {@code line:column}. */
  static String caret(Pad.Doc d) {
    return d.caret().line() + ":" + d.caret().column();
  }

  /** The page of the sidebar that shows. */
  static Workspace.Page page(Pad.Model m) {
    return Workspace.page(m);
  }

  // ---- messages
  // ----------------------------------------------------------------------------------

  /** Messages of the status bar. */
  sealed interface Msg extends Pad.Msg permits Page, ServerMenu {}

  /**
   * The toggle of a sidebar page: the page that shows closes the sidebar, another page takes its
   * place.
   */
  record Page(Workspace.Page page) implements Msg {}

  /** The menu of the language servers: each with how it is, and the ways to restart them. */
  record ServerMenu(Anchor at) implements Msg {}

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Page(var page) when m.sidebar() && page(m) == page -> Next.of(m.sidebar(false));
      case Page(var page) ->
          switch (page) {
            case FILES -> GitPanel.update(m, new GitPanel.Show(false), env);
            case GIT -> GitPanel.update(m, new GitPanel.Show(true), env);
            case SEARCH -> ProjectSearch.update(m, new ProjectSearch.Show(), env);
            case OUTLINE -> Outline.update(m, new Outline.Show(), env);
          };
      case ServerMenu(var at) ->
          Menus.update(m, new Menus.ShowMenu(new Menus.ServerStatus(), at), env);
    };
  }

  /**
   * The rows of the servers' menu: the folder, each server with what it says of itself (the one in
   * trouble first, in the error colour's words), then restarting them all, the log and the Settings
   * page.
   */
  static List<MenuEntry<Pad.Msg>> serverEntries(Pad.Model m) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var folder =
        m.root().getFileName() == null ? m.root().toString() : m.root().getFileName().toString();
    out.add(MenuEntry.header(folder));
    for (var e : servers(m)) {
      var state = Lsp.Status.stateOf(e.getValue());
      out.add(
          MenuEntry.<Pad.Msg>item(Servers.title(e.getKey()) + " server", new Code.RestartServers())
              .icon(
                  switch (state) {
                    case READY -> Icons.CHECK;
                    case STARTING, LOADING -> Icons.LOADER_CIRCLE;
                    case MISSING -> Icons.WARNING;
                    case FAILED -> Icons.CIRCLE_X;
                  })
              .detail(e.getValue())
              .enabled(false));
    }
    if (!servers(m).isEmpty()) {
      out.add(MenuEntry.separator());
    }
    out.add(
        MenuEntry.<Pad.Msg>item("Restart Language Servers", new Code.RestartServers())
            .icon(Icons.REFRESH));
    out.add(MenuEntry.<Pad.Msg>item("Open Log", new Diagnostics.OpenLog()).icon(Icons.FILE_TEXT));
    out.add(
        MenuEntry.<Pad.Msg>item(
                "Language Servers\u2026", new Settings.Show(Settings.Section.SERVERS))
            .icon(Icons.SETTINGS));
    return out;
  }

  // ---- the view
  // ----------------------------------------------------------------------------------

  /**
   * The bar: a hairline over one row, {@code statusBar} behind it, as high as a quiet control row.
   */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean agent = m.harness().view() == Harness.View.AGENT;
    var left = new ArrayList<Node.Keyed<Pad.Msg>>();
    var right = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (agent) { // the Editor view's pages are on its activity bar
      left.add(
          toggle(k, Icons.FOLDER, m.sidebar(), new Pad.ToggleSidebar(), LEFT_TOGGLES).key("pages"));
    }
    if (!agent && Workbench.on(m, "diagnostics.button")) {
      problems(m, k, left);
    }
    m.doc()
        .filter(_ -> !agent)
        .map(Merges::of)
        .filter(r -> !r.isEmpty())
        .ifPresent(r -> left.add(conflicts(k, r.size()).key("conflicts")));
    m.doc()
        .filter(_ -> !agent)
        .flatMap(d -> atCaret(m, d))
        .ifPresent(p -> left.add(message(k, p).key("message")));
    var busy = activity(m);
    if (busy.isPresent()) {
      left.add(
          item(
                  k,
                  ui.row(
                          k.spinner(k.metrics(Kit.Size.XS).icon(), t.mutedForeground()),
                          k.text(busy.get(), Type.XS).color(t.mutedForeground()).maxLines(1))
                      .gap(t.space(1.5f))
                      .align(Align.CENTER),
                  ACTIVITY)
              .key("activity"));
    } else if (!m.notice().isEmpty()) {
      left.add(text(k, m.notice(), t.foreground(), NOTICE).key("notice"));
    }
    trouble(m)
        .ifPresentOrElse(
            tr -> left.add(trouble(k, tr).key("trouble")),
            () -> {
              if (!agent && !servers(m).isEmpty()) {
                left.add(serversButton(m, k).key("servers"));
              }
            });
    m.keys()
        .waitingLabel(Platform.current())
        .ifPresent(label -> right.add(text(k, label, t.foreground(), 0).key("chord")));
    m.tab().filter(_ -> !agent).ifPresent(tab -> facts(m, k, tab, right));
    if (Workbench.on(m, "terminal.button")) {
      int count =
          m.prefs().options().bool(TerminalSettings.COUNT_BADGE) ? m.terminals().tabs().size() : 0;
      right.add(
          toggle(
                  k,
                  Icons.TERMINAL,
                  m.terminals().open() && !m.terminals().shown().isEmpty(),
                  new Terminals.Toggle(),
                  RIGHT_TOGGLES,
                  count)
              .key("terminal"));
    }
    right.add(
        toggle(
                k,
                Icons.PANEL_RIGHT,
                m.harness().layout().right(),
                new Harness.ToggleRight(),
                RIGHT_TOGGLES)
            .key("right"));
    var row = new ArrayList<Node.Keyed<Pad.Msg>>(left);
    row.add(ui.spacer().key("spacer"));
    row.addAll(right);
    return ui.column(
        k.separator(),
        ui.row(row)
            .align(Align.CENTER)
            .height(t.space(7))
            .padding(Insets.symmetric(0, t.space(1)))
            .background(t.statusBar())
            .access(Access.of(Role.REGION).label("Status bar")));
  }

  /** An icon toggle: dim until the pointer comes, tinted while its panel shows. */
  private static Node.Box<Pad.Msg> toggle(
      Kit<Pad.Msg> k, Icon icon, boolean on, Pad.Msg press, int rank) {
    return toggle(k, icon, on, press, rank, 0);
  }

  /**
   * {@link #toggle(Kit, Icon, boolean, Pad.Msg, int)} with {@code count} after the icon, when above
   * 0.
   */
  private static Node.Box<Pad.Msg> toggle(
      Kit<Pad.Msg> k, Icon icon, boolean on, Pad.Msg press, int rank, int count) {
    var t = k.theme();
    var tint = on ? t.selectedForeground() : t.mutedForeground();
    var parts = new ArrayList<Node<Pad.Msg>>();
    parts.add(k.icon(icon, k.metrics(Kit.Size.SM).icon()).color(tint));
    if (count > 0) {
      parts.add(k.text(String.valueOf(count), Type.XS).color(tint));
    }
    var button = k.item(Kit.Size.XS, on, parts).onPress(press);
    button = k.tips().apply(press).map(button::tooltip).orElse(button);
    return rank > 0 ? rank(button, rank) : button;
  }

  /** {@code box} that gives up its width at {@code rank}: all of it at once, never a half icon. */
  private static Node.Box<Pad.Msg> rank(Node.Box<Pad.Msg> box, int rank) {
    return box.giveUp(rank).clip();
  }

  /**
   * A status item: its side padding makes the gaps, so an item that gives up takes its gap with it.
   */
  private static Node.Box<Pad.Msg> item(Kit<Pad.Msg> k, Node<Pad.Msg> content, int rank) {
    var box =
        k.ui().row(content).align(Align.CENTER).padding(Insets.symmetric(0, k.theme().space(1.5f)));
    return rank > 0 ? rank(box, rank) : box;
  }

  /** One line of {@code label} in {@code tone}. */
  private static Node.Box<Pad.Msg> text(Kit<Pad.Msg> k, String label, Color tone, int rank) {
    return item(k, k.text(label, Type.XS).color(tone).noWrap(), rank);
  }

  /**
   * {@code content} as a quiet item of the bar: a veil under the pointer, for the caller to give a
   * press.
   */
  private static Node.Box<Pad.Msg> quiet(Kit<Pad.Msg> k, List<Node<Pad.Msg>> content, int rank) {
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < content.size(); i++) {
      keyed.add(content.get(i).key(i));
    }
    var box =
        k.quiet(
            k.ui()
                .row(keyed)
                .gap(t.space(1))
                .align(Align.CENTER)
                .height(t.space(5))
                .radius(t.radiusSm())
                .padding(Insets.symmetric(0, t.space(1.5f))));
    return rank > 0 ? rank(box, rank) : box;
  }

  private static Node.Box<Pad.Msg> press(
      Kit<Pad.Msg> k, List<Node<Pad.Msg>> content, Pad.Msg onPress, int rank) {
    return quiet(k, content, rank).onPress(onPress);
  }

  private static Node.Box<Pad.Msg> pressText(
      Kit<Pad.Msg> k, String label, Color tone, Pad.Msg onPress, int rank) {
    return press(k, List.of(k.text(label, Type.XS).color(tone).noWrap()), onPress, rank);
  }

  /** The counts of problems: coloured icons with their numbers, the ones that are zero left out. */
  private static List<Node<Pad.Msg>> numbers(Kit<Pad.Msg> k, Counts c) {
    var t = k.theme();
    var xs = k.metrics(Kit.Size.XS).icon();
    var out = new ArrayList<Node<Pad.Msg>>();
    if (c.errors() > 0) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.CIRCLE_X, xs).color(t.destructive()),
                  k.text(String.valueOf(c.errors()), Type.XS).color(t.foreground()).noWrap())
              .gap(t.space(0.5f))
              .align(Align.CENTER));
    }
    if (c.warnings() > 0) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.WARNING, xs).color(t.warning()),
                  k.text(String.valueOf(c.warnings()), Type.XS).color(t.foreground()).noWrap())
              .gap(t.space(0.5f))
              .align(Align.CENTER));
    }
    return out;
  }

  /**
   * The problems of the project; the open file's own beside them when they are not all of them; a
   * quiet check when a server serves the file and there are none. A press shows the list.
   */
  private static void problems(Pad.Model m, Kit<Pad.Msg> k, List<Node.Keyed<Pad.Msg>> out) {
    var t = k.theme();
    var all = project(m);
    var doc = m.doc();
    if (all.any()) {
      out.add(press(k, numbers(k, all), new Code.ShowProblems(), 0).key("problems"));
    } else if (doc.filter(d -> served(m, d)).isPresent()) {
      out.add(
          press(
                  k,
                  List.of(k.icon(Icons.CHECK, k.metrics(Kit.Size.XS).icon())),
                  new Code.ShowProblems(),
                  0)
              .key("problems"));
    }
    doc.flatMap(Pad.Doc::path)
        .map(p -> file(m, p))
        .filter(c -> c.any() && !c.equals(all))
        .ifPresent(c -> {
          var content = new ArrayList<Node<Pad.Msg>>();
          content.add(k.icon(Icons.FILE_TEXT, k.metrics(Kit.Size.XS).icon()));
          content.addAll(numbers(k, c));
          out.add(press(k, content, new Code.ShowProblems(), IN_FILE).key("in-file"));
        });
  }

  /**
   * How many merge conflicts the shown file holds: a press goes to the next one ({@link Merges}).
   */
  private static Node.Box<Pad.Msg> conflicts(Kit<Pad.Msg> k, int count) {
    var t = k.theme();
    return press(
        k,
        List.of(
            k.icon(Icons.GIT_BRANCH, k.metrics(Kit.Size.XS).icon()).color(t.warning()),
            k.text(count + (count == 1 ? " conflict" : " conflicts"), Type.XS)
                .color(t.foreground())
                .noWrap()),
        new Merges.Go(true),
        IN_FILE);
  }

  /**
   * The message of the problem at the caret's line: a dot in its colour, its first line, cut at its
   * end.
   */
  private static Node.Box<Pad.Msg> message(Kit<Pad.Msg> k, Lsp.Diagnostic p) {
    var t = k.theme();
    var line = p.message().lines().findFirst().orElse("");
    return press(
        k,
        List.of(
            k.icon(icon(p.severity()), k.metrics(Kit.Size.XS).icon())
                .color(Code.color(p.severity(), t)),
            k.text(line, Type.XS).color(t.mutedForeground()).maxLines(1)),
        new Code.ShowProblems(),
        MESSAGE);
  }

  private static Icon icon(Lsp.Severity s) {
    return switch (s) {
      case ERROR -> Icons.CIRCLE_X;
      case WARNING -> Icons.WARNING;
      case INFO, HINT -> Icons.INFO;
    };
  }

  /**
   * The language servers' button: a bolt, spinning while one starts; a press opens their menu, with
   * Restart.
   */
  private static Node.Box<Pad.Msg> serversButton(Pad.Model m, Kit<Pad.Msg> k) {
    var t = k.theme();
    boolean starting =
        servers(m).stream()
            .map(e -> Lsp.Status.stateOf(e.getValue()))
            .anyMatch(x -> x == Lsp.ServerState.STARTING || x == Lsp.ServerState.LOADING);
    Node<Pad.Msg> glyph =
        starting
            ? k.spinner(k.metrics(Kit.Size.XS).icon(), t.mutedForeground())
            : k.icon(Icons.ZAP, k.metrics(Kit.Size.SM).icon()).color(t.mutedForeground());
    return rank(
        k.item(Kit.Size.XS, false, List.of(glyph))
            .onPressAt(ServerMenu::new)
            .tooltip("Language Servers"),
        TROUBLE);
  }

  /** A server in trouble: a dot, its name; a press opens the ways out. */
  private static Node.Box<Pad.Msg> trouble(Kit<Pad.Msg> k, Trouble tr) {
    var t = k.theme();
    var tone = tr.failed() ? t.destructive() : t.warning();
    return quiet(
            k,
            List.of(
                k.tabDot(tone), k.text(tr.label(), Type.XS).color(t.mutedForeground()).noWrap()),
            TROUBLE)
        .onPressAt(ServerMenu::new);
  }

  /**
   * Whether the bar names {@code d}'s encoding, as {@code status_bar.active_encoding_button} says.
   */
  static boolean encoding(Pad.Model m, Pad.Doc d) {
    return switch (m.prefs()
        .options()
        .choice("status_bar.active_encoding_button", Workbench.Encoding.class)) {
      case ALWAYS -> true;
      case NEVER -> false;
      case NON_UTF8 -> !d.encoding().equalsIgnoreCase("UTF-8");
    };
  }

  /** What the shown tab says of itself, in the order the bar draws it. */
  private static void facts(
      Pad.Model m, Kit<Pad.Msg> k, Pad.Tab tab, List<Node.Keyed<Pad.Msg>> out) {
    var t = k.theme();
    switch (tab) {
      case Pad.Doc d -> {
        var selected = selection(m, d);
        boolean position = Workbench.on(m, "status_bar.cursor_position_button");
        if (!selected.isEmpty() && position) {
          out.add(text(k, selected, t.mutedForeground(), SELECTION).key("selection"));
        }
        if (position) {
          out.add(
              pressText(k, caret(d), t.mutedForeground(), new Pad.GoToLineShow(), 0).key("caret"));
        }
        if (Workbench.on(m, "status_bar.active_language_button")) {
          out.add(text(k, PadView.language(d), t.mutedForeground(), LANGUAGE).key("language"));
        }
        if (encoding(m, d)) {
          out.add(
              pressText(
                      k,
                      Disk.shortLabel(d.encoding()),
                      t.mutedForeground(),
                      new Encodings.Show(
                          d.dirty() || d.path().isEmpty()
                              ? Pad.Panel.SAVE_ENCODING
                              : Pad.Panel.REOPEN_ENCODING),
                      ENCODING)
                  .key("encoding"));
        }
        if (d.eol() != Disk.Eol.LF || Workbench.on(m, "status_bar.line_endings_button")) {
          out.add(text(k, d.eol().label(), t.mutedForeground(), ENDS).key("ends"));
        }
        out.add(
            pressText(k, d.indent().label(), t.mutedForeground(), new Pad.CycleIndent(), INDENT)
                .key("indent"));
        if (Pad.readOnly(m, d)) {
          out.add(
              rank(
                      k.ui()
                          .row(
                              k.icon(Icons.LOCK, k.metrics(Kit.Size.XS).icon()).color(t.warning()),
                              k.text("Read-only", Type.XS).color(t.warning()).noWrap())
                          .gap(t.space(1))
                          .align(Align.CENTER)
                          .padding(Insets.symmetric(0, t.space(1.5f))),
                      READ_ONLY)
                  .key("read-only"));
        }
      }
      case Pad.Picture p -> {
        var image = p.image();
        out.add(
            text(k, image.width() + " \u00d7 " + image.height() + " pixels", t.mutedForeground(), 0)
                .key("pixels"));
        out.add(text(k, image.format().label(), t.mutedForeground(), ENCODING).key("format"));
        out.add(text(k, PadView.size(p.size()), t.mutedForeground(), ENDS).key("size"));
      }
      case Pad.Other o ->
          out.add(text(k, PadView.size(o.size()), t.mutedForeground(), 0).key("size"));
      case Pad.Results r ->
          out.add(
              text(
                      k,
                      ReferencesView.summary(r.view(), References.shown(r.view())),
                      t.mutedForeground(),
                      0)
                  .key("summary"));
      case Pad.Preview _ ->
          out.add(text(k, "Markdown preview", t.mutedForeground(), 0).key("summary"));
      case Pad.Diff d ->
          out.add(
              text(
                      k,
                      (d.staged() ? "Staged" : "Not staged") + " diff of " + d.file(),
                      t.mutedForeground(),
                      0)
                  .key("summary"));
      case Pad.Term _ -> out.add(text(k, "Terminal", t.mutedForeground(), 0).key("summary"));
    }
  }
}
