package lotus.desktop;

import io.github.humbleui.jwm.App;
import java.util.Objects;
import lotus.api.Program;
import lotus.render.SkiaText;

/**
 * Runs a {@link Program} in a real window.
 *
 * <pre>{@code
 * try (var text = SkiaText.inter()) {
 *     Desktop.run(CounterApp.program(0, theme), WindowOptions.of("Counter", Size.of(560, 440)), text);
 * }
 * }</pre>
 *
 * <p>The window draws only when something changed: a message, a resize, a new screen. Commands run on
 * virtual threads and wake the window when their message arrives. Clicks go through the same
 * {@link lotus.core.Pointer} machine as the headless host, so a script that passes headless behaves the
 * same under a real mouse.
 *
 * <p>Call from the main thread: on macOS the window system only runs there. Needs
 * {@code --enable-native-access=ALL-UNNAMED}.
 */
public final class Desktop {

    private Desktop() {
    }

    /**
     * Opens a window running {@code program} and blocks until the user closes it.
     *
     * @param program the program
     * @param options title, size and colours
     * @param text    measures and draws text; stays open until this returns
     */
    public static <S, M> void run(Program<S, M> program, WindowOptions options, SkiaText text) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(text, "text");
        var backend = Backend.current();
        App.start(() -> Host.open(program, options, text, backend));
    }
}
