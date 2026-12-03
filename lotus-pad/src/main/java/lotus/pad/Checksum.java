package lotus.pad;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A SHA-256 sum a publisher gives for a file: 64 lower-case hex digits. Value (FP); {@link #parse} and
 * {@link #matches} are pure, {@link #of(Path)} reads a file.
 *
 * <p>Laws ({@code ChecksumLawsTest}): {@code parse(render(c))} is {@code c}; a sum matches the bytes it was made of and no
 * other bytes; a sum in any of the formats publishers use ({@code hex}, {@code hex  name}, {@code hex *name},
 * {@code sha256:hex}) reads as the same sum, upper case too.
 *
 * @param hex 64 lower-case hex digits
 */
record Checksum(String hex) {

    private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");

    Checksum {
        Objects.requireNonNull(hex, "hex");
        if (!HEX.matcher(hex).matches()) {
            throw new IllegalArgumentException("not a SHA-256 sum: " + hex);
        }
    }

    /**
     * The sum a checksum file or a release's digest field says: the first word of the first line, with an optional
     * {@code sha256:} in front, if it is 64 hex digits.
     */
    static Optional<Checksum> parse(String text) {
        var line = text.strip().lines().findFirst().orElse("").strip();
        var word = line.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (word.startsWith("sha256:")) {
            word = word.substring("sha256:".length());
        }
        return HEX.matcher(word).matches() ? Optional.of(new Checksum(word)) : Optional.empty();
    }

    /** The sum of {@code bytes}. */
    static Checksum of(byte[] bytes) {
        return new Checksum(HexFormat.of().formatHex(digest().digest(bytes)));
    }

    /** The sum of the file at {@code file}, read in one pass. */
    static Checksum of(Path file) throws IOException {
        var d = digest();
        try (InputStream in = Files.newInputStream(file)) {
            var buffer = new byte[1 << 16];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                d.update(buffer, 0, n);
            }
        }
        return new Checksum(HexFormat.of().formatHex(d.digest()));
    }

    /** Whether {@code bytes} are what this sum is of. */
    boolean matches(byte[] bytes) {
        return equals(of(bytes));
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }

    @Override
    public String toString() {
        return "sha256:" + hex;
    }
}
