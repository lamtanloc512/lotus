package lotus.studio.application.tasks;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.tasks.Task;
import lotus.studio.domain.tasks.TaskRules;
import lotus.studio.domain.tasks.TasksMessage;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * The task runner: Run Task's picker ({@link TaskRules}), the open folder's build files read each
 * time it opens, and a task picked sent to the terminal panel as {@link TerminalMessage.Run}, which
 * runs it in a new tab. Run Tests runs the first task that runs the tests; Rerun Last Task the one
 * run last.
 */
@Singleton
public final class TasksHandler implements Handler<TasksMessage> {

  @Override
  public Class<TasksMessage> owns() {
    return TasksMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadBuildFiles.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, TasksMessage msg) {
    var t = s.tasks();
    return switch (msg) {
      case TasksMessage.Show() ->
          Next.of(
              s.tasks(TaskRules.show(t)),
              s.folder().root().map(root -> look(root, false)).orElse(Cmd.none()));
      case TasksMessage.Found(var root, var found, var thenTests) -> {
        if (!s.folder().root().filter(root::equals).isPresent()) {
          yield Next.of(s);
        }
        var list = found.fold(f -> f, e -> List.<Task>of());
        var next = s.tasks(t.found(list));
        if (!thenTests) {
          yield Next.of(found.fold(f -> next, e -> next.notice("Could not read the tasks: " + e)));
        }
        yield TaskRules.tests(list)
            .map(test -> run(next, test))
            .orElseGet(() -> Next.of(next.notice("No tests found in this folder")));
      }
      case TasksMessage.Typed(var text) -> Next.of(s.tasks(TaskRules.typed(t, text)));
      case TasksMessage.Move(var delta) -> Next.of(s.tasks(TaskRules.move(t, delta)));
      case TasksMessage.Pick(var task) -> run(s, task);
      case TasksMessage.Confirm() ->
          TaskRules.chosen(t).map(task -> run(s, task)).orElseGet(() -> Next.of(s));
      case TasksMessage.Close() -> Next.of(s.tasks(t.picker(Optional.empty())));
      case TasksMessage.RunTests() ->
          Next.of(s, s.folder().root().map(root -> look(root, true)).orElse(Cmd.none()));
      case TasksMessage.RerunLast() ->
          t.last().map(task -> run(s, task)).orElseGet(() -> update(s, new TasksMessage.Show()));
    };
  }

  /** Runs {@code task} in a new terminal tab, the picker closed, and keeps it as the last. */
  private static Next<Studio, Message> run(Studio s, Task task) {
    var t = s.tasks().picker(Optional.empty()).last(Optional.of(task));
    return Next.of(s.tasks(t), Requests.send(new TerminalMessage.Run(task.name(), task.line())));
  }

  private static Cmd<Message> look(Path root, boolean thenTests) {
    return Requests.ask(
        new ReadBuildFiles(root),
        r -> new TasksMessage.Found(root, r.map(TaskRules::find), thenTests));
  }
}
