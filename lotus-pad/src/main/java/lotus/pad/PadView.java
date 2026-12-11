package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Highlighter;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.api.Ui;
import lotus.desktop.WindowOptions;
import lotus.git.Git;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.Motion;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.Pad.Panel;
import lotus.pad.agent.TabGroups;
import lotus.pad.commands.Keymap;
import lotus.pad.commands.ZedKeys;
import lotus.pad.files.Builds.Root;
import lotus.pad.files.FileSymbols;
import lotus.pad.files.Picked;
import lotus.pad.lsp.JdkSources;
import lotus.pad.syntax.Languages;
import lotus.pad.text.GoToLine;
import lotus.pad.text.Memo;
import lotus.pad.text.Occurrences;
import lotus.pad.text.Search;

/** Lotuspad's view: only kit components and theme tokens. Pure. */
final class PadView {

  private PadView() {}

  /** How the window's top is drawn. */
  enum Chrome {
    /** Under the system's title bar. */
    PLAIN,
    /** In place of the macOS title bar: room on the left for the window buttons. */
    MAC,
    /**
     * In place of the Windows title bar: the caption buttons (minimize, maximize, close) at the
     * right.
     */
    WINDOWS
  }

  static Node<Msg> view(Model m, Ui<Msg> ui, Theme t) {
    return view(m, ui, t, Chrome.PLAIN);
  }

  /**
   * The width the content panel starts from before it grows into the room the side panels leave. It
   * never gives any back: the sidebar and the right panel shrink (to {@link Prefs#SIDEBAR_MIN} and
   * {@link Prefs#PANEL_MIN}) when the window is too narrow, and a drag leaves it this much room, so
   * the editor is never squeezed to a sliver.
   */
  static final float CONTENT_BASIS = 360;

