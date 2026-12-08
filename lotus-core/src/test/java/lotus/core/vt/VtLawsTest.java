package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of the parser, the screen and their composition, over streams that look like terminal
 * output.
 */
class VtLawsTest {

  private static final String ESC = "\u001b";

  private static final Arbitrary<String> NUMBER =
      Arbitraries.frequencyOf(
          Tuple.of(3, Arbitraries.just("")),
          Tuple.of(6, Arbitraries.integers().between(0, 30).map(String::valueOf)),
          Tuple.of(1, Arbitraries.integers().between(0, 70000).map(String::valueOf)));

  private static final Arbitrary<String> TEXT =
      Arbitraries.of(
              "a", "b", "z", "Z", " ", "0", "~", "é", "日", "本", "😀", "\u0301", "\u200d", "ế",
              "\uFFFD")
          .list()
          .ofMinSize(1)
          .ofMaxSize(12)
          .map(l -> String.join("", l));

  private static final Arbitrary<String> CONTROL =
      Arbitraries.of(
          "\r", "\n", "\t", "\b", "\u000b", "\u000c", "\u000e", "\u000f", "\u0007", "\u0000",
          "\u007f", "\u0085", "\u0084", "\u008d", "\u0088");

  private static final Arbitrary<String> SGR =
      Arbitraries.of(
              "0",
              "1",
              "2",
              "3",
              "4",
              "4:3",
              "5",
              "7",
              "8",
              "9",
              "22",
              "24",
              "27",
              "30",
              "37",
              "38;5;12",
              "38;2;1;2;3",
              "38:2::4:5:6",
              "39",
              "41",
              "48;5;200",
              "48;2;9;9;9",
              "49",
              "90",
              "107",
              "38",
              "48;2")
          .list()
          .ofMaxSize(4)
          .map(l -> ESC + "[" + String.join(";", l) + "m");

  private static final Arbitrary<String> CSI =
      Arbitraries.of(
              "@", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "P", "S", "T",
              "X", "Z", "`", "a", "b", "d", "e", "f", "g", "h", "l", "n", "r", "s", "u", "c", "t",
              "q", "z")
          .flatMap(f -> NUMBER.list().ofMaxSize(3).map(ps -> ESC + "[" + String.join(";", ps) + f));

  private static final Arbitrary<String> SCREEN_MODES =
      Arbitraries.of(
              "?1", "?5", "?6", "?7", "?25", "?1000", "?1002", "?1003", "?1004", "?1006", "?1007",
              "?2004", "?2026", "?12", "4", "20")
          .flatMap(m -> Arbitraries.of("h", "l").map(f -> ESC + "[" + m + f));

  private static final Arbitrary<String> ALT_MODES =
      Arbitraries.of("?47", "?1047", "?1048", "?1049")
          .flatMap(m -> Arbitraries.of("h", "l").map(f -> ESC + "[" + m + f));

  private static final Arbitrary<String> ESCAPES =
      Arbitraries.of(
          ESC + "7",
          ESC + "8",
          ESC + "D",
          ESC + "E",
          ESC + "M",
          ESC + "H",
          ESC + "(0",
          ESC + "(B",
          ESC + ")0",
          ESC + "#8",
          ESC + "=",
          ESC + ">",
          ESC + "[!p",
          ESC + "[2 q",
          ESC + "]0;a title\u0007",
          ESC + "]2;x" + ESC + "\\",
          ESC + "Pq;" + ESC + "\\",
          ESC + "_x\u0007" + ESC + "\\");

  private static final Arbitrary<String> RESET = Arbitraries.just(ESC + "c");

  private static Arbitrary<byte[]> encoded(Arbitrary<String> strings) {
    return strings.map(s -> s.getBytes(StandardCharsets.UTF_8));
  }

  private static Arbitrary<byte[]> raw() {
    return Arbitraries.bytes().array(byte[].class).ofMaxSize(8);
  }

  private static Arbitrary<byte[]> rawWithoutEsc() {
    return Arbitraries.bytes()
        .filter(b -> b != 0x1B && b != (byte) 0xC2)
        .array(byte[].class)
        .ofMaxSize(8);
  }

  private static byte[] concat(List<byte[]> parts) {
    var out = new ByteArrayOutputStream();
    parts.forEach(out::writeBytes);
    return out.toByteArray();
  }

