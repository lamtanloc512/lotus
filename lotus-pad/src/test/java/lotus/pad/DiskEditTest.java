package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A file that is not open is changed byte for byte: only the edited ranges differ, whatever its line ends. */
class DiskEditTest {

    @Provide
    Arbitrary<String> raw() {
        return Arbitraries.strings().withChars("ab \n\r\tλ😀").ofMaxLength(40)
                .flatMap(s -> Arbitraries.of(false, true).map(mark -> mark ? "\uFEFF" + s : s));
    }

    @Provide
    Arbitrary<List<Integer>> cuts() {
        return Arbitraries.integers().between(0, 41).list().ofMaxSize(10);
    }

    /** What is written is exactly what the edits make of the file's characters, mark and all. */
    @Property(tries = 300)
    void theBytesWrittenAreTheEditsAppliedToTheRawText(@ForAll("raw") String text, @ForAll("cuts") List<Integer> cuts)
            throws IOException {
        var file = Files.createTempFile("disk-edit", ".txt");
        try {
            Files.write(file, text.getBytes(StandardCharsets.UTF_8));
            int mark = text.startsWith("\uFEFF") ? 1 : 0;
            var body = text.substring(mark);
            var edits = LspLawsTest.touching(body, cuts);
            Disk.edit(file, edits);
            var expected = LspLawsTest.oneAtATimeFromTheEnd(body, edits);
            assertThat(Files.readAllBytes(file)).isEqualTo((text.substring(0, mark) + expected).getBytes(StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** No edits, no change: not even to line ends. */
    @Property(tries = 100)
    void noEditsLeaveTheBytesAlone(@ForAll("raw") String text) throws IOException {
        var file = Files.createTempFile("disk-edit", ".txt");
        try {
            var bytes = text.getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes);
            Disk.edit(file, new ArrayList<>());
            assertThat(Files.readAllBytes(file)).isEqualTo(bytes);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Example
    void bytesThatAreNotUtf8AreRefusedAndTheFileIsNotTouched() throws IOException {
        var file = Files.createTempFile("disk-edit", ".txt");
        try {
            var bytes = new byte[] {'a', (byte) 0xFF, 'b'};
            Files.write(file, bytes);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> Disk.edit(file, List.of(
                    new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "x"))))
                    .isInstanceOf(IOException.class).hasMessageContaining("UTF-8");
            assertThat(Files.readAllBytes(file)).isEqualTo(bytes);
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
