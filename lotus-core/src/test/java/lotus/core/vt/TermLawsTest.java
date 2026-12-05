package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cells;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;

/** A terminal's screen drawn as cells, and what keys, pastes and the mouse send: laws and examples. */
class TermLawsTest {

    static final TermCells.Palette PALETTE;

    static {
        var ansi = new ArrayList<lotus.api.Color>();
        for (int i = 0; i < 16; i++) {
            ansi.add(lotus.api.Color.rgb(i * 10, i * 5, 255 - i * 10));
        }
        PALETTE = new TermCells.Palette(lotus.api.Color.rgb(220, 220, 220), lotus.api.Color.rgb(20, 20, 20), ansi,
                lotus.api.Color.rgb(255, 200, 0), lotus.api.Color.rgb(60, 90, 160), 1);
    }

    @Provide
    Arbitrary<String> output() {
        var words = Arbitraries.strings().withChars("abcxyz 0123日本é\u0301\u0323\u200d").ofMinLength(0).ofMaxLength(30);
        var styles = Arbitraries.of("", "\\e[1m", "\\e[31m", "\\e[42m", "\\e[7m", "\\e[0m", "\\e[38;5;200m",
                "\\e[48;2;1;2;3m", "\\e[4m", "\\e[9m", "\\e[2m");
        var piece = net.jqwik.api.Combinators.combine(styles, words).as((s, w) -> s + w);
        return piece.list().ofMaxSize(8).map(l -> String.join("\r\n", l));
    }

    /** Law: each row of the cells reads as the screen's row, styles or not, wide characters or not. */
    @Property(tries = 300)
    void rowsReadBackAsTheScreensText(@ForAll("output") String text) {
        var screen = Vt.screen(20, 6, text);
        var cells = TermCells.of(screen, PALETTE, 0, Optional.empty(), true);
        for (int r = 0; r < screen.rows(); r++) {
            assertThat(cells.text(r)).as("row %d of %s", r, text).isEqualTo(screen.line(r).text().replace("\u0000", ""));
        }
    }

    /** Law: any bytes, any scroll and any selection give cells (the cells' own checks hold) and never throw. */
    @Property(tries = 300)
    void anyBytesGiveCells(@ForAll byte[] data, @ForAll @IntRange(min = 1, max = 30) int cols,
                           @ForAll @IntRange(min = 0, max = 20) int scroll, @ForAll @IntRange(max = 40) int from,
                           @ForAll @IntRange(max = 40) int to, @ForAll boolean focused) {
        var screen = Terminal.of(Screen.blank(cols, 4, 10)).feed(data).screen();
        var selection = new TermCells.Selection(new TermCells.Spot(TermCells.absolute(screen, scroll, 0) + from % 7, from),
                new TermCells.Spot(TermCells.absolute(screen, scroll, 0) + to % 7, to));
        var cells = TermCells.of(screen, PALETTE, scroll, Optional.of(selection), focused);
        assertThat(cells.columns()).isEqualTo(cols);
        TermCells.text(screen, selection);
    }

    /** Law: the rows remembered from earlier views change nothing: a view is the view a cold start draws. */
    @Property(tries = 200)
    void rememberedRowsDrawAsNewOnes(@ForAll("output") String first, @ForAll("output") String more,
                                     @ForAll @IntRange(max = 6) int scroll) {
        var before = Vt.screen(12, 4, first);
        var after = Terminal.of(before).feed(Vt.bytes(more.replace("\\e", "\u001b"))).screen();
        TermCells.of(before, PALETTE, scroll, Optional.empty(), true);
        var warm = TermCells.of(after, PALETTE, scroll, Optional.empty(), true);
        var other = new TermCells.Palette(PALETTE.foreground(), PALETTE.background(), PALETTE.ansi(),
                PALETTE.cursor(), lotus.api.Color.rgb(1, 2, 3));
        TermCells.of(after, other, scroll, Optional.empty(), true); // another palette forgets every row
        var cold = TermCells.of(after, PALETTE, scroll, Optional.empty(), true);
        assertThat(warm).isEqualTo(cold);
    }