  /**
   * Terminal-like streams: text, controls, SGR, CSI, modes (the alternate screen too), escapes,
   * reset, raw bytes.
   */
  @Provide
  Arbitrary<byte[]> streams() {
    return Arbitraries.frequencyOf(
            Tuple.of(8, encoded(TEXT)),
            Tuple.of(4, encoded(CONTROL)),
            Tuple.of(4, encoded(SGR)),
            Tuple.of(8, encoded(CSI)),
            Tuple.of(2, encoded(SCREEN_MODES)),
            Tuple.of(2, encoded(ALT_MODES)),
            Tuple.of(2, encoded(ESCAPES)),
            Tuple.of(1, encoded(RESET)),
            Tuple.of(3, raw()))
        .list()
        .ofMaxSize(40)
        .map(VtLawsTest::concat);
  }

  /**
   * Streams that change what is on the screen but never leave or enter the alternate screen, reset,
   * or resize.
   */
  @Provide
  Arbitrary<byte[]> contentStreams() {
    return Arbitraries.frequencyOf(
            Tuple.of(8, encoded(TEXT)),
            Tuple.of(4, encoded(CONTROL)),
            Tuple.of(4, encoded(SGR)),
            Tuple.of(8, encoded(CSI)),
            Tuple.of(2, encoded(SCREEN_MODES)),
            Tuple.of(2, encoded(ESCAPES)),
            Tuple.of(3, rawWithoutEsc()))
        .list()
        .ofMaxSize(40)
        .map(VtLawsTest::concat);
  }

  @Provide
  Arbitrary<List<Integer>> cuts() {
    return Arbitraries.integers().between(0, 100_000).list().ofMaxSize(12);
  }

  @Provide
  Arbitrary<Screen> screens() {
    return Arbitraries.integers()
        .between(1, 12)
        .flatMap(c ->
            Arbitraries.integers()
                .between(1, 8)
                .flatMap(
                    r -> Arbitraries.integers().between(0, 5).map(sb -> Screen.blank(c, r, sb))));
  }

  @Provide
  Arbitrary<int[]> sizes() {
    return Arbitraries.integers()
        .between(1, 14)
        .flatMap(c -> Arbitraries.integers().between(1, 10).map(r -> new int[] {c, r}));
  }

  private static void assertSound(Screen s) {
    assertThat(s.lines()).hasSize(s.rows());
    for (var l : s.lines()) {
      assertThat(l.cols()).isEqualTo(s.cols());
    }
    var c = s.cursor();
    assertThat(c.row()).isBetween(0, s.rows() - 1);
    assertThat(c.col()).isBetween(0, s.cols() - 1);
    assertThat(s.scrollTop()).isBetween(0, s.scrollBottom());
    assertThat(s.scrollBottom()).isLessThan(s.rows());
    assertThat(s.scrollbackSize()).isLessThanOrEqualTo(s.scrollbackLimit());
    assertWide(s);
    if (s.altScreen()) {
      assertThat(s.scrollbackSize()).isZero();
    }
  }

  private static void assertWide(Screen s) {
    for (var l : s.lines()) {
      for (int i = 0; i < l.cols(); i++) {
        var cell = l.cell(i);
        if (cell.width() == 2) {
          assertThat(i + 1).isLessThan(l.cols());
          assertThat(l.cell(i + 1).width()).isZero();
        }
        if (cell.width() == 0) {
          assertThat(i).isPositive();
          assertThat(l.cell(i - 1).width()).isEqualTo(2);
        }
      }
    }
  }

  // ---- parser laws

  @Property
  void parserChunkingGivesTheSameActions(
      @ForAll("streams") byte[] data, @ForAll("cuts") List<Integer> cuts) {
    var whole = VtParser.INITIAL.feed(data).actions();
    var points = new ArrayList<Integer>(List.of(0, data.length));
    cuts.forEach(c -> points.add(Math.floorMod(c, data.length + 1)));
    points.sort(null);
    var parser = VtParser.INITIAL;
    var all = new ArrayList<VtAction>();
    for (int i = 0; i + 1 < points.size(); i++) {
      var parsed = parser.feed(data, points.get(i), points.get(i + 1) - points.get(i));
      parser = parsed.parser();
      all.addAll(parsed.actions());
    }
    assertThat(Vt.merged(all)).isEqualTo(Vt.merged(whole));
  }

