package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Loop;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.process.Exit;
import lotus.studio.application.Inbox;
import lotus.studio.application.terminal.StopTerminal;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.terminal.TermStatus;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.terminal.Consoles;
import lotus.studio.infrastructure.terminal.TerminalStopper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The terminal panel and the task runner end to end, on real pseudo-terminals and the beans the
 * container finds: ⌃` opens the panel on the user's shell; Run Task (⇧⌘R) lists a Makefile's
 * targets and runs the one chosen in the open folder, its output and how it ended on the tab's
 * screen; closing a tab whose program runs ends the program.
 *
 * <p>The headless host runs commands on its own thread and a terminal's run lasts as long as its
 * program, so a shell that never ends is opened on a worker thread and ended through the stop
 * performer, and closing a running tab is driven on a background loop, as a window drives it.
 */
@QuarkusTest
class StudioTerminalTest {

  private static final Duration WAIT = Duration.ofSeconds(30);

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject Consoles consoles;
  @Inject TerminalStopper stopper;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "no /bin/sh");
    delete(folder.root());
    project = Files.createTempDirectory("studio-terminal").toRealPath();
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    if (project != null) {
      delete(project);
    }
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static boolean await(BooleanSupplier done) throws InterruptedException {
    var deadline = Instant.now().plus(WAIT);
    while (!done.getAsBoolean() && Instant.now().isBefore(deadline)) {
      Thread.sleep(50);
    }
    return done.getAsBoolean();
  }

  private static boolean onPath(String program) {
    var path = Optional.ofNullable(System.getenv("PATH")).orElse("");
    for (var dir : path.split(File.pathSeparator)) {
      if (!dir.isEmpty() && Files.isExecutable(Path.of(dir, program))) {
        return true;
      }
    }
    return false;
  }

  @Test
  void ctrlBackquoteOpensThePanelOnTheUsersShell() throws Exception {
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle();
    assertThat(app.state().terminals().open()).isFalse();
    var shell = CompletableFuture.runAsync(() -> app.key("ctrl-backquote").settle());
    var seen = new ArrayList<Message>();
    assertThat(
            await(() -> {
              seen.addAll(inbox.drain());
              return seen.stream().anyMatch(m -> m instanceof TerminalMessage.Started);
            }))
        .isTrue();
    var started =
        seen.stream()
            .filter(m -> m instanceof TerminalMessage.Started)
            .map(TerminalMessage.Started.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(consoles.running()).isEqualTo(1);
    assertThat(shell).isNotDone();

    stopper.perform(new StopTerminal(started.id()));
    shell.get(WAIT.toSeconds(), TimeUnit.SECONDS);
    seen.addAll(inbox.drain());
    for (var m : seen) {
      app.send(m);
    }
    app.settle();

    var panel = app.state().terminals();
    assertThat(panel.open()).isTrue();
    var tab = panel.shown().orElseThrow();
    assertThat(tab.id()).isEqualTo(started.id());
    assertThat(tab.shell()).isTrue();
    assertThat(tab.title()).isEqualTo(TerminalRules.name(started.program()));
    assertThat(tab.status()).isInstanceOf(TermStatus.Ended.class);
    assertThat(consoles.running()).isZero();
    assertThat(app.dump()).contains(tab.title());
  }

  @Test
  void runTaskRunsAMakeTargetInTheOpenFolderAndShowsItsOutput() throws Exception {
    assumeTrue(onPath("make"), "no make on the PATH");
    Files.writeString(
        project.resolve("Makefile"),
        ".PHONY: e2e other\ne2e:\n\t@echo studio-e2e\n\t@test -f Makefile\nother:\n\t@false\n");
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle();
    inbox.drain();

    app.key("mod-shift-r").settle();
    assertThat(app.state().tasks().picker()).isPresent();
    assertThat(app.dump()).contains("make: e2e").contains("make: other");
    app.type("e2e").settle().key("enter").settle();

    assertThat(app.state().tasks().picker()).isEmpty();
    assertThat(app.state().tasks().last().orElseThrow().name()).isEqualTo("make: e2e");
    var deadline = Instant.now().plus(WAIT);
    while (!screen(app).contains("Process finished") && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(50);
    }
    var tab = app.state().terminals().shown().orElseThrow();
    assertThat(tab.title()).isEqualTo("make: e2e");
    assertThat(tab.folder()).contains(project);
    assertThat(tab.status()).isEqualTo(new TermStatus.Ended(new Exit.Exited(0)));
    assertThat(screen(app))
        .contains("$ make e2e")
        .contains("studio-e2e")
        .contains("Process finished with exit code 0");
    assertThat(app.dump()).contains("studio-e2e");
    assertThat(consoles.running()).isZero();
  }

  private static String screen(Headless<Studio, Message> app) {
    return app.state().terminals().shown().map(t -> t.term().screen().transcript()).orElse("");
  }

  @Test
  void closingATabWhoseProgramRunsEndsTheProgram() throws Exception {
    try (var loop =
        Loop.background(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), () -> {})) {
      loop.send(new TerminalMessage.Run("sleep", "sleep 60"));
      assertThat(drive(loop, () -> consoles.running() == 1 && tabs(loop).size() == 1)).isTrue();
      var tab = tabs(loop).getFirst();
      assertThat(tab.running()).isTrue();
      assertThat(loop.state().terminals().open()).isTrue();

      loop.send(new TerminalMessage.Close(tab.id()));
      assertThat(drive(loop, () -> consoles.running() == 0)).isTrue();
      assertThat(tabs(loop)).isEmpty();
      assertThat(loop.state().terminals().open()).isFalse();
    }
  }

  private static List<TermTab> tabs(Loop<Studio, Message> loop) {
    return loop.state().terminals().tabs();
  }

  /** Frames {@code loop}, fed from the inbox, until {@code done} holds, or a while. */
  private boolean drive(Loop<Studio, Message> loop, BooleanSupplier done)
      throws InterruptedException {
    var deadline = Instant.now().plus(WAIT);
    while (!done.getAsBoolean() && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        loop.send(m);
      }
      loop.frame();
      Thread.sleep(20);
    }
    return done.getAsBoolean();
  }
}
