package lotus.render;

import io.github.humbleui.skija.FontHinting;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * The fonts the text tests measure and draw in, read from the test resources (Inter and DejaVu Sans Mono, see
 * {@code fonts/README.md}), so a test gives the same answer on every machine, whatever fonts it has installed.
 */
final class TestFonts {

    private static final List<FontFace> FACES = List.of(face("Inter", "InterVariable.woff2"),
            face("Inter", "InterVariable-Italic.woff2"), face("DejaVu Sans Mono", "DejaVuSansMono.ttf"));

    private TestFonts() {
    }

    /** Text in the bundled Inter, with the bundled DejaVu Sans Mono beside it. */
    static SkiaText text() {
        return SkiaText.withFonts("Inter", FACES);
    }

    /** {@link #text()} drawing its glyphs with {@code hinting}. */
    static SkiaText text(FontHinting hinting) {
        return new SkiaText("Inter", FACES, hinting);
    }

    private static FontFace face(String family, String file) {
        try (var in = TestFonts.class.getResourceAsStream("fonts/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing test font " + file);
            }
            return new FontFace(family, in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
