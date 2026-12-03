package lotus.kit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;

/**
 * A complete look: the {@link Theme} tokens the kit draws with and the {@link SyntaxTheme} colours code gets, which
 * go together (a VS Code theme sets both). {@link #bundled()} lists the looks that ship: VS Code's default themes,
 * Light Modern and Dark Modern with their bases Light+ and Dark+, and Lotus's own, light and dark.
 *
 * <p>Value type: immutable.
 *
 * @param id     the bundled look's id ({@code light-modern}), empty for one made from a file
 * @param name   what the user sees
 * @param theme  the tokens, in the platform's fonts
 * @param syntax the syntax colours
 * @param terminal the terminal's colours
 */
public record Look(String id, String name, Theme theme, SyntaxTheme syntax, TermColors terminal) {

    public Look {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(theme, "theme");
        Objects.requireNonNull(syntax, "syntax");
        Objects.requireNonNull(terminal, "terminal");
    }

    /** A look whose terminal takes its colours from the tokens ({@link TermColors#of}). */
    public Look(String id, String name, Theme theme, SyntaxTheme syntax) {
        this(id, name, theme, syntax, TermColors.of(theme));
    }

    /** The bundled looks in the order a picker lists them: VS Code's, then Lotus's. */
    public static List<Look> bundled() {
        return Bundled.ALL;
    }

    /** The bundled look with {@code id}, if there is one. */
    public static Optional<Look> bundled(String id) {
        return Bundled.ALL.stream().filter(l -> l.id().equals(id)).findFirst();
    }

    /** VS Code's default look: Dark Modern when {@code dark}, else Light Modern. */
    public static Look modern(boolean dark) {
        return Bundled.ALL.get(dark ? 1 : 0);
    }

    /** Lotus's own look, the Auvyx tokens with their syntax colours. */
    public static Look lotus(boolean dark) {
        return Bundled.ALL.get(dark ? 5 : 4);
    }

    /** This look in {@code fonts} and at {@code scale} times the type scale. */
    public Look with(Fonts fonts, float scale) {
        return new Look(id, name, theme.withFonts(fonts).withTextScale(scale), syntax, terminal);
    }

    private static final class Bundled {
        static final List<Look> ALL = List.of(
                vs("light-modern", "light_modern.json"), vs("dark-modern", "dark_modern.json"),
                vs("light-plus", "light_plus.json"), vs("dark-plus", "dark_plus.json"),
                lotus("lotus-light", "Lotus Light", Theme.light()), lotus("lotus-dark", "Lotus Dark", Theme.dark()));

        private static Look vs(String id, String file) {
            var text = resource(file).orElseThrow(() -> new IllegalStateException("bundled theme missing: " + file));
            return switch (VsTheme.parse(text, file, name -> resource(name.replaceFirst("^\\./", "")))) {
                case Result.Ok<VsTheme>(var theme) -> {
                    var look = theme.look();
                    yield new Look(id, look.name(), look.theme(), look.syntax(), look.terminal());
                }
                case Result.Err<VsTheme>(var message) -> throw new IllegalStateException(file + ": " + message);
            };
        }

        private static Look lotus(String id, String name, Theme theme) {
            return new Look(id, name, theme, SyntaxTheme.of(theme));
        }

        private static Optional<String> resource(String name) {
            try (var in = Look.class.getResourceAsStream("themes/" + name)) {
                return in == null ? Optional.empty()
                        : Optional.of(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException("could not read bundled theme " + name, e);
            }
        }
    }
}
