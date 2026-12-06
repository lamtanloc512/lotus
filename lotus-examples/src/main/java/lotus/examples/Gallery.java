package lotus.examples;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.AuvyxFonts;
import lotus.kit.Theme;
import lotus.kit.Fonts;
import lotus.render.FontFace;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders every example to PNG (and its tree dump) without a window, in the Auvyx themes and this
 * system's UI fonts (one panel in the bundled Auvyx faces):
 * {@code java -cp ... lotus.examples.Gallery [out-dir]}. Default out dir: {@code target/gallery}.
 */
public final class Gallery {

    private Gallery() {
    }

    /** Text measured and drawn in {@code theme}'s fonts: the bundled Auvyx faces, or the system's by name. */
    public static SkiaText textFor(Theme theme) {
        return theme.fonts().equals(Fonts.auvyx()) ? auvyxText() : SkiaText.of(theme.fonts().sans());
    }

    /** Text measured and drawn in the bundled Auvyx faces. */
    public static SkiaText auvyxText() {
        return SkiaText.withFonts(Fonts.auvyx().sans(),
                AuvyxFonts.load().stream().map(f -> new FontFace(f.family(), f.data())).toList());
    }

    /** Render options that paint the window in {@code theme}'s background, focus in its ring colour, at 2x. */
    public static RenderOptions options(Theme theme) {
        return new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    }

    /** Runs the examples headlessly and writes {@code <name>.png} and {@code <name>.txt} into the out dir. */
    public static void main(String[] args) throws IOException {
        var out = Path.of(args.length > 0 ? args[0] : "target/gallery");
        Files.createDirectories(out);
        try (var text = textFor(Theme.light())) { // the platform's UI fonts, as an app gets by default
            for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
                var suffix = theme.darkMode() ? "-dark" : "";
                var counter = Headless.start(CounterApp.program(0, theme), Size.of(560, 440), text);
                counter.press("More").frame().press("More").frame().press("More").frame();
                write(out, "counter" + suffix, counter, text, options(theme));

                var form = Headless.start(A2uiDemo.program(theme), Size.of(720, 900), text);
                write(out, "a2ui" + suffix, form, text, options(theme));

                // macOS keys, so the script means the same on every machine that renders the gallery
                var agents = Headless.start(AgentPanel.program(theme, Duration.ZERO), Size.of(1200, 780), text,
                        Platform.MAC);
                write(out, "agent-panel" + suffix, agents, text, options(theme));
                agents.press("search-latency").frame();
                write(out, "agent-panel-search" + suffix, agents, text, options(theme));
                if (!theme.darkMode()) {
                    // the keyboard: the composer has focus; type a draft, select a word, then send it
                    agents.type("Cache the index between keystrokes and add a benchmark").frame()
                            .key("alt-shift-left");
                    write(out, "agent-panel-typing", agents, text, options(theme));
                    agents.key("enter").settle();
                    // two more exchanges overflow the chat: it follows them to the end, with a scrollbar
                    agents.type("Then profile it again on the monorepo").key("enter").settle()
                            .type("And open a PR when the numbers look good").key("enter").settle()
                            .type("Thanks!").key("enter").settle();
                    write(out, "agent-panel-sent", agents, text, options(theme));
                }
            }
        }
        // the same panel in the bundled Auvyx faces: the same look on every system
        var auvyx = Theme.light().withFonts(Fonts.auvyx());
        try (var text = textFor(auvyx)) {
            var agents = Headless.start(AgentPanel.program(auvyx), Size.of(1200, 780), text);
            write(out, "agent-panel-auvyx-fonts", agents, text, options(auvyx));
        }
    }

    private static void write(Path dir, String name, Headless<?, ?> app, SkiaText text, RenderOptions options) {
        try {
            Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
            Files.writeString(dir.resolve(name + ".txt"), app.dump());
            System.out.println("wrote " + dir.resolve(name + ".png"));
        } catch (IOException e) {
            throw new UncheckedIOException("could not write " + name + " into " + dir, e);
        }
    }
}
