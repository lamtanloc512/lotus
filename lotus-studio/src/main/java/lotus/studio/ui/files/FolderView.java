package lotus.studio.ui.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.Archives;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.files.Jdk;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.files.Shape;
import lotus.studio.domain.files.Shelf;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.settings.Options;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.ui.KeyLabels;
import lotus.studio.ui.common.Picking;
import lotus.studio.ui.git.GitMarks;
import lotus.studio.ui.status.ReadinessBar;

/**
 * The folder panel, read as a project (ADR 0091, 0098): a header with Reveal Active File, Expand
 * Selected, Collapse All and an options menu, the name field while a name is typed, then the
 * project's own row (its name in the accent colour, its build's name and its path after it), its
 * folders and files with their pictures (modules, source, test and resources roots, packages
 * compacted into one row) over indent guides, and External Libraries at the bottom; only its header
 * when none is open (the editor offers Open Folder). A right click on a row opens its menu, which
 * is a layer over the window ({@link #menu}), as is the alert asking before the Trash or a delete
 * ({@link #alert}). Pure view; the window draws it as a card.
 *
 * <p>Cost: the tree is windowed, so only the rows near the view are placed, and each row's node is
 * kept by what it shows, so a frame that changed nothing in the panel builds no row again.
 */
public final class FolderView {

  private FolderView() {}

  /** The rows kept by what they show; enough for a panel of many open folders. */
  private static final int KEPT = 16_384;

  /** The user's home folder, under which a project's path is shown with a tilde. */
  private static final Path HOME = Path.of(System.getProperty("user.home", "/"));

  /**
   * What a row is drawn from: the same values draw the same node. {@code tint} is git's for the
   * row's path, {@code null} when clean or outside a repository; {@code where} is the project's
   * path shown after its name.
   */
  private record RowKey(
      Folder.Row row,
      boolean lit,
      String build,
      Git.Tint tint,
      String where,
      String name,
      RowLook look) {}

  /**
   * What every row of the panel is drawn with from the settings: each level's indent, whether its
   * guides show, whether folders and files show their icons, and folders' names in bold.
   */
  record RowLook(
      float text,
      float tall,
      int indent,
      boolean guides,
      boolean folderIcons,
      boolean fileIcons,
      boolean boldFolders) {

    /**
     * The look the settings in {@code o} ask for, its text one step above the code's {@code
     * codeSize} so names read at a glance, a row that size with a little air.
     */
    static RowLook of(Options o, int codeSize) {
      float text = codeSize + 1;
      return new RowLook(
          text,
          Math.round(text * 1.7f),
          o.integer("project_panel.indent_size"),
          o.text("project_panel.indent_guides.show").equals("always"),
          o.bool("project_panel.folder_icons"),
          o.bool("project_panel.file_icons"),
          o.bool("project_panel.bold_folder_labels"));
    }
  }

  /** The status the kept tints were read from; another one drops them. */
  private static Optional<Repo> tintedBy = Optional.empty();

  /** Git's tint of each row's path, read once per status. */
  private static final Map<Path, Optional<Git.Tint>> TINTS = new HashMap<>();

  /** The theme the kept rows were drawn in; another one drops them. */
  private static Theme drawnIn;

