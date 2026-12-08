package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.vt.Screen;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.files.Disk;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessEvent;
import lotus.render.SkiaText;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * Lotuspad used for a long while keeps what it shows and a bounded amount besides: files opened and
 * closed, a long session streamed and deleted, and a terminal that printed a lot leave the heap
 * where it was, and every cache stays inside its bounds. Frames are drawn as the host draws them
 * ({@link FrameBench.Rig}, with Skia's text). The heap is read after collecting garbage. {@code
 * -Dlotus.soak.long=true} runs ten times as long and prints the heap.
 */
class SoakTest {

  private static final boolean LONG = Boolean.getBoolean("lotus.soak.long");
  private static final int SCALE = LONG ? 10 : 1;
  private static final SkiaText SKIA = SkiaText.of(Theme.light().fonts().sans());

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  /** The heap in use after collecting garbage, in bytes. */
  static long heap() {
    var memory = ManagementFactory.getMemoryMXBean();
    long used = Long.MAX_VALUE;
    for (int i = 0; i < 5; i++) {
      System.gc();
      try {
        Thread.sleep(20);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      used = Math.min(used, memory.getHeapMemoryUsage().getUsed());
    }
    return used;
  }

  private static void say(String what, long before, long after) {
    System.out.printf(
        Locale.ROOT, "soak: %s: heap %.1f MB -> %.1f MB%n", what, before / 1e6, after / 1e6);
  }

  private static int drawn;

  /** {@code n} frames, every fourth one painted. */
  private static void frames(FrameBench.Rig rig, int n) {
    for (int i = 0; i < n; i++) {
      rig.now += 1.0 / 60;
      rig.paint = drawn++ % 4 == 0;
      rig.frame();
    }
  }

  @Example
  void filesOpenedEditedAndClosedLeaveNothingBehind() throws Exception {
    var root = Files.createTempDirectory("soak-files");
    var files = new ArrayList<Path>();
    for (int f = 0; f < 50; f++) {
      files.add(Files.writeString(root.resolve("File" + f + ".java"), FrameBench.java(3000 + f)));
    }
    var rig =
        FrameBench.Rig.start(
            root, Theme.light(), SKIA, h -> h.send(new Harness.ShowView(Harness.View.EDITOR)));
    frames(rig, 5);
    long start = 0;
    int rounds = 500 * SCALE;
    for (int i = 0; i < rounds; i++) {
      if (i == 50) {
        start = heap(); // the caches have their working set
      }
      var file = files.get(i % files.size());
      rig.queue.add(new Pad.Opened(file, Result.ok(Disk.read(file)), true));
      frames(rig, 2);
      rig.feed(Interaction.TextInput.of("x"));
      frames(rig, 1);
      rig.queue.add(new Pad.CloseActive());
      frames(rig, 1);
      var asked = (Unsaved.Ask) rig.state.harness().dialog().orElseThrow();
      rig.queue.add(new Unsaved.Discard(asked.docs())); // Don't Save
      frames(rig, 1);
    }
    frames(rig, 5);
    long end = heap();
    say(rounds + " files", start, end);
    assertThat(rig.state.docs()).as("tabs left open").isEmpty();
    assertThat(rig.input.areas().size())
        .as("editor areas kept")
        .isLessThanOrEqualTo(Interaction.AREAS);
    assertThat(end - start).as("heap grown by opening and closing files").isLessThan(48L << 20);
  }

  /** Sessions streamed then deleted, one after another: what each leaves behind does not add up. */
  @Example
  void longSessionsStreamedThenDeletedLeaveNothingBehind() throws Exception {
    var root = Files.createTempDirectory("soak-session");
    var rig = FrameBench.Rig.start(root, Theme.light(), SKIA, h -> {});
    frames(rig, 5);
    long start = heap();
    long first = 0;
    int items = LONG ? 2000 : 1000;
    for (int round = 0; round < SCALE + 1; round++) {
      stream(rig, items, round);
      int shown = rig.state.harness().session().items().size();
      long streamed = heap();
      say(items + " items streamed (" + shown + " in the session)", start, streamed);
      assertThat(shown).as("items in the session").isGreaterThanOrEqualTo(items / 4 * 3);
      rig.queue.add(new Menus.DeleteSession(rig.state.harness().current()));
      frames(rig, 10);
      long end = heap();
      say("the session deleted", streamed, end);
      assertThat(rig.state.harness().sessions())
          .as("sessions left")
          .allMatch(s -> s.items().size() < 10);
      if (round == 0) {
        first = end;
      }
    }
    long end = heap();
    assertThat(first - start)
        .as("heap kept by the caches after a session went")
        .isLessThan(64L << 20);
    assertThat(end - first).as("heap kept after more sessions went").isLessThan(16L << 20);
  }

  /**
   * {@code items} items streamed into the shown session, four a frame: replies, commands and edits.
   */
  private static void stream(FrameBench.Rig rig, int items, int round) {
    var output = FrameBench.lines("[INFO] round " + round + " ", 400);
    for (int i = 0; i < items; i += 4) {
      var events =
          List.<AgentEvent>of(
              new AgentEvent.Text(
                  "a" + i, "Reply " + i + " looks at `Step" + i + "`:\n\n- one\n- two\n\n"),
              new AgentEvent.Text("a" + i, "```java\nint x" + i + " = " + round + ";\n```\n"),
              new AgentEvent.ToolCall(
                  "c" + i, "execute", "{\"command\":\"mvn test -q -pl m" + i + "\"}", ""),
              new AgentEvent.ToolResult("c" + i, output + i, AgentEvent.Outcome.DONE),
              new AgentEvent.ToolCall(
                  "e" + i,
                  "edit_file",
                  "{\"path\":\"src/S"
                      + i
                      + ".java\",\"old_string\":\"a\","
                      + "\"new_string\":\"b"
                      + i
                      + "\"}",
                  "src/S" + i + ".java"),
              new AgentEvent.ToolResult("e" + i, "Edited", AgentEvent.Outcome.DONE));
      for (var event : events) {
        rig.queue.add(new Harness.Event(rig.state.harness().session().id(), event));
      }
      frames(rig, 1);
    }
  }

  @Example
  void aTerminalThatPrintsALotKeepsItsScrollback() throws Exception {
    var root = Files.createTempDirectory("soak-terminal");
    var port = new TerminalsTest.Recorded();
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
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    app.key("ctrl-backquote").settle();
    int id = app.state().terminals().shown().orElseThrow().id();
    var chunk = new StringBuilder();
    for (int l = 0; l < 200; l++) {
      chunk
          .append("\u001b[32mline ")
          .append(l)
          .append("\u001b[0m ")
          .append("y".repeat(60))
          .append("\r\n");
    }
    var bytes = chunk.toString().getBytes(StandardCharsets.UTF_8);
    long start = 0;
    int chunks = 500 * SCALE;
    for (int i = 0; i < chunks; i++) {
      if (i == 20) {
        start = heap();
      }
      app.send(new Terminals.Event(id, new ProcessEvent.Output(Terminals.Tab.pid(id), bytes)));
      if (i % 10 == 0) {
        app.settle();
      }
    }
    app.settle();
    long end = heap();
    say(chunks * 200 + " terminal lines", start, end);
    var screen = app.state().terminals().shown().orElseThrow().term().screen();
    assertThat(screen.scrollbackSize())
        .as("scrollback rows")
        .isLessThanOrEqualTo(Screen.DEFAULT_SCROLLBACK);
    assertThat(end - start).as("heap grown by printing").isLessThan(16L << 20);
  }
}