  @Property
  void parserAcceptsAnyBytesAndPrintsOnlyValidText(@ForAll byte[] data) {
    for (var a : VtParser.INITIAL.feed(data).actions()) {
      if (a instanceof VtAction.Print(var text)) {
        assertThat(text).isNotEmpty();
        text.codePoints()
            .forEach(cp -> {
              assertThat(cp).isGreaterThanOrEqualTo(0x20).isNotEqualTo(0x7F);
              assertThat(cp < 0x80 || cp >= 0xA0).isTrue();
              assertThat(cp >= 0xD800 && cp <= 0xDFFF || cp > 0x10FFFF).isFalse();
            });
      }
    }
  }

  @Property
  void parserDecodesWhatUtf8Encodes(
      @ForAll("texts") String text, @ForAll("cuts") List<Integer> cuts) {
    var data = text.getBytes(StandardCharsets.UTF_8);
    var t = Vt.feedCut(Terminal.of(Screen.blank(Math.max(1, text.length() * 2), 1)), data, cuts);
    var parsed = Vt.merged(VtParser.INITIAL.feed(data).actions());
    assertThat(parsed).isEqualTo(text.isEmpty() ? List.of() : List.of(new VtAction.Print(text)));
    assertThat(t.screen())
        .isEqualTo(
            Terminal.of(Screen.blank(Math.max(1, text.length() * 2), 1)).feed(data).screen());
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of("a", "Z", "é", "日", "😀", "€", " ", "x", "ế", "~")
        .list()
        .ofMaxSize(20)
        .map(l -> String.join("", l));
  }

  // ---- screen laws

  @Property
  void screenChunkingGivesTheSameScreenAndReplies(
      @ForAll("screens") Screen start,
      @ForAll("streams") byte[] data,
      @ForAll("cuts") List<Integer> cuts) {
    var whole = Terminal.of(start).feed(data);
    var chunked = Vt.feedCut(Terminal.of(start), data, cuts);
    assertThat(chunked.screen()).isEqualTo(whole.screen());
    assertThat(chunked.reply()).isEqualTo(whole.reply());
  }

  @Property
  void anyBytesApplyAndTheCursorStaysInsideTheGrid(
      @ForAll("screens") Screen start, @ForAll("streams") byte[] data) {
    assertSound(Terminal.of(start).feed(data).screen());
  }

  @Property
  void rawBytesApplyAndTheCursorStaysInsideTheGrid(
      @ForAll("screens") Screen start, @ForAll byte[] data) {
    assertSound(Terminal.of(start).feed(data).screen());
  }

  @Property
  void applyLeavesItsInputAlone(
      @ForAll("screens") Screen start,
      @ForAll("streams") byte[] first,
      @ForAll("streams") byte[] second) {
    var mid = Terminal.of(start).feed(first);
    var snapshot = mid.screen().apply(List.of()).screen();
    var again = mid.feed(second);
    assertThat(mid.screen()).isEqualTo(snapshot);
    assertThat(mid.feed(second).screen()).isEqualTo(again.screen());
  }

  @Property
  void resizeKeepsTheGridAndTheCursorSound(
      @ForAll("screens") Screen start,
      @ForAll("streams") byte[] data,
      @ForAll("sizes") int[] size,
      @ForAll("streams") byte[] more) {
    var t = Terminal.of(start).feed(data).resize(size[0], size[1]);
    assertThat(t.screen().cols()).isEqualTo(size[0]);
    assertThat(t.screen().rows()).isEqualTo(size[1]);
    assertSound(t.screen());
    assertSound(t.feed(more).screen());
  }

  @Provide
  Arbitrary<String> reflowText() {
    var word = Arbitraries.strings().withChars("abcxyz 日本éệ").ofMinLength(0).ofMaxLength(25);
    return word.list().ofMaxSize(12).map(l -> String.join("\r\n", l));
  }

  /** Each logical line of {@code s}'s whole text, its trailing blanks dropped. */
  private static List<String> logical(Screen s) {
    var out = new ArrayList<String>();
    for (var line : s.transcript().split("\n", -1)) {
      out.add(line.stripTrailing());
    }
    while (!out.isEmpty() && out.getLast().isEmpty()) {
      out.removeLast();
    }
    return out;
  }

