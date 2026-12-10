package lotus.studio.infrastructure.editor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.Pngs;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.domain.editor.Contents;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Reading and writing files for the editor: a text file written back unedited is the same bytes,
 * whatever its line breaks and its character set (UTF-8, UTF-16 by its mark, Windows 1252); a text
 * its character set cannot hold is not written; a PNG is read as a picture; binary files are not
 * opened.
 */
class TextFilesTest {

  /** A file's bytes: a text with one kind of line break in one of the charsets read by itself. */
  record Bytes(byte[] bytes, String charset) {}

  @Provide
  Arbitrary<Bytes> files() {
    var eol = Arbitraries.of("\n", "\r\n", "\r");
    var charset = Arbitraries.of("UTF-8", "UTF-16LE", "UTF-16BE", "windows-1252");
    return Combinators.combine(charset, eol)
        .flatAs((cs, e) -> {
          var chars = "ab \t" + (cs.equals("windows-1252") ? "é€ü" : "é中€");
          var line = Arbitraries.strings().withChars(chars).ofMaxLength(6);
          return line.list()
              .ofMaxSize(5)
              .map(lines -> {
                var text = String.join(e, lines);
                var mark = cs.startsWith("UTF-16") ? "﻿" : "";
                return new Bytes((mark + text).getBytes(Charset.forName(cs)), cs);
              });
        });
  }

  /** Law: reading a file and writing what was read gives the same bytes, in any charset. */
  @Property(tries = 300)
  void writingBackWhatWasReadKeepsTheBytes(@ForAll("files") Bytes file) throws Exception {
    var dir = Files.createTempDirectory("studio-text");
    var path = dir.resolve("f.txt");
    try {
      Files.write(path, file.bytes());
      var read = (Contents.Text) new TextFiles().perform(new ReadFile(path));
      new FileWriter().perform(new WriteFile(path, read.text(), read.eol(), read.charset()));
      assertThat(Files.readAllBytes(path)).isEqualTo(file.bytes());
    } finally {
      Files.deleteIfExists(path);
      Files.delete(dir);
    }
  }

  @Example
  void aWindows1252FileIsReadInItAndWrittenBackInIt() throws Exception {
    var dir = Files.createTempDirectory("studio-text");
    var path = dir.resolve("f.txt");
    try {
      Files.write(path, "café\r\n".getBytes(Charset.forName("windows-1252")));
      var read = (Contents.Text) new TextFiles().perform(new ReadFile(path));
      assertThat(read.charset()).isEqualTo("windows-1252");
      assertThat(read.eol()).isEqualTo("\r\n");
      assertThat(read.text().toString()).isEqualTo("café\n");
      var again = new TextFiles().perform(new ReadFile(path, Optional.of("UTF-8")));
      assertThat(again).isInstanceOf(Contents.Unreadable.class);
    } finally {
      Files.deleteIfExists(path);
      Files.delete(dir);
    }
  }

  @Example
  void aTextTheCharsetCannotHoldIsNotWritten() throws Exception {
    var dir = Files.createTempDirectory("studio-text");
    var path = dir.resolve("f.txt");
    try {
      Files.writeString(path, "keep", StandardCharsets.UTF_8);
      var write = new WriteFile(path, Rope.of("a\n中"), "\n", "windows-1252");
      assertThatThrownBy(() -> new FileWriter().perform(write))
          .isInstanceOf(IOException.class)
          .hasMessageContaining("Windows 1252 has no place for “中”")
          .hasMessageContaining("line 2");
      assertThat(Files.readString(path)).isEqualTo("keep");
    } finally {
      Files.deleteIfExists(path);
      Files.delete(dir);
    }
  }

  @Example
  void aPngIsAPictureAndBinaryIsNotText() throws Exception {
    var dir = Files.createTempDirectory("studio-text");
    var png = dir.resolve("a.png");
    var bin = dir.resolve("a.bin");
    try {
      Files.write(png, Pngs.png(5, 2));
      Files.write(bin, new byte[] {'a', 0, 'b'});
      var picture = (Contents.Picture) new TextFiles().perform(new ReadFile(png));
      assertThat(picture.image().width()).isEqualTo(5);
      assertThat(picture.size()).isEqualTo(Files.size(png));
      assertThat(new TextFiles().perform(new ReadFile(bin)))
          .isInstanceOf(Contents.Unreadable.class);
    } finally {
      Files.deleteIfExists(png);
      Files.deleteIfExists(bin);
      Files.delete(dir);
    }
  }
}
