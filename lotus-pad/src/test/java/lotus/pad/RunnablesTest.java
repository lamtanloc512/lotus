package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.Exit;
import lotus.process.ProcessEvent;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Run buttons in the gutter: on the entry point and the tests, and a press runs the command in a
 * terminal tab.
 */
class RunnablesTest {

  private Path root;
  private Path test;
  private TerminalsTest.Recorded port;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("runnables").toRealPath();
    Files.writeString(root.resolve("pom.xml"), "<project/>");
    Files.writeString(
        Files.createDirectories(root.resolve("core")).resolve("pom.xml"), "<project/>");
    test = Files.createDirectories(root.resolve("core/src/test/java/app")).resolve("MathTest.java");
    Files.writeString(
        test,
        """
        package app;

        class MathTest {
            @Test
            void adds() {
            }

            public static void main(String[] args) {
            }
        }
        """);
    port = new TerminalsTest.Recorded();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            port);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .send(new Pad.Open(test))
        .settle();
  }

  private static Interaction.EditorView editor(Headless<Pad.Model, Pad.Msg> app) {
    return app.overlay().editors().values().iterator().next();
  }

  @Example
  void theClassItsTestAndItsMainEachHaveAButtonOnTheirLine() {
    var v = editor(pad());
    var ys = v.gutterView().buttons().stream().map(b -> b.cell().y()).toList();
    assertThat(ys).containsExactly(v.rows().get(2).y(), v.rows().get(4).y(), v.rows().get(7).y());
  }

  @Example
  void pressingATestsButtonRunsItWithMavenInItsModuleAndKeepsItAsTheLastTask() {
    var app = pad();
    var cell = editor(app).gutterView().buttons().get(1).cell();
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    assertThat(port.launches).hasSize(1);
    assertThat(port.launches.getFirst().command().getLast())
        .isEqualTo(
            "mvn -q -pl core -am test '-Dtest=MathTest#adds'"
                + " -Dsurefire.failIfNoSpecifiedTests=false");
    assertThat(port.launches.getFirst().directory()).isEqualTo(root);
    assertThat(app.state().terminals().last().map(Tasks.Task::name)).contains("Test adds");
    assertThat(app.state().terminals().open()).isTrue();
  }

  @Example
  void whileItsRunRunsTheButtonStopsItAndComesBackWhenItEnds() {
    var app = pad();
    var cell = editor(app).gutterView().buttons().get(1).cell();
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    int task = app.state().terminals().active();
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    assertThat(port.launches).hasSize(1);
    assertThat(port.stopped).containsExactly(Terminals.Tab.pid(task));
    port.emit(
        Terminals.Tab.pid(task),
        new ProcessEvent.Ended(Terminals.Tab.pid(task), new Exit.Killed(15)));
    app.settle();
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    assertThat(port.launches).hasSize(2);
  }

  @Example
  void theSettingTakesTheButtonsAway() {
    var app = pad();
    app.send(new Settings.Set(Runnables.SETTING, "false")).settle();
    assertThat(editor(app).gutterView().buttons()).isEmpty();
  }

  @Example
  void aTestWithNoBuildSaysSoAndRunsNothing() throws IOException {
    Files.delete(root.resolve("core/pom.xml"));
    Files.delete(root.resolve("pom.xml"));
    var app = pad();
    app.send(new Runnables.Run(test, Runnables.find("Java", Files.readString(test)).get(1)))
        .settle();
    assertThat(port.launches).isEmpty();
    assertThat(app.dump()).contains("Lotuspad cannot tell how to run this");
  }
}