    /** Law: with a least contrast, every run's text keeps it with its cell (unless the program hides it). */
    @Property(tries = 300)
    void textKeepsTheLeastContrast(@ForAll("output") String text, @ForAll boolean dark) {
        var light = new ArrayList<lotus.api.Color>();
        for (int c : new int[] {0x000000, 0xCD3131, 0x00BC00, 0x949800, 0x0451A5, 0xBC05BC, 0x0598BC, 0x555555,
                0x666666, 0xCD3131, 0x14CE14, 0xB5BA00, 0x0451A5, 0xBC05BC, 0x0598BC, 0xA5A5A5}) {
            light.add(lotus.api.Color.hex(c));
        }
        var ground = dark ? lotus.api.Color.hex(0x1F1F1F) : lotus.api.Color.hex(0xFFFFFF);
        var palette = new TermCells.Palette(dark ? lotus.api.Color.hex(0xCCCCCC) : lotus.api.Color.hex(0x3B3B3B), ground,
                light, lotus.api.Color.hex(0x005FB8), lotus.api.Color.hex(0xADD6FF), 4.5);
        var screen = Vt.screen(20, 6, text);
        var cells = TermCells.of(screen, palette, 0, Optional.empty(), true);
        for (var line : cells.lines()) {
            for (var run : line.runs()) {
                var bg = TermCells.over(run.look().background().orElse(ground), ground);
                var fg = TermCells.over(run.look().foreground(), bg);
                if (!run.look().foreground().equals(run.look().background().orElse(ground))
                        && run.look().foreground().alpha() == 255) {
                    assertThat(TermCells.contrast(fg, bg)).as("%s on %s", fg, bg).isGreaterThanOrEqualTo(4.49);
                }
            }
        }
    }

    @Provide
    Arbitrary<Integer> drawn() {
        return Arbitraries.oneOf(Arbitraries.integers().between(0x2500, 0x25FF),
                Arbitraries.integers().between(0xE0B0, 0xE0D7), Arbitraries.integers().between(0x1FB00, 0x1FB3B));
    }

    /**
     * Law: a drawing (box drawing, blocks, shapes, Powerline) keeps the colour the program gave it however little it
     * stands off its cell, while text beside it in the same colours is moved to keep the least contrast.
     */
    @Property(tries = 300)
    void drawingsKeepTheProgramsColours(@ForAll("drawn") int shape, @ForAll @IntRange(max = 0xFFFFFF) int fg,
                                        @ForAll @IntRange(max = 0xFFFFFF) int bg, @ForAll boolean apca) {
        var palette = PALETTE.contrast(apca ? 60 : 4.5, apca ? TermCells.Measure.APCA : TermCells.Measure.WCAG);
        var colours = "\u001b[38;2;%d;%d;%dm\u001b[48;2;%d;%d;%dm".formatted(fg >> 16, fg >> 8 & 255, fg & 255,
                bg >> 16, bg >> 8 & 255, bg & 255);
        var screen = Terminal.of(10, 2).feed(Vt.bytes(colours + Character.toString(shape) + "ab")).screen();
        var runs = TermCells.of(screen, palette, 0, Optional.empty(), true).lines().getFirst().runs();
        var drawing = runs.stream().filter(r -> r.column() == 0).findFirst().orElseThrow();
        assertThat(drawing.look().foreground()).isEqualTo(lotus.api.Color.hex(fg));
        var text = runs.stream().filter(r -> r.text().contains("ab")).findFirst().orElseThrow();
        assertThat(text.look().foreground()).isEqualTo(TermCells.readable(lotus.api.Color.hex(fg),
                lotus.api.Color.hex(bg), palette.contrast(), palette.measure()));
    }

