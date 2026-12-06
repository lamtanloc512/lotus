package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import lotus.api.Ui;
import lotus.core.AccessTree;
import org.junit.jupiter.api.Test;

/**
 * The Linux bridge read by a real screen reader client: AccessKit's AT-SPI adapter on a session bus, and pyatspi
 * reading the application as Orca does, then pressing a button and selecting a field's text. Runs where the library has the
 * AT-SPI adapter, a session bus is there ({@code DBUS_SESSION_BUS_ADDRESS}, as under {@code dbus-run-session}) and
 * a system Python has pyatspi; skipped elsewhere.
 */
class AtSpiBridgeTest {

    /** The system's Pythons, the first that has pyatspi reads; the distribution's bindings fit only one. */
    private static final List<String> PYTHONS = List.of("/usr/bin/python3", "/usr/bin/python3.13",
            "/usr/bin/python3.12", "/usr/bin/python3.11");

    private static Optional<String> pyatspi() {
        for (var python : PYTHONS) {
            if (!Files.isExecutable(Path.of(python))) {
                continue;
            }
            try {
                var p = new ProcessBuilder(python, "-c", "import pyatspi").redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                if (p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return Optional.of(python);
                }
            } catch (IOException e) {
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    @Test
    void aScreenReaderReadsTheTreeAndPressesAButton() throws Exception {
        var kit = AccessKit.load();
        assumeTrue(kit.isPresent() && kit.get().unix().isPresent(), "no AccessKit library with the AT-SPI adapter");
        assumeTrue(System.getenv("DBUS_SESSION_BUS_ADDRESS") != null, "no session bus");
        var python = pyatspi();
        assumeTrue(python.isPresent(), "no Python with pyatspi");
        Ui<String> ui = Ui.of();
        var app = AccessUpdateLawsTest.app(ui.column(ui.button("Save", "save"), ui.button("Open", "open"),
                ui.input("hello world", "Name", v -> "name:" + v)).grow(1));
        var queue = new LinkedBlockingQueue<Runnable>();
        AccessTree[] last = {AccessTree.EMPTY};
        var bridge = AccessBridge.open(new AccessBridge.Target.Unix(), previous -> last[0] = app.access(), read -> {
            var id = last[0].idOf(read.target()).orElseThrow();
            app.read(read.action(), id, read.data());
        }, queue::add, () -> 1, "Lotus test").orElseThrow();
        var script = Files.createTempFile("atspi-read", ".py");
        try (var in = AtSpiBridgeTest.class.getResourceAsStream("atspi-read.py")) {
            Files.write(script, in.readAllBytes());
        }
        var out = Files.createTempFile("atspi-read", ".txt");
        var reader = new ProcessBuilder(python.get(), script.toString(), "Save", "Lotus test")
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
            while (reader.isAlive() && System.nanoTime() < deadline) {
                var task = queue.poll(20, TimeUnit.MILLISECONDS);
                if (task != null) {
                    task.run();
                }
                bridge.update();
            }
            for (Runnable task; (task = queue.poll()) != null; ) {
                task.run();
            }
        } finally {
            reader.destroy();
            bridge.close();
        }
        List<String> said = Files.readAllLines(out, StandardCharsets.UTF_8);
        System.out.println(String.join("\n", said));
        assertThat(said).contains("done");
        assertThat(said).anyMatch(l -> l.endsWith("|push button|Save|"));
        assertThat(said).anyMatch(l -> l.endsWith("|push button|Open|"));
        assertThat(said).contains("1|frame|Lotus test|", "2|entry|Name|hello world", "selected");
        assertThat(app.settle().state()).contains("save");
        var field = app.access().nodes().stream().filter(n -> n.role() == lotus.api.Role.TEXT_FIELD).findFirst()
                .orElseThrow();
        assertThat(field.text().orElseThrow().anchor()).isZero();
        assertThat(field.text().orElseThrow().focus()).isEqualTo(5);
    }
}