  private static final Map<RowKey, Node.Keyed<Message>> ROWS =
      new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<RowKey, Node.Keyed<Message>> eldest) {
          return size() > KEPT;
        }
      };

  /**
   * The panel for {@code s}: Working Project, the open folder's tree with its actions, and Other
   * Projects, the projects kept besides it, each pressed to open it; either part folds by its
   * heading, and the tree's root row folds the tree.
   */
  public static Node<Message> panel(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var f = s.folder();
    var sections = f.panel().sections();
    var pickers = s.pickers();
    var others = PanelRules.others(pickers.projects(), pickers.owner(), f.root());
    var parts = new ArrayList<Node<Message>>();
    if (f.root().isEmpty()) {
      parts.add(
          header(
              k,
              "No Folder",
              ui.row(
                  k.iconButton(
                      Icons.FOLDER_OPEN,
                      (Message) new FilesMessage.Choose(),
                      Kit.Size.XS,
                      "Open Folder… (" + KeyLabels.of("mod-o") + ")"))));
    } else {
      var root = f.root().get();
      var shown = s.editors().current().map(Tab::file).filter(p -> inProject(root, p));
      parts.add(
          section(
              k,
              "Working Project",
              Panel.Section.WORKING,
              sections.working(),
              sections.working() ? actions(s, shown, k) : ui.row()));
      if (sections.working()) {
        f.panel().naming().ifPresent(n -> parts.add(naming(f, n, k)));
        var o = s.inUse().options();
        boolean tints =
            o.bool("git.enable_status")
                && o.bool("project_panel.git_status")
                && !o.bool("git.disable_git");
        parts.add(
            tree(
                f,
                tints ? s.git().repo() : Optional.empty(),
                f.selected().or(() -> shown),
                RowLook.of(o, s.inUse().viewing().codeSize()),
                k));
      }
    }
    if (!others.isEmpty()) {
      parts.add(
          section(
              k,
              "Other Projects",
              Panel.Section.OTHERS,
              sections.others(),
              ui.row(
                  k.text(String.valueOf(others.size()), Type.XS)
                      .color(k.theme().mutedForeground()))));
      if (sections.others()) {
        var list = others(others, k);
        boolean treeShown = f.root().isPresent() && sections.working();
        parts.add(treeShown ? list.maxHeight(k.theme().space(64)) : list.grow(1));
      }
    }
    @SuppressWarnings("unchecked")
    Node<Message>[] column = parts.toArray(Node[]::new);
    var panel = ui.column(column);
    return f.root()
        .<Node<Message>>map(root ->
            panel.onContextMenu(a -> new PanelMessage.ShowMenu(new Panel.OnFolder(root, true), a)))
        .orElse(panel);
  }

  /** The working project's actions: Reveal Active File, Expand, Collapse All and the options. */
  private static Node.Box<Message> actions(Studio s, Optional<Path> shown, Kit<Message> k) {
    var ui = k.ui();
    Node<Message> locate =
        shown
            .<Node<Message>>map(p ->
                k.iconButton(
                    Icons.CROSSHAIR, (Message) new PanelMessage.RevealInPanel(p), Kit.Size.XS))
            .orElseGet(() -> ui.row());
    return ui.row(
            ReadinessBar.dot(s, k).orElseGet(() -> ui.row()),
            locate,
            k.iconButton(
                Icons.CHEVRONS_UP_DOWN,
                (Message) new PanelMessage.ExpandSelected(),
                Kit.Size.XS,
                "Expand Selected"),
            k.iconButton(
                Icons.CHEVRONS_DOWN_UP,
                (Message) new PanelMessage.CollapseAll(),
                Kit.Size.XS,
                "Collapse All"),
            k.iconMenuButton(
                Icons.ELLIPSIS,
                at -> (Message) new PanelMessage.ShowMenu(new Panel.Options(), at),
                Kit.Size.XS,
                "Options"))
        .align(Align.CENTER);
  }

  /**
   * A part's heading: a chevron, its title in small capitals and {@code actions} at its right; a
   * press folds or opens the part.
   */
  private static Node.Box<Message> section(
      Kit<Message> k, String title, Panel.Section which, boolean open, Node.Box<Message> actions) {
    var t = k.theme();
    var label =
        k.text(title.toUpperCase(Locale.ROOT), Type.XS)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1);
    var chevron =
        k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14).color(t.mutedForeground());
    return k.ui()
        .row(
            k.ui().row(chevron, label).gap(t.space(1)).align(Align.CENTER).clip().grow(1).giveUp(1),
            actions)
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(2)))
        .onPress(new PanelMessage.Fold(which))
        .access(Access.of(Role.BUTTON).label(title).expanded(open));
  }

  /** The other projects' rows, kept while the list and the theme stay the same. */
  private static Node.Box<Message> others(List<Path> projects, Kit<Message> k) {
    var t = k.theme();
    var kept = OTHERS;
    if (kept != null && kept.projects().equals(projects) && kept.theme() == t) {
      return kept.node();
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var p : projects) {
      var name = p.getFileName() == null ? p.toString() : p.getFileName().toString();
      var item =
          k.item(
                  Kit.Size.DEFAULT,
                  false,
                  List.of(
                      k.slot(FileSymbols.folder(k, name, false)),
                      k.text(name, Type.SM).color(t.foreground()).maxLines(1).noWrap(),
                      k.text(shown(HOME, p), Type.XS)
                          .color(t.mutedForeground())
                          .maxLines(1)
                          .noWrap()
                          .grow(1)
                          .giveUp(1)))
              .onPress(new FilesMessage.Open(p))
              .access(Access.of(Role.BUTTON).label("Open " + name));
      rows.add(item.key(p.toString()));
    }
    var node =
        k.ui()
            .column(k.ui().column(rows).padding(Insets.symmetric(t.space(1), t.space(2))))
            .scrollY()
            .access(Access.of(Role.LIST).label("Other Projects"));
    OTHERS = new KeptOthers(List.copyOf(projects), t, node);
    return node;
  }

  private record KeptOthers(List<Path> projects, Object theme, Node.Box<Message> node) {}

  private static volatile KeptOthers OTHERS;

  /** Whether {@code path} lies inside the project {@code root}, the root left out. */
  private static boolean inProject(Path root, Path path) {
    return path.startsWith(root) && !path.equals(root);
  }

  /**
   * The panel's title row: what it is, in small capitals, as high as the tabs beside it, with
   * {@code actions} at its right.
   */
  private static Node.Box<Message> header(Kit<Message> k, String title, Node.Box<Message> actions) {
    var t = k.theme();
    var label =
        k.text(title.toUpperCase(Locale.ROOT), Type.XS)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1);
    return k.ui()
        .row(k.ui().row(label).clip().grow(1).giveUp(1), actions)
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(3)));
  }

  private static Node<Message> naming(Folder f, Panel.Naming n, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var where = PanelRules.relative(f, n.target());
    var label =
        switch (n.kind()) {
          case NEW_FILE -> "New file in " + where;
          case NEW_FOLDER -> "New folder in " + where;
          case RENAME -> "Rename " + where;
        };
    var field =
        Picking.<Message>field(
            k,
            n.text(),
            n.kind() == Panel.Kind.NEW_FOLDER ? "Folder name" : "File name",
            PanelMessage.Typed::new,
            Map.of(
                "enter", new PanelMessage.NameConfirm(),
                "escape", new PanelMessage.NameCancel()),
            "panel-name");
    return ui.column(k.text(label, Type.XS).color(t.mutedForeground()).maxLines(1), field)
        .gap(t.space(1))
        .padding(Insets.symmetric(t.space(1), t.space(2)));
  }

  private static Node<Message> tree(
      Folder f, Optional<Repo> repo, Optional<Path> selected, RowLook look, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    synchronized (ROWS) {
      if (drawnIn != t) {
        ROWS.clear();
        drawnIn = t;
      }
      if (tintedBy != repo) {
        TINTS.clear();
        tintedBy = repo;
      }
      var jdk = f.facts().jdk().found();
      for (var r : f.rows()) {
        boolean lit = !r.shelfOnly() && selected.filter(r.entry().path()::equals).isPresent();
        var path = r.entry().path();
        var build = r.project() ? f.facts().names().getOrDefault(path, "") : "";
        var tint =
            r.held() || r.shelfOnly() || r.project() || repo.isEmpty() || Archives.holds(path)
                ? null
                : TINTS
                    .computeIfAbsent(path, p -> GitMarks.tint(repo, p, r.entry().folder()))
                    .orElse(null);
        if (TINTS.size() > KEPT) {
          TINTS.clear();
        }
        var where = r.project() && path.getParent() != null ? shown(HOME, path) : "";
        var name = jdk.filter(j -> path.equals(j.zip())).map(Jdk::label).orElse("");
        rows.add(
            ROWS.computeIfAbsent(
                new RowKey(r, lit, build, tint, where, name, look), key -> row(key, k)));
      }
    }
    var name = f.root().map(p -> new Entry(p, true).name()).orElse("Files");
    return ui.column(
            ui.column(rows)
                .padding(Insets.symmetric(t.space(1), t.space(2)))
                .windowed()
                .access(Access.of(Role.TREE).label(name)))
        .grow(1)
        .scrollY()
        .scrollX();
  }

  /** {@code path} as a project's row shows it: under {@code home} with a tilde, else whole. */
  static String shown(Path home, Path path) {
    return path.startsWith(home) && !path.equals(home)
        ? "~/" + home.relativize(path).toString().replace('\\', '/')
        : path.equals(home) ? "~" : path.toString();
  }

  /**
   * The indent of a row {@code depth} levels in, {@code step} a level, with a hairline under each
   * level's chevron when {@code lines}. Law: a hairline starts 7 pixels into its level, so it
   * covers the middle of a 14-pixel chevron put right after the indent, and the lines under a row
   * run down from its chevron.
   */
  public static Node.Box<Message> guides(
      Kit<Message> k, int depth, float step, boolean lines, float height) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Message>>();
    for (int level = 0; level < depth; level++) {
      var line = lines ? ui.row().width(1).height(height).background(t.border()) : ui.row();
      out.add(ui.row(line).width(step).padding(Insets.of(0, 0, 0, 7)).key(level));
    }
    return ui.row(out);
  }

  private static Node.Keyed<Message> row(RowKey key, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var r = key.row();
    var e = r.entry();
    var look = key.look();
    var indent = guides(k, r.depth(), look.indent(), look.guides(), look.tall());
    if (r.hidden() > 0) {
      return ui.row(
              indent,
              k.text(
                      String.format(
                          Locale.ROOT,
                          r.shelfOnly() ? "%,d more" : "%,d more, find them with Go to File",
                          r.hidden()),
                      Type.XS)
                  .color(t.mutedForeground())
                  .maxLines(1))
          .gap(t.space(1.5f))
          .align(Align.CENTER)
          .height(look.tall())
          .padding(Insets.symmetric(0, k.metrics(Kit.Size.DEFAULT).padding()))
          .key(prefix(r) + e.path() + "…");
    }
    if (r.shelfOnly() || r.shelf() instanceof Shelf.Held h && h.top()) {
      return shelfRow(r, key.lit(), look, k, indent);
    }
    Node<Message> mark =
        e.folder()
            ? k.icon(r.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    var label = key.name().isEmpty() ? r.label() : key.name();
    boolean library = Archives.holds(e.path());
    boolean pictured = e.folder() ? look.folderIcons() : look.fileIcons();
    Node<Message> kind =
        !key.name().isEmpty()
            ? k.icon(Icons.PACKAGE, FileSymbols.GLYPH)
            : !pictured
                ? ui.row().width(0)
                : e.folder() ? shaped(k, r.shape(), label, r.open()) : FileSymbols.file(k, label);
    Message press =
        r.project()
            ? new PanelMessage.Fold(Panel.Section.ROOT)
            : !e.folder()
                ? new FilesMessage.Select(e.path())
                : r.chain().isEmpty()
                    ? new FilesMessage.Toggle(e.path())
                    : new PanelMessage.ToggleChain(r.chain());
    var lead =
        ui.row(indent, ui.row(mark, kind).gap(t.space(pictured ? 1.5f : 0)).align(Align.CENTER))
            .align(Align.CENTER);
    var item = k.sidebarItem(lead, label, "", key.lit(), press).height(look.tall());
    item = named(item, Style.empty().fontSize(look.text()));
    if (e.folder() && look.boldFolders() && !r.project()) {
      item = named(item, Style.empty().fontWeight(FontWeight.BOLD));
    }
    if (r.project() && !key.lit() && r.shape() != Shape.MODULE) {
      item = named(item, Style.empty().color(t.info()));
    }
    if (r.project()) {
      item =
          described(
              k, look.text(), item, key.build().equals(label) ? "" : key.build(), key.where());
    } else if (key.tint() != null) {
      item = named(item, Style.empty().color(GitMarks.color(key.tint(), t)));
    }
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1);
    item = item.access(e.folder() ? said.expanded(r.open()) : said);
    if (!r.held() && !library) {
      Panel.Target target =
          e.folder() ? new Panel.OnFolder(e.path(), r.project()) : new Panel.OnFile(e.path());
      item = item.onContextMenu(a -> new PanelMessage.ShowMenu(target, a));
    }
    if (!e.folder() && !r.held() && !library) {
      item = item.onDoublePress(new EditorMessage.Open(e.path()));
    }
    return item.key(library && !r.held() ? "jdk:" + e.path() : prefix(r) + e.path());
  }

  /** {@code item} with {@code style} on its name: its first text, the icons being boxes. */
  private static Node.Box<Message> named(Node.Box<Message> item, Style style) {
    var children = new ArrayList<Node<Message>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Message> name) {
        children.add(name.style(style));
        named = true;
      } else {
        children.add(c);
      }
    }
    return new Node.Box<>(item.axis(), children, item.style(), item.handlers());
  }

  /** What a row is keyed under, so a library's folder shown twice is two rows. */
  private static String prefix(Folder.Row r) {
    return r.held() || r.shelfOnly() ? "lib:" + r.shelf().id() + ":" : "";
  }

  /**
   * The project's row {@code item} with the build's name in brackets when it differs from the
   * folder's, then the project's path, muted, giving way first when the panel is narrow.
   */
  private static Node.Box<Message> described(
      Kit<Message> k, float text, Node.Box<Message> item, String build, String where) {
    var t = k.theme();
    var children = new ArrayList<Node<Message>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Message> name) {
        children.add(name.style(Style.empty().grow(0).noWrap(true)));
        if (!build.isEmpty()) {
          children.add(k.text("[" + build + "]", Type.SM).fontSize(text).noWrap());
        }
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
   * The picture of a folder by its {@link Shape}: a module, a source, test or resources root, a
   * package, else its own by name.
   */
  private static Node<Message> shaped(Kit<Message> k, Shape shape, String name, boolean open) {
    var icon =
        switch (shape) {
          case MODULE -> Optional.of("folder-modules");
          case SOURCE_ROOT -> Optional.of("folder-blue-code");
          case TEST_ROOT -> Optional.of("folder-green-code");
          case RESOURCES_ROOT -> Optional.of("folder-yellow");
          case TEST_RESOURCES_ROOT -> Optional.of("folder-green");
          case PACKAGE -> Optional.of("folder-gray");
          case PLAIN -> Optional.<String>empty();
        };
    return icon.flatMap(i -> FileSymbols.symbol(k, i, FileSymbols.GLYPH))
        .orElseGet(() -> FileSymbols.folder(k, name, open));
  }

  /**
   * A row of External Libraries that is no folder of a library: the heading, a group, a scope, or a
   * library's own row with its version muted after its name, dimmed with what installs it when it
   * is not installed.
   */
  private static Node.Keyed<Message> shelfRow(
      Folder.Row r, boolean lit, RowLook look, Kit<Message> k, Node.Box<Message> indent) {
    var ui = k.ui();
    var t = k.theme();
    var shelf = r.shelf();
    boolean installed = !(shelf instanceof Shelf.Held h) || h.lib().installed();
    boolean open = r.open();
    Node<Message> mark =
        installed
            ? k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    String label;
    String version = "";
    String hint = "";
    String sources = "";
    Node<Message> glyph;
    Message press;
    switch (shelf) {
      case Shelf.Heading heading -> {
        label = "External Libraries";
        glyph = k.icon(Icons.PACKAGE, FileSymbols.GLYPH);
        press = new PanelMessage.ToggleShelf(shelf.id());
      }
      case Shelf.Group g -> {
        label = g.name();
        glyph = FileSymbols.folder(k, "lib", open);
        press = new PanelMessage.ToggleShelf(shelf.id());
      }
      case Shelf.Scope sc -> {
        label = sc.name();
        glyph = FileSymbols.folder(k, "lib", open);
        press = new PanelMessage.ToggleShelf(shelf.id());
      }
      case Shelf.Held h -> {
        var lib = h.lib();
        label =
            lib.scope().isPresent() && h.under().endsWith("\u0000" + lib.scope().get())
                ? lib.name().substring(lib.scope().get().length() + 1)
                : lib.name();
        version = lib.direct() ? lib.version() : (lib.version() + " indirect").strip();
        hint = lib.installed() ? "" : lib.hint();
        sources = lib.installed() ? lib.hint() : "";
        glyph =
            FileSymbols.symbol(k, lib.icon(), FileSymbols.GLYPH)
                .orElseGet(() -> k.icon(Icons.PACKAGE, FileSymbols.GLYPH));
        press =
            lib.installed()
                ? new FilesMessage.Toggle(lib.path())
                : new PanelMessage.ToggleShelf(shelf.id());
      }
      case Shelf.Plain plain -> throw new IllegalArgumentException("not a shelf row");
    }
    var children = new ArrayList<Node<Message>>();
    children.add(
        ui.row(indent, ui.row(mark, glyph).gap(t.space(1.5f)).align(Align.CENTER))
            .align(Align.CENTER));
    children.add(
        k.text(label, Type.SM)
            .fontSize(look.text())
            .color(installed ? t.foreground() : t.mutedForeground())
            .maxLines(1)
            .noWrap());
    if (!version.isEmpty()) {
      children.add(k.text(version, Type.XS).color(t.mutedForeground()).maxLines(1).noWrap());
    }
    if (!hint.isEmpty()) {
      children.add(
          k.text(hint, Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().width(0).grow(1));
    }
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1).label(label);
    @SuppressWarnings("unchecked")
    Node<Message>[] parts = children.toArray(Node[]::new);
    var metrics = k.metrics(Kit.Size.DEFAULT);
    var row =
        ui.row(parts)
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(look.tall())
            .padding(Insets.symmetric(0, metrics.padding()))
            .radius(metrics.radius())
            .background(lit ? t.selected() : Color.TRANSPARENT)
            .hover(Style.empty().background(k.hover()))
            .onPress(press)
            .access(installed ? said.expanded(open) : said);
    if (!hint.isEmpty()) {
      row = row.tooltip("Not installed: run " + hint + " in the project's folder");
    } else if (!sources.isEmpty()) {
      row = row.tooltip("No sources, so its classes are shown: run " + sources + " for them");
    }
    return row.key("shelf:" + shelf.id() + ":" + r.entry().path());
  }

  /** The open menu of the panel as a layer over the window, if one is open. */
  public static Optional<Node<Message>> menu(Studio s, Kit<Message> k) {
    return s.folder()
        .panel()
        .menu()
        .map(m -> k.contextMenu(m.at(), new PanelMessage.CloseMenu(), entries(s, m.target()), 260));
  }

  /** The entries of the menu about {@code target}. */
  static List<MenuEntry<Message>> entries(Studio s, Panel.Target target) {
    var f = s.folder();
    var out = new ArrayList<MenuEntry<Message>>();
    var platform = s.commands().platform();
    var finder = PanelRules.finder(platform);
    switch (target) {
      case Panel.OnFile(var path) -> {
        var folder = path.getParent();
        out.add(item("New File…", new PanelMessage.NewFile(folder)).icon(Icons.FILE_PLUS));
        out.add(item("New Folder…", new PanelMessage.NewFolder(folder)).icon(Icons.FOLDER));
        out.add(MenuEntry.separator());
        out.add(
            keyed(s, "file.reveal", item(finder, new PanelMessage.Reveal(path)))
                .icon(Icons.FOLDER_OPEN));
        out.add(item("Copy Path", new PanelMessage.Copy(path.toString())).icon(Icons.COPY));
        out.add(item("Copy Relative Path", new PanelMessage.Copy(PanelRules.relative(f, path))));
        out.add(MenuEntry.separator());
        out.add(
            keyed(s, "file.rename", item("Rename…", new PanelMessage.Rename(path)))
                .icon(Icons.PENCIL));
        out.add(
            item("Move to Trash", new PanelMessage.AskTrash(path)).icon(Icons.TRASH).destructive());
        out.add(item("Delete…", new PanelMessage.AskDelete(path)).destructive());
      }
      case Panel.OnFolder(var path, var project) -> {
        out.add(item("New File…", new PanelMessage.NewFile(path)).icon(Icons.FILE_PLUS));
        out.add(item("New Folder…", new PanelMessage.NewFolder(path)).icon(Icons.FOLDER));
        if (!project) {
          out.add(
              item(f.open().contains(path) ? "Collapse" : "Expand", new FilesMessage.Toggle(path)));
        }
        out.add(MenuEntry.separator());
        out.add(item(finder, new PanelMessage.Reveal(path)).icon(Icons.FOLDER_OPEN));
        out.add(item("Copy Path", new PanelMessage.Copy(path.toString())).icon(Icons.COPY));
        out.add(item("Copy Relative Path", new PanelMessage.Copy(PanelRules.relative(f, path))));
        if (!project) {
          out.add(MenuEntry.separator());
          out.add(item("Rename…", new PanelMessage.Rename(path)).icon(Icons.PENCIL));
          out.add(
              item("Move to Trash", new PanelMessage.AskTrash(path))
                  .icon(Icons.TRASH)
                  .destructive());
          out.add(item("Delete…", new PanelMessage.AskDelete(path)).destructive());
        }
      }
      case Panel.Options() -> {
        var p = f.panel();
        boolean hiding = p.display().hideHidden();
        out.add(
            item(
                    "Show Hidden Files",
                    new SettingsMessage.Set("project_panel.hide_hidden", hiding ? "false" : "true"))
                .checked(!hiding));
        out.add(
            item("Compact Packages", new PanelMessage.SetCompact(!p.compact()))
                .checked(p.compact()));
        out.add(
            item("Show node_modules", new PanelMessage.SetNodeModules(!p.nodeModules()))
                .checked(p.nodeModules()));
        out.add(MenuEntry.separator());
        out.add(item("Collapse All", new PanelMessage.CollapseAll()).icon(Icons.CHEVRONS_DOWN_UP));
      }
    }
    return out;
  }

  private static MenuEntry.Item<Message> item(String label, Message message) {
    return MenuEntry.item(label, message);
  }

  /**
   * {@code row} with the keys the key map binds command {@code id} to, written for the platform.
   */
  private static MenuEntry.Item<Message> keyed(Studio s, String id, MenuEntry.Item<Message> row) {
    return StudioCommands.label(s.commands().keymap(), Command.Id.of(id), s.commands().platform())
        .map(row::shortcut)
        .orElse(row);
  }

  /** The alert asking before the Trash or a delete, as a layer over everything, if one is open. */
  public static Optional<Node<Message>> alert(Studio s, Kit<Message> k) {
    return s.folder()
        .panel()
        .alert()
        .map(a ->
            k.alert(
                a.title(),
                a.message(),
                a.confirm(),
                Kit.Variant.DESTRUCTIVE,
                new PanelMessage.AlertConfirm(),
                new PanelMessage.AlertCancel()));
  }

  /** The picture of a tab's file, as the tree shows it. */
  public static Node<Message> glyph(Kit<Message> k, Path file) {
    return FileSymbols.file(k, new Entry(file, false).name());
  }
}
