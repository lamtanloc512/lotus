package lotus.pad;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Program;
import lotus.core.Size;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.kit.Fonts;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * Lotuspad, a Notepad++-style text editor:
 * {@code java --enable-native-access=ALL-UNNAMED -cp ... lotus.pad.Lotuspad [folder] [--dark]}. It opens
 * {@code folder} (default: the current directory) in its folder panel.
 */
public final class Lotuspad {

    private Lotuspad() {
    }

    /** The editor on {@code root}, in {@code theme}. */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme) {
        var dir = root.toAbsolutePath().normalize();
        return Program.of(Pad.initial(dir), Pad.start(dir), (m, ui) -> PadView.view(m, ui, theme), Pad::update);
    }

    public static void main(String[] args) {
        var flags = List.of(args);
        var folder = flags.stream().filter(a -> !a.startsWith("--")).findFirst().map(Path::of).orElse(Path.of(""));
        if (!Files.isDirectory(folder)) {
            System.err.println("lotuspad: " + folder + " is not a folder");
            System.exit(2);
        }
        var theme = flags.contains("--dark") ? Theme.dark() : Theme.light();
        if (flags.contains("--auvyx-fonts")) {
            theme = theme.withFonts(Fonts.auvyx());
        }
        try (var text = SkiaText.of(theme.fonts().sans())) {
            Desktop.run(program(folder, theme), WindowOptions.of("Lotuspad", Size.of(1200, 800))
                    .colors(theme.background(), theme.foreground(), theme.ring()), text);
        }
    }
}
