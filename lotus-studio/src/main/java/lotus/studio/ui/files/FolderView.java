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
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.files.Shape;
import lotus.studio.domain.files.Shelf;
import lotus.studio.domain.git.Repo;
import lotus.studio.ui.common.Picking;
import lotus.studio.ui.git.GitMarks;

/**
 * The folder panel on the left, read as a project (ADR 0091, 0098): a header with Collapse All and
 * an options menu, the name field while a name is typed, then the project's own row (its build's
 * name and its path after its name), its folders and files with their pictures (modules, source,
 * test and resources roots, packages compacted into one row), and External Libraries at the bottom;
 * an Open Folder button when none is open. A right click on a row opens its menu, which is a layer
 * over the window ({@link #menu}), as is the alert asking before the Trash or a delete ({@link
 * #alert}). Pure view.
 *
 * <p>Cost: the tree is windowed, so only the rows near the view are placed, and each row's node is
 * kept by what it shows, so a frame that changed nothing in the panel builds no row again.
 */
public final class FolderView {

  private FolderView() {}

  /** How wide the panel is. */
  static final float WIDTH = 260;

  /** How far each level of the tree is indented. */
  static final float INDENT = 12;

  /** The rows kept by what they show; enough for a panel of many open folders. */
  private static final int KEPT = 16_384;

  /**
   * What a row is drawn from: the same values draw the same node. {@code tint} is git's for the
   * row's path, {@code null} when clean or outside a repository.
   */
  private record RowKey(Folder.Row row, boolean picked, String build, Git.Tint tint) {}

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

