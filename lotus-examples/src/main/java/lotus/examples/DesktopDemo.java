package lotus.examples;

import java.util.List;
import lotus.core.Size;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.kit.Fonts;
import lotus.kit.Theme;

/**
 * Opens an example in a real window:
 * {@code java --enable-native-access=ALL-UNNAMED -cp ... lotus.examples.DesktopDemo [counter|agents] [--dark]
 * [--auvyx-fonts]}. Default: the agent panel, light, in the system's UI fonts.
 */
public final class DesktopDemo {

    private DesktopDemo() {
    }

    public static void main(String[] args) {
        var flags = List.of(args);
        var theme = flags.contains("--dark") ? Theme.dark() : Theme.light();
        if (flags.contains("--auvyx-fonts")) {
            theme = theme.withFonts(Fonts.auvyx());
        }
        try (var text = Gallery.textFor(theme)) {
            if (flags.contains("counter")) {
                Desktop.run(CounterApp.program(0, theme), window("lotus · counter", Size.of(560, 440), theme), text);
            } else {
                Desktop.run(AgentPanel.program(theme), window("lotus · agents", Size.of(1200, 780), theme), text);
            }
        }
    }

    private static WindowOptions window(String title, Size size, Theme theme) {
        return WindowOptions.of(title, size).colors(theme.background(), theme.foreground(), theme.ring());
    }
}