  /**
   * Law: the scrollback never holds more than its limit, and the count of rows that scrolled off
   * only grows (a reset aside) and is at least what the scrollback holds.
   */
  @Property(tries = 300)
  void theScrollbackIsBoundedAndItsCountOnlyGrows(
      @ForAll("screens") Screen start,
      @ForAll("streams") byte[] first,
      @ForAll("streams") byte[] second) {
    var a = Terminal.of(start).feed(first);
    var b = a.feed(second);
    for (var s : List.of(a.screen(), b.screen())) {
      assertThat(s.scrollbackSize()).isLessThanOrEqualTo(s.scrollbackLimit());
      assertThat(s.scrolledOff()).isGreaterThanOrEqualTo(s.scrollbackSize());
    }
    var tail =
        new String(first, StandardCharsets.ISO_8859_1).substring(Math.max(0, first.length - 1))
            + new String(second, StandardCharsets.ISO_8859_1);
    if (!tail.contains("\u001bc")) {
      assertThat(b.screen().scrolledOff()).isGreaterThanOrEqualTo(a.screen().scrolledOff());
    }
  }

  /** Law: wrapping again at any width keeps every character of every logical line, in order. */
  @Property(tries = 300)
  void reflowKeepsEveryCharacterInOrder(
      @ForAll("reflowText") String text, @ForAll("sizes") int[] from, @ForAll("sizes") int[] to) {
    var s =
        Terminal.of(Screen.blank(Math.max(2, from[0]), from[1], 1000))
            .feed(Vt.bytes(text))
            .screen();
    var resized = s.resize(Math.max(2, to[0]), to[1]);
    assertThat(logical(resized)).isEqualTo(logical(s));
    assertSound(resized);
  }

  /** Law: resizing and resizing back keeps the text, the scrollback's too. */
  @Property(tries = 300)
  void resizeThenResizeBackKeepsTheText(
      @ForAll("reflowText") String text, @ForAll("sizes") int[] from, @ForAll("sizes") int[] to) {
    var s =
        Terminal.of(Screen.blank(Math.max(2, from[0]), from[1], 1000))
            .feed(Vt.bytes(text))
            .screen();
    var back = s.resize(Math.max(2, to[0]), to[1]).resize(s.cols(), s.rows());
    assertThat(logical(back)).isEqualTo(logical(s));
  }

  /** Law: after a resize the cursor is on the character it was on. */
  @Property(tries = 300)
  void reflowKeepsTheCursorOnItsCharacter(
      @ForAll("reflowText") String text,
      @ForAll @IntRange(max = 30) int back,
      @ForAll("sizes") int[] to) {
    var s =
        Terminal.of(Screen.blank(9, 5, 1000))
            .feed(Vt.bytes(text + "\u001b[" + back + "D"))
            .screen();
    var c = s.cursor();
    var under = s.line(c.row()).cell(c.col());
    var resized = s.resize(Math.max(2, to[0]), to[1]);
    var d = resized.cursor();
    if (!under.text().isBlank() && under.width() > 0) {
      assertThat(resized.line(d.row()).cell(d.col()).text()).isEqualTo(under.text());
    }
  }

  /**
   * Law: at a shell's prompt (OSC 133 A), a resize leaves the shell the rows it drew: moving up by
   * them, erasing and drawing the prompt again at the new width gives the text there was, with no
   * copy of the old prompt, as zsh does on SIGWINCH.
   */
  @Property(tries = 300)
  void aPromptRedrawnAfterAResizeLeavesNoTrace(
      @ForAll("reflowText") String before,
      @ForAll("reflowText") String prompt,
      @ForAll("sizes") int[] from,
      @ForAll("sizes") int[] to) {
    var marked =
        Terminal.of(Screen.blank(Math.max(2, from[0]), from[1], 1000))
            .feed(Vt.bytes(before + "\r\n" + ESC + "]133;A\u0007"));
    long start = marked.screen().scrolledOff() + marked.screen().cursor().row();
    var drawn = marked.feed(Vt.bytes(prompt));
    var s = drawn.screen();
    long up = s.scrolledOff() + s.cursor().row() - start;
    Assume.that(up < Math.min(from[1], to[1]));
    var redrawn =
        drawn
            .resize(Math.max(2, to[0]), to[1])
            .feed(Vt.bytes("\r" + (up > 0 ? ESC + "[" + up + "A" : "") + ESC + "[J" + prompt));
    assertThat(logical(redrawn.screen())).isEqualTo(logical(s));
    assertSound(redrawn.screen());
  }

  @Property
  void resizeToTheSameSizeKeepsTheText(
      @ForAll("screens") Screen start, @ForAll("contentStreams") byte[] data) {
    var s = Terminal.of(start).feed(data).screen();
    assertThat(s.resize(s.cols(), s.rows()).transcript()).isEqualTo(s.transcript());
  }

