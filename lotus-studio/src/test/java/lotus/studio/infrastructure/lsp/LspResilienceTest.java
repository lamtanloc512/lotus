package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.domain.lsp.Trust;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The client against servers that misbehave as real ones do, each a process of its own ({@link
 * ScriptedServer}): one that never answers a hover, one that dies, one that keeps dying, one that
 * loads its project as jdtls does, and one that starts a child process.
 */
class LspResilienceTest {

  private static final LspPolicy.Restarts QUICK =
      new LspPolicy.Restarts(
          List.of(Duration.ofMillis(10), Duration.ofMillis(10), Duration.ofMillis(10)),
          Duration.ofMinutes(2));

  private Path home;
  private Path root;
  private Path log;
  private LspClients clients;
  private final List<Lsp.Status> statuses = new CopyOnWriteArrayList<>();
  private Thread listener;
  private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

  @BeforeEach
  void folders() throws Exception {
    assumeFalse(Platform.current() == Platform.WINDOWS, "the child process is sleep(1)");
    home = Files.createTempDirectory("lsp-home").toRealPath();
    root = Files.createTempDirectory("lsp-root").toRealPath();
    log = home.resolve("server.log");
  }

  @AfterEach
  void clean() throws Exception {
    if (listener != null) {
      listener.interrupt();
    }
    if (clients != null) {
      clients.close();
    }
    pool.shutdownNow();
    for (var dir : new Path[] {home, root}) {
      if (dir == null) {
        continue;
      }
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * Clients whose server for {@code language} is the scripted one with {@code flags}, listened to.
   */
  private LspClients clients(String language, String... flags) throws Exception {
    var json = new Gson().toJson(ScriptedServer.command(log, flags));
    Files.createDirectories(home.resolve(".lotus-studio"));
    Files.writeString(
        home.resolve(".lotus-studio").resolve(ServerConfig.FILE),
        "{\"languageServers\": {\"" + language + "\": {\"command\": " + json + "}}}");
    clients = new LspClients(List.of(Path.of("/usr/bin")), home).restarts(QUICK);
    listener =
        Thread.ofVirtual()
            .start(() -> {
              try {
                clients.events(e -> {
                  if (e instanceof Lsp.Status s) {
                    statuses.add(s);
                  }
                });
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
    return clients;
  }

  private Path file(String name, String text) throws Exception {
    var file = root.resolve(name);
    Files.writeString(file, text);
    return file;
  }

  private long said(String line) {
    return ScriptedServer.lines(log).stream().filter(line::equals).count();
  }

  private long saidStarting(String prefix) {
    return ScriptedServer.lines(log).stream().filter(l -> l.startsWith(prefix)).count();
  }

  private static void await(String what, BooleanSupplier done) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    while (!done.getAsBoolean()) {
      if (System.nanoTime() > until) {
        throw new AssertionError("waited 20 s for " + what);
      }
      Thread.sleep(10);
    }
  }

  @Test
  void aHoverTheServerNeverAnswersIsCancelledByTheNextOneAndNothingPilesUp() throws Exception {
    var file = file("main.py", "import os\nos.path\n");
    clients("python", "hang-hover").budgets(Duration.ofSeconds(30), Duration.ofSeconds(30));
    clients.open(root, file, "import os\nos.path\n", 1);
    var most = new AtomicInteger();
    var watching =
        Thread.ofVirtual()
            .start(() -> {
              while (!Thread.currentThread().isInterrupted()) {
                most.accumulateAndGet(clients.inFlight(), Math::max);
                Thread.onSpinWait();
              }
            });
    var asked = new ArrayList<Future<Optional<String>>>();
    for (int i = 1; i <= 10; i++) {
      asked.add(pool.submit(() -> clients.hover(file, new Lsp.Pos(1, 4))));
      int n = i;
      await("hover " + n + " to reach the server", () -> said("hover") == n);
      await("hover " + n + " to be the one in flight", () -> clients.inFlight() == 1);
    }
    await("nine hovers cancelled at the server", () -> said("cancelled hover") == 9);
    watching.interrupt();
    assertThat(most.get()).as("questions in flight at once").isEqualTo(1);
    for (var superseded : asked.subList(0, 9)) {
      assertThatThrownBy(superseded::get)
          .isInstanceOf(ExecutionException.class)
          .cause()
          .isInstanceOf(CancellationException.class)
          .hasMessage(LspPolicy.CANCELLED);
    }
    assertThat(asked.getLast().isDone()).as("the newest hover still waits").isFalse();
  }

  @Test
  void aServerThatDiesIsToldOnceStartedAgainAndGivenItsFilesAgain() throws Exception {
    var file = file("main.py", "import os\n");
    clients("python", "die-on-hover");
    clients.open(root, file, "import os\n", 1);
    var dying = pool.submit(() -> clients.hover(file, new Lsp.Pos(0, 8)));
    assertThatThrownBy(() -> dying.get(20, TimeUnit.SECONDS)).cause().hasMessage("java stopped");
    await("the server to start again", () -> said("initialize") == 2);
    await("the file to be opened again", () -> saidStarting("didOpen ") == 2);
    await(
        "the server to be ready again", () -> statuses.getLast().state() == Lsp.ServerState.READY);
    assertThat(statuses)
        .filteredOn(s -> s.state() == Lsp.ServerState.FAILED)
        .extracting(Lsp.Status::text)
        .containsExactly("python server failed: java stopped (exit code 3); starting it again");
    assertThat(clients.hover(file, new Lsp.Pos(0, 8))).contains("a name");
  }

  @Test
  void aServerThatKeepsDyingIsStartedAgainThreeTimesThenLeftStopped() throws Exception {
    var file = file("main.py", "import os\n");
    clients("python", "die-at-start");
    clients.open(root, file, "import os\n", 1);
    await(
        "the server to be left stopped",
        () ->
            !statuses.isEmpty()
                && statuses
                    .getLast()
                    .text()
                    .equals("java stopped 4 times: restart the language servers to try again"));
    assertThat(said("initialize")).isEqualTo(4);
    assertThat(statuses)
        .extracting(Lsp.Status::text)
        .filteredOn(t -> !t.startsWith("Starting ") && !t.endsWith(" ready"))
        .containsExactly(
            "python server failed: java stopped (exit code 4); starting it again",
            "Restarting java (2)\u2026",
            "Restarting java (3)\u2026",
            "java stopped 4 times: restart the language servers to try again");
    assertThat(statuses).filteredOn(s -> s.text().contains("failed")).hasSize(1);
    assertThat(clients.hover(file, new Lsp.Pos(0, 8)))
        .as("a passive question: no answer, no error")
        .isEmpty();
    assertThatThrownBy(() -> clients.definition(file, new Lsp.Pos(0, 8)))
        .hasMessage("java stopped 4 times: restart the language servers to try again");
    clients.change(root, file, Rope.of("import sys\n"), 2);
    Thread.sleep(200);
    assertThat(said("initialize")).as("an edit does not start it again").isEqualTo(4);

    clients.restart();
    clients.open(root, file, "import sys\n", 3);
    assertThat(said("initialize")).as("a restart by hand does").isEqualTo(5);
  }

  @Test
  void jdtlsLoadingItsProjectShowsInTheStatusAndAQuestionMeanwhileSaysSo() throws Exception {
    var unsupported = new AtomicInteger();
    var logger = Logger.getLogger("org.eclipse.lsp4j.jsonrpc.services.GenericEndpoint");
    var handler =
        new Handler() {
          @Override
          public void publish(LogRecord r) {
            if (String.valueOf(r.getMessage()).startsWith("Unsupported notification")) {
              unsupported.incrementAndGet();
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    logger.addHandler(handler);
    try {
      var text = "class Main { Main other; }\n";
      var file = file("Main.java", text);
      clients("java", "status", "hang-references")
          .budgets(Duration.ofSeconds(5), Duration.ofMillis(300));
      clients.open(root, file, text, 1);
      await(
          "the import to show",
          () ->
              statuses.stream()
                  .anyMatch(s -> s.text().equals("java: 45% Importing Maven project(s)")));
      assertThat(statuses.getLast().state()).isEqualTo(Lsp.ServerState.LOADING);
      assertThat(statuses).noneMatch(s -> s.state() == Lsp.ServerState.READY);
      var at = new Lsp.Pos(0, 14);
      assertThatThrownBy(() -> clients.references(file, at))
          .hasMessage("java is still loading the project");

      Files.createFile(Path.of(log + ".go"));
      await("the service to be ready", () -> statuses.getLast().text().equals("java ready"));
      assertThatThrownBy(() -> clients.references(file, at))
          .hasMessage("java did not answer in 1 s");
      await("both questions cancelled at the server", () -> said("cancelled references") == 2);
      assertThat(unsupported.get()).as("notifications LSP4J did not know").isZero();
    } finally {
      logger.removeHandler(handler);
    }
  }

  @Test
  void aQuestionGoesToTheServerOfTheFoldersItsFileWasOpenedIn() throws Exception {
    var other = Files.createTempDirectory(home, "other").toRealPath();
    var otherLog = home.resolve("other.log");
    Files.createDirectories(other.resolve(".lotuspad"));
    var settings = other.resolve(".lotuspad").resolve(ServerConfig.FILE);
    Files.writeString(
        settings,
        "{\"languageServers\": {\"python\": "
            + "{\"command\": "
            + new Gson().toJson(ScriptedServer.command(otherLog))
            + "}}}");
    TrustFile.grant(
        home.resolve(".lotus-studio"),
        List.of(Trust.Source.of(settings, Files.readString(settings))));
    var here = file("main.py", "import os\n");
    var there = other.resolve("lib.py");
    Files.writeString(there, "import sys\n");
    clients("python");
    clients.open(root, here, "import os\n", 1);
    clients.open(other, there, "import sys\n", 2);
    for (int i = 0; i < 4; i++) {
      clients.hover(here, new Lsp.Pos(0, 8));
      clients.hover(there, new Lsp.Pos(0, 8));
    }
    assertThat(said("hover")).as("asked of the first folder's server").isEqualTo(4);
    assertThat(ScriptedServer.lines(otherLog).stream().filter("hover"::equals).count())
        .as("asked of the other folder's server")
        .isEqualTo(4);
  }

  @Test
  void closingEndsTheServerAndTheProcessesItStarted() throws Exception {
    var file = file("main.py", "import os\n");
    clients("python", "child");
    clients.open(root, file, "import os\n", 1);
    await("the child to start", () -> saidStarting("child ") == 1);
    long pid =
        Long.parseLong(
            ScriptedServer.lines(log).stream()
                .filter(l -> l.startsWith("child "))
                .findFirst()
                .orElseThrow()
                .substring("child ".length()));
    var child = ProcessHandle.of(pid).orElseThrow();
    assertThat(child.isAlive()).isTrue();
    clients.close();
    await("the child to end", () -> !child.isAlive());
    assertThat(statuses)
        .noneMatch(s -> s.text().contains("failed")); // stopped on purpose: no crash
  }
}
