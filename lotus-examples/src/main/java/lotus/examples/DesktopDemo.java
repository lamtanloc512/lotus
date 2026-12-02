package lotus.examples;

import java.util.List;
import lotus.core.Size;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.kit.Fonts;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * Opens an example in a real window:
 * {@code java --enable-native-access=ALL-UNNAMED -cp ... lotus.examples.DesktopDemo [counter|agents] [--dark]
 * [--platform-fonts]}. Default: the agent panel, light, in the Auvyx fonts.
 */
public final class DesktopDemo {

    private DesktopDemo() {
    }

    public static void main(String[] args) {
        var flags = List.of(args);
        var theme = flags.contains("--dark") ? Theme.dark() : Theme.light();
        boolean platform = flags.contains("--platform-fonts");
        if (platform) {
            theme = theme.withFonts(Fonts.platform());
        }
        try (var text = platform ? SkiaText.of(theme.fonts().sans()) : Gallery.auvyxText()) {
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
