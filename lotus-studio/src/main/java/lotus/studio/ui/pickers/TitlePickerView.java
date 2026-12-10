package lotus.studio.ui.pickers;

import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.pickers.PickerItem;
import lotus.studio.domain.pickers.PickerMessage;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.pickers.TitlePicker;
import lotus.studio.ui.common.Picking;

/**
 * The title bar's pickers as drawn: the project (or worktree) and branch buttons beside the Agent
 * and Editor switch, and the open picker as a card under its button, a field over a list of its
 * rows. Pure view.
 */
public final class TitlePickerView {

  private TitlePickerView() {}

  /** How wide a picker's card is. */
  public static final float WIDTH = 340;

  /**
   * The title bar's two buttons: the project or worktree, then the branch of the open checkout.
   * Both give their width back before the tabs do, the branch's first; none without a folder.
   */
  public static Node.Box<Message> buttons(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var root = s.folder().root();
    if (root.isEmpty()) {
      return ui.row();
    }
    var open = s.pickers().open().map(TitlePicker::kind);
    var worktree = s.git().top();
    var folder = PickerRules.name(worktree.orElse(root.get()));
    var kind = worktree.isPresent() ? TitlePicker.Kind.WORKTREE : TitlePicker.Kind.PROJECT;
    Function<Anchor, Message> show =
        kind == TitlePicker.Kind.WORKTREE
            ? PickerMessage.ShowWorktrees::new
            : PickerMessage.ShowProjects::new;
    var project =
        button(
                k,
                Optional.empty(),
                folder,
                (kind == TitlePicker.Kind.WORKTREE ? "Worktree " : "Project ") + folder,
                open.filter(kind::equals).isPresent(),
                show,
                1)
            .key("project");
    var branch = PickerRules.branch(s);
    if (branch.isEmpty()) {
      return ui.row(project).align(Align.CENTER).giveUp(2).clip();
    }
    var b =
        button(
                k,
                Optional.of(Icons.GIT_BRANCH),
                branch.get(),
                "Branch " + branch.get(),
                open.filter(TitlePicker.Kind.BRANCH::equals).isPresent(),
                PickerMessage.ShowBranches::new,
                2)
            .key("branch");
    return ui.row(project, b).align(Align.CENTER).giveUp(2).clip();
  }

  private static Node.Box<Message> button(
      Kit<Message> k,
      Optional<Icon> icon,
      String label,
      String said,
      boolean open,
      Function<Anchor, Message> show,
      int rank) {
    var t = k.theme();
    var parts = new ArrayList<Node<Message>>();
    icon.ifPresent(i -> parts.add(k.icon(i, 14).color(t.mutedForeground())));
    parts.add(k.text(label, Type.SM).color(t.foreground()).maxLines(1).giveUp(1));
    return k.item(Kit.Size.SM, open, parts)
        .onPressAt(show)
        .giveUp(rank)
        .clip()
        .access(Access.of(Role.BUTTON).label(said).expanded(open));
  }

  /** The open picker as a layer under its button. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var open = s.pickers().open();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var o = open.get();
    var rows = PickerRules.rows(o);
    var hint =
        switch (o.kind()) {
          case PROJECT -> "Open a project…";
          case WORKTREE -> "Switch to a worktree…";
          case BRANCH -> o.naming() ? "New branch name…" : "Switch to a branch…";
        };
    var listLabel =
        switch (o.kind()) {
          case PROJECT -> "Projects";
          case WORKTREE -> "Worktrees";
          case BRANCH -> "Branches";
        };
    var dialogLabel =
        switch (o.kind()) {
          case PROJECT -> "Open project";
          case WORKTREE -> "Switch worktree";
          case BRANCH -> "Switch branch";
        };
    var field =
        Picking.field(
            k,
            o.typed(),
            hint,
            PickerMessage.Typed::new,
            Map.<String, Message>of(
                "up",
                new PickerMessage.Move(-1),
                "down",
                new PickerMessage.Move(1),
                "enter",
                new PickerMessage.Confirm(),
                "escape",
                new PickerMessage.Close()),
            "title-picker-text");
    var metrics = k.metrics(Kit.Size.SM);
    Node<Message> body =
        o.kind() == TitlePicker.Kind.BRANCH && o.items().isEmpty()
            ? k.muted("Reading the branches…")
            : rows.isEmpty()
                ? k.muted(o.naming() ? "Type a branch name" : "Nothing matches")
                : Picking.list(
                        k, rows.size(), o.selected(), (i, chosen) -> row(k, rows.get(i), chosen))
                    .access(Access.of(Role.LIST).label(listLabel));
    var card =
        ui.column(field, body)
            .gap(t.space(1.5f))
            .width(WIDTH)
            .padding(Insets.all(t.space(1.5f)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .passThrough(false)
            .access(Access.of(Role.DIALOG).label(dialogLabel));
    float height =
        metrics.height() * (Math.min(Picking.SHOWN, Math.max(1, rows.size())) + 1)
            + t.space(1.5f) * 3
            + t.space(0.25f) * Picking.SHOWN
            + 2;
    return Optional.of(k.popover(o.at(), WIDTH, height, card, new PickerMessage.Close()));
  }

  private static Node.Box<Message> row(Kit<Message> k, PickerItem item, boolean chosen) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node<Message>>();
    Node<Message> mark =
        switch (item) {
          case PickerItem.Action a -> k.icon(a.icon(), 14).color(t.mutedForeground());
          case PickerItem.Worktree w when !w.current() ->
              k.icon(Icons.FOLDER, 14).color(t.mutedForeground());
          default ->
              item.current() ? k.icon(Icons.CHECK, 14).color(t.foreground()) : ui.row().width(14);
        };
    parts.add(mark);
    parts.add(k.text(item.name(), Type.SM).color(t.foreground()).maxLines(1).noWrap());
    if (!item.detail().isEmpty()) {
      parts.add(
          k.text(item.detail(), Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().grow(1));
    }
    return k.item(Kit.Size.SM, chosen, parts)
        .onPress(new PickerMessage.Choose(item))
        .access(
            Access.of(Role.LIST_ITEM).label(item.name()).selected(chosen).checked(item.current()));
  }
}