  /** The panel for {@code s}. */
  public static Node<Message> panel(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var f = s.folder();
    var title = f.root().isPresent() ? "PROJECT" : "NO FOLDER";
    var actions = new ArrayList<Node<Message>>();
    if (f.root().isPresent()) {
      actions.add(
          k.iconButton(
              Icons.CHEVRONS_DOWN_UP,
              (Message) new PanelMessage.CollapseAll(),
              Kit.Size.XS,
              "Collapse All"));
      actions.add(
          k.iconMenuButton(
              Icons.ELLIPSIS,
              at -> (Message) new PanelMessage.ShowMenu(new Panel.Options(), at),
              Kit.Size.XS,
              "Options"));
    }
    actions.add(
        k.iconButton(
            Icons.FOLDER_OPEN,
            (Message) new FilesMessage.Choose(),
            Kit.Size.XS,
            "Open Folder… (⌘O)"));
    var head = new ArrayList<Node<Message>>();
    head.add(
        k.text(title, Type.XS)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1));
    head.addAll(actions);
    @SuppressWarnings("unchecked")
    Node<Message>[] heads = head.toArray(Node[]::new);
    var header =
        ui.row(heads)
            .gap(t.space(0.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var parts = new ArrayList<Node<Message>>();
    parts.add(header);
    f.panel().naming().ifPresent(n -> parts.add(naming(f, n, k)));
    parts.add(
        f.root().isEmpty()
            ? ui.column(
                    k.muted("Open a folder to see its files."),
                    ui.row(k.button("Open Folder…", (Message) new FilesMessage.Choose())))
                .gap(t.space(2))
                .padding(Insets.all(t.space(2)))
            : tree(f, s.git().repo(), k));
    @SuppressWarnings("unchecked")
    Node<Message>[] column = parts.toArray(Node[]::new);
    return ui.row(
        ui.column(column).width(WIDTH).background(t.card()),
        ui.column().width(1).background(t.border()));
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

  private static Node<Message> tree(Folder f, Optional<Repo> repo, Kit<Message> k) {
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
      for (var r : f.rows()) {
        boolean picked =
            !r.shelfOnly() && f.selected().filter(r.entry().path()::equals).isPresent();
        var build = r.project() ? f.facts().names().getOrDefault(r.entry().path(), "") : "";
        var tint =
            r.held() || r.shelfOnly() || repo.isEmpty()
                ? null
                : TINTS
                    .computeIfAbsent(
                        r.entry().path(), path -> GitMarks.tint(repo, path, r.entry().folder()))
                    .orElse(null);
        if (TINTS.size() > KEPT) {
          TINTS.clear();
        }
        rows.add(ROWS.computeIfAbsent(new RowKey(r, picked, build, tint), key -> row(key, k)));
      }
    }
    return ui.column(
            ui.column(rows)
                .padding(Insets.symmetric(t.space(1), t.space(1)))
                .windowed()
                .access(Access.of(Role.TREE).label("Files")))
        .grow(1)
        .scrollY();
  }

  private static Node.Keyed<Message> row(RowKey key, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var r = key.row();
    var e = r.entry();
    var indent = ui.row().width(r.depth() * INDENT);
    if (r.hidden() > 0) {
      return ui.row(
              indent,
              k.text(String.format(Locale.ROOT, "%,d more", r.hidden()), Type.XS)
                  .color(t.mutedForeground())
                  .maxLines(1))
          .align(Align.CENTER)
          .padding(Insets.symmetric(t.space(1), t.space(2)))
          .key(prefix(r) + e.path() + "…");
    }
    if (r.shelfOnly() || r.shelf() instanceof Shelf.Held h && h.top()) {
      return shelfRow(r, key.picked(), k, indent);
    }
    Node<Message> mark =
        e.folder()
            ? k.icon(r.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    var label = r.label();
    Node<Message> kind =
        r.project()
            ? FileSymbols.folder(k, label, true)
            : e.folder() ? shaped(k, r.shape(), label, r.open()) : FileSymbols.file(k, label);
    Message press =
        r.project()
            ? new PanelMessage.CloseMenu()
            : !e.folder()
                ? new FilesMessage.Select(e.path())
                : r.chain().isEmpty()
                    ? new FilesMessage.Toggle(e.path())
                    : new PanelMessage.ToggleChain(r.chain());
    var lead = ui.row(indent, mark, kind).gap(t.space(1)).align(Align.CENTER);
    var item = tinted(k.sidebarItem(lead, label, "", key.picked(), press), key.tint(), k);
    if (r.project()) {
      item = described(k, item, key.build().equals(label) ? "" : key.build(), e.path());
    }
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1);
    item = item.access(e.folder() ? said.expanded(r.open()) : said);
    if (!r.held()) {
      Panel.Target target =
          e.folder() ? new Panel.OnFolder(e.path(), r.project()) : new Panel.OnFile(e.path());
      item = item.onContextMenu(a -> new PanelMessage.ShowMenu(target, a));
    }
    return item.key(prefix(r) + e.path());
  }

  /** {@code item} with its name in git's colour for {@code tint}, unless clean. */
  private static Node.Box<Message> tinted(Node.Box<Message> item, Git.Tint tint, Kit<Message> k) {
    if (tint == null) {
      return item;
    }
    var color = GitMarks.color(tint, k.theme());
    var children = new ArrayList<Node<Message>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Message> name) {
        children.add(name.color(color));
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
   * folder's, then the folder's path, muted, giving way first when the panel is narrow.
   */
  private static Node.Box<Message> described(
      Kit<Message> k, Node.Box<Message> item, String build, Path where) {
    var t = k.theme();
    var children = new ArrayList<Node<Message>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Message> name) {
        children.add(name.style(Style.empty().grow(0)));
        if (!build.isEmpty()) {
          children.add(k.text("[" + build + "]", Type.SM).noWrap());
        }
        var parent = where.getParent();
        children.add(
            k.text(parent == null ? "" : parent.toString(), Type.XS)
                .color(t.mutedForeground())
                .maxLines(1)
                .keepEnd()
                .width(0)
                .grow(1));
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
      Folder.Row r, boolean picked, Kit<Message> k, Node.Box<Message> indent) {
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
    children.add(ui.row(indent, mark, glyph).gap(t.space(1)).align(Align.CENTER));
    children.add(
        k.text(label, Type.SM)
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
    var row =
        ui.row(parts)
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(k.metrics(Kit.Size.SM).height())
            .padding(Insets.symmetric(0, k.metrics(Kit.Size.SM).padding()))
            .radius(k.metrics(Kit.Size.SM).radius())
            .background(picked ? t.selected() : Color.TRANSPARENT)
            .hover(Style.empty().background(k.hover()))
            .onPress(press)
            .access(installed ? said.expanded(open) : said);
    if (!hint.isEmpty()) {
      row = row.tooltip("Not installed: run " + hint + " in the project's folder");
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
