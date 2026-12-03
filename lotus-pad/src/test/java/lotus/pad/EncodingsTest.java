package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Encodings: reading a file's bytes as text, writing text back in a charset, and the bar that chooses one. */
class EncodingsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.of("a", "Z", " ", "\n", "\t", "é", "ü", "ß", "ж", "Ω", "日", "本", "한", "ก", "€", "😀", "¿")
                .list().ofMaxSize(20).map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<Disk.Encoding> encodings() {
        return Arbitraries.of(Disk.ENCODINGS);
    }

    /** Law: text a charset can hold, written in it and read in it, comes back as it was. */
    @Property(tries = 500)
    void textWrittenInACharsetReadsBackInIt(@ForAll("texts") String text, @ForAll("encodings") Disk.Encoding e)
            throws IOException {
        if (!Charset.forName(e.charset()).newEncoder().canEncode(text)) {
            assertThatThrownBy(() -> Disk.encode(text, e.charset())).isInstanceOf(IOException.class)
                    .hasMessageContaining("has no place for");
            return;
        }
        var bytes = Disk.encode(text, e.charset());
        assertThat(Disk.decoded(bytes, e.charset(), bytes.length)).isEqualTo(new Disk.Text(text, Disk.Eol.LF,
                e.charset()));
    }

    /** Law: UTF-8 text is read as UTF-8, whatever it holds. */
    @Property
    void utf8IsReadAsUtf8(@ForAll("texts") String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        assertThat(Disk.decode(bytes, bytes.length)).isEqualTo(new Disk.Text(text, Disk.Eol.LF, Disk.UTF_8));
    }

    /** Law: UTF-16 with a byte order mark is read as UTF-16, the mark kept, and written back byte for byte. */
    @Property
    void utf16WithAMarkReadsAndWritesBack(@ForAll("texts") String text, @ForAll boolean little) throws IOException {
        var charset = little ? "UTF-16LE" : "UTF-16BE";
        var bytes = Disk.encode("﻿" + text, charset);
        var read = Disk.decode(bytes, bytes.length);
        assertThat(read).isEqualTo(new Disk.Text("﻿" + text, Disk.Eol.LF, charset));
        assertThat(Disk.encode(((Disk.Text) read).text(), charset)).isEqualTo(bytes);
    }

    @Example
    void textThatIsNotUtf8IsReadInTheWesternCodePageAndBinaryIsNotText() throws IOException {
        var latin = "café crème\r\n".getBytes("windows-1252");
        assertThat(Disk.decode(latin, latin.length)).isEqualTo(new Disk.Text("café crème\n", Disk.Eol.CRLF,
                "windows-1252"));
        var undefined = new byte[]{'a', (byte) 0x81, 'b'}; // no character in Windows 1252
        assertThat(Disk.decode(undefined, 3)).isEqualTo(new Disk.Text("a\u0081b", Disk.Eol.LF, "ISO-8859-1"));
        var binary = new byte[]{'P', 'K', 3, 4, 0, (byte) 0xff, 0};
        assertThat(Disk.decode(binary, binary.length)).isInstanceOf(Disk.Other.class);
        assertThatThrownBy(() -> Disk.encode("ok\nok 日", "windows-1252")).hasMessage(
                "Windows 1252 has no place for “日” (U+65E5) on line 2");
        assertThat(Disk.shortLabel("UTF-16LE")).isEqualTo("UTF-16 LE");
        assertThat(Encodings.matching("japan")).extracting(Disk.Encoding::charset).containsExactly("Shift_JIS",
                "EUC-JP");
    }

    // ---- in the app -------------------------------------------------------------------------------

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("encodings").toAbsolutePath().normalize();
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            for (var p : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static Disk.Encoding encoding(String charset) {
        return Disk.ENCODINGS.stream().filter(e -> e.charset().equals(charset)).findFirst().orElseThrow();
    }

    @Example
    void aFileKeepsItsEncodingWhenSavedAndCanBeReopenedOrSavedInAnother() throws IOException {
        var file = root.resolve("old.txt");
        Files.write(file, "naïve\n".getBytes("windows-1252"));
        var app = pad().doubleClick("old.txt").settle();
        assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("windows-1252");
        assertThat(app.dump()).contains("Windows 1252");
        app.key("end").type("!").key("mod-s").settle();
        assertThat(Files.readAllBytes(file)).isEqualTo("naïve!\n".getBytes("windows-1252"));

        // a character the charset has no place for: nothing is written, and the notification says which
        app.type("日").key("mod-s").settle();
        assertThat(Files.readAllBytes(file)).isEqualTo("naïve!\n".getBytes("windows-1252"));
        assertThat(app.dump()).contains("Could not save", "U+65E5");
        // reopening refuses while there are unsaved changes
        app.send(new Encodings.Show(Pad.Panel.REOPEN_ENCODING)).send(new Encodings.Pick(encoding("UTF-8"))).settle();
        assertThat(app.dump()).contains("Unsaved changes");

        // Save with Encoding writes it in UTF-8 from now on
        app.send(new Encodings.Show(Pad.Panel.SAVE_ENCODING)).settle();
        assertThat(app.dump()).contains("Save with encoding…", "Unicode (UTF-8)");
        app.send(new Encodings.Pick(encoding("UTF-8"))).settle();
        assertThat(Files.readString(file)).isEqualTo("naïve!日\n");
        assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("UTF-8");
        assertThat(app.state().doc().orElseThrow().dirty()).isFalse();

        // Reopen with Encoding reads the same bytes in another charset
        app.send(new Encodings.Show(Pad.Panel.REOPEN_ENCODING)).send(new Pad.Query("1252")).settle();
        app.send(new Encodings.First()).settle();
        var d = app.state().doc().orElseThrow();
        assertThat(d.encoding()).isEqualTo("windows-1252");
        assertThat(d.text().toString()).isEqualTo(new String("naïve!日\n".getBytes(StandardCharsets.UTF_8), "windows-1252"));
        assertThat(d.dirty()).isFalse();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    }

    @Example
    void bytesThatAreNotTextInTheCharsetChosenLeaveTheFileAsItWas() throws IOException {
        Files.writeString(root.resolve("a.txt"), "plain\n");
        Files.write(root.resolve("b.txt"), new byte[]{'a', 'b', 'c'});
        var app = pad().doubleClick("a.txt").settle();
        app.send(new Encodings.Show(Pad.Panel.REOPEN_ENCODING)).send(new Encodings.Pick(encoding("UTF-16LE"))).settle();
        // "plain\n" is six bytes: three UTF-16 characters, none of them a NUL, so it reads, as nonsense
        assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("UTF-16LE");
        app.doubleClick("b.txt").settle();
        app.send(new Encodings.Show(Pad.Panel.REOPEN_ENCODING)).send(new Encodings.Pick(encoding("UTF-16LE"))).settle();
        assertThat(app.dump()).contains("Not text in UTF-16 LE");
        assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("UTF-8");
    }
}