    /** Law: what is composed shows at the cursor after the row's text, underlined, and the cursor follows it. */
    @Property(tries = 200)
    void composingShowsAtTheCursor(@ForAll @StringLength(max = 12) String before,
                                   @ForAll("composed") String composed) {
        var clean = before.replaceAll("[^a-z ]", "");
        var screen = Vt.screen(30, 3, "$ " + clean);
        var cells = TermCells.of(screen, PALETTE, 0, Optional.empty(), true);
        var shown = TermCells.composing(cells, composed, PALETTE);
        var row = shown.cursor().orElseThrow().row();
        assertThat(shown.text(row)).isEqualTo(("$ " + clean + composed).stripTrailing());
        int width = 0;
        for (int i = 0; i < composed.length(); ) {
            int cp = composed.codePointAt(i);
            width += Widths.of(cp);
            i += Character.charCount(cp);
        }
        assertThat(shown.cursor().orElseThrow().column()).isEqualTo(Math.min(29, cells.cursor().orElseThrow().column()
                + width));
        assertThat(TermCells.composing(cells, "", PALETTE)).isEqualTo(cells);
    }

    /**
     * Law: what is composed covers only its own cells: text after it on the row stays (a suggestion, the rest of an
     * input box), and it is drawn on the ground the program painted there.
     */
    @Property(tries = 200)
    void composingCoversOnlyItsOwnCells(@ForAll @StringLength(min = 1, max = 10) String after,
                                        @ForAll("composed") String composed) {
        var rest = after.replaceAll("[^a-z]", "x");
        // an input box: a grey ground over the whole row, the cursor at column 2, text after it
        var screen = Vt.screen(30, 3, "\u001b[48;5;240m\u001b[2K> " + " ".repeat(composedWidth(composed)) + rest
                + "\u001b[1;3H");
        var cells = TermCells.of(screen, PALETTE, 0, Optional.empty(), true);
        var shown = TermCells.composing(cells, composed, PALETTE);
        assertThat(shown.text(0)).isEqualTo(("> " + composed + rest).stripTrailing());
        var ground = cells.lines().getFirst().runs().getFirst().look().background();
        assertThat(shown.lines().getFirst().runs()).allSatisfy(r -> assertThat(r.look().background()).isEqualTo(ground));
        int covered = shown.lines().getFirst().runs().stream().mapToInt(Cells.Run::width).sum();
        assertThat(covered).as("the box's ground still reaches the row's end").isEqualTo(30);
    }

