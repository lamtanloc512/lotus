package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Large files (task 1.14): text is decoded as it is read, into a rope, and written a slice at a time, so the
 * 16 MB limit is gone. Law: reading through {@link Disk.LineEnds} in pieces of any size gives what replacing
 * the line ends in the whole string gives.
 */
class DiskLargeTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab\r\n\0").ofMaxLength(60);
    }

    /** A reader that hands out at most {@code step} characters at a time. */
    private static Reader trickle(String s, int step) {
        return new Reader() {
            private final StringReader in = new StringReader(s);

            @Override
            public int read(char[] buf, int off, int len) throws IOException {
                return in.read(buf, off, Math.min(len, step));
            }

            @Override
            public void close() {
            }
        };
    }

    @Property
    void lineEndsReadInPiecesAreTheWholeStringsOwn(@ForAll("texts") String s, @ForAll @IntRange(min = 1, max = 7) int step)
            throws IOException {
        var lines = new Disk.LineEnds(trickle(s, step));
        var read = Rope.read(lines);
        assertThat(read.toString()).isEqualTo(s.replace("\r\n", "\n").replace('\r', '\n'));
        assertThat(lines.crlf).isEqualTo(s.contains("\r\n"));
        assertThat(lines.nul).isEqualTo(s.indexOf('\0') >= 0);
    }

    @Example
    void aFileOverTheOld16MbLimitOpensAsText() throws IOException {
        var dir = Files.createTempDirectory("large");
        try {
            var file = dir.resolve("big.log");
            var line = "2026-12-03 12:00:00 INFO something happened, café\r\n";
            int lines = (17 << 20) / line.length() + 1;
            try (var out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                for (int i = 0; i < lines; i++) {
                    out.write(line);
                }
            }
            assertThat(Files.size(file)).isGreaterThan(16L << 20);
            var read = Disk.read(file);
            assertThat(read).isInstanceOf(Disk.Text.class);
            var text = (Disk.Text) read;
            assertThat(text.eol()).isEqualTo(Disk.Eol.CRLF);
            assertThat(text.text().lineCount()).isEqualTo(lines + 1);
            assertThat(text.text().length()).isEqualTo((long) lines * (line.length() - 1));

            var copy = dir.resolve("copy.log");
            Disk.write(copy, text.text(), text.eol(), text.encoding());
            assertThat(Files.mismatch(file, copy)).isEqualTo(-1);
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Example
    void aLargeFileThatIsNotUtf8IsReadInTheFallback() throws IOException {
        var dir = Files.createTempDirectory("large");
        try {
            var file = dir.resolve("latin.txt");
            var bytes = new byte[(int) Disk.MAX_PICTURE_BYTES + 10];
            java.util.Arrays.fill(bytes, (byte) 'a');
            bytes[bytes.length - 2] = (byte) 0xe9; // é in Windows 1252, malformed in UTF-8
            bytes[bytes.length - 1] = '\n';
            Files.write(file, bytes);
            var read = Disk.read(file);
            assertThat(read).isInstanceOf(Disk.Text.class);
            assertThat(((Disk.Text) read).encoding()).isEqualTo(Disk.FALLBACK);
            assertThat(((Disk.Text) read).text().charAt(bytes.length - 2)).isEqualTo('é');
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Example
    void writingASliceBoundaryNeverSplitsASurrogatePair() throws IOException {
        var text = Rope.of("a".repeat((1 << 16) - 1) + "😀" + "b\n".repeat(10));
        var bytes = Disk.encode(text, Disk.UTF_8);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(text.toString());
    }

    @Example
    void aCharacterTheCharsetCannotHoldIsNamedWithItsLineInARope() {
        var text = Rope.of("ok\n".repeat(70_000) + "日\n");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Disk.encode(text, "windows-1252"))
                .hasMessageContaining("line 70001");
    }
}
