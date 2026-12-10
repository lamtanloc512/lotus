package lotus.studio.application.tasks;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.tasks.Task;
import lotus.studio.domain.tasks.TasksMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Example;

/**
 * The task runner's handler: Run Task reads the folder's build files, typing narrows the tasks,
 * Enter sends the chosen one to the terminal panel and keeps it as the last, Run Tests runs the
 * first test task once the tasks are known, and an answer for another folder is dropped.
 */
class TasksHandlerTest {

  private static final Path ROOT = Path.of("/p");

  private static final List<Task> TASKS =
      List.of(
          new Task("npm: build", "package.json", "npm run build", false),
          new Task("npm: test", "package.json", "npm run test", true),
          new Task("mvn: verify", "pom.xml", "mvn verify", false));

  private final TasksHandler handler = new TasksHandler();

  private static Studio opened() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private Studio after(Studio s, TasksMessage... msgs) {
    for (var m : msgs) {
      s = handler.update(s, m).state();
    }
    return s;
  }

  private static List<Object> works(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti(
            (leaf, out) -> {
              if (leaf instanceof Cmd.Perform<?, Message> p) {
                switch (p.work()) {
                  case Requests.Ask<?> a -> out.accept(a.request());
                  case Requests.Send s -> out.accept(s.message());
                  default -> {}
                }
              }
            })
        .toList();
  }

  @Example
  void runTaskReadsTheFoldersBuildFiles() {
    var shown = handler.update(opened(), new TasksMessage.Show());
    assertThat(shown.state().tasks().picker()).isPresent();
    assertThat(works(shown)).containsExactly(new ReadBuildFiles(ROOT));
  }

  @Example
  void enterRunsTheChosenTaskInTheTerminalAndKeepsItAsTheLast() {
    var s =
        after(
            opened(),
            new TasksMessage.Show(),
            new TasksMessage.Found(ROOT, Result.ok(TASKS), false),
            new TasksMessage.Typed("npm"),
            new TasksMessage.Move(1));
    var ran = handler.update(s, new TasksMessage.Confirm());
    assertThat(ran.state().tasks().picker()).isEmpty();
    assertThat(ran.state().tasks().last()).contains(TASKS.get(1));
    assertThat(works(ran)).containsExactly(new TerminalMessage.Run("npm: test", "npm run test"));
    var again = handler.update(ran.state(), new TasksMessage.RerunLast());
    assertThat(works(again)).containsExactly(new TerminalMessage.Run("npm: test", "npm run test"));
  }

  @Example
  void runTestsRunsTheFirstTestTaskOnceKnown() {
    var asked = handler.update(opened(), new TasksMessage.RunTests());
    assertThat(works(asked)).containsExactly(new ReadBuildFiles(ROOT));
    var ran = handler.update(opened(), new TasksMessage.Found(ROOT, Result.ok(TASKS), true));
    assertThat(works(ran)).containsExactly(new TerminalMessage.Run("npm: test", "npm run test"));
    var none =
        handler.update(opened(), new TasksMessage.Found(ROOT, Result.ok(List.of()), true));
    assertThat(works(none)).isEmpty();
    assertThat(none.state().notice()).contains("No tests");
  }

  @Example
  void anAnswerForAnotherFolderIsDropped() {
    var s = opened();
    var next =
        handler.update(s, new TasksMessage.Found(Path.of("/other"), Result.ok(TASKS), true));
    assertThat(next.state()).isSameAs(s);
    assertThat(works(next)).isEmpty();
  }

  @Example
  void rerunWithNothingRunOpensThePicker() {
    var next = handler.update(opened(), new TasksMessage.RerunLast());
    assertThat(next.state().tasks().picker()).isPresent();
  }
}
