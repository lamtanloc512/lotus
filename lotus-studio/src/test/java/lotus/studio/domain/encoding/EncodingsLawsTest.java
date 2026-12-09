package lotus.studio.domain.encoding;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import lotus.api.Result;
import lotus.studio.domain.editor.Contents;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Encodings}: decode and encode undo each other in every charset offered. */
class EncodingsLawsTest {

  /** Characters from many scripts; each charset is given those it can hold. */
  private static final String POOL = "abz09 \t.,é€üßЖΩ中あ한ăđşč";

  /** A text a charset can hold, its line break, and the charset. */
  record Case(String text, String eol, String charset) {}

  @Provide
  Arbitrary<Case> cases() {
    var charset = Arbitraries.of(Encodings.ALL).map(Encodings.Encoding::charset);
    var eol = Arbitraries.of("\n", "\r\n", "\r");
    return Combinators.combine(charset, eol)
        .flatAs((cs, e) -> {
          var encoder = Charset.forName(cs).newEncoder();
          var held = new StringBuilder();
          POOL.chars().filter(c -> encoder.canEncode((char) c)).forEach(c -> held.append((char) c));
          return Arbitraries.strings()
              .withChars(held.toString())
              .ofMaxLength(5)
              .list()
              .ofMinSize(2)
              .ofMaxSize(4)
              .map(lines -> new Case(String.join("\n", lines), e, cs));
        });
  }

  /**
   * Law: text encoded in a charset with a line break, then decoded in it, is the text with that
   * line break and charset.
   */
  @Property(tries = 400)
  void decodingWhatWasEncodedGivesItBack(@ForAll("cases") Case c) {
    var bytes = ((Result.Ok<byte[]>) Encodings.encode(c.text(), c.eol(), c.charset())).value();
    var read = (Contents.Text) Encodings.decoded(bytes, c.charset());
    assertThat(read.text().toString()).isEqualTo(c.text());
    assertThat(read.eol()).isEqualTo(c.eol());
    assertThat(read.charset()).isEqualTo(c.charset());
  }

  /** Law: bytes that are UTF-8 text (no NUL) are read as UTF-8. */
  @Property(tries = 300)
  void utf8IsReadAsUtf8(@ForAll("utf8") String text) {
    var read = Encodings.decode(text.getBytes(StandardCharsets.UTF_8));
    assertThat(read).isInstanceOf(Contents.Text.class);
    assertThat(((Contents.Text) read).charset()).isEqualTo(Encodings.UTF_8);
    assertThat(((Contents.Text) read).text().toString()).isEqualTo(text);
  }

  @Provide
  Arbitrary<String> utf8() {
    return Arbitraries.strings().withChars(POOL + "\n").ofMaxLength(20);
  }

  /** Law: a text with a byte order mark is read in the UTF-16 the mark says, the mark kept. */
  @Property(tries = 200)
  void utf16IsToldByItsMark(@ForAll("utf8") String text, @ForAll boolean little) {
    var cs = little ? "UTF-16LE" : "UTF-16BE";
    var bytes = ("﻿" + text).getBytes(Charset.forName(cs));
    var read = (Contents.Text) Encodings.decode(bytes);
    assertThat(read.charset()).isEqualTo(cs);
    assertThat(read.text().toString()).isEqualTo("﻿" + text);
    var back = ((Result.Ok<byte[]>) Encodings.encode(read.text(), read.eol(), cs)).value();
    assertThat(back).isEqualTo(bytes);
  }

  @Example
  void bytesThatAreNotUtf8AreWindows1252() {
    var read = (Contents.Text) Encodings.decode(new byte[] {'c', 'a', 'f', (byte) 0xe9});
    assertThat(read.charset()).isEqualTo("windows-1252");
    assertThat(read.text().toString()).isEqualTo("café");
  }

  @Example
  void aCharacterTheCharsetCannotHoldIsNamedWithItsLine() {
    var refused = Encodings.encode("ok\nnot 中", "\n", "windows-1252");
    assertThat(refused)
        .isEqualTo(Result.err("Windows 1252 has no place for “中” (U+4E2D) on line 2"));
  }

  @Example
  void aNulIsBinary() {
    assertThat(Encodings.decode(new byte[] {'a', 0, 'b'})).isInstanceOf(Contents.Unreadable.class);
  }

  @Example
  void theStatusBarNamesCharsetsShortly() {
    assertThat(Encodings.shortLabel("windows-1252")).isEqualTo("Windows 1252");
    assertThat(Encodings.shortLabel("UTF-8")).isEqualTo("UTF-8");
    assertThat(Encodings.shortLabel("UTF-16LE")).isEqualTo("UTF-16 LE");
  }
}
