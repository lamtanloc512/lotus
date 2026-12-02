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
 * {@code java --enable-native-access=ALL-UNNAMED -cp ... lotus.pad.Lotuspad [folder] [--dark] [--syntax theme]}.
 * It opens {@code folder} (default: the current directory) in its folder panel; {@code --syntax} colours code
 * with a TextMate {@code .tmTheme} or a VS Code theme {@code .json} (⌘⇧T does the same for the theme file
 * open in the current tab).
 */
public final class Lotuspad {

    private Lotuspad() {
    }

    /** The editor on {@code root}, in {@code theme}, that never quits (for tests). */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme) {
        return program(root, theme, () -> { });
    }

    /** The editor on {@code root}, in {@code theme}; {@code quit} ends the app. */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme, Runnable quit) {
        return program(root, theme, java.util.Optional.empty(), quit);
    }

    /** The editor on {@code root}, in {@code theme}, code coloured by {@code syntax} if given. */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme,
                                                      java.util.Optional<lotus.kit.SyntaxTheme> syntax, Runnable quit) {
        var dir = root.toAbsolutePath().normalize();
        return Program.of(Pad.initial(dir, syntax), Pad.start(dir), (m, ui) -> PadView.view(m, ui, theme),
                (m, msg) -> Pad.update(m, msg, quit));
    }

    public static void main(String[] args) {
        var flags = List.of(args);
        int at = flags.indexOf("--syntax");
        java.util.Optional<lotus.kit.SyntaxTheme> syntax = java.util.Optional.empty();
        if (at >= 0) {
            if (at + 1 >= flags.size()) {
                System.err.println("lotuspad: --syntax needs a .tmTheme or .json theme file");
                System.exit(2);
            }
            try {
                var file = Path.of(flags.get(at + 1));
                var parsed = lotus.kit.SyntaxTheme.parse(Files.readString(file), Pad.baseName(file.getFileName().toString()));
                syntax = parsed.fold(java.util.Optional::of, err -> {
                    System.err.println("lotuspad: " + flags.get(at + 1) + ": " + err);
                    return java.util.Optional.empty();
                });
            } catch (java.io.IOException e) {
                System.err.println("lotuspad: cannot read " + flags.get(at + 1) + ": " + e.getMessage());
            }
        }
        var themeFile = at >= 0 && at + 1 < flags.size() ? flags.get(at + 1) : null;
        var folder = flags.stream().filter(a -> !a.startsWith("--") && !a.equals(themeFile)).findFirst().map(Path::of)
                .orElse(Path.of(""));
        if (!Files.isDirectory(folder)) {
            System.err.println("lotuspad: " + folder + " is not a folder");
            System.exit(2);
        }
        var theme = flags.contains("--dark") ? Theme.dark() : Theme.light();
        if (flags.contains("--auvyx-fonts")) {
            theme = theme.withFonts(Fonts.auvyx());
        }
        try (var text = SkiaText.of(theme.fonts().sans())) {
            Desktop.run(program(folder, theme, syntax, Desktop::quit), WindowOptions.of("Lotuspad", Size.of(1200, 800))
                    .colors(theme.background(), theme.foreground(), theme.ring()), text, new Pad.Quit());
        }
    }
}
