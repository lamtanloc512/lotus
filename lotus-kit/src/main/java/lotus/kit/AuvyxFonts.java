package lotus.kit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The three typefaces of the Auvyx library, bundled as WOFF2 files subset to Latin, Latin Extended and
 * Vietnamese: Recursive (text, variable 300 to 1000), Cascadia Code (code) and Bricolage Grotesque (headlines).
 * All under the SIL Open Font License 1.1; see {@code NOTICE}.
 *
 * <p>Hand them to a renderer, for example {@code SkiaText.withFonts(Fonts.auvyx().sans(), faces)} after mapping each
 * {@link File} to its font face.
 */
public final class AuvyxFonts {

    private static final List<String[]> FILES = List.of(
            new String[] {Fonts.auvyx().sans(), "recursive"},
            new String[] {Fonts.auvyx().mono(), "cascadia-code"},
            new String[] {Fonts.auvyx().display(), "bricolage-grotesque"});
    private static final List<String> SCRIPTS = List.of("latin", "latin-ext", "vietnamese");

    private AuvyxFonts() {
    }

    /**
     * One font file.
     *
     * @param family the family name the file serves
     * @param name   the file name
     * @param data   the WOFF2 bytes
     */
    public record File(String family, String name, byte[] data) {
        public File {
            Objects.requireNonNull(family, "family");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(data, "data");
        }
    }

    /**
     * Reads the nine bundled files (three families by three scripts).
     *
     * @throws UncheckedIOException if a bundled file is missing, which means a broken build
     */
    public static List<File> load() {
        var out = new ArrayList<File>();
        for (var family : FILES) {
            for (var script : SCRIPTS) {
                var name = family[1] + "-" + script + ".woff2";
                try (var in = AuvyxFonts.class.getResourceAsStream("fonts/" + name)) {
                    if (in == null) {
                        throw new UncheckedIOException(new IOException("bundled font missing: " + name));
                    }
                    out.add(new File(family[0], name, in.readAllBytes()));
                } catch (IOException e) {
                    throw new UncheckedIOException("could not read bundled font " + name, e);
                }
            }
        }
        return List.copyOf(out);
    }
}
