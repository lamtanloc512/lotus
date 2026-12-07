package lotus.core.vt;

import static lotus.core.vt.Vt.parse;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.core.vt.VtAction.Csi;
import lotus.core.vt.VtAction.Esc;
import lotus.core.vt.VtAction.Execute;
import lotus.core.vt.VtAction.Osc;
import lotus.core.vt.VtAction.Print;
import org.junit.jupiter.api.Test;

class VtParserTest {

  @Test
  void textAndControls() {
    assertThat(parse("ab\r\ncd"))
        .containsExactly(new Print("ab"), new Execute(13), new Execute(10), new Print("cd"));
  }

  @Test
  void csiWithMarkerParamsAndFinal() {
    assertThat(parse("\\e[?1049h")).containsExactly(new Csi('?', "", List.of(1049), 0, 'h'));
    assertThat(parse("\\e[12;34H")).containsExactly(new Csi(0, "", List.of(12, 34), 0, 'H'));
    assertThat(parse("\\e[m")).containsExactly(new Csi(0, "", List.of(), 0, 'm'));
    assertThat(parse("\\e[;5H")).containsExactly(new Csi(0, "", List.of(0, 5), 0, 'H'));
    assertThat(parse("\\e[1;H")).containsExactly(new Csi(0, "", List.of(1, 0), 0, 'H'));
    assertThat(parse("\\e[2 q")).containsExactly(new Csi(0, " ", List.of(2), 0, 'q'));
    assertThat(parse("\\e[!p")).containsExactly(new Csi(0, "!", List.of(), 0, 'p'));
  }

  @Test
  void colonSubParametersAreFlaggedNotLost() {
    var a = parse("\\e[38:2::10:20:30m").getFirst();
    assertThat(a).isEqualTo(new Csi(0, "", List.of(38, 2, 0, 10, 20, 30), 0b111110, 'm'));
  }

  @Test
  void numbersAreCappedAndExtraParametersDropped() {
    assertThat(parse("\\e[99999999H")).containsExactly(new Csi(0, "", List.of(65535), 0, 'H'));
    var many = "\\e[" + "1;".repeat(40) + "1m";
    assertThat(((Csi) parse(many).getFirst()).params()).hasSize(32);
  }

  @Test
  void controlsInsideASequenceRunAtOnce() {
    assertThat(parse("\\e[1\n;2H"))
        .containsExactly(new Execute(10), new Csi(0, "", List.of(1, 2), 0, 'H'));
  }

  @Test
  void cancelAbortsASequence() {
    assertThat(parse("\\e[12\u0018A")).containsExactly(new Print("A"));
    assertThat(parse("\\e[12\u001aA")).containsExactly(new Print("A"));
  }

  @Test
  void misplacedBytesMakeTheSequenceIgnored() {
    assertThat(parse("\\e[1?2mX")).containsExactly(new Print("X"));
    assertThat(parse("\\e[ 1mX")).containsExactly(new Print("X"));
  }

  @Test
  void escapeSequences() {
    assertThat(parse("\\e7\\e8")).containsExactly(new Esc("", '7'), new Esc("", '8'));
    assertThat(parse("\\e(0")).containsExactly(new Esc("(", '0'));
    assertThat(parse("\\e#8")).containsExactly(new Esc("#", '8'));
  }

  @Test
  void oscEndsAtBelOrSt() {
    assertThat(parse("\\e]0;my title\u0007")).containsExactly(new Osc(0, "my title"));
    assertThat(parse("\\e]2;t\\e\\x"))
        .containsExactly(new Osc(2, "t"), new Esc("", '\\'), new Print("x"));
    assertThat(parse("\\e]8;;http://x\u009c")).containsExactly(new Osc(8, ";http://x"));
    assertThat(parse("\\e]hello\u0007")).containsExactly(new Osc(-1, "hello"));
  }

  @Test
  void oscKeepsUnicodeAndDropsWhenCancelledOrHuge() {
    assertThat(parse("\\e]0;tiếng Việt 日本\u0007")).containsExactly(new Osc(0, "tiếng Việt 日本"));
    assertThat(parse("\\e]0;abc\u0018z")).containsExactly(new Print("z"));
    assertThat(parse("\\e]0;" + "x".repeat(100_000) + "\u0007y")).containsExactly(new Print("y"));
  }

  @Test
  void dcsAndApcStringsAreConsumed() {
    assertThat(parse("\\eP1$r0m\\e\\ok")).containsExactly(new Esc("", '\\'), new Print("ok"));
    assertThat(parse("\\e_Gi=1;AAAA\\e\\ok")).containsExactly(new Esc("", '\\'), new Print("ok"));
    assertThat(parse("\\ePzz\\e\\")).containsExactly(new Esc("", '\\'));
  }

  @Test
  void c1ControlsFromUnicode() {
    assertThat(parse("\u009b31m")).containsExactly(new Csi(0, "", List.of(31), 0, 'm'));
    assertThat(parse("a\u0085b"))
        .containsExactly(new Print("a"), new Execute(0x85), new Print("b"));
  }

  @Test
  void utf8SplitAcrossChunksStillDecodes() {
    var bytes = Vt.bytes("a€😀z");
    for (int cut = 0; cut <= bytes.length; cut++) {
      var first = VtParser.INITIAL.feed(bytes, 0, cut);
      var second = first.parser().feed(bytes, cut, bytes.length - cut);
      var all = new java.util.ArrayList<>(first.actions());
      all.addAll(second.actions());
      assertThat(Vt.merged(all)).as("cut at %d", cut).containsExactly(new Print("a€😀z"));
    }
  }

  @Test
  void invalidUtf8BecomesReplacementCharacters() {
    assertThat(
            parse(
                new String(
                    new byte[] {'a', (byte) 0xFF, 'b'},
                    java.nio.charset.StandardCharsets.ISO_8859_1)))
        .as("0xFF as a Latin-1 string is U+00FF, valid")
        .isNotEmpty();
    var parsed =
        VtParser.INITIAL.feed(
            new byte[] {
              'a',
              (byte) 0xFF,
              'b',
              (byte) 0xC0,
              (byte) 0x80,
              (byte) 0xE2,
              (byte) 0x82,
              'c',
              (byte) 0xED,
              (byte) 0xA0,
              (byte) 0x80,
              (byte) 0x80
            });
    assertThat(Vt.merged(parsed.actions()))
        .containsExactly(new Print("a\uFFFDb\uFFFD\uFFFD\uFFFDc\uFFFD\uFFFD"));
  }

  @Test
  void delIsIgnored() {
    assertThat(parse("a\u007fb")).containsExactly(new Print("ab"));
  }
}
