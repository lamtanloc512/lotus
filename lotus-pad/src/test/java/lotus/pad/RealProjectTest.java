package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.ServerConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The real jdtls on a real multi-module Maven project, as the owner uses it: a core file is opened,
 * the pointer rests on names every 300 ms (a hover, and every other time a command-hover's
 * definition probe, each in a thread of its own as a command runs) and Find References is asked
 * again and again, all while jdtls imports the project. It prints how long the import takes, how
 * many questions were in flight at once, how many failed and why, and what a call to {@link
 * LspClients#language} costs the UI thread. Opt-in and slow (minutes): {@code
 * -Dlotus.realProjects=true}, with the project in {@code -Dlotus.realProject} (default {@code
 * /tmp/stab-ezyfox}, a copy) and the home jdtls and Maven use in {@code -Dlotus.realHome} (default
 * {@code /tmp/stab-lsp-home}); skipped with {@code -Dlotus.skipRealServers=true}.
 */
@Tag("real-server")
class RealProjectTest {

  /** The file opened, under the project, and the type asked about: used by about 150 places. */
  private static final String FILE =
      "ezyfox-server-core/src/main/java/com/tvd12/ezyfoxserver/socket/EzyPacket.java";

  private static final String TYPE = "EzyPacket";
  private static final List<String> NAMES =
      List.of("EzyReleasable", "EzyConstant", "Object", "getData", "EzyPacket");