  static Node<Msg> view(Model m, Ui<Msg> ui, Theme system, Chrome chrome) {
    var look = m.look(system);
    var t = look.theme(); // VS Code's Modern as the system is, unless the user chose a look
    var k = new Kit<>(ui, t).tips(msg -> Tips.of(m, msg));
    if (m.welcome()) {
      return welcome(m, k, system, chrome, look);
    }
    boolean agent = m.harness().view() == Harness.View.AGENT;
    var terminal =
        Terminals.view(m, k, look.terminal())
            .map(n ->
                n instanceof Node.Box<Msg> b ? (Node<Msg>) contextKeys(b, m, ZedKeys.TERMINAL) : n);
    Node<Msg> main;
    if (agent) { // the panel's place is always there, so the composer keeps its place in the tree
      // and its focus
      main =
          contextKeys(
                  ui.column(HarnessView.main(m, k), terminal.orElse(ui.column()), status(m, k)),
                  m,
                  ZedKeys.AGENT)
              .grow(1);
    } else { // the terminal panel sits between the text and the status bar, as in VS Code
      var text = text(m, ui, system);
      main =
          ui.column(
                  text.panel(),
                  text.assist(),
                  text.body(),
                  terminal.orElse(ui.column()),
                  status(m, k))
              .grow(1);
    }
    // the shell: the grey window holds the title bar and the sidebar; the content is a rounded
    // panel in it
    // a fixed basis and grow: the content takes the room the panels leave, sharing a shortfall with
    // them by
    // its basis, and never what its own text asks for, so the status bar's caret position or a long
    // line
    // cannot push the panels and change the editor's width on a click
    var content =
        ui.column(main)
            .grow(1)
            .width(CONTENT_BASIS)
            .radius(t.radiusXl())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowXs())
            .clip();
    if (m.harness()
        .layout()
        .right()) { // the right-hand panel: the conversation beside code, or the session's facts
      // its width is the one the user chose and no more: a panel that grew into free room would
      // follow the
      // splitter at half speed, since the content grows into the same room
      var panel =
          (agent ? HarnessView.right(m, k) : HarnessView.beside(m, k))
              .width(m.prefs().panel(m.harness().view()))
              .grow(0)
              .shrinkTo(Prefs.PANEL_MIN)
              .radius(t.radiusXl())
              .border(1, t.border())
              .background(t.background())
              .shadow(k.shadowXs())
              .clip();
      var splitter = ui.row().width(Pad.SPLITTER).onDrag(Axis.ROW, Harness.ResizeRight::new);
      content = ui.row(content, splitter, panel).grow(1);
    }
    // the Editor view keeps its activity bar at the left edge, the sidebar open or not, as VS Code
    // does
    var parts = new ArrayList<Node.Keyed<Msg>>();
    if (!agent) {
      parts.add(ActivityBar.view(m, k).key("activity"));
    }
    if (m.sidebar()) {
      // the sidebar is a panel of its own, as the content and the right panel are
      var panel = card(agent ? HarnessView.sidebar(m, k) : sidebar(m, k), k);
      if (agent && panel instanceof Node.Box<Msg> box) {
        panel = box.background(ChatLook.of(t).sidebar());
      }
      var side = shrinking(panel, Prefs.SIDEBAR_MIN);
      parts.add(side.key("sidebar"));
      float lead = agent ? t.space(2) : ActivityBar.WIDTH;
      parts.add(
          ui.row()
              .width(Pad.SPLITTER)
              .onDrag(Axis.ROW, d -> new Pad.ResizeSidebar(d, lead))
              .key("splitter"));
    }
    parts.add(content.key("content"));
    boolean edge = agent; // the Editor view's activity bar keeps its own room from the edge
    Node.Box<Msg> below =
        ui.row(parts).padding(Insets.of(0, t.space(2), t.space(2), edge ? t.space(2) : 0));
    var root = ui.column(toolbar(m, k, chrome), below.grow(1));
    root = root.background(shell(t));
    // each layer keyed by what it is: one that opens or closes never takes another's identity, so
    // what comes
    // in enters and what goes out leaves
    var layers = new ArrayList<Node.Keyed<Msg>>();
    layers.add(root.key("page"));
    var dialog = m.harness().dialog();
    var alert = Alerts.layer(m, k);
    var caption = captionLayer(k, chrome);
    // a modal dialog (or an alert asking) covers the caption buttons too: while one is open
    // its scrim is what takes presses at the window's top right, as it takes them everywhere
    boolean modal = dialog.isPresent() || alert.isPresent();
    if (modal) {
      caption.ifPresent(l -> layers.add(l.key("caption")));
    }
    dialog.ifPresent(d -> layers.add(HarnessView.dialog(m, d, k, system).key("dialog")));
    Code.layer(m, k).ifPresent(l -> layers.add(l.key("code")));
    Toasts.layer(m, k).ifPresent(l -> layers.add(l.key("toasts")));
    alert.ifPresent(l -> layers.add(l.key("alert")));
    dragGhost(m, k).ifPresent(l -> layers.add(l.key("drag")));
    Menus.layer(m, k).ifPresent(l -> layers.add(l.key("menu")));
    Palette.layer(m, k).ifPresent(l -> layers.add(l.key("palette")));
    ThemePicker.layer(m, k, system).ifPresent(l -> layers.add(l.key("themes")));
    TitlePickers.layer(m, k).ifPresent(l -> layers.add(l.key("title-picker")));
    if (!modal) {
      caption.ifPresent(l -> layers.add(l.key("caption")));
    }
    // always a stack, even of one layer: the page keeps its place in the tree when a menu or popup
    // opens
    // over it, so its editors keep their carets and undo
    return keys(stacked(layers), m);
  }

  /**
   * The window with no folder open: the {@link Welcome} page, and over it only what needs no folder
   * (a dialog such as Settings, notifications, a menu); only the keys of {@link Welcome#COMMANDS}
   * are bound.
   */
  private static Node<Msg> welcome(Model m, Kit<Msg> k, Theme system, Chrome chrome, Look look) {
    var terminal =
        Terminals.view(m, k, look.terminal())
            .map(n ->
                n instanceof Node.Box<Msg> b ? (Node<Msg>) contextKeys(b, m, ZedKeys.TERMINAL) : n);
    var layers = new ArrayList<Node.Keyed<Msg>>();
    layers.add(Welcome.page(m, k, chrome, terminal).key("welcome"));
    var dialog = m.harness().dialog();
    var alert = Alerts.layer(m, k);
    var caption = captionLayer(k, chrome);
    boolean modal = dialog.isPresent() || alert.isPresent(); // as in the editor view above
    if (modal) {
      caption.ifPresent(l -> layers.add(l.key("caption")));
    }
    dialog.ifPresent(d -> layers.add(HarnessView.dialog(m, d, k, system).key("dialog")));
    Toasts.layer(m, k).ifPresent(l -> layers.add(l.key("toasts")));
    alert.ifPresent(l -> layers.add(l.key("alert")));
    Menus.layer(m, k).ifPresent(l -> layers.add(l.key("menu")));
    if (!modal) {
      caption.ifPresent(l -> layers.add(l.key("caption")));
    }
    return Welcome.keys(stacked(layers), m);
  }

  /**
   * {@code panel} drawn as the content is: on the background, rounded, with a border and a faint
   * shadow.
   */
  private static Node<Msg> card(Node<Msg> panel, Kit<Msg> k) {
    var t = k.theme();
    return panel instanceof Node.Box<Msg> box
        ? box.radius(t.radiusXl())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowXs())
            .clip()
        : panel;
  }

  /**
   * {@code panel} (a box of the width the user chose) made to give width back down to {@code floor}
   * when the window is too narrow for it and the content, which keeps its basis: the panels are the
   * ones that give way.
   */
  private static Node<Msg> shrinking(Node<Msg> panel, float floor) {
    return panel instanceof Node.Box<Msg> box ? box.shrinkTo(floor) : panel;
  }

  /**
   * The app's shortcuts, on the window's root so they work with nothing focused, and the program
   * told which strokes of a sequence wait for the rest; while an {@link Alerts alert} is open, only
   * Escape, which cancels it; while the setup dialog ({@link Connect}) is open, Escape closes it
   * wherever the focus is.
   */
  private static Node.Box<Msg> keys(Node.Box<Msg> box, Model m) {
    if (m.toasts()
        .alert()
        .isPresent()) { // an alert is answered before anything else: the app's keys wait
      return box.onKey("escape", new Alerts.Cancel());
    }
    if (Connect.asking(m)) {
      box = box.onKey("escape", new Harness.CloseDialog());
    }
    return contextKeys(box, m, Keymap.Context.APP).onChord(UserKeys.Waiting::new);
  }

  /**
   * {@code box} with the keys of {@code context} bound on it: they hear a key before the window's.
   */
  static Node.Box<Msg> contextKeys(Node.Box<Msg> box, Model m, Keymap.Context context) {
    for (var k : PadCommands.REGISTRY.keys(m.keymap(), context, m)) {
      box = box.onKey(k.keystroke(), k.message());
    }
    return box;
  }

  /** The window's own colour, around the content panel. */
  static Color shell(Theme t) {
    return t.muted();
  }

  /** {@code layers} stacked, the first at the bottom. */
  private static Node.Box<Msg> stacked(List<Node.Keyed<Msg>> layers) {
    return new Node.Box<>(Axis.STACK, List.copyOf(layers), Style.empty(), List.of());
  }

  // ---- folder panel ----------------------------------------------------------------------------

  /**
   * One row of the folder panel: an entry of {@code path}'s folder, or when {@code hidden} is more
   * than 0 the note that {@code hidden} entries of the folder {@code path} are not shown, or when
   * {@code project} a project's own folder, the top of its entries when the panel shows several
   * projects ({@link #folders}).
   */
  record Row(
      Path path,
      boolean folder,
      int depth,
      int hidden,
      boolean project,
      List<Path> chain,
      Tree.Shape shape,
      Tree.Shelf shelf) {
    Row {
      chain = List.copyOf(chain);
      Objects.requireNonNull(shelf, "shelf");
    }

    Row(
        Path path,
        boolean folder,
        int depth,
        int hidden,
        boolean project,
        List<Path> chain,
        Tree.Shape shape) {
      this(path, folder, depth, hidden, project, chain, shape, Tree.PLAIN);
    }

    Row(Path path, boolean folder, int depth, int hidden, boolean project) {
      this(path, folder, depth, hidden, project, List.of(), Tree.Shape.PLAIN);
    }

    /** The package name a row of several folders shows ({@link Tree#chain}). */
    Optional<String> compact() {
      return chain.size() > 1 ? Optional.of(Tree.label(chain)) : Optional.empty();
    }

    Row(Path path, boolean folder, int depth, int hidden) {
      this(path, folder, depth, hidden, false);
    }

    /**
     * Whether it is a row of External Libraries that stands for no folder: the heading, a group or
     * a scope.
     */
    boolean shelfOnly() {
      return shelf instanceof Tree.Heading
          || shelf instanceof Tree.Group
          || shelf instanceof Tree.Scope;
    }

    /** Whether it shows a library or a folder or file of one. */
    boolean held() {
      return shelf instanceof Tree.Held;
    }
  }

  /**
   * The most entries one folder shows in the panel. The panel builds, lays out and hit-tests a node
   * tree for every row, so a folder of 5,000 files cost 63 ms a frame and one of 60,000 would
   * freeze the window; quick open reaches the rest.
   */
  static final int FOLDER_ROWS = 1_000;

  private static Node<Msg> sidebar(Model m, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = rows(m);
    var current = m.tab().flatMap(Pad.Tab::path).orElse(null);
    var picked = m.projects().picked();
    var name =
        m.root().getFileName() == null ? m.root().toString() : m.root().getFileName().toString();
    if (m.projects().panel().shown()) {
      return contextKeys(ui.column(GitPanel.view(m, k)), m, ZedKeys.GIT)
          .width(m.prefs().sidebar(m.harness().view()));
    }
    if (m.projects().search().shown()) {
      return ui.column(header(k, "Search"), ProjectSearch.view(m, k))
          .width(m.prefs().sidebar(m.harness().view()));
    }
    if (m.projects().outline().shown()) {
      return ui.column(Outline.view(m, k)).width(m.prefs().sidebar(m.harness().view()));
    }
    var actions =
        ui.row(
                Menus.revealActive(m)
                    .map(msg -> k.iconButton(Icons.CROSSHAIR, msg, Kit.Size.XS))
                    .orElseGet(() -> ui.row()),
                k.iconButton(
                    Icons.CHEVRONS_UP_DOWN,
                    new Tree.ExpandSelected(),
                    Kit.Size.XS,
                    "Expand Selected"),
                k.iconButton(
                    Icons.CHEVRONS_DOWN_UP, new Tree.CollapseAll(), Kit.Size.XS, "Collapse All"),
                k.iconMenuButton(
                    Icons.ELLIPSIS,
                    at -> new Menus.ShowMenu(new Menus.PanelOptions(), at),
                    Kit.Size.XS,
                    "Options"))
            .align(Align.CENTER);
    var header = header(k, folders(m).size() > 1 ? "Projects" : "Project", Optional.of(actions));
    var reveal = picked.reveal().orElse(null);
    var selected = reveal == null ? current : reveal.path();
    float tall = treeRow(m.prefs());
    var look =
        new RowLook(
            new HarnessView.Hashed(t),
            tall,
            treeSize(m.prefs()),
            m.prefs().options().integer("project_panel.indent_size"),
            m.prefs().options().text("project_panel.indent_guides.show").equals("always"),
            Workbench.on(m, "project_panel.folder_icons"),
            Workbench.on(m, "project_panel.file_icons"),
            Workbench.on(m, "project_panel.bold_folder_labels"),
            Workbench.on(m, "project_panel.git_status"));
    var keyed = new ArrayList<Node.Keyed<Msg>>(rows.size() + 3);
    int projectRows = folders(m).size() > 1 ? 0 : 2;
    var names = m.projects().tree().names();
    var jdk = m.code().servers().jdk().found();
    for (var r : rows) {
      if (r.project() && projectRows++ < 2) {
        keyed.add(section(k, projectRows == 1 ? "Working Project" : "Other Projects", tall));
      }
      boolean revealed = reveal != null && !r.shelfOnly() && r.path().equals(reveal.path());
      var key =
          new RowKey(
              r,
              look,
              r.shelfOnly()
                  ? m.projects().tree().shelves().contains(r.shelf().id())
                  : m.expanded().contains(r.path()),
              !r.shelfOnly()
                  && (picked.several() ? picked.holds(r.path()) : r.path().equals(selected)),
              revealed ? Optional.of(reveal) : Optional.empty(),
              look.tints() && !JdkSources.holds(r.path()) && !r.shelfOnly() && !r.held()
                  ? Changes.tint(m, r.path(), r.folder())
                  : Optional.empty(),
              jdk.filter(j -> r.path().equals(j.zip())).map(JdkSources.Root::label),
              r.project() ? Optional.ofNullable(names.get(r.path())) : Optional.empty(),
              r.project() && r.path().getParent() != null ? Welcome.shown(HOME, r.path()) : "");
      keyed.add(ROWS.get(key, x -> row(x, k)));
    }
    // no gap: the guides run on
    var tree =
        ui.column(
                ui.column(keyed)
                    .padding(Insets.symmetric(t.space(1), t.space(2)))
                    .windowed()
                    .access(Access.of(Role.TREE).label(name)))
            .grow(1)
            .scrollY()
            .scrollX();
    return ui.column(header, tree)
        .width(m.prefs().sidebar(m.harness().view()))
        .onContextMenu(a -> new Menus.ShowMenu(new Menus.Folder(m.root()), a));
  }

  /**
   * A label over the working project's row or the other projects' rows, when the panel shows
   * several.
   */
  private static Node.Keyed<Msg> section(Kit<Msg> k, String title, float tall) {
    var t = k.theme();
    return k.ui()
        .row(
            k.text(title.toUpperCase(Locale.ROOT), Type.XS)
                .fontWeight(FontWeight.SEMI_BOLD)
                .color(t.mutedForeground())
                .maxLines(1))
        .align(Align.CENTER)
        .height(tall)
        .padding(Insets.of(t.space(2), t.space(2), 0, t.space(2)))
        .key("section-" + title);
  }

  /** What every row of the folder panel is drawn with: the look and the panel's settings. */
  private record RowLook(
      HarnessView.Hashed theme,
      float tall,
      float textSize,
      int indent,
      boolean guides,
      boolean folderIcons,
      boolean fileIcons,
      boolean boldFolders,
      boolean tints) {}

  /**
   * What one row of the folder panel is drawn from: the same values draw the same node, so a panel
   * of thousands of rows builds, and lays out, only the rows that changed.
   */
  private record RowKey(
      Row row,
      RowLook look,
      boolean open,
      boolean lit,
      Optional<Picked.Reveal> reveal,
      Optional<Git.Tint> tint,
      Optional<String> name,
      Optional<String> build,
      String where) {}

  /** The user's home folder, which a project's path is shown under with a tilde. */
  private static final Path HOME = Path.of(System.getProperty("user.home", "/"));

  /**
   * The rows drawn lately: enough for a panel of many open folders, so drawing it in order never
   * misses.
   */
  private static final Memo<RowKey, Node.Keyed<Msg>> ROWS = new Memo<>(16_384, 16_384, r -> 1);

  private static Node.Keyed<Msg> row(RowKey key, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var r = key.row();
    var look = key.look();
    var indent = guides(k, r.depth(), look.indent(), look.guides(), look.tall());
    if (r.hidden() > 0) {
      return ui.row(
              indent,
              k.text(
                      String.format(
                          Locale.ROOT,
                          r.shelfOnly() ? "%,d more" : "%,d more, find them with quick open",
                          r.hidden()),
                      Type.XS)
                  .color(t.mutedForeground())
                  .maxLines(1))
          .gap(t.space(1.5f))
          .align(Align.CENTER)
          .height(look.tall())
          .padding(Insets.symmetric(0, k.metrics(Kit.Size.DEFAULT).padding()))
          .key((r.shelfOnly() ? "shelf:" + r.shelf().id() : heldKey(r) + r.path()) + "\u2026");
    }
    if (r.shelfOnly() || r.shelf() instanceof Tree.Held h && h.top()) {
      return shelfRow(key, k, indent);
    }
    boolean open = key.open();
    Node<Msg> mark =
        r.folder()
            ? k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    var label =
        key.name()
            .or(r::compact)
            .orElseGet(() ->
                r.path().getFileName() == null
                    ? r.path().toString()
                    : r.path().getFileName().toString());
    boolean library = JdkSources.holds(r.path());
    boolean pictured = r.folder() ? look.folderIcons() : look.fileIcons();
    Node<Msg> kind =
        key.name().isPresent()
            ? k.icon(Icons.PACKAGE, GLYPH)
            : !pictured
                ? ui.row().width(0)
                : r.folder() ? shapedFolder(k, r.shape(), label, open) : fileGlyph(k, label, GLYPH);
    // one click shows a file in the preview tab; a double click keeps it open
    // a plain click picks the row alone; the command key adds or takes it away, Shift picks a
    // range, as Zed
    Msg opens = library ? new Code.OpenJdkFile(r.path(), false) : new Pad.Open(r.path(), false);
    Msg then =
        !r.folder()
            ? opens
            : r.chain().isEmpty() ? new Pad.Toggle(r.path()) : new Tree.ToggleChain(r.chain());
    Msg press = library || r.held() ? then : new Menus.PickOne(r.path(), then);
    Menus.Target target = r.folder() ? new Menus.Folder(r.path()) : new Menus.File(r.path());
    var row =
        k.sidebarItem(
                ui.row(
                        indent,
                        ui.row(mark, kind).gap(t.space(pictured ? 1.5f : 0)).align(Align.CENTER))
                    .align(Align.CENTER),
                label,
                "",
                key.lit(),
                press)
            .height(look.tall());
    row = named(row, Style.empty().fontSize(look.textSize()));
    if (r.folder() && look.boldFolders() && !r.project()) {
      row = named(row, Style.empty().fontWeight(FontWeight.BOLD));
    }
    if (r.project() && !key.lit() && r.shape() != Tree.Shape.MODULE) {
      row = named(row, Style.empty().color(t.info()));
    }
    if (r.project()) {
      row = described(k, row, key.build().filter(b -> !b.equals(label)), key.where(), look);
    }
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1);
    var item =
        (r.project() ? row : tinted(row, key.tint(), t))
            .access(r.folder() ? said.expanded(open) : said);
    if (!library && !r.held()) { // a library is read: nothing to pick several of, rename or delete
      item =
          item.onPressHeld("mod", new Menus.PickMore(r.path()))
              .onPressHeld("shift", new Menus.PickRange(r.path()))
              .onContextMenu(a -> new Menus.ShowMenu(target, a));
    }
    if (key.reveal().isPresent()) {
      item = item.revealed();
    }
    var shown =
        r.project()
            ? item.onDoublePress(new Projects.Open(r.path()))
            : r.folder()
                ? item
                : item.onDoublePress(
                    library ? new Code.OpenJdkFile(r.path(), true) : new Pad.Open(r.path(), true));
    return key.reveal().isPresent()
        ? shown.key(key.reveal().get())
        : shown.key(library && !r.held() ? "jdk:" + r.path() : heldKey(r) + r.path());
  }

  /** What a row of a library's folders is keyed under, so one folder shown twice is two rows. */
  private static String heldKey(Row r) {
    return r.held() ? "lib:" + r.shelf().id() + ":" : "";
  }

  /**
   * A row of External Libraries that is no folder of a library: the heading, a group, a scope, or a
   * library's own row with its version muted after its name, dimmed with what installs it when it
   * is not installed.
   */
  private static Node.Keyed<Msg> shelfRow(RowKey key, Kit<Msg> k, Node.Box<Msg> indent) {
    var ui = k.ui();
    var t = k.theme();
    var r = key.row();
    var look = key.look();
    boolean open = key.open();
    var shelf = r.shelf();
    boolean installed = !(shelf instanceof Tree.Held h) || h.lib().installed();
    Node<Msg> mark =
        installed
            ? k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    String label;
    String version = "";
    String hint = "";
    String sources = "";
    Node<Msg> glyph;
    Msg press;
    switch (shelf) {
      case Tree.Heading _ -> {
        label = "External Libraries";
        glyph = k.icon(Icons.PACKAGE, GLYPH);
        press = new Tree.ToggleShelf(shelf.id());
      }
      case Tree.Group g -> {
        label = g.name();
        glyph = folderGlyph(k, "lib", open, GLYPH);
        press = new Tree.ToggleShelf(shelf.id());
      }
      case Tree.Scope sc -> {
        label = sc.name();
        glyph = folderGlyph(k, "lib", open, GLYPH);
        press = new Tree.ToggleShelf(shelf.id());
      }
      case Tree.Held h -> {
        var lib = h.lib();
        label =
            lib.scope().isPresent() && h.under().endsWith("\u0000" + lib.scope().get())
                ? lib.name().substring(lib.scope().get().length() + 1)
                : lib.name();
        version = lib.direct() ? lib.version() : (lib.version() + " indirect").strip();
        hint = lib.installed() ? "" : lib.hint();
        sources = lib.installed() ? lib.hint() : "";
        glyph = symbol(k, lib.icon(), GLYPH).orElseGet(() -> k.icon(Icons.PACKAGE, GLYPH));
        press = lib.installed() ? new Pad.Toggle(r.path()) : new Tree.ToggleShelf(shelf.id());
      }
      case Tree.Plain _ -> throw new IllegalArgumentException("not a shelf row");
    }
    var children = new ArrayList<Node<Msg>>();
    children.add(
        ui.row(indent, ui.row(mark, glyph).gap(t.space(1.5f)).align(Align.CENTER))
            .align(Align.CENTER));
    var name =
        k.text(label, Type.SM)
            .fontSize(look.textSize())
            .color(installed ? t.foreground() : t.mutedForeground())
            .maxLines(1)
            .noWrap();
    children.add(name);
    if (!version.isEmpty()) {
      children.add(k.text(version, Type.XS).color(t.mutedForeground()).maxLines(1).noWrap());
    }
    if (!hint.isEmpty()) {
      children.add(
          k.text(hint, Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().width(0).grow(1));
    }
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1).label(label);
    var row =
        new Node.Box<Msg>(Axis.ROW, children, Style.empty(), List.of())
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(look.tall())
            .padding(Insets.symmetric(0, k.metrics(Kit.Size.DEFAULT).padding()))
            .radius(k.metrics(Kit.Size.DEFAULT).radius())
            .background(key.lit() ? t.selected() : Color.TRANSPARENT)
            .hover(Style.empty().background(k.hover()))
            .onPress(press)
            .access(installed ? said.expanded(open) : said);
    if (!hint.isEmpty()) {
      row = row.tooltip("Not installed: run " + hint + " in the project's folder");
    } else if (!sources.isEmpty()) {
      row = row.tooltip("No sources, so its classes are shown: run " + sources + " for them");
    }
    return row.key("shelf:" + shelf.id());
  }

  /**
   * The height of a folder panel row: its text's size with a little air, so the tree is nearly as
   * dense as the code beside it.
   */
  static float treeRow(Prefs p) {
    return Math.round(treeSize(p) * 1.7f);
  }

  /** The size of the folder panel's text: one step above the code's, so names read at a glance. */
  static int treeSize(Prefs p) {
    return p.codeSize() + 1;
  }

  /**
   * A sidebar page's title row: what the page is, in small capitals, as high as the tabs beside it.
   */
  static Node.Box<Msg> header(Kit<Msg> k, String title) {
    return header(k, title, Optional.empty());
  }

  private static Node.Box<Msg> header(Kit<Msg> k, String title, Optional<Node.Box<Msg>> action) {
    var t = k.theme();
    var label =
        k.text(title.toUpperCase(Locale.ROOT), Type.XS)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1);
    return action
        .map(button -> k.ui().row(k.ui().row(label).clip().grow(1).giveUp(1), button))
        .orElseGet(() -> k.ui().row(label))
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(3)));
  }

  /**
   * The indent of a row {@code depth} levels in, {@code step} pixels a level, with a hairline under
   * each level's chevron when {@code lines}: the folder panel's and the outline's. Law: a hairline
   * starts 7 pixels into its level, so it covers the middle of a 14-pixel chevron put right after
   * the indent; the lines under a row run down from its chevron when every row of the panel starts
   * its indent at one x and puts nothing between the indent and the chevron.
   */
  static Node.Box<Msg> guides(Kit<Msg> k, int depth, float step, boolean lines) {
    return guides(k, depth, step, lines, k.metrics(Kit.Size.DEFAULT).height());
  }

  /** {@link #guides} for rows {@code height} tall. */
  static Node.Box<Msg> guides(Kit<Msg> k, int depth, float step, boolean lines, float height) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Msg>>();
    for (int level = 0; level < depth; level++) {
      var line = lines ? ui.row().width(1).height(height).background(t.border()) : ui.row();
      out.add(ui.row(line).width(step).padding(Insets.of(0, 0, 0, 7)).key(level));
    }
    return ui.row(out);
  }

  /**
   * {@code item} with its name in the colour git's {@code tint} has in the theme; unchanged when
   * there is none.
   */
  static Node.Box<Msg> tinted(Node.Box<Msg> item, Optional<Git.Tint> tint, Theme t) {
    return tint.isEmpty() ? item : named(item, Style.empty().color(Changes.color(tint.get(), t)));
  }

  /** {@code item} with {@code style} on its name: its first text, the icons being boxes. */
  private static Node.Box<Msg> named(Node.Box<Msg> item, Style style) {
    var children = new ArrayList<Node<Msg>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Msg> name) {
        children.add(name.style(style));
        named = true;
      } else {
        children.add(c);
      }
    }
    return new Node.Box<>(item.axis(), children, item.style(), item.handlers());
  }

  /**
   * The side of a file or folder picture in a tab, a tree row and a changed file's row: one size,
   * so the same icon is the same size and the same sharpness wherever it is. The pictures are 64
   * pixels square, so 16 is a whole fraction of them at the usual scales (4 to 1 at 1x, 2 to 1 at
   * 2x).
   */
  static final float GLYPH = 16;

  /**
   * The picture of the file {@code name}, {@code side} wide: its icon in the Symbols theme ({@link
   * FileSymbols}), or the line icon of its language when the picture is not there.
   */
  static Node<Msg> fileGlyph(Kit<Msg> k, String name, float side) {
    return symbol(k, FileSymbols.fileIcon(name), side)
        .orElseGet(() -> k.icon(fileIcon(name), side));
  }

  /**
   * The picture of tab {@code d}'s file: its file's, whatever type it declares, so every tab of a
   * language shows the same picture.
   */
  static Node<Msg> tabGlyph(Kit<Msg> k, Pad.Tab d) {
    return fileGlyph(k, d.name(), GLYPH);
  }

  /** The picture of the folder {@code name}, {@code side} wide, or the line icon of a folder. */
  static Node<Msg> folderGlyph(Kit<Msg> k, String name, boolean open, float side) {
    return symbol(k, FileSymbols.folderIcon(name), side)
        .orElseGet(() -> k.icon(open ? Icons.FOLDER_OPEN : Icons.FOLDER, side));
  }

  /**
   * A project's row {@code item} with the build's name in brackets when it differs from the
   * folder's, then the folder's path, muted, giving way first when the panel is narrow.
   */
  private static Node.Box<Msg> described(
      Kit<Msg> k, Node.Box<Msg> item, Optional<String> build, String where, RowLook look) {
    var t = k.theme();
    var children = new ArrayList<Node<Msg>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Msg> name) {
        children.add(name.style(Style.empty().grow(0).noWrap(true)));
        build.ifPresent(
            b -> children.add(k.text("[" + b + "]", Type.SM).fontSize(look.textSize()).noWrap()));
        if (!where.isEmpty()) {
          children.add(
              k.text(where, Type.XS)
                  .color(t.mutedForeground())
                  .maxLines(1)
                  .keepEnd()
                  .width(0)
                  .grow(1));
        }
        named = true;
      } else {
        children.add(c);
      }
    }
    return new Node.Box<>(item.axis(), children, item.style(), item.handlers());
  }

  /**
   * The picture of a folder by its {@link Tree.Shape}: a module, a source, test or resources root,
   * a package, else its own by name ({@link #folderGlyph}).
   */
  static Node<Msg> shapedFolder(Kit<Msg> k, Tree.Shape shape, String name, boolean open) {
    var icon =
        switch (shape) {
          case MODULE -> Optional.of("folder-modules");
          case SOURCE_ROOT -> Optional.of("folder-blue-code");
          case TEST_ROOT -> Optional.of("folder-green-code");
          case RESOURCES_ROOT -> Optional.of("folder-yellow");
          case TEST_RESOURCES_ROOT -> Optional.of("folder-green");
          case PACKAGE -> Optional.of("folder-gray");
          default -> Optional.<String>empty();
        };
    return icon.flatMap(i -> symbol(k, i, GLYPH))
        .orElseGet(() -> folderGlyph(k, name, open, GLYPH));
  }

  private static Optional<Node<Msg>> symbol(Kit<Msg> k, String icon, float side) {
    return FileSymbols.picture(icon).map(image -> k.ui().picture(image).width(side).height(side));
  }

  /** The line icon for a file, by its language: what {@link #fileGlyph} falls back to. */
  static Icon fileIcon(String name) {
    var lower = name.toLowerCase(Locale.ROOT);
    if (lower.matches(".*\\.(png|jpe?g|gif|svg|webp|ico|icns|bmp)$")) {
      return Icons.FILE_IMAGE;
    }
    return switch (Languages.of(name).lexer()) {
      case "json" -> Icons.FILE_BRACES;
      case "md", "xml" -> Icons.FILE_TEXT;
      case "none" ->
          lower.endsWith(".txt") || lower.endsWith(".log") ? Icons.FILE_TEXT : Icons.FILE;
      default -> Icons.FILE_CODE;
    };
  }

  /**
   * The rows of the panel: the root's entries, each open folder's below it, as the panel's settings
   * leave and order them ({@link Workbench#shown}), no folder showing more than {@link
   * #FOLDER_ROWS}. With several projects each project's folder is a row of its own, its entries
   * below it while it is open.
   */
  static List<Row> rows(Model m) {
    var out = new ArrayList<Row>();
    var facts = m.projects().tree();
    for (var f : folders(m)) {
      out.add(
          new Row(
              f,
              true,
              0,
              0,
              true,
              List.of(),
              facts.modules().contains(f) ? Tree.Shape.MODULE : Tree.Shape.PLAIN));
      if (m.expanded().contains(f)) {
        walk(m, f, 1, out, Tree.within(facts, f), Tree.PLAIN);
        shelf(m, f, out);
      }
    }
    return out;
  }

  /**
   * The project the JDK's row is shown under: the first of {@link #folders} that holds a JVM build
   * module, else the working project. One project, so the JDK is one row.
   */
  static Path javaProject(Model m) {
    var modules = m.projects().tree().modules();
    for (var folder : folders(m)) {
      for (var module : modules) {
        if (module.startsWith(folder)) {
          return folder;
        }
      }
    }
    return m.root();
  }

  /**
   * The External Libraries rows of {@code project}, at the bottom of its entries: the heading, then
   * while it is open the JDK when {@code project} is the {@link #javaProject}, each library at the
   * top or in its group (and a package in its scope), and the folders of each open library, listed
   * as they are opened.
   */
  private static void shelf(Model m, Path project, List<Row> out) {
    var facts = m.projects().tree();
    var libs = facts.libraries().getOrDefault(project, List.of());
    var jdk =
        project.equals(javaProject(m))
            ? m.code().servers().jdk().found()
            : Optional.<JdkSources.Root>empty();
    if (libs.isEmpty() && jdk.isEmpty()) {
      return;
    }
    var heading = new Tree.Heading(project);
    out.add(new Row(project, true, 1, 0, false, List.of(), Tree.Shape.PLAIN, heading));
    var open = facts.shelves();
    if (!open.contains(heading.id())) {
      return;
    }
    jdk.ifPresent(j -> {
      out.add(new Row(j.zip(), true, 2, 0));
      if (m.expanded().contains(j.zip())) {
        walk(m, j.zip(), 3, out, Optional.empty(), Tree.PLAIN);
      }
    });
    String group = null;
    boolean groupOpen = true;
    String scope = null;
    boolean scopeOpen = true;
    int shown = 0;
    int hidden = 0;
    for (var lib : libs) {
      int depth = 2;
      String under = heading.id();
      if (!lib.group().equals(group == null ? "" : group)) {
        more(project, group, hidden, out);
        group = lib.group().isEmpty() ? null : lib.group();
        scope = null;
        shown = 0;
        hidden = 0;
        if (group != null) {
          var g = new Tree.Group(project, group);
          out.add(new Row(project, true, 2, 0, false, List.of(), Tree.Shape.PLAIN, g));
          groupOpen = open.contains(g.id());
        }
      }
      if (group != null) {
        if (!groupOpen) {
          continue;
        }
        depth = 3;
        under = new Tree.Group(project, group).id();
      }
      if (shown == FOLDER_ROWS) {
        hidden++;
        continue;
      }
      shown++;
      var sc = lib.scope();
      if (sc.isPresent()) {
        var sh = new Tree.Scope(under, sc.get());
        if (!sc.get().equals(scope)) {
          scope = sc.get();
          out.add(new Row(project, true, depth, 0, false, List.of(), Tree.Shape.PLAIN, sh));
          scopeOpen = open.contains(sh.id());
        }
        if (!scopeOpen) {
          continue;
        }
        depth++;
        under = sh.id();
      } else {
        scope = null;
      }
      var held = new Tree.Held(under, lib, true);
      out.add(
          new Row(lib.path(), lib.installed(), depth, 0, false, List.of(), Tree.Shape.PLAIN, held));
      if (lib.installed() && m.expanded().contains(lib.path())) {
        walk(m, lib.path(), depth + 1, out, Optional.empty(), new Tree.Held(held.id(), lib, false));
      }
    }
    more(project, group, hidden, out);
  }

  /**
   * The note that {@code hidden} libraries of {@code project}'s {@code group} (none: at the top)
   * are not shown, when there are any: a group shows at most {@link #FOLDER_ROWS}, as a folder
   * does.
   */
  private static void more(Path project, String group, int hidden, List<Row> out) {
    if (hidden == 0) {
      return;
    }
    Tree.Shelf shelf = group == null ? new Tree.Heading(project) : new Tree.Group(project, group);
    out.add(
        new Row(
            project,
            false,
            group == null ? 2 : 3,
            hidden,
            false,
            List.of(),
            Tree.Shape.PLAIN,
            shelf));
  }

  /**
   * The folders the panel shows, one a project: the working project (the open folder, standing for
   * the project it is a worktree of) first, then the others in the order they were added.
   */
  static List<Path> folders(Model m) {
    var projects = m.projects();
    var owner = projects.owner(m.root());
    var out = new ArrayList<Path>();
    out.add(m.root());
    for (var r : projects.roots()) {
      var f = owner.filter(r::equals).isPresent() ? m.root() : r;
      if (!out.contains(f)) {
        out.add(f);
      }
    }
    return out;
  }

  /**
   * The rows of {@code folder}'s entries, {@code depth} levels in, {@code in} the source root the
   * folder is in: a folder as its {@link Tree.Shape}, a package that holds one folder as the chain
   * of them when packages are compacted, a file as the kind it declares.
   */
  private static void walk(
      Model m, Path folder, int depth, List<Row> out, Optional<Root> in, Tree.Shelf shelf) {
    var entries = Workbench.shown(m, m.listings().getOrDefault(folder, List.of()));
    var facts = m.projects().tree();
    boolean compact = Workbench.on(m, "project_panel.compact_packages");
    boolean modules = shelf.id().isEmpty() && !Workbench.on(m, "project_panel.show_node_modules");
    int shown = 0;
    for (var e : entries) {
      if (shown == FOLDER_ROWS) {
        break;
      }
      if (modules && e.folder() && e.name().equals("node_modules")) {
        continue;
      }
      shown++;
      if (!e.folder()) {
        out.add(new Row(e.path(), false, depth, 0, false, List.of(), Tree.Shape.PLAIN, shelf));
        continue;
      }
      var shape = Tree.folder(facts, e.path(), in);
      var path = e.path();
      List<Path> chain = List.of();
      if (shape == Tree.Shape.PACKAGE && compact) {
        chain = Tree.chain(m, path);
        path = chain.getLast();
      }
      out.add(
          new Row(path, true, depth, 0, false, chain.size() > 1 ? chain : List.of(), shape, shelf));
      if (m.expanded().contains(path)) {
        walk(m, path, depth + 1, out, Tree.root(facts, e.path()).or(() -> in), shelf);
      }
    }
    if (entries.size() > FOLDER_ROWS) {
      out.add(
          new Row(
              folder,
              false,
              depth,
              entries.size() - FOLDER_ROWS,
              false,
              List.of(),
              Tree.Shape.PLAIN,
              shelf));
    }
  }

  // ---- the title bar: buttons and tabs ----------------------------------------------------------

  /**
   * The bar at the top: window buttons' room, the sidebar toggle, open folder and settings (the
   * same in both views, so the view switch after them stays in place); in the Editor view the
   * project and branch pickers, tabs as pills and new tab; in the Agent view nothing more, its
   * sessions being in the sidebar (ADR 0124).
   */
  private static Node<Msg> toolbar(Model m, Kit<Msg> k, Chrome chrome) {
    var ui = k.ui();
    var t = k.theme();
    var tabs = tabStrip(m, k, Optional.empty());
    // room for the window buttons the system draws over a bar that replaces its title bar
    var buttons = ui.row().width(chrome == Chrome.MAC ? WindowOptions.Titlebar.INSET : 0);
    boolean agent = m.harness().view() == Harness.View.AGENT;
    // the same buttons in both views, so the view switch beside them never moves
    var left =
        ui.row(
            buttons,
            k.iconButton(Icons.PANEL_LEFT, new Pad.ToggleSidebar(), Kit.Size.SM),
            k.iconButton(Icons.PLUS, new Pad.OpenFolder(), Kit.Size.SM),
            k.iconButton(Icons.SETTINGS, new Settings.Show(Settings.Section.MODEL), Kit.Size.SM));
    var views =
        k.segmented(
            k.segment("Agent", agent, new Harness.ShowView(Harness.View.AGENT)),
            k.segment("Editor", !agent, new Harness.ShowView(Harness.View.EDITOR)));
    // the Agent view lists its sessions in the sidebar alone (ADR 0124)
    Node<Msg> middle =
        agent
            ? ui.row()
            : m.panes().split() || !Workbench.on(m, "tab_bar.show")
                ? ui.row()
                : tabs; // panes have their own
    // the changes live in the right panel: shut, its button counts them, quietly
    int changes = agent && !m.harness().layout().right() ? GitPanel.changed(m).size() : 0;
    Node.Box<Msg> right =
        changes == 0
            ? k.iconButton(Icons.PANEL_RIGHT, new Harness.ToggleRight(), Kit.Size.SM)
            : k.item(
                    Kit.Size.SM,
                    false,
                    List.of(
                        k.icon(Icons.PANEL_RIGHT, 14),
                        k.text(String.valueOf(changes), Type.XS)
                            .color(t.mutedForeground())
                            .noWrap()))
                .onPress(new Harness.ToggleRight())
                .style(
                    k.tips()
                        .apply(new Harness.ToggleRight())
                        .map(Style.empty()::tooltip)
                        .orElse(Style.empty()));
    var row =
        ui.row(
                left.gap(t.space(0.5f)).align(Align.CENTER),
                ui.row().width(t.space(2)),
                views,
                agent ? ui.row() : TitlePickers.buttons(m, k),
                ui.row().width(t.space(1)),
                middle,
                agent ? ui.row() : k.iconButton(Icons.PLUS, new Pad.NewDoc(), Kit.Size.SM),
                ui.spacer(),
                agent
                    ? ui.row()
                    : k.iconMenuButton(
                        Icons.COLUMNS_2,
                        at -> new Menus.ShowMenu(new Menus.Layout(), at),
                        Kit.Size.SM,
                        "Editor Layout"),
                m.harness().layout().right()
                    ? right.background(t.selected()).hover(Style.empty().background(k.hoverShown()))
                    : right,
                chrome == Chrome.WINDOWS ? captionRoom(ui) : ui.row().width(t.space(1)))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(WindowOptions.Titlebar.HEIGHT)
            .padding(
                Insets.of(
                    0,
                    chrome == Chrome.MAC || chrome == Chrome.WINDOWS ? 0 : t.space(2),
                    0,
                    chrome == Chrome.MAC ? 0 : t.space(2)));
    return row.dragWindow();
  }

  /**
   * The room a drawn bar on Windows leaves at its right for the {@link #captionLayer caption
   * buttons}.
   */
  static Node<Msg> captionRoom(Ui<Msg> ui) {
    return ui.row().width(3 * WindowOptions.Titlebar.CAPTION_WIDTH);
  }

  /**
   * The caption buttons with {@code chrome} WINDOWS, over the room the bar leaves for them: the
   * window's top layer, above menus and popovers, so the window can still be closed, minimized or
   * maximized while one is open — but under a modal dialog or an alert when one is open, whose
   * scrim then covers them and takes the presses there; the rest of the layer lets the pointer
   * through. Empty elsewhere.
   */
  static Optional<Node<Msg>> captionLayer(Kit<Msg> k, Chrome chrome) {
    if (chrome != Chrome.WINDOWS) {
      return Optional.empty();
    }
    var ui = k.ui();
    return Optional.of(
        ui.column(
                ui.row(ui.spacer(), caption(k).passThrough(false))
                    .height(WindowOptions.Titlebar.HEIGHT),
                ui.spacer())
            .passThrough(true));
  }

  /**
   * The caption buttons a drawn bar on Windows shows at its right, where the system's are gone:
   * minimize, maximize or restore, and close, which quits as the window's own close button would
   * (unsaved files are asked about).
   */
  static Node.Box<Msg> caption(Kit<Msg> k) {
    var t = k.theme();
    var ui = k.ui();
    return ui.row(
        captionButton(k, Icons.MINUS, new Pad.WindowMinimize(), "Minimize", k.hoverShown()),
        captionButton(k, Icons.SQUARE, new Pad.WindowMaximize(), "Maximize", k.hoverShown()),
        captionButton(k, Icons.X, new Pad.Quit(), "Close", t.destructive()));
  }

  /**
   * One caption button: {@link lotus.desktop.WindowOptions.Titlebar#CAPTION_WIDTH} wide, as tall as
   * the bar, {@code hover} under the pointer.
   */
  private static Node<Msg> captionButton(
      Kit<Msg> k, Icon icon, Msg press, String tip, Color hover) {
    var ui = k.ui();
    return ui.row(ui.spacer(), ui.icon(icon).size(10).color(k.theme().foreground()), ui.spacer())
        .align(Align.CENTER)
        .width(WindowOptions.Titlebar.CAPTION_WIDTH)
        .height(WindowOptions.Titlebar.HEIGHT)
        .hover(Style.empty().background(hover))
        .onPress(press)
        .tooltip(tip);
  }

  /**
   * The tabs as pills: every tab in the title bar, or those of pane {@code in} above it when the
   * editor is split. A pane that is not focused takes the focus with whatever its pills send.
   */
  private static Node<Msg> tabStrip(Model m, Kit<Msg> k, Optional<Panes.Leaf> in) {
    var ui = k.ui();
    var t = k.theme();
    var docked = m.panes().dock().tabs();
    var indices =
        IntStream.range(0, m.docs().size())
            .boxed()
            .filter(i -> !docked.contains(m.docs().get(i).id()))
            .filter(i -> in.isEmpty() || in.get().tabs().contains(m.docs().get(i).id()))
            .toList();
    boolean focused = (in.isEmpty() || in.get().id() == m.panes().focusedLeaf().id()) && !inDock(m);
    int leaf = in.map(Panes.Leaf::id).orElse(m.panes().focusedLeaf().id());
    UnaryOperator<Msg> via = msg -> focused ? msg : new Panes.In(leaf, msg);
    var shownHere = in.orElse(m.panes().focusedLeaf());
    // where a dragged tab would land in this strip: a bar on the side of the tab it takes the place
    // of, or after the last
    var landing = m.panes().drop().flatMap(Panes.Drop::strip).filter(l -> l.leaf() == leaf);
    boolean icons = Workbench.on(m, "tabs.file_icons");
    boolean gitStatus = Workbench.on(m, "tabs.git_status");
    boolean closeButtons = m.prefs().options().text("tabs.show_close_button").equals("always");
    boolean closeLeft = m.prefs().options().text("tabs.close_position").equals("left");
    var pills =
        new ArrayList<>(
            ui.each(
                indices,
                i -> Panes.tabKey(leaf, m.docs().get(i).id()),
                i -> {
                  var d = m.docs().get(i);
                  boolean shown = focused ? i == m.active() : d.id() == shownHere.shown();
                  Node<Msg> close =
                      d.pinned()
                          ? k.slot(
                              k.icon(Icons.PIN, k.metrics(Kit.Size.XS).icon())
                                  .color(t.mutedForeground()))
                          : d.dirty()
                              ? k.slot(k.tabDot(t.foreground().withAlpha(0.6)))
                                  .onPress(via.apply(new Pad.Close(i)))
                              : closeButtons
                                  ? k.iconButton(Icons.X, via.apply(new Pad.Close(i)), Kit.Size.XS)
                                  : ui.row();
                  // the preview tab, in italics: the next file opened with one click takes its
                  // place
                  Msg show = focused ? new Pad.Show(i) : new Panes.ShowIn(leaf, d.id());
                  boolean problems =
                      d instanceof Pad.Results r
                          && r.view().query().kind() == References.Kind.PROBLEMS;
                  Node<Msg> lead =
                      problems
                          ? ReferencesView.problemsLead(m, k)
                          : d instanceof Pad.Results
                              ? k.tabIcon(Icons.SEARCH, shown)
                              : d instanceof Pad.Preview
                                  ? k.tabIcon(Icons.EYE, shown)
                                  : d instanceof Pad.Term
                                      ? k.tabIcon(Icons.TERMINAL, shown)
                                      : Pad.readOnly(m, d)
                                          ? ui.row(
                                                  icons ? tabGlyph(k, d) : ui.row(),
                                                  k.icon(Icons.LOCK, 11).color(t.mutedForeground()))
                                              .gap(t.space(0.5f))
                                              .align(Align.CENTER)
                                          : icons ? tabGlyph(k, d) : ui.row();
                  var title = problems ? ReferencesView.problemsTitle(m) : d.title();
                  var pill =
                      closeLeft
                          ? k.tab(
                              ui.row(close, lead).gap(t.space(1)).align(Align.CENTER),
                              title,
                              shown,
                              d.preview(),
                              ui.row(),
                              show)
                          : k.tab(lead, title, shown, d.preview(), close, show);
                  if (gitStatus && d.path().isPresent()) {
                    pill =
                        tinted(
                            pill, Changes.tint(m.projects().changes(), d.path().get(), false), t);
                  }
                  if (!d.pinned()) { // the middle button closes a tab as its close button does; a
                    // pinned one has none
                    pill = pill.onMiddlePress(via.apply(new Pad.Close(i)));
                  }
                  pill =
                      pill.onDoublePress(via.apply(new Pad.Keep(i)))
                          .onDrag(Axis.ROW, drag -> new Panes.DragTab(leaf, d.id(), drag))
                          .onContextMenu(a -> via.apply(new Menus.ShowMenu(new Menus.Tab(i), a)));
                  if (m.panes()
                      .drop()
                      .filter(x -> x.doc() == d.id() && x.from() == leaf)
                      .isPresent()) {
                    pill =
                        pill.opacity(
                            0.45f); // the tab being dragged, faded where it was: its pill is at the
                    // pointer
                  }
                  boolean onto =
                      landing.flatMap(Panes.Landing::before).filter(b -> b == d.id()).isPresent();
                  if (!onto) {
                    return pill;
                  }
                  // the dragged tab takes this one's place: after it when it comes from before it,
                  // else before it
                  int dragged = m.panes().drop().map(Panes.Drop::doc).orElse(-1);
                  return Panes.after(m.docs(), Pad.Tab::id, dragged, d.id())
                      ? ui.row(pill, dropBar(k)).gap(t.space(0.5f)).align(Align.CENTER)
                      : ui.row(dropBar(k), pill).gap(t.space(0.5f)).align(Align.CENTER);
                }));
    if (landing.isPresent() && landing.get().before().isEmpty()) {
      pills.add(dropBar(k).key("drop-end"));
    }
    return ui.row(pills)
        .gap(t.space(1))
        .align(Align.CENTER)
        .access(Access.of(Role.TAB_LIST).label("Open files"));
  }

  /** Where a dragged tab would land in a tab strip: a short upright bar in the accent colour. */
  static Node.Box<Msg> dropBar(Kit<Msg> k) {
    var t = k.theme();
    return k.ui()
        .row()
        .width(2)
        .height(k.metrics(Kit.Size.SM).height())
        .radius(1)
        .background(t.primary());
  }

  /**
   * The tab being dragged, following the pointer: its pill, raised and see-through, a little below
   * and right of it, over everything and taking no input. Empty while no tab is dragged.
   */
  static Optional<Node.Box<Msg>> dragGhost(Model m, Kit<Msg> k) {
    var drop = m.panes().drop().filter(d -> d.x() > 0 || d.y() > 0);
    if (drop.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var terminal = Panes.terminalOf(drop.get().doc()).flatMap(id -> m.terminals().tab(id));
    if (terminal.isPresent()) { // a terminal of the panel: its pill as the panel shows it
      var pill =
          k.tab(
                  k.tabIcon(Icons.TERMINAL, true),
                  terminal.get().title(),
                  true,
                  false,
                  ui.row().width(0),
                  new Pad.Remembered())
              .border(1, t.primary().withAlpha(0.7))
              .shadow(k.shadowLg())
              .opacity(0.92f);
      return Optional.of(
          ui.column(ui.row(pill)).padding(ghostAt(drop.get())).grow(1).passThrough(true));
    }
    var tab = m.docs().stream().filter(d -> d.id() == drop.get().doc()).findFirst();
    if (tab.isEmpty()) {
      return Optional.empty();
    }
    var d = tab.get();
    Node<Msg> lead =
        d instanceof Pad.Results
            ? k.tabIcon(Icons.SEARCH, true)
            : d instanceof Pad.Term ? k.tabIcon(Icons.TERMINAL, true) : tabGlyph(k, d);
    var pill =
        k.tab(lead, d.title(), true, d.preview(), ui.row().width(0), new Pad.Remembered())
            .border(1, t.primary().withAlpha(0.7))
            .shadow(k.shadowLg())
            .opacity(0.92f);
    return Optional.of(
        ui.column(ui.row(pill)).padding(ghostAt(drop.get())).grow(1).passThrough(true));
  }

  /**
   * Where a dragged tab's ghost stands: just below and right of the pointer, and inside the window
   * when the pointer has gone past its top or left edge.
   */
  private static Insets ghostAt(Panes.Drop drop) {
    return Insets.of(Math.max(0, drop.y() + 10), 0, 0, Math.max(0, drop.x() + 12));
  }

  /**
   * The sessions open as tabs: a pill each, the shown one raised, with a close button, its title
   * cut to {@code longest} characters. The Agent view shows them in the title bar, where they
   * shrink; the Editor view atop its right panel in a row that scrolls sideways, where each keeps
   * its whole title ({@code whole}) and the shown one scrolls into view when it becomes the shown
   * one. Sessions started by another stand in a group with their starter's ({@link TabGroups}): a
   * chip in the group's hue, then its tabs, joined by a line of that hue; a folded group shows its
   * chip and its root's tab, the chip counting the tabs folded away, how many of them work, and
   * pulsing while one waits for the user. A session whose worktree is gone is muted.
   */
  static Node.Box<Msg> sessionTabs(Model m, Kit<Msg> k, int longest, boolean whole) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var pills = new ArrayList<Node.Keyed<Msg>>();
    var shownTabs = Harness.shownTabs(m);
    var index = new HashMap<String, Integer>();
    for (int i = 0; i < h.sessions().size(); i++) {
      index.put(h.sessions().get(i).id(), i);
    }
    for (var seg : h.layout().segments(shownTabs)) {
      switch (seg) {
        case TabGroups.Plain p ->
            sessionPill(m, k, p.id(), index, longest, whole, false).ifPresent(pills::add);
        case TabGroups.Group g -> pills.add(group(m, k, g, index, longest, whole));
      }
    }
    return ui.row(pills)
        .gap(t.space(1))
        .align(Align.CENTER)
        .access(Access.of(Role.TAB_LIST).label("Sessions"));
  }

  /** A session tab group: its chip and its shown tabs, the line of its hue under them. */
  private static Node.Keyed<Msg> group(
      Model m,
      Kit<Msg> k,
      TabGroups.Group g,
      Map<String, Integer> index,
      int longest,
      boolean whole) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var groups = h.layout().groups();
    var hue =
        TabGroups.hue(
            groups,
            g.root(),
            h.library().files().getOrDefault(g.root(), g.root()),
            k.hues(),
            k::hue);
    var title =
        TabGroups.title(
            groups,
            g.root(),
            Optional.ofNullable(index.get(g.root()))
                .map(i -> h.sessions().get(i).title())
                .orElse("Group"));
    var hidden = new HashSet<>(g.hidden(h.session().id()));
    hidden.removeAll(h.layout().pinned());
    int running = 0;
    boolean asking = false;
    for (var id : hidden) {
      var at = index.get(id);
      if (at == null) {
        continue;
      }
      var phase = h.sessions().get(at).phase();
      running += phase == Session.Phase.RUNNING ? 1 : 0;
      asking |= phase == Session.Phase.ASKING;
    }
    var ink = k.groupInk(hue);
    var content = new ArrayList<Node<Msg>>();
    content.add(
        ui.icon(g.collapsed() ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN)
            .size(k.metrics(Kit.Size.XS).icon())
            .color(ink));
    content.add(
        k.text(TabGroups.label(title, Math.min(longest, 16)), Type.XS)
            .color(ink)
            .fontWeight(FontWeight.SEMI_BOLD)
            .maxLines(1)
            .noWrap());
    if (!hidden.isEmpty()) {
      content.add(k.text("+" + hidden.size(), Type.XS).color(ink).maxLines(1).noWrap());
    }
    if (running > 0) {
      float icon = k.metrics(Kit.Size.XS).icon();
      content.add(
          ui.row(k.spinner(icon, ink), k.text(String.valueOf(running), Type.XS).color(ink).noWrap())
              .gap(t.space(0.5f))
              .align(Align.CENTER));
    }
    if (asking) {
      content.add(k.tabDot(ink));
    }
    var name =
        title
            + (hidden.isEmpty() ? "" : ", " + hidden.size() + " hidden")
            + (running > 0 ? ", " + running + " working" : "")
            + (asking ? ", one waits for you" : "");
    Node.Box<Msg> chip =
        k.groupChip(hue, name, content, new Harness.ToggleGroup(g.root()))
            .onContextMenuAt(a -> new Menus.ShowMenu(new Menus.Group(g.root(), a), a))
            .onDrag(Axis.ROW, drag -> new Harness.DragGroup(g.root(), drag))
            .tooltip(g.collapsed() ? "Expand " + title : "Collapse " + title);
    if (asking) {
      chip = k.pulse(chip);
    }
    var drop = h.drop();
    if (drop.filter(d -> d.group() && d.id().equals(g.root())).isPresent()) {
      chip = chip.opacity(0.45f);
    }
    var shown = new ArrayList<String>();
    for (var id : g.tabs()) {
      if (!hidden.contains(id) && index.containsKey(id)) {
        shown.add(id);
      }
    }
    int current = -1;
    for (int i = 0; i < shown.size(); i++) {
      if (index.get(shown.get(i)) == h.current()) {
        current = i;
      }
    }
    var row = new ArrayList<Node.Keyed<Msg>>();
    row.add(
        k.groupMember(
                hue,
                chip.key(groupKey(g.root())),
                current == 0 ? Kit.Beside.BEFORE : Kit.Beside.NONE)
            .key("group-chip-" + g.root()));
    for (int i = 0; i < shown.size(); i++) {
      var id = shown.get(i);
      var pill = sessionPill(m, k, id, index, longest, whole, i == current).orElseThrow();
      var beside =
          current < 0
              ? Kit.Beside.NONE
              : i + 1 == current
                  ? Kit.Beside.BEFORE
                  : i - 1 == current ? Kit.Beside.AFTER : Kit.Beside.NONE;
      row.add(
          (i == current ? k.groupCurrent(hue, pill) : k.groupMember(hue, pill, beside))
              .key("group-tab-" + id));
    }
    row.add(
        k.groupEnd(hue, current >= 0 && current == shown.size() - 1).key("group-end-" + g.root()));
    return k.group(hue, row).key("session-group-" + g.root());
  }

  /**
   * Session {@code id}'s pill, with the drop bar beside it when a dragged tab would land there;
   * unfilled when {@code framed}, the shown tab of a group, whose frame is its fill.
   */
  private static Optional<Node.Keyed<Msg>> sessionPill(
      Model m,
      Kit<Msg> k,
      String id,
      Map<String, Integer> index,
      int longest,
      boolean whole,
      boolean framed) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var drop = h.drop();
    var at = index.get(id);
    if (at == null) {
      return Optional.empty();
    }
    var s = h.sessions().get(at);
    boolean shown = at == h.current();
    boolean gone = h.layout().gone(id);
    boolean pinned = h.layout().pinned().contains(id);
    Node<Msg> lead =
        gone
            ? k.tabIcon(Icons.LOCK, false)
            : switch (s.phase()) {
              case RUNNING -> k.tabSpinner();
              case ASKING -> k.pulse(k.tabDot(t.warning()));
              case IDLE -> k.tabIcon(Icons.SPARKLES, shown);
            };
    var fullTitle = s.title();
    var title =
        fullTitle.codePointCount(0, fullTitle.length()) > longest
            ? fullTitle.substring(0, fullTitle.offsetByCodePoints(0, longest - 1)) + "…"
            : fullTitle;
    var label =
        whole ? k.tabLabel(title, shown && !gone).noWrap() : k.tabLabel(title, shown && !gone);
    Node<Msg> trail =
        pinned
            ? k.slot(k.icon(Icons.PIN, k.metrics(Kit.Size.XS).icon()).color(t.mutedForeground()))
            : k.iconButton(Icons.X, new Harness.CloseTab(id), Kit.Size.XS);
    var tooltip =
        fullTitle
            + (pinned ? " (pinned across projects)" : "")
            + (gone ? " (worktree removed, read-only)" : "");
    var pill =
        k.tab(lead, label, shown, trail, new Harness.PickSession(at))
            .onMiddlePress(new Harness.CloseTab(id))
            .onContextMenu(a -> new Menus.ShowMenu(new Menus.Session(at), a))
            .onDrag(Axis.ROW, drag -> new Harness.DragSession(id, drag))
            .tooltip(tooltip);
    if (pinned) {
      pill = pill.access(Access.of(Role.TAB).label(tooltip).selected(shown));
    }
    if (framed) {
      pill = pill.background(Color.TRANSPARENT);
    }
    if (gone) {
      pill = pill.opacity(0.6f);
    }
    if (drop.filter(d -> !d.group() && d.id().equals(id)).isPresent()) {
      pill = pill.opacity(0.45f);
    }
    var keyed =
        whole && shown ? pill.revealed().key(sessionKey(id) + ":shown") : pill.key(sessionKey(id));
    if (drop.flatMap(Harness.TabDrop::onto).filter(id::equals).isEmpty()) {
      return Optional.of(keyed);
    }
    var tabs = h.layout().tabs();
    var from = drop.get().id();
    boolean after = tabs.indexOf(from) < tabs.indexOf(id);
    return Optional.of(
        (after ? ui.row(keyed, dropBar(k)) : ui.row(dropBar(k), keyed))
            .gap(t.space(0.5f))
            .align(Align.CENTER)
            .key("drop-" + sessionKey(id)));
  }

  /** The key of the chip of the session tab group headed by {@code root}. */
  static String groupKey(String root) {
    return "session-chip-" + root;
  }

  /**
   * The key of session {@code id}'s pill in the session tabs: what a dragged session tab lands on.
   */
  static String sessionKey(String id) {
    return "session-tab-" + id;
  }

  /** The session whose pill has the key {@code key} ({@link #sessionKey}), if it is one. Pure. */
  static Optional<String> sessionOf(Object key) {
    if (!(key instanceof String k) || !k.startsWith("session-tab-")) {
      return Optional.empty();
    }
    var id = k.substring("session-tab-".length());
    return Optional.of(
        id.endsWith(":shown") ? id.substring(0, id.length() - ":shown".length()) : id);
  }

  // ---- the bar above the editor ----------------------------------------------------------------

  /**
   * The Editor view's text area and the bars over it, drawn from {@code still}: the model with
   * {@link #STILL} in place of its harness.
   */
  record TextArea(Model still, Theme system, Node<Msg> panel, Node<Msg> assist, Node<Msg> body) {}

  /**
   * The harness the text area is drawn with. It reads nothing of the agent, so a streamed reply,
   * which changes only the harness, gives back the same nodes and the editor is neither built nor
   * laid out again.
   */
  static final Harness.State STILL = Harness.State.initial(false, "");

  private static volatile TextArea textDrawn;

  /**
   * The text area of {@code m}: the last one drawn when {@code m} differs from its model only in
   * the harness. Law: the result is a function of {@code m.harness(STILL)} and {@code system}.
   */
  static TextArea text(Model m, Ui<Msg> ui, Theme system) {
    var still = m.harness(STILL);
    var last = textDrawn;
    if (last != null && last.system() == system && last.still().equals(still)) {
      return last;
    }
    var drawn = drawText(still, ui, system);
    textDrawn = drawn;
    return drawn;
  }

  /** The text area drawn from {@code m} as it is. */
  static TextArea drawText(Model m, Ui<Msg> ui, Theme system) {
    var k = new Kit<>(ui, m.look(system).theme()).tips(msg -> Tips.of(m, msg));
    // the inline assist's bar is always there, empty when unused, so the editor below keeps its
    // place
    return new TextArea(m, system, panel(m, k), InlineEdit.view(m, k).orElse(ui.row()), body(m, k));
  }

  private static Node<Msg> panel(Model m, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var bar =
        switch (m.panel()) {
          case NONE -> null;
          case FIND -> m.textless() ? null : FindBar.view(m, k);
          case GO_TO_LINE -> {
            if (m.textless()) {
              yield null;
            }
            var typed = m.query();
            var at = m.doc().flatMap(d -> GoToLine.target(typed, d.text()));
            var hint =
                typed.isBlank()
                    ? "Line or line:column"
                    : at.isEmpty()
                        ? "Not a line"
                        : "Line " + at.get().line() + ", column " + at.get().column();
            yield ui.row(
                    k.input(typed, "Line or line:column", Pad.GoToLineText::new, true, Kit.Size.SM)
                        .width(220),
                    k.text(hint, Type.XS).color(t.mutedForeground()),
                    ui.spacer(),
                    k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .onKey("enter", new Pad.GoToLineConfirm());
          }
          case QUICK_OPEN -> QuickOpen.bar(m, k);
          case REFERENCES -> Code.references(m, k);
          case RENAME_SYMBOL -> Code.renameBar(m, k);
          case SYMBOLS -> Symbols.bar(m, k);
          case TASKS -> Tasks.bar(m, k);
          case REOPEN_ENCODING, SAVE_ENCODING -> Encodings.bar(m, k);
          case NEW_FILE, NEW_FOLDER, RENAME -> {
            var target = m.nameFor().map(p -> m.root().relativize(p).toString()).orElse("");
            var what =
                switch (m.panel()) {
                  case NEW_FILE -> "New file in " + (target.isEmpty() ? "the folder" : target);
                  case NEW_FOLDER -> "New folder in " + (target.isEmpty() ? "the folder" : target);
                  default -> "Rename " + target + " to";
                };
            var go = m.panel() == Panel.RENAME ? "Rename" : "Create";
            yield ui.row(
                    k.text(what, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
                    k.input(m.saveAs(), "name", Menus.NameText::new, true, Kit.Size.SM).grow(1),
                    k.button(go, new Menus.NameConfirm(), Kit.Variant.PRIMARY, Kit.Size.SM),
                    k.button("Cancel", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .onKey("enter", new Menus.NameConfirm());
          }
          case SAVE_AS ->
              ui.row(
                      k.text("Save as", Type.SM).fontWeight(FontWeight.MEDIUM),
                      k.input(
                              m.saveAs(),
                              "path/to/file.txt",
                              Pad.SaveAsPath::new,
                              true,
                              Kit.Size.SM)
                          .grow(1),
                      k.button("Save", new Pad.SaveAsConfirm(), Kit.Variant.PRIMARY, Kit.Size.SM),
                      k.button("Cancel", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                  .gap(t.space(2))
                  .align(Align.CENTER)
                  .onKey("enter", new Pad.SaveAsConfirm());
        };
    if (bar == null) {
      return ui.column();
    }
    // a bar that opens fades in and drops into place; it closes at once, since the editor takes its
    // room back
    return ui.column(
        ui.column(
                ui.column(bar)
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .background(t.card()),
                k.separator())
            .enter(Motion.drop())
            .key(m.panel().name()));
  }

  // ---- the editor ------------------------------------------------------------------------------

  private static Node<Msg> body(Model m, Kit<Msg> k) {
    var leaf = m.panes().focusedLeaf();
    return m.panes().split()
        ? pane(m, m.panes().root(), k)
        : droppable(m, leaf.id(), inDock(m) ? unfocused(m, leaf, k) : shown(m, k), k);
  }

  /**
   * Whether the active tab is one of the panel under the editor area: then no pane of the editor
   * area has it.
   */
  static boolean inDock(Model m) {
    return m.tab().filter(t -> m.panes().dock().tabs().contains(t.id())).isPresent();
  }

  /**
   * Pane {@code l} as a pane that is not focused draws it: the tab it shows, its first press
   * focusing it.
   */
  private static Node<Msg> unfocused(Model m, Panes.Leaf l, Kit<Msg> k) {
    return m.docs().stream()
        .filter(d -> d.id() == l.shown())
        .findFirst()
        .<Node<Msg>>map(d ->
            switch (d) {
              case Pad.Doc doc -> beside(m, l.id(), doc, k);
              case Pad.Picture pic -> picture(m, pic, k);
              case Pad.Other o -> other(o, k);
              case Pad.Results r -> ReferencesView.view(m, r, k);
              case Pad.Preview pv -> MdPreview.view(m, pv, k);
              case Pad.Diff diff -> GitPanel.tab(diff, m.colours(k.theme()), k);
              case Pad.Term term -> Terminals.inEditor(m, term, k, sizes(m, l, term));
            })
        .orElseGet(() -> empty(k));
  }

  /**
   * Whether pane {@code l}'s view of {@code term} gives the terminal its size. A terminal shown in
   * several panes has one size: the focused pane's when it shows it there, else the first pane's
   * that shows it; the others draw the same screen, cut or with room to spare, so the panes do not
   * resize the program in turn.
   */
  private static boolean sizes(Model m, Panes.Leaf l, Pad.Term term) {
    return m.tab().filter(t -> t.id() == term.id()).isEmpty()
        && m.panes().leaves().stream()
            .filter(x -> x.shown() == term.id())
            .findFirst()
            .filter(x -> x.id() == l.id())
            .isPresent();
  }

  /**
   * {@code inside}, the editor of pane {@code leaf}, with the zones a dragged tab can be dropped on
   * over it (drag to split, {@link Panes.Zone}): a quarter of its width on the left and right, a
   * quarter of its height above and below between them, the middle the rest. They are laid out only
   * while a tab is dragged; otherwise the layer above lets the pointer through. Where the tab would
   * land is tinted: the half of the pane a new pane would take, or all of it for the middle.
   */
  private static Node<Msg> droppable(Model m, int leaf, Node<Msg> inside, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var drop = m.panes().drop();
    if (drop.isEmpty()) {
      return ui.stack(inside, ui.column().passThrough(true)).grow(1).height(0);
    }
    var middle =
        ui.column(
                ui.column().grow(1).height(0).key(Panes.zoneKey(leaf, Panes.Zone.TOP)),
                ui.column().grow(2).height(0).key(Panes.zoneKey(leaf, Panes.Zone.CENTER)),
                ui.column().grow(1).height(0).key(Panes.zoneKey(leaf, Panes.Zone.BOTTOM)))
            .grow(2)
            .width(0);
    var zones =
        ui.row(
            ui.column().grow(1).width(0).key(Panes.zoneKey(leaf, Panes.Zone.LEFT)),
            middle,
            ui.column().grow(1).width(0).key(Panes.zoneKey(leaf, Panes.Zone.RIGHT)));
    var landing =
        drop.get()
            .target()
            .filter(z -> z.leaf() == leaf)
            .or(() ->
                drop.get()
                    .strip()
                    .filter(l -> l.leaf() == leaf && l.leaf() != drop.get().from())
                    .map(l ->
                        new Panes.Target(
                            leaf, Panes.Zone.CENTER))); // into this pane from its tab strip
    Node<Msg> tint = ui.column();
    if (landing.isPresent()) {
      var target = landing.get();
      var lit =
          ui.column()
              .grow(1)
              .background(t.primary().withAlpha(0.16))
              .border(2, t.primary().withAlpha(0.6))
              .radius(t.radius());
      var rest = ui.column().grow(1);
      tint =
          switch (target.zone()) {
            case CENTER -> ui.column(lit);
            case LEFT -> ui.row(lit.width(0), rest.width(0));
            case RIGHT -> ui.row(rest.width(0), lit.width(0));
            case TOP -> ui.column(lit.height(0), rest.height(0));
            case BOTTOM -> ui.column(rest.height(0), lit.height(0));
          };
    }
    return ui.stack(inside, ui.stack(tint, zones)).grow(1).height(0);
  }

  /**
   * A node of the pane tree: a split's two sides with a divider between, or a pane with its tabs
   * above.
   */
  private static Node<Msg> pane(Model m, Panes.Pane p, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (p) {
      case Panes.Split s -> {
        boolean row = s.axis() == Axis.ROW;
        var first = ui.column(pane(m, s.first(), k)).grow(s.ratio());
        var second = ui.column(pane(m, s.second(), k)).grow(1 - s.ratio());
        first = row ? first.width(0) : first.height(0);
        second = row ? second.width(0) : second.height(0);
        var divider = (row ? ui.row().width(1) : ui.row().height(1)).background(t.border());
        var grip =
            (row
                    ? ui.row(ui.spacer(), divider, ui.spacer()).width(Pad.SPLITTER)
                    : ui.column(ui.spacer(), divider, ui.spacer()).height(Pad.SPLITTER))
                .onDrag(s.axis(), d -> new Panes.Resize(s.id(), s.axis(), d));
        yield (row ? ui.row(first, grip, second) : ui.column(first, grip, second)).grow(1);
      }
      case Panes.Leaf l -> {
        boolean focused = l.id() == m.panes().focusedLeaf().id() && !inDock(m);
        var strip =
            ui.row(
                    Workbench.on(m, "tab_bar.show") ? tabStrip(m, k, Optional.of(l)) : ui.row(),
                    ui.spacer(),
                    k.iconButton(Icons.X, new Panes.In(l.id(), new Panes.ClosePane()), Kit.Size.XS))
                .gap(t.space(1))
                .align(Align.CENTER)
                .padding(Insets.symmetric(t.space(1), t.space(2)))
                .background(focused ? t.background() : t.muted().withAlpha(0.5));
        Node<Msg> inside = focused ? shown(m, k) : unfocused(m, l, k);
        var body = droppable(m, l.id(), inside, k);
        float opacity = m.prefs().options().number("active_pane_modifiers.inactive_opacity");
        if (!focused && opacity < 1 && body instanceof Node.Box<Msg> b) {
          body = b.opacity(opacity);
        }
        var leafBox = ui.column(strip, k.separator(), body).grow(1);
        int border = m.prefs().options().integer("active_pane_modifiers.border_size");
        if (focused && border > 0) {
          leafBox = leafBox.border(border, t.primary());
        }
        yield leafBox.key("pane-" + l.id());
      }
    };
  }

  /**
   * Tab {@code tab} in the panel under the editor area: as the active tab is drawn when it is the
   * active one, else as a pane that is not focused draws it, whose first press makes it the active
   * tab.
   */
  static Node<Msg> docked(Model m, Pad.Tab tab, Kit<Msg> k) {
    if (m.tab().filter(t -> t.id() == tab.id()).isPresent()) {
      return shown(m, k);
    }
    return switch (tab) {
      case Pad.Doc doc -> beside(m, Panes.DOCK, doc, k);
      case Pad.Picture pic -> picture(m, pic, k);
      case Pad.Other o -> other(o, k);
      case Pad.Results r -> ReferencesView.view(m, r, k);
      case Pad.Preview pv -> MdPreview.view(m, pv, k);
      case Pad.Diff diff -> GitPanel.tab(diff, m.colours(k.theme()), k);
      case Pad.Term term -> Terminals.inEditor(m, term, k);
    };
  }

  /**
   * The active tab's body: its text in the editor, its picture, or what Lotuspad says of a file it
   * cannot show.
   */
  private static Node<Msg> shown(Model m, Kit<Msg> k) {
    return m.tab()
        .map(tab ->
            switch (tab) {
              case Pad.Doc d -> editor(m, d, k);
              case Pad.Picture p -> picture(m, p, k);
              case Pad.Other o -> other(o, k);
              case Pad.Results r -> ReferencesView.view(m, r, k);
              case Pad.Preview p -> MdPreview.view(m, p, k);
              case Pad.Diff diff -> GitPanel.tab(diff, m.colours(k.theme()), k);
              case Pad.Term term -> Terminals.inEditor(m, term, k);
            })
        .orElseGet(() -> empty(k));
  }

  /**
   * A picture that zooms ({@link Pictures}), fitted at first, over a grey midway between the
   * theme's page and text, so transparent parts of dark and light pictures both read.
   */
  private static Node<Msg> picture(Model m, Pad.Picture p, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            Pictures.view(m, p.file().toString(), p.image(), t.mutedForeground().withAlpha(0.4), k)
                .key("picture-" + p.id()))
        .grow(1)
        .onContextMenu(a -> new Menus.ShowMenu(new Menus.File(p.file()), a));
  }

  /** A file Lotuspad cannot show: what it is, and the two places that can show it. */
  private static Node<Msg> other(Pad.Other o, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var finder = Platform.current() == Platform.MAC ? "Reveal in Finder" : "Show in Folder";
    var card =
        ui.column(
                ui.row(ui.spacer(), k.icon(Icons.FILE, 40).color(t.mutedForeground()), ui.spacer()),
                ui.row(ui.spacer(), k.heading(o.name(), Type.LG).maxLines(2), ui.spacer()),
                ui.row(ui.spacer(), k.muted(o.why()), ui.spacer()),
                ui.row(
                    ui.spacer(),
                    k.text(size(o.size()), Type.SM).color(t.mutedForeground()),
                    ui.spacer()),
                k.space(2),
                ui.row(
                        ui.spacer(),
                        k.button(
                            "Open with Default App",
                            new Menus.OpenDefault(o.file()),
                            Kit.Variant.PRIMARY,
                            Kit.Size.SM),
                        k.button(
                            finder, new Menus.Reveal(o.file()), Kit.Variant.SECONDARY, Kit.Size.SM),
                        ui.spacer())
                    .gap(t.space(2)))
            .gap(t.space(2))
            .maxWidth(t.space(140));
    return ui.column(
            ui.spacer(), ui.row(ui.spacer(), card.key("other-" + o.id()), ui.spacer()), ui.spacer())
        .padding(t.space(6))
        .grow(1);
  }

  /** A file's size as people read it: {@code 812 bytes}, {@code 4.2 KB}, {@code 2.4 MB}. */
  static String size(long bytes) {
    if (bytes < 1024) {
      return bytes + (bytes == 1 ? " byte" : " bytes");
    }
    var units = new String[] {"KB", "MB", "GB", "TB"};
    double value = bytes;
    int unit = -1;
    while (value >= 1024 && unit < units.length - 1) {
      value /= 1024;
      unit++;
    }
    return String.format(Locale.ROOT, value < 10 ? "%.1f %s" : "%.0f %s", value, units[unit]);
  }

  private static Node<Msg> empty(Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.spacer(),
            ui.row(
                ui.spacer(),
                ui.column(
                        k.heading("Lotuspad", Type.XL),
                        k.muted("A plain text editor, built with lotus-ui."),
                        k.space(2),
                        hint(k, "mod-n", "New file"),
                        hint(k, "mod-p", "Open a file from the folder"),
                        hint(k, "mod-b", "Show or hide the folder panel"),
                        hint(k, "mod-f", "Find and replace"))
                    .gap(t.space(2)),
                ui.spacer()),
            ui.spacer())
        .grow(1);
  }

  private static Node<Msg> editor(Model m, Pad.Doc d, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var syntax = m.colours(t);
    var ink = syntax.foreground().orElse(t.foreground());
    var editorStyle = EditorLook.font(m.prefs(), t).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    if (syntax.background().isPresent()) { // an imported theme brings its own page
      var page = syntax.background().get();
      editorStyle = editorStyle.background(page);
      gutter = gutter.background(page).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var indent = d.indent().opens(Languages.of(d.name()).opens());
    if (m.prefs().guides()) {
      indent =
          indent.guides(
              syntax
                  .guides()
                  .orElse(syntax.background().isPresent() ? ink.withAlpha(0.15) : t.border()));
    }
    var editor =
        ui.editor(d.text(), Pad.Edit::new)
            .label(d.name())
            .onCaret(Pad.Caret::new)
            .autofocus(true)
            .grow(1)
            .style(editorStyle)
            .gutter(gutter)
            .lineNumbers(m.prefs().lineNumbers())
            .highlight(highlighter(m, d, syntax, t))
            .indent(indent)
            .syntax(Languages.of(d.name()).syntax(m.prefs().autoClose()))
            .lists(lists(m, d))
            .matchStyle(
                Style.empty()
                    .background(
                        syntax.background().isPresent()
                            ? ink.withAlpha(0.22)
                            : t.primary().withAlpha(0.28)))
            .readOnly(Pad.readOnly(m, d));
    if (m.panel() == Panel.FIND) { // Find's marks win while its panel is open: no other uses then
      if (!m.find().isEmpty()) {
        editor =
            editor.marks(
                Search.all(d.text(), FindBar.find(m), 2_000)
                    .fold(hits -> hits, err -> List.<TextRange>of()),
                Style.empty().background(t.warning().withAlpha(0.25)));
      }
    } else if (m.prefs().options().bool("selection_highlight")
        && !Occurrences.cached(d.text(), d.caret().start(), d.caret().end())
            .isEmpty()) { // the selection's text elsewhere
      editor =
          editor.marks(
              Occurrences.cached(d.text(), d.caret().start(), d.caret().end()),
              Style.empty().background(t.info().withAlpha(t.darkMode() ? 0.22 : 0.16)));
    } else if (!Code.highlightMarks(m, d)
        .isEmpty()) { // the other uses of the symbol at the caret, quieter
      editor = editor.marks(Code.highlightMarks(m, d), Style.empty().background(t.muted()));
    }
    editor = editor.onView(v -> new Workspace.Viewed(d.id(), v));
    var back = m.live().pending().get(d.id());
    if (back != null) {
      editor = editor.restore(back.range(), back.backwards(), back.view(), "restore-" + d.id());
    }
    if (m.found().isPresent()) {
      editor = editor.select(m.found().get(), m.token());
    }
    editor =
        Merges.decorate(
            Hunks.decorate(
                Blame.decorate(Predict.decorate(Code.decorate(editor, m, d, t), m, d, t), m, d, t)
                    .minimap(m.prefs().minimap())
                    .wrap(m.prefs().wrap())
                    .folding(true)
                    .gutterMarks(Changes.bars(m, d, t))
                    .gutterButtons(Runnables.buttons(m, d, t)),
                m,
                d,
                t),
            m,
            d,
            t);
    editor = EditorLook.apply(Decor.decorate(editor, m, d, syntax, ink), m.prefs(), t, syntax, ink);
    int leaf = m.panes().focusedLeaf().id();
    return ui.column(
            Toolbar.view(m, d, leaf, true, k),
            ui.column(editor.key(editorKey(m, leaf, d)))
                .grow(1)
                .onContextMenu(a -> new Menus.ShowMenu(new Menus.Text(), a)))
        .grow(1);
  }

  /** The document's highlighter, its brackets coloured by depth when the settings say so. */
  private static Highlighter highlighter(Model m, Pad.Doc d, SyntaxTheme syntax, Theme t) {
    var language = Languages.of(d.name());
    var lexer = Languages.highlighter(language, syntax);
    return Trees.colours(m, d, lexer, syntax)
        .orElseGet(() -> EditorLook.highlighter(lexer, language.syntax(true), m.prefs(), t));
  }

  /** Whether Enter continues a list item: in a Markdown file, when the settings say so. */
  private static boolean lists(Model m, Pad.Doc d) {
    return m.prefs().options().bool("extend_list_on_newline")
        && Languages.of(d.name()).name().equals("Markdown");
  }

  /**
   * An editor's key: by document, and by pane too when the editor is split, so each pane keeps its
   * caret.
   */
  private static String editorKey(Model m, int leaf, Pad.Doc d) {
    return m.panes().split() ? "doc-" + leaf + "-" + d.id() : "doc-" + d.id();
  }

  /**
   * The text of a pane that is not focused: the same look as the focused one's, without the
   * language server's help; typing or a click in it focuses the pane first ({@link Panes.In}).
   */
  private static Node<Msg> beside(Model m, int leaf, Pad.Doc d, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var syntax = m.colours(t);
    var ink = syntax.foreground().orElse(t.foreground());
    var editorStyle = EditorLook.font(m.prefs(), t).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    if (syntax.background().isPresent()) {
      var page = syntax.background().get();
      editorStyle = editorStyle.background(page);
      gutter = gutter.background(page).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var indent = d.indent().opens(Languages.of(d.name()).opens());
    if (m.prefs().guides()) {
      indent =
          indent.guides(
              syntax
                  .guides()
                  .orElse(syntax.background().isPresent() ? ink.withAlpha(0.15) : t.border()));
    }
    var peek = References.peeked(m, d);
    var editor =
        ui.editor(d.text(), text -> (Msg) new Panes.In(leaf, new Pad.Edit(text)))
            .label(d.name())
            .onCaret(at ->
                peek.filter(p -> p.range().start() == at.start() && p.range().end() == at.end())
                        .isPresent()
                    ? (Msg)
                        new Pad
                            .Remembered() // the place a click in the results asked for: no reason
                    // to take the focus
                    : new Panes.In(leaf, new Pad.Caret(at)))
            .grow(1)
            .style(editorStyle)
            .gutter(gutter)
            .lineNumbers(m.prefs().lineNumbers())
            .highlight(highlighter(m, d, syntax, t))
            .indent(indent)
            .syntax(Languages.of(d.name()).syntax(m.prefs().autoClose()))
            .lists(lists(m, d))
            .minimap(m.prefs().minimap())
            .wrap(m.prefs().wrap())
            .folding(true)
            .readOnly(Pad.readOnly(m, d))
            .gutterMarks(Changes.bars(m, d, t))
            .onView(v -> new Workspace.Viewed(d.id(), v));
    editor =
        EditorLook.apply(
            Merges.decorate(Hunks.decorate(editor, m, d, t), m, d, t), m.prefs(), t, syntax, ink);
    var back = m.live().pending().get(d.id());
    if (back != null
        && peek.isEmpty()) { // a place the user just asked for beats the one the last run left
      editor = editor.restore(back.range(), back.backwards(), back.view(), "restore-" + d.id());
    }
    if (peek.isPresent()) { // a place the results beside it were asked to show
      editor = editor.select(peek.get().range(), "peek-" + peek.get().seq());
    }
    return ui.column(
            Toolbar.view(m, d, leaf, false, k),
            ui.column(editor.key(editorKey(m, leaf, d))).grow(1))
        .grow(1);
  }

  private static Node<Msg> hint(Kit<Msg> k, String keystroke, String what) {
    var platform = Platform.current();
    return k.ui()
        .row(
            k.kbd(Keystroke.parse(keystroke, platform).label(platform)).width(56),
            k.text(what, Type.SM))
        .gap(k.theme().space(3))
        .align(Align.CENTER);
  }

  // ---- status bar ------------------------------------------------------------------------------

  static String language(Pad.Doc d) {
    return Languages.of(d.name()).name();
  }

  /** The status bar of both views: see {@link StatusBar}. */
  private static Node<Msg> status(Model m, Kit<Msg> k) {
    return StatusBar.view(m, k);
  }
}
