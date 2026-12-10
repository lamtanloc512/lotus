package lotus.studio.ui.tasks;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.tasks.Task;
import lotus.studio.domain.tasks.TaskRules;
import lotus.studio.domain.tasks.TasksMessage;
import lotus.studio.ui.common.Picking;

/**
 * Run Task drawn over the window while it is open: a field that narrows the open folder's tasks,
 * and the tasks that match, each its name, its command line and the file that declares it. Enter
 * runs the chosen one in a new terminal tab. Pure view.
 */
public final class TasksView {

  private TasksView() {}

  /** How wide the card is. */
  static final float WIDTH = 640;

  /** The layer over the window, while Run Task is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var open = s.tasks().picker();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var picker = open.get();
    var hits = TaskRules.matching(s.tasks().found(), picker.typed());
    int chosen = hits.isEmpty() ? 0 : Math.clamp(picker.selected(), 0, hits.size() - 1);
    var field =
        Picking.<Message>field(
            k,
            picker.typed(),
            "Run task…",
            TasksMessage.Typed::new,
            Map.of(
                "up", new TasksMessage.Move(-1),
                "down", new TasksMessage.Move(1),
                "enter", new TasksMessage.Confirm(),
                "escape", new TasksMessage.Close()),
            "tasks-text");
    Node<Message> body =
        hits.isEmpty()
            ? k.muted(
                s.folder().root().isEmpty()
                    ? "Open a folder to run its tasks"
                    : s.tasks().found().isEmpty()
                        ? "No tasks found in this folder"
                        : "No task matches")
            : Picking.list(k, hits.size(), chosen, (i, on) -> row(k, hits.get(i), on));
    var card =
        ui.column(field.grow(1), body)
            .gap(t.space(2))
            .width(WIDTH)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip()
            .passThrough(false)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var placed =
        ui.column(ui.row(card))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(16), 0, 0, 0))
            .passThrough(true);
    var scrim = ui.row().onPress((Message) new TasksMessage.Close()).role(Role.NONE);
    return Optional.of(ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Run task")));
  }

  private static Node<Message> row(Kit<Message> k, Task task, boolean chosen) {
    var ui = k.ui();
    var t = k.theme();
    return k.item(
            Kit.Size.DEFAULT,
            chosen,
            List.of(
                k.icon(Icons.TERMINAL, 14),
                k.text(task.name(), Type.SM).fontWeight(FontWeight.MEDIUM).noWrap(),
                k.text(task.line(), Type.XS).color(t.mutedForeground()).maxLines(1).giveUp(1),
                ui.spacer(),
                k.text(task.source(), Type.XS).color(t.mutedForeground()).noWrap()))
        .onPress(new TasksMessage.Pick(task));
  }
}