  @Test
  void jdtlsImportsABigProjectWhileThePointerAndFindReferencesAsk() throws Exception {
    assumeTrue(
        Boolean.getBoolean("lotus.realProjects"),
        "real projects are opt-in: -Dlotus.realProjects=true");
    assumeTrue(!Boolean.getBoolean("lotus.skipRealServers"), "real servers are skipped");
    var project = Path.of(System.getProperty("lotus.realProject", "/tmp/stab-ezyfox"));
    assumeTrue(Files.isRegularFile(project.resolve(FILE)), "no copy of the project at " + project);
    var home = Path.of(System.getProperty("lotus.realHome", "/tmp/stab-lsp-home"));
    assumeTrue(
        !home.toAbsolutePath().equals(Path.of(System.getProperty("user.home")).toAbsolutePath()),
        "the test clears jdtls's data in its home: never the user's own");
    var jdtls = Path.of("/opt/homebrew/bin/jdtls");
    assumeTrue(Files.isExecutable(jdtls), "jdtls is not installed from Homebrew");
    Files.createDirectories(home.resolve(".lotuspad"));
    Files.writeString(
        home.resolve(".lotuspad").resolve(ServerConfig.FILE),
        """
        {"languageServers": {"java": {"command": ["%s", "--jvm-arg=-Duser.home=%s"]}}}
        """
            .formatted(jdtls, home));
    scrub(home.resolve(".lotuspad").resolve("jdtls")); // a cold import, as on a first launch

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

    var root = project.toRealPath();
    var file = root.resolve(FILE);
    var text = Files.readString(file);
    long began = System.nanoTime();
    var statuses = new ArrayList<String>();
    var clients = new LspClients(LspClients.searchPath(), home);
    var listener =
        Thread.ofVirtual()
            .start(() -> {
              try {
                clients.events(e -> {
                  if (e instanceof Lsp.Status s) {
                    synchronized (statuses) {
                      statuses.add(String.format("%6.1f s  %s", seconds(began), s.text()));
                    }
                  }
                });
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
    var inFlight = new AtomicInteger();
    var mostInFlight = new AtomicInteger();
    var asked = new AtomicInteger();
    var answered = new AtomicInteger();
    var failures = new ConcurrentHashMap<String, AtomicInteger>();
    var slowest = new AtomicLong();
    var pointer = new AtomicBoolean(true);
    try {
      clients.open(root, file, text, 1);
      System.out.printf("RealProjectTest: open returned after %.1f s%n", seconds(began));
      var rests =
          Thread.ofPlatform()
              .start(() -> {
                int tick = 0;
                while (pointer.get()) {
                  var name = NAMES.get(tick % NAMES.size());
                  var at = Lsp.pos(text, text.indexOf(name) + 1);
                  passive(
                      () -> clients.hover(file, at),
                      inFlight,
                      mostInFlight,
                      asked,
                      answered,
                      failures,
                      slowest);
                  if (tick % 2 == 0) {
                    passive(
                        () -> clients.definition(file, at),
                        inFlight,
                        mostInFlight,
                        asked,
                        answered,
                        failures,
                        slowest);
                  }
                  tick++;
                  try {
                    Thread.sleep(300);
                  } catch (InterruptedException e) {
                    return;
                  }
                }
              });
      var type = Lsp.pos(text, text.indexOf("interface " + TYPE) + "interface ".length() + 1);
      var tries = new ArrayList<String>();
      List<Lsp.Location> refs = List.of();
      long until = System.nanoTime() + Duration.ofMinutes(10).toNanos();
      double found = -1;
      while (System.nanoTime() < until) {
        long t0 = System.nanoTime();
        try {
          refs = clients.references(file, type);
          tries.add(
              String.format(
                  "%6.1f s  %d places in %.1f s", seconds(began), refs.size(), seconds(t0)));
          if (refs.size() >= 100) {
            found = seconds(began);
            break;
          }
        } catch (Exception e) {
          tries.add(
              String.format(
                  "%6.1f s  %s: %s after %.1f s",
                  seconds(began), e.getClass().getSimpleName(), e.getMessage(), seconds(t0)));
        }
        Thread.sleep(2000);
      }
      pointer.set(false);
      rests.join();
      Thread.sleep(Duration.ofSeconds(12)); // the questions still waiting end, answered or not

      var costs = new long[2_000];
      for (int i = 0; i < costs.length; i++) {
        long t0 = System.nanoTime();
        clients.language(file);
        costs[i] = System.nanoTime() - t0;
      }
      Arrays.sort(costs);

      System.out.println("RealProjectTest: statuses");
      synchronized (statuses) {
        statuses.forEach(s -> System.out.println("  " + s));
      }
      System.out.println("RealProjectTest: Find References");
      tries.forEach(s -> System.out.println("  " + s));
      System.out.printf(
          "RealProjectTest: references found (%d places) at %.1f s%n", refs.size(), found);
      System.out.printf(
          "RealProjectTest: pointer questions asked %d, answered %d, most in flight at once %d,"
              + " slowest %.1f s, failures %s%n",
          asked.get(), answered.get(), mostInFlight.get(), slowest.get() / 1e9, failures);
      System.out.printf(
          "RealProjectTest: unsupported notifications logged by LSP4J: %d%n", unsupported.get());
      System.out.printf(
          "RealProjectTest: language(file) on the UI thread: median %d us, p99 %d us, max %d us%n",
          costs[costs.length / 2] / 1000,
          costs[costs.length * 99 / 100] / 1000,
          costs[costs.length - 1] / 1000);
      assertThat(refs.size()).as("Find References on %s", TYPE).isGreaterThanOrEqualTo(100);
    } finally {
      pointer.set(false);
      listener.interrupt();
      long t0 = System.nanoTime();
      clients.close();
      System.out.printf("RealProjectTest: close took %.1f s%n", seconds(t0));
      logger.removeHandler(handler);
    }
  }

  /**
   * Asks {@code question} in a thread of its own, as a command does, counting what is in flight.
   */
  private static void passive(
      Callable<?> question,
      AtomicInteger inFlight,
      AtomicInteger most,
      AtomicInteger asked,
      AtomicInteger answered,
      Map<String, AtomicInteger> failures,
      AtomicLong slowest) {
    asked.incrementAndGet();
    Thread.ofVirtual()
        .start(() -> {
          most.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
          long t0 = System.nanoTime();
          try {
            question.call();
            answered.incrementAndGet();
          } catch (Exception e) {
            failures
                .computeIfAbsent(e.getClass().getSimpleName(), k -> new AtomicInteger())
                .incrementAndGet();
          } finally {
            slowest.accumulateAndGet(System.nanoTime() - t0, Math::max);
            inFlight.decrementAndGet();
          }
        });
  }

  private static double seconds(long since) {
    return (System.nanoTime() - since) / 1e9;
  }

  private static void scrub(Path dir) {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