    private static int composedWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            width += Widths.of(cp);
            i += Character.charCount(cp);
        }
        return width;
    }

    @Provide
    Arbitrary<String> composed() {
        return Arbitraries.of("t", "ti", "tiê", "tiế", "tiếng", "Việt", "e\u0301", "日本");
    }

    private static Optional<String> link(Screen s, int row, int col) {
        return TermCells.linkAt(s, new TermCells.Spot(TermCells.absolute(s, 0, row), col));
    }

    @Example
    void aCommandClickFindsAddressesAndFileReferences() {
        var s = Vt.screen(40, 6, "see https://lotus.dev/docs. ok\r\nat src/main/Foo.java:12:5 boom\r\n"
                + "(x https://w.io/a_(b)) and words\r\n\\e]8;;https://osc.dev\\e\\here\\e]8;;\\e\\ there");
        assertThat(link(s, 0, 8)).contains("https://lotus.dev/docs");
        assertThat(link(s, 0, 2)).isEmpty();
        assertThat(link(s, 1, 5)).contains("src/main/Foo.java:12:5");
        assertThat(link(s, 2, 5)).contains("https://w.io/a_(b)");
        assertThat(link(s, 2, 25)).isEmpty();
        assertThat(link(s, 3, 1)).contains("https://osc.dev");
        assertThat(link(s, 3, 6)).isEmpty();
        var wrapped = Vt.screen(12, 4, "go https://example.com/very/long");
        assertThat(link(wrapped, 2, 1)).contains("https://example.com/very/long"); // rows that wrapped read as one
    }

    /** Law: scrolled back n rows, row r of the view is row r - n of the screen, or the scrollback's. */
    @Property(tries = 100)
    void scrollingShowsEarlierRows(@ForAll @IntRange(min = 1, max = 40) int lines,
                                   @ForAll @IntRange(min = 0, max = 50) int back) {
        var out = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            out.append("line ").append(i).append("\r\n");
        }
        var screen = Vt.screen(12, 4, out.toString());
        var cells = TermCells.of(screen, PALETTE, back, Optional.empty(), true);
        int shown = Math.min(back, TermCells.maxScroll(screen));
        for (int r = 0; r < screen.rows(); r++) {
            assertThat(cells.text(r)).isEqualTo(TermCells.lineAt(screen, TermCells.absolute(screen, shown, r)).text());
        }
        assertThat(cells.cursor().isPresent()).isEqualTo(shown == 0);
    }

    @Example
    void coloursComeFromThePaletteAndInverseSwapsThem() {
        var screen = Vt.screen(10, 2, "\\e[31mr\\e[0m \\e[7mi\\e[0m \\e[1;32mb");
        var row = TermCells.of(screen, PALETTE, 0, Optional.empty(), true).lines().getFirst().runs();
        assertThat(row.get(0).look().foreground()).isEqualTo(PALETTE.ansi().get(1));
        assertThat(row.get(1).look().foreground()).isEqualTo(PALETTE.background());
        assertThat(row.get(1).look().background()).contains(PALETTE.foreground());
        assertThat(row.get(2).look().foreground()).isEqualTo(PALETTE.ansi().get(10)); // bold green is bright
        assertThat(row.get(2).look().bold()).isTrue();
        assertThat(PALETTE.indexed(16)).isEqualTo(lotus.api.Color.rgb(0, 0, 0));
        assertThat(PALETTE.indexed(231)).isEqualTo(lotus.api.Color.rgb(255, 255, 255));
        assertThat(PALETTE.indexed(232)).isEqualTo(lotus.api.Color.rgb(8, 8, 8));
    }

    @Example
    void wideCharactersCoverTwoCells() {
        var screen = Vt.screen(10, 2, "a日本b");
        var runs = TermCells.of(screen, PALETTE, 0, Optional.empty(), true).lines().getFirst().runs();
        assertThat(runs).extracting(Cells.Run::column, Cells.Run::text, Cells.Run::width)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(0, "a", 1),
                        org.assertj.core.groups.Tuple.tuple(1, "日本", 4),
                        org.assertj.core.groups.Tuple.tuple(5, "b", 1));
    }

    @Example
    void theCursorFollowsTheScreenAndIsHollowWhenNotFocused() {
        var screen = Vt.screen(10, 3, "ab\r\ncd");
        var focused = TermCells.of(screen, PALETTE, 0, Optional.empty(), true).cursor().orElseThrow();
        assertThat(focused.row()).isEqualTo(1);
        assertThat(focused.column()).isEqualTo(2);
        assertThat(focused.shape()).isEqualTo(Cells.Cursor.Shape.BLOCK);
        assertThat(TermCells.of(screen, PALETTE, 0, Optional.empty(), false).cursor().orElseThrow().shape())
                .isEqualTo(Cells.Cursor.Shape.HOLLOW);
        var hidden = Vt.screen(10, 3, "\\e[?25l");
        assertThat(TermCells.of(hidden, PALETTE, 0, Optional.empty(), true).cursor()).isEmpty();
    }

    @Example
    void aSelectionIsDrawnAndReadsBack() {
        var screen = Vt.screen(12, 3, "hello world\r\nsecond");
        long top = TermCells.absolute(screen, 0, 0);
        var sel = new TermCells.Selection(new TermCells.Spot(top, 6), new TermCells.Spot(top + 1, 3));
        assertThat(TermCells.text(screen, sel)).isEqualTo("world\nsec");
        var runs = TermCells.of(screen, PALETTE, 0, Optional.of(sel), true).lines().getFirst().runs();
        assertThat(runs.getLast().look().background()).contains(PALETTE.selection());
        assertThat(TermCells.text(screen, TermCells.word(screen, new TermCells.Spot(top, 8)))).isEqualTo("world");
        assertThat(TermCells.text(screen, TermCells.row(screen, new TermCells.Spot(top + 1, 2)))).isEqualTo("second");
    }

    /** Law: a selection reads back as the text between its ends, whichever way it was made. */
    @Property(tries = 200)
    void aSelectionReadsTheSameBothWays(@ForAll @StringLength(max = 30) String text,
                                        @ForAll @IntRange(min = 0, max = 2) int r1, @ForAll @IntRange(max = 11) int c1,
                                        @ForAll @IntRange(min = 0, max = 2) int r2, @ForAll @IntRange(max = 11) int c2) {
        var screen = Vt.screen(12, 3, text.replaceAll("[\\p{Cntrl}]", "").replace("\\", ""));
        var a = new TermCells.Spot(TermCells.absolute(screen, 0, r1), c1);
        var b = new TermCells.Spot(TermCells.absolute(screen, 0, r2), c2);
        assertThat(TermCells.text(screen, new TermCells.Selection(a, b)))
                .isEqualTo(TermCells.text(screen, new TermCells.Selection(b, a)));
    }

    // ---- keys -------------------------------------------------------------------------------------

    @Provide
    Arbitrary<KeyCode> letters() {
        return Arbitraries.of(KeyCode.values()).filter(k -> k.name().length() == 1);
    }

    /** Law: Control with a letter sends the one control character of that letter, 1 to 26. */
    @Property
    void controlLettersAreControlCharacters(@ForAll("letters") KeyCode letter, @ForAll boolean shift) {
        var k = shift ? Keystroke.of(letter, Modifier.CONTROL, Modifier.SHIFT) : Keystroke.of(letter, Modifier.CONTROL);
        var sent = TermKeys.key(k, Set.of(), true).orElseThrow();
        assertThat(sent).hasSize(1);
        assertThat((int) sent.charAt(0)).isEqualTo(letter.name().charAt(0) - 'A' + 1);
    }

    /** Law: Alt that sends Escape puts Escape before what the key sends alone (letters and Enter, Backspace). */
    @Property
    void altSendsEscapeFirst(@ForAll("letters") KeyCode letter, @ForAll boolean ctrl) {
        var plain = ctrl ? Keystroke.of(letter, Modifier.CONTROL) : Keystroke.of(letter);
        var alt = ctrl ? Keystroke.of(letter, Modifier.CONTROL, Modifier.ALT) : Keystroke.of(letter, Modifier.ALT);
        var alone = TermKeys.key(plain, Set.of(), true).orElse(letter.name().toLowerCase());
        assertThat(TermKeys.key(alt, Set.of(), true)).contains(TermKeys.ESC + alone);
        assertThat(TermKeys.key(alt, Set.of(), false)).isEqualTo(ctrl ? Optional.of(alone) : Optional.empty());
        for (var key : List.of(KeyCode.ENTER, KeyCode.BACKSPACE)) {
            assertThat(TermKeys.key(Keystroke.of(key, Modifier.ALT), Set.of(), true))
                    .contains(TermKeys.ESC + TermKeys.key(Keystroke.of(key), Set.of(), true).orElseThrow());
        }
    }

    /** Law: application cursor mode changes only an unmodified arrow's '[' into 'O'. */
    @Property
    void applicationCursorKeys(@ForAll("arrows") KeyCode arrow, @ForAll boolean shift) {
        var k = shift ? Keystroke.of(arrow, Modifier.SHIFT) : Keystroke.of(arrow);
        var normal = TermKeys.key(k, Set.of(), true).orElseThrow();
        var app = TermKeys.key(k, EnumSet.of(Mode.APP_CURSOR_KEYS), true).orElseThrow();
        assertThat(app).isEqualTo(shift ? normal : normal.replace("[", "O"));
        assertThat(normal).startsWith(TermKeys.ESC + "[");
    }

    @Provide
    Arbitrary<KeyCode> arrows() {
        return Arbitraries.of(KeyCode.UP, KeyCode.DOWN, KeyCode.LEFT, KeyCode.RIGHT, KeyCode.HOME, KeyCode.END);
    }

    @Example
    void keysAsXtermSendsThem() {
        assertThat(TermKeys.key(Keystroke.of(KeyCode.ENTER), Set.of(), true)).contains("\r");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.BACKSPACE), Set.of(), true)).contains("\u007f");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.TAB, Modifier.SHIFT), Set.of(), true)).contains("\u001b[Z");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.UP, Modifier.CONTROL), Set.of(), true)).contains("\u001b[1;5A");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.DELETE), Set.of(), true)).contains("\u001b[3~");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.F1), Set.of(), true)).contains("\u001bOP");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.F5, Modifier.SHIFT), Set.of(), true)).contains("\u001b[15;2~");
        assertThat(TermKeys.key(Keystroke.of(KeyCode.C, Modifier.META), Set.of(), true)).isEmpty(); // ⌘C copies
        assertThat(TermKeys.key(Keystroke.of(KeyCode.A), Set.of(), true)).isEmpty(); // typed text
        assertThat(TermKeys.key(Keystroke.of(KeyCode.BRACKET_LEFT, Modifier.CONTROL), Set.of(), true))
                .contains("\u001b");
    }

    /** Law: a bracketed paste holds the text, line breaks as Enter, and cannot be closed from inside. */
    @Property(tries = 300)
    void pastesAreBracketedAndSafe(@ForAll @StringLength(max = 40) String text) {
        var raw = TermKeys.paste(text, Set.of());
        assertThat(raw).doesNotContain("\n");
        assertThat(raw).isEqualTo(text.replace("\r\n", "\r").replace('\n', '\r'));
        var wrapped = TermKeys.paste(text + "\u001b[201~", EnumSet.of(Mode.BRACKETED_PASTE));
        assertThat(wrapped).startsWith("\u001b[200~").endsWith("\u001b[201~");
        var inside = wrapped.substring(6, wrapped.length() - 6);
        assertThat(inside).doesNotContain("\u001b");
    }

    /** Law: an SGR mouse report carries the cell, from 1, and press or release. */
    @Property(tries = 200)
    void sgrMouseReportsCarryTheCell(@ForAll @IntRange(max = 400) int row, @ForAll @IntRange(max = 400) int col,
                                     @ForAll boolean press) {
        var modes = EnumSet.of(Mode.MOUSE_PRESS, Mode.MOUSE_SGR);
        Cells.Mouse m = press ? new Cells.Mouse.Press(row, col, 1, Set.of()) : new Cells.Mouse.Release(row, col);
        var sent = TermKeys.mouse(m, modes, 0).orElseThrow();
        assertThat(sent).isEqualTo("\u001b[<0;" + (col + 1) + ";" + (row + 1) + (press ? "M" : "m"));
    }

    @Example
    void theMouseIsSentOnlyWhenAskedFor() {
        var press = new Cells.Mouse.Press(1, 2, 1, Set.of());
        assertThat(TermKeys.mouse(press, Set.of(), 0)).isEmpty();
        assertThat(TermKeys.mouse(press, EnumSet.of(Mode.MOUSE_PRESS), 0)).contains("\u001b[M" + (char) 32
                + (char) 35 + (char) 34);
        var drag = new Cells.Mouse.Drag(0, 0);
        assertThat(TermKeys.mouse(drag, EnumSet.of(Mode.MOUSE_PRESS), 0)).isEmpty();
        assertThat(TermKeys.mouse(drag, EnumSet.of(Mode.MOUSE_DRAG, Mode.MOUSE_SGR), 0)).contains("\u001b[<32;1;1M");
        var wheel = new Cells.Mouse.Wheel(0, 0, -2f);
        assertThat(TermKeys.mouse(wheel, EnumSet.of(Mode.MOUSE_PRESS, Mode.MOUSE_SGR), -2))
                .contains("\u001b[<64;1;1M\u001b[<64;1;1M");
        assertThat(TermKeys.wheelAsKeys(EnumSet.of(Mode.ALTERNATE_SCROLL), true, 2)).contains("\u001b[B\u001b[B");
        assertThat(TermKeys.wheelAsKeys(EnumSet.of(Mode.ALTERNATE_SCROLL), false, 2)).isEmpty();
    }
}
