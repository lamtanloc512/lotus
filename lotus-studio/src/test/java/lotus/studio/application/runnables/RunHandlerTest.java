package lotus.studio.application.runnables;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.runnables.RunMessage;
import lotus.studio.domain.runnables.Runnables;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.tasks.Task;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Example;

/**
 * The run buttons' handler: a press reads the build around the file, a plan runs in a terminal tab
 * in its folder and is kept as the last task, and no plan says why and runs nothing.
 */
class RunHandlerTest {

  private static final Path ROOT = Path.of("/p");
  private static final Path FILE = ROOT.resolve("core/src/test/java/app/MathTest.java");
  private static final Runnables.Runnable TEST =
      new Runnables.Runnable(4, Runnables.Kind.TEST, "adds", "MathTest", "app");

  private final RunHandler handler = new RunHandler();

  private static Studio opened() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private static List<Object> works(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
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
  void aPressReadsTheBuildAroundTheFile() {
    var next = handler.update(opened(), new RunMessage.Run(FILE, TEST));
    assertThat(works(next)).containsExactly(new ReadProject(ROOT, FILE));
    assertThat(next.state()).isEqualTo(opened());
  }

  @Example
  void aPlanRunsInItsFolderAndIsKeptAsTheLastTask() {
    var project =
        new Runnables.Project(ROOT, Runnables.Build.MAVEN, ROOT, ROOT.resolve("core"), false, "");
    var plan = Runnables.plan("Java", FILE, TEST, project);
    var next = handler.update(opened(), new RunMessage.Planned(FILE, TEST, Result.ok(plan)));
    var line =
        "mvn -q -pl core -am test '-Dtest=MathTest#adds' -Dsurefire.failIfNoSpecifiedTests=false";
    assertThat(works(next))
        .containsExactly(new TerminalMessage.Run("Test adds", line, Optional.of(ROOT)));
    assertThat(next.state().tasks().last())
        .contains(new Task("Test adds", "core/src/test/java/app/MathTest.java", line, true));
  }

  @Example
  void noPlanSaysWhyAndRunsNothing() {
    var next =
        handler.update(opened(), new RunMessage.Planned(FILE, TEST, Result.ok(Optional.empty())));
    assertThat(works(next)).noneMatch(w -> w instanceof TerminalMessage.Run);
    assertThat(next.state().toasts().toString()).contains("cannot tell how to run this");
    assertThat(next.state().tasks().last()).isEmpty();
  }
}
