package lotus.examples;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders every example to PNG (and its tree dump) without a window:
 * {@code java -cp ... lotus.examples.Gallery [out-dir]}. Default out dir: {@code target/gallery}.
 */
public final class Gallery {

    private Gallery() {
    }

    /** Runs the examples headlessly and writes {@code <name>.png} and {@code <name>.txt} into the out dir. */
    public static void main(String[] args) throws IOException {
        var out = Path.of(args.length > 0 ? args[0] : "target/gallery");
        Files.createDirectories(out);
        try (var text = SkiaText.inter()) {
            var counter = Headless.start(CounterApp.program(0), Size.of(560, 420), text);
            counter.press("+  More").frame().press("+  More").frame().press("+  More").frame();
            write(out, "counter", counter, text, RenderOptions.light().scale(2));

            var agents = Headless.start(AgentPanel.program(), Size.of(1200, 760), text);
            write(out, "agent-panel", agents, text, RenderOptions.dark().scale(2));

            agents.press("search-latency").frame();
            write(out, "agent-panel-search", agents, text, RenderOptions.dark().scale(2));
        }
    }

    private static void write(Path dir, String name, Headless<?, ?> app, SkiaText text, RenderOptions options) {
        try {
            Files.write(dir.resolve(name + ".png"), Snapshot.png(app.measured(), text, options));
            Files.writeString(dir.resolve(name + ".txt"), app.dump());
            System.out.println("wrote " + dir.resolve(name + ".png"));
        } catch (IOException e) {
            throw new UncheckedIOException("could not write " + name + " into " + dir, e);
        }
    }
}
