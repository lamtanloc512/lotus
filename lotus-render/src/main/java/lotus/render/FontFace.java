package lotus.render;

import java.util.Objects;

/**
 * A font file to make available under a family name: TrueType, OpenType or WOFF2. A variable font with a
 * {@code wght} axis serves every weight its axis covers.
 *
 * <p>Several faces may share a family, for example one file per script (Latin, Vietnamese): characters a face
 * lacks are drawn from the next face of the same family.
 *
 * @param family the family name text asks for
 * @param data   the file's bytes; not copied, so do not change them afterwards
 */
public record FontFace(String family, byte[] data) {

    /**
     * @throws IllegalArgumentException if {@code family} is blank or {@code data} empty
     */
    public FontFace {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(data, "data");
        if (family.isBlank() || data.length == 0) {
            throw new IllegalArgumentException("a font face needs a family name and data");
        }
    }
}
