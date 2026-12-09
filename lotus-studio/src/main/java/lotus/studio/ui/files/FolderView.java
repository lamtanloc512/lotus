package lotus.studio.ui.files;

import java.util.ArrayList;
import java.util.Locale;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;

/**
 * The folder panel on the left: the folder's name over its tree, a folder's row folding or
 * unfolding it, a file's row picking it; an Open Folder button when none is open. Pure view.
 */
public final class FolderView {

  private FolderView() {}

  /** How wide the panel is. */
  static final float WIDTH = 260;

  /** How far each level of the tree is indented. */
  static final float INDENT = 12;

  /** The panel for {@code s}. */
  public static Node<Message> panel(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var f = s.folder();
    var title =
        f.root().map(r -> new Entry(r, true).name().toUpperCase(Locale.ROOT)).orElse("NO FOLDER");
    var header =
        ui.row(
                k.text(title, Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .grow(1),
                k.iconButton(
                    Icons.FOLDER_OPEN,
                    (Message) new FilesMessage.Choose(),
                    Kit.Size.SM,
                    "Open Folder… (⌘O)"))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    Node<Message> body =
        f.root().isEmpty()
            ? ui.column(
                    k.muted("Open a folder to see its files."),
                    ui.row(k.button("Open Folder…", (Message) new FilesMessage.Choose())))
                .gap(t.space(2))
                .padding(Insets.all(t.space(2)))
            : tree(f, k);
    return ui.row(
        ui.column(header, body).width(WIDTH).background(t.card()),
        ui.column().width(1).background(t.border()));
  }

  private static Node<Message> tree(Folder f, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var r : f.rows()) {
      rows.add(row(r, f.selected().filter(r.entry().path()::equals).isPresent(), k));
    }
    return ui.column(rows)
        .padding(Insets.symmetric(t.space(1), t.space(1)))
        .access(Access.of(Role.TREE).label("Files"))
        .grow(1)
        .scrollY();
  }

  private static Node.Keyed<Message> row(Folder.Row r, boolean picked, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var e = r.entry();
    Node<Message> mark =
        e.folder()
            ? k.icon(r.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
            : ui.row().width(14);
    var kind = k.icon(e.folder() ? (r.open() ? Icons.FOLDER_OPEN : Icons.FOLDER) : Icons.FILE, 14);
    var lead =
        ui.row(ui.row().width(r.depth() * INDENT), mark, kind).gap(t.space(1)).align(Align.CENTER);
    Message press =
        e.folder() ? new FilesMessage.Toggle(e.path()) : new FilesMessage.Select(e.path());
    var said = Access.of(Role.TREE_ITEM).level(r.depth() + 1);
    return k.sidebarItem(lead, e.name(), "", picked, press)
        .access(e.folder() ? said.expanded(r.open()) : said)
        .key(e.path().toString());
  }
}