  @Property
  void alternateScreenRestoresThePrimaryUntouched(
      @ForAll("screens") Screen start,
      @ForAll("contentStreams") byte[] before,
      @ForAll("contentStreams") byte[] inside) {
    var primary = Terminal.of(start).feed(before).feed(new byte[] {0x18});
    var alt = primary.feed(Vt.bytes(ESC + "[?1049h")).feed(inside);
    assertThat(alt.screen().altScreen()).isTrue();
    var back = alt.feed(Vt.bytes(ESC + "[?1049l"));
    assertThat(back.screen().altScreen()).isFalse();
    assertThat(back.screen().lines()).isEqualTo(primary.screen().lines());
    assertThat(back.screen().scrollback()).isEqualTo(primary.screen().scrollback());
    var was = primary.screen().cursor();
    var is = back.screen().cursor();
    assertThat(List.of(is.row(), is.col(), is.pendingWrap()))
        .isEqualTo(List.of(was.row(), was.col(), was.pendingWrap()));
  }

  @Property
  void resetGivesABlankScreen(@ForAll("screens") Screen start, @ForAll("streams") byte[] data) {
    var s = Terminal.of(start).feed(data).feed(Vt.bytes(ESC + "c")).screen();
    assertThat(s).isEqualTo(Screen.blank(start.cols(), start.rows(), start.scrollbackLimit()));
  }

  // ---- text laws

  @Provide
  Arbitrary<String> plain() {
    return Arbitraries.strings()
        .withCharRange('!', '~')
        .withChars(' ')
        .ofMinLength(1)
        .ofMaxLength(60)
        .map(s -> s.stripTrailing())
        .filter(s -> !s.isEmpty());
  }

  @Provide
  Arbitrary<List<String>> plainLines() {
    return plain().list().ofMinSize(1).ofMaxSize(6);
  }

  @Provide
  Arbitrary<String> plainWide() {
    return Arbitraries.of("a", "b", " ", "é", "日", "本", "😀", "Z", "9", "~")
        .list()
        .ofMinSize(1)
        .ofMaxSize(30)
        .map(l -> String.join("", l).stripTrailing())
        .filter(s -> !s.isEmpty());
  }

  @Property
  void plainTextReadsBackFromAWideEnoughScreen(
      @ForAll("plain") String text, @ForAll("cuts") List<Integer> cuts) {
    var t = Vt.feedCut(Terminal.of(text.length() + 1, 1), Vt.bytes(text), cuts);
    assertThat(t.screen().text()).isEqualTo(text);
    assertThat(t.screen().cursor().row()).isZero();
  }

  @Property
  void wideTextReadsBackFromAWideEnoughScreen(@ForAll("plainWide") String text) {
    var s = Terminal.of(text.length() * 2 + 1, 1).feed(Vt.bytes(text)).screen();
    assertThat(s.text()).isEqualTo(text);
  }

  @Property
  void textWithLineBreaksReadsBackAsLines(@ForAll("plainLines") List<String> lines) {
    var text = String.join("\r\n", lines);
    int cols = lines.stream().mapToInt(String::length).max().orElse(1) + 1;
    var s = Terminal.of(cols, lines.size()).feed(Vt.bytes(text)).screen();
    assertThat(s.text()).isEqualTo(String.join("\n", lines).stripTrailing());
  }

  @Property
  void wrappedTextReadsBackAsOneLine(@ForAll("plain") String text, @ForAll("narrow") int cols) {
    int rows = text.length() / cols + 2;
    var s = Terminal.of(cols, rows).feed(Vt.bytes(text)).screen();
    assertThat(s.text()).isEqualTo(text);
    assertThat(s.scrollbackSize()).isZero();
  }

  @Provide
  Arbitrary<Integer> narrow() {
    return Arbitraries.integers().between(1, 20);
  }

  @Property
  void textThatScrollsOffReadsBackFromTheTranscript(@ForAll("plainLines") List<String> lines) {
    var text = String.join("\r\n", lines);
    int cols = lines.stream().mapToInt(String::length).max().orElse(1) + 1;
    var s = Terminal.of(Screen.blank(cols, 3, 1000)).feed(Vt.bytes(text)).screen();
    assertThat(s.transcript()).isEqualTo(String.join("\n", lines).stripTrailing());
  }
}
