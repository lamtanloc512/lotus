package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.Exit;
import lotus.process.ProcessEvent;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The task runner: tasks found in a project's build files, and run in a terminal tab. */
class TasksTest {

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars(':', '-', '_', ' ', '\'')
        .ofMinLength(1)
        .ofMaxLength(12)
        .list()
        .ofMaxSize(8)
        .uniqueElements();
  }

  @Provide
  Arbitrary<List<String>> targets() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars('-', '_', '/')
        .ofMinLength(1)
        .ofMaxLength(10)
        .filter(s -> Character.isLetter(s.charAt(0)))
        .list()
        .ofMaxSize(8)
        .uniqueElements();
  }

  private static String json(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  /** Law: every script in package.json is a task, in order, whose line runs that script. */
  @Property
  void everyScriptIsATask(@ForAll("names") List<String> scripts) {
    var body =
        scripts.stream()
            .map(n -> json(n) + ": " + json("echo " + n))
            .collect(Collectors.joining(", "));
    var found =
        Tasks.find(Map.of("package.json", "{\"name\": \"x\", \"scripts\": {" + body + "}}"));
    assertThat(found)
        .extracting(Tasks.Task::name)
        .containsExactlyElementsOf(scripts.stream().map(n -> "npm: " + n).toList());
    for (int i = 0; i < scripts.size(); i++) {
      assertThat(found.get(i).line()).isEqualTo("npm run " + Tasks.quote(scripts.get(i)));
    }
  }

  /** Law: a quoted word reads back as itself in a POSIX shell's single-quote rules. */
  @Property
  void aQuotedWordReadsBack(@ForAll String word) {
    assertThat(unquote(Tasks.quote(word))).isEqualTo(word);
  }

  private static String unquote(String w) {
    var out = new StringBuilder();
    boolean in = false;
    for (int i = 0; i < w.length(); i++) {
      char c = w.charAt(i);
      if (c == '\'') {
        in = !in;
      } else if (!in && c == '\\') {
        out.append(w.charAt(++i));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /**
   * Law: the targets a makefile's rules name read back in order, with assignments and recipes
   * around them.
   */
  @Property
  void makeTargetsReadBack(@ForAll("targets") List<String> targets) {
    var file =
        new StringBuilder("CC := cc\nFLAGS = -a:b\n.PHONY: ")
            .append(String.join(" ", targets))
            .append('\n');
    for (var t : targets) {
      file.append(t).append(": deps\n\t$(CC) -o ").append(t).append(":x\n\n");
    }
    file.append("%.o: %.c\n\tcc -c $<\n$(OUT): x\n");
    assertThat(Tasks.targets(file.toString())).containsExactlyElementsOf(targets);
  }

  @Example
  void eachBuildToolGivesItsTasksAndTheTestOne() {
    var maven = Tasks.find(Map.of("pom.xml", "", "mvnw", ""));
    assertThat(maven).extracting(Tasks.Task::line).contains("./mvnw verify", "./mvnw test");
    assertThat(Tasks.tests(maven).map(Tasks.Task::line)).contains("./mvnw test");
    var pnpm =
        Tasks.find(
            Map.of(
                "package.json",
                "{\"scripts\":{\"build\":\"tsc\",\"test\":\"vitest\"}}",
                "pnpm-lock.yaml",
                ""));
    assertThat(Tasks.tests(pnpm).map(Tasks.Task::line)).contains("pnpm run test");
    var make = Tasks.find(Map.of("Makefile", "all: a b\ncheck:: all\n"));
    assertThat(make).extracting(Tasks.Task::name).containsExactly("make: all", "make: check");
    assertThat(Tasks.tests(make).map(Tasks.Task::name)).contains("make: check");
    assertThat(Tasks.tests(Tasks.find(Map.of("go.mod", "module x"))))
        .map(Tasks.Task::line)
        .contains("go test ./...");
    assertThat(Tasks.tests(Tasks.find(Map.of("Cargo.toml", ""))))
        .map(Tasks.Task::line)
        .contains("cargo test");
    assertThat(Tasks.find(Map.of("package.json", "not json"))).isEmpty();
    assertThat(Tasks.matching(maven, "mvn ver"))
        .extracting(Tasks.Task::name)
        .containsExactly("mvn: verify");
    assertThat(Tasks.command("make test", Map.of("SHELL", "/bin/fish"), Platform.LINUX))
        .containsExactly("/bin/fish", "-lc", "make test");
    assertThat(Tasks.command("make test", Map.of(), Platform.WINDOWS))
        .containsExactly("cmd.exe", "/c", "make test");
  }

  // ---- in the app -------------------------------------------------------------------------------

  private Path root;
  private TerminalsTest.Recorded port;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("tasks");
    port = new TerminalsTest.Recorded();
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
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
            Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.LINUX)
        .settle();
  }

  @Example
  void theBarListsTheTasksAndRunsTheChosenOneInATab() throws IOException {
    Files.writeString(root.resolve("Makefile"), "build:\n\tcc\ntest: build\n\t./t\n");
    var app = pad();
    app.send(new Tasks.Show()).settle();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.TASKS);
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.dump()).contains("make: build", "make: test");
    app.type("tes").settle();
    app.key("enter").settle();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    assertThat(port.launches).hasSize(1);
    assertThat(port.launches.getFirst().command()).endsWith("-lc", "make test");
    assertThat(port.launches.getFirst().directory()).isEqualTo(root.toAbsolutePath().normalize());
    var s = app.state().terminals();
    assertThat(s.open()).isTrue();
    assertThat(s.shown().orElseThrow().title()).isEqualTo("make: test");
    assertThat(s.last().map(Tasks.Task::name)).contains("make: test");
    app.send(new Tasks.RerunLast()).settle();
    assertThat(port.launches).hasSize(2);
    assertThat(app.state().terminals().tabs()).hasSize(2);
  }

  @Example
  void aBackgroundTaskKeepsThePanelAndItsSelectionAndCollectsOutput() throws IOException {
    Files.writeString(root.resolve("Makefile"), "build:\n\tcc\ntest: build\n\t./t\n");
    var app = pad();
    app.send(new Tasks.Show())
        .settle()
        .type("build")
        .settle()
        .press("Run Task in Background")
        .settle();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    assertThat(app.state().terminals().open()).isFalse();
    assertThat(port.launches.getFirst().command()).endsWith("-lc", "make build");
    assertThat(app.state().terminals().last().map(Tasks.Task::name)).contains("make: build");
    int build = app.state().terminals().tabs().getFirst().id();
    var process = Terminals.Tab.pid(build);
    port.emit(
        process,
        new ProcessEvent.Output(process, "build output\n".getBytes(StandardCharsets.UTF_8)));
    app.send(new Terminals.Toggle()).settle();
    assertThat(app.dump()).contains("build output");

    app.send(new Tasks.Show())
        .settle()
        .type("test")
        .settle()
        .press("Run Task in Background")
        .settle();
    assertThat(port.launches.getLast().command()).endsWith("-lc", "make test");
    assertThat(app.state().terminals().open()).isTrue();
    assertThat(app.state().terminals().active()).isEqualTo(build);
    assertThat(app.state().terminals().tabs()).hasSize(2);
  }

  @Example
  void runTestsFindsTheTestTaskOrSaysThereIsNone() throws IOException {
    var app = pad();
    app.send(new Tasks.RunTests()).settle();
    assertThat(port.launches).isEmpty();
    assertThat(app.dump()).contains("No tests found");
    Files.writeString(root.resolve("pom.xml"), "<project/>");
    app.send(new Tasks.RunTests()).settle();
    assertThat(port.launches).hasSize(1);
    assertThat(port.launches.getFirst().command().getLast()).isEqualTo("mvn test");
  }

  @Example
  void aTaskThatFailsIsSaidAtOnceAndOneThatEndsWellPolitely() throws IOException {
    Files.writeString(root.resolve("Makefile"), "build:\n\tcc\ntest: build\n\t./t\n");
    var app = pad();
    app.send(new Tasks.Show()).settle().type("build").settle().key("enter").settle();
    int build = app.state().terminals().tabs().getFirst().id();
    var process = Terminals.Tab.pid(build);
    port.emit(process, new ProcessEvent.Ended(process, new Exit.Exited(2)));
    app.settle();
    assertThat(app.access().dump())
        .contains("status \"make: build, exited with code 2\" live=assertive");
    app.send(new Tasks.RerunLast()).settle();
    int again = app.state().terminals().tabs().getLast().id();
    var second = Terminals.Tab.pid(again);
    port.emit(second, new ProcessEvent.Ended(second, new Exit.Exited(0)));
    app.settle();
    assertThat(app.access().dump()).contains("status \"make: build, done\" live=polite");
  }
}
