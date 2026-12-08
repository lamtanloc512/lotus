package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import lotus.pad.lsp.HttpTransport;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.Managed;
import lotus.pad.lsp.ManagedServers;
import lotus.pad.lsp.ServerSources;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The built-in servers, really downloaded and started: for each of Java, Scala and Kotlin, a home
 * with nothing in it and no search path (so nothing on this machine can serve), the managed server
 * is fetched from its publisher, started with the Java this test runs on, answers {@code
 * initialize}, and gives the definition of a name in a tiny file. Prints sizes and times.
 *
 * <p>Opt-in: {@code -Dlotus.realDownloads=true} (it downloads about 450 MB and starts three
 * servers, minutes in all). {@code -Dlotus.realHome=/tmp/lsp-home} keeps the installs between runs,
 * so only the first run downloads; {@code -Dlotus.realJava=/path/to/bin/java} runs the Java servers
 * on that Java instead (a JRE, as the packaged app has).
 */
@Tag("real-server")
class RealServersTest {

  private static Path home() throws IOException {
    var kept = System.getProperty("lotus.realHome");
    return kept == null
        ? Files.createTempDirectory("real-home").toRealPath()
        : Files.createDirectories(Path.of(kept));
  }

  private static long size(Path dir) throws IOException {
    try (var walk = Files.walk(dir)) {
      return walk.filter(Files::isRegularFile).mapToLong(p -> p.toFile().length()).sum();
    }
  }

  private static Lsp.Pos at(String text, String word, int n) {
    int from = -1;
    for (int i = 0; i <= n; i++) {
      from = text.indexOf(word, from + 1);
    }
    return Lsp.pos(text, from);
  }

  private void run(
      String id, String fileName, String text, String word, int use, int declared, long minutes)
      throws Exception {
    assumeTrue(
        Boolean.getBoolean("lotus.realDownloads"),
        "real downloads are off: -Dlotus.realDownloads=true");
    var home = home();
    var root = Files.createTempDirectory("real-" + id).toRealPath();
    var file = root.resolve(fileName);
    Files.writeString(file, text);
    var jvm = System.getProperty("lotus.realJava");
    var clients =
        jvm == null
            ? new LspClients(List.of(), home)
            : new LspClients(
                List.of(),
                home,
                new ManagedServers(
                    home,
                    new HttpTransport(),
                    ManagedServers.Runner.system(),
                    ServerSources.Target.current(),
                    Path.of(jvm)));
    try {
      if (clients.servers().scan().entries().get(id).managed().isEmpty()) {
        assertThat(clients.language(file)).as("nothing on the search path serves it").isEmpty();
        var missing = clients.missing(file).orElseThrow();
        assertThat(missing.auto()).as("built in: fetched by itself").isTrue();
      }
      long t0 = System.nanoTime();
      var last = new int[] {-1};
      var phase = new Managed.Phase[1];
      var version =
          clients.install(
              id,
              p -> {
                if (p.phase() != phase[0] || p.percent() / 10 != last[0] / 10 && p.percent() >= 0) {
                  phase[0] = p.phase();
                  last[0] = p.percent();
                  System.out.printf(
                      "[%s] %s %s%n", id, p.phase(), p.percent() < 0 ? "" : p.percent() + "%");
                }
              });
      double fetched = (System.nanoTime() - t0) / 1e9;
      var dir = home.resolve(".lotuspad/servers").resolve(id).resolve(version);
      System.out.printf(
          "[%s] installed %s in %.1f s, %.1f MB on disk%n", id, version, fetched, size(dir) / 1e6);
      assertThat(clients.language(file)).contains(id);
      var command = clients.command(LspClients.spec(file).orElseThrow()).orElseThrow();
      System.out.println(
          "["
              + id
              + "] command: "
              + command.subList(0, Math.min(3, command.size()))
              + " … ("
              + command.size()
              + " words)");

      long t1 = System.nanoTime();
      clients.open(root, file, text, 1);
      System.out.printf("[%s] initialize answered in %.1f s%n", id, (System.nanoTime() - t1) / 1e9);
      long until = System.nanoTime() + Duration.ofMinutes(minutes).toNanos();
      List<Lsp.Location> found = List.of();
      while (System.nanoTime() < until && found.isEmpty()) {
        try {
          found = clients.definition(file, at(text, word, use));
        } catch (TimeoutException | ExecutionException e) {
          found = List.of();
        }
        if (found.isEmpty()) {
          Thread.sleep(2000);
        }
      }
      System.out.printf(
          "[%s] definition after %.1f s: %s%n", id, (System.nanoTime() - t1) / 1e9, found);
      assertThat(found).as("definition of " + word).isNotEmpty();
      assertThat(found.getFirst().file()).isEqualTo(file);
      assertThat(found.getFirst().span().start().line()).isEqualTo(at(text, word, declared).line());
    } finally {
      clients.close();
    }
  }

  @Test
  void javaIsFetchedAndServes() throws Exception {
    var text =
        "public class Main {\n"
            + "    static int one() { return 1; }\n"
            + "    int two() { return one() + 1; }\n"
            + "}\n";
    run("java", "Main.java", text, "one", 1, 0, 4);
  }

  @Test
  void scalaIsFetchedAndServes() throws Exception {
    var text = "object Main {\n  def one: Int = 1\n  def two: Int = one + 1\n}\n";
    run("scala", "Main.scala", text, "one", 1, 0, 8);
  }

  @Test
  void kotlinIsFetchedAndServes() throws Exception {
    var text = "fun one(): Int = 1\n\nfun two(): Int = one() + 1\n";
    run("kotlin", "Main.kt", text, "one", 1, 0, 8);
  }

  /**
   * A managed binary (rust-analyzer, clangd) is fetched, checked, unpacked and runs: it says its
   * version.
   */
  private void binary(String id, String file) throws Exception {
    assumeTrue(
        Boolean.getBoolean("lotus.realDownloads"),
        "real downloads are off: -Dlotus.realDownloads=true");
    var home = home();
    var clients = new LspClients(List.of(), home);
    long t0 = System.nanoTime();
    var version = clients.install(id, p -> {});
    var dir = home.resolve(".lotuspad/servers").resolve(id).resolve(version);
    System.out.printf(
        "[%s] installed %s in %.1f s, %.1f MB on disk%n",
        id, version, (System.nanoTime() - t0) / 1e9, size(dir) / 1e6);
    var command =
        new ArrayList<>(
            clients.command(LspClients.spec(Path.of(file)).orElseThrow()).orElseThrow());
    command.add("--version");
    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
    var said = new String(process.getInputStream().readAllBytes()).strip();
    assertThat(process.waitFor()).as(said).isZero();
    System.out.println("[" + id + "] " + said.lines().findFirst().orElse(""));
    assertThat(said).isNotBlank();
  }

  @Test
  void rustAnalyzerIsFetchedAndRuns() throws Exception {
    binary("rust", "lib.rs");
  }

  @Test
  void clangdIsFetchedAndRuns() throws Exception {
    binary("c", "main.c");
  }
}
