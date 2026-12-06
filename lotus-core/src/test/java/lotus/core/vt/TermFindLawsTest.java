package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Finding text in a terminal ({@link TermFind}) and drawing what was found ({@link TermCells#marked}). */
class TermFindLawsTest {

    private static final TermCells.Palette PALETTE = new TermCells.Palette(Color.hex(0xCCCCCC), Color.hex(0x1E1E1E),
            java.util.Collections.nCopies(16, Color.hex(0x808080)), Color.WHITE, Color.hex(0x264F78));

    @Provide
    Arbitrary<String> outputs() {
        var word = Arbitraries.of("ab", "Ab", "ba", "abab", "x", "漢字", "é", "  ", "AB");
        var line = word.list().ofMaxSize(8).map(ws -> String.join(" ", ws));
        return line.list().ofMinSize(1).ofMaxSize(30).map(ls -> String.join("\r\n", ls));
    }

    @Provide
    Arbitrary<String> queries() {
        return Arbitraries.of("ab", "AB", "b", "a b", "漢", "字 ", "é", "abab", "zz");
    }

    private static Screen screen(String output) {
        return Terminal.of(Screen.blank(12, 4, 20)).feed(Vt.bytes(output)).screen();
    }

    private static List<TermFind.Hit> all(Screen s, String query) {
        return TermFind.within(s, query, Long.MIN_VALUE, Long.MAX_VALUE);
    }

    private static String read(Screen s, TermFind.Hit h) {
        return TermCells.text(s, new TermCells.Selection(new TermCells.Spot(h.row(), h.from()),
                new TermCells.Spot(h.row(), h.to())));
    }

    /** Law: a hit's cells read as the query (copied text drops trailing blanks), with case only when it has a capital. */
    @Property(tries = 300)
    void aHitReadsAsTheQuery(@ForAll("outputs") String output, @ForAll("queries") String asked) {
        var s = screen(output);
        for (var h : all(s, asked)) {
            var query = asked.stripTrailing();
            var seen = read(s, h);
            if (TermFind.caseMatters(query)) {
                assertThat(seen).isEqualTo(query);
            } else {
                assertThat(seen).isEqualToIgnoringCase(query);
            }
        }
    }

    /** Law: the hits in a span of rows are the whole text's hits in those rows, in reading order. */
    @Property(tries = 200)
    void aSpanHoldsTheWholeTextsHitsInIt(@ForAll("outputs") String output, @ForAll("queries") String query) {
        var s = screen(output);
        var whole = all(s, query);
        assertThat(whole).isSorted();
        var rows = new ArrayList<TermFind.Hit>();
        for (long row = TermCells.first(s); row <= TermCells.last(s); row++) {
            rows.addAll(TermFind.within(s, query, row, row));
        }
        assertThat(rows).isEqualTo(whole);
        long top = TermCells.absolute(s, 2, 0);
        assertThat(TermFind.shown(s, query, 2)).isEqualTo(whole.stream()
                .filter(h -> h.row() >= top && h.row() < top + s.rows()).toList());
    }

    /** Law: a step goes to the next hit in reading order (the previous one backward), round past either end. */
    @Property(tries = 200)
    void aStepGoesToTheNeighbourRoundTheEnds(@ForAll("outputs") String output, @ForAll("queries") String query) {
        var s = screen(output);
        var whole = all(s, query);
        if (whole.isEmpty()) {
            assertThat(TermFind.step(s, query, Optional.empty(), false)).isEmpty();
            assertThat(TermFind.step(s, query, Optional.empty(), true)).isEmpty();
            return;
        }
        assertThat(TermFind.step(s, query, Optional.empty(), false)).contains(whole.getFirst());
        assertThat(TermFind.step(s, query, Optional.empty(), true)).contains(whole.getLast());
        for (int i = 0; i < whole.size(); i++) {
            var h = whole.get(i);
            var next = TermFind.step(s, query, Optional.of(h), false);
            var back = TermFind.step(s, query, Optional.of(h), true);
            assertThat(next).contains(whole.get((i + 1) % whole.size()));
            assertThat(back).contains(whole.get((i - 1 + whole.size()) % whole.size()));
            assertThat(TermFind.step(s, query, next, true)).contains(h);
        }
    }

    /** Law: a hit's place counts the hits before it; the total counts them all, up to the limit. */
    @Property(tries = 200)
    void aTallyPlacesEveryHit(@ForAll("outputs") String output, @ForAll("queries") String query) {
        var s = screen(output);
        var whole = all(s, query);
        for (int i = 0; i < whole.size(); i++) {
            assertThat(TermFind.tally(s, query, Optional.of(whole.get(i)), 10_000))
                    .isEqualTo(new TermFind.Tally(i + 1, whole.size(), false));
        }
        var capped = TermFind.tally(s, query, Optional.empty(), 3);
        assertThat(capped.total()).isEqualTo(Math.min(3, whole.size()));
        assertThat(capped.more()).isEqualTo(whole.size() > 3);
    }

    /** Law: marks put their cells on their ground and leave every other cell as it was. */
    @Property(tries = 200)
    void marksColourTheirCellsOnly(@ForAll("outputs") String output, @ForAll("queries") String query) {
        var s = screen(output);
        var cells = TermCells.of(s, PALETTE, 0, Optional.empty(), true);
        long top = TermCells.absolute(s, 0, 0);
        var ground = Color.hex(0xE2C08D);
        var marks = TermFind.shown(s, query, 0).stream()
                .map(h -> new TermCells.Mark((int) (h.row() - top), h.from(), h.to(), ground)).toList();
        var drawn = TermCells.marked(cells, marks, PALETTE);
        for (int row = 0; row < cells.rows(); row++) {
            for (int col = 0; col < cells.columns(); col++) {
                int r = row;
                int c = col;
                boolean in = marks.stream().anyMatch(m -> m.row() == r && m.from() <= c && m.to() > c);
                var after = runAt(drawn, row, col);
                var before = runAt(cells, row, col);
                if (in) {
                    assertThat(after).isPresent();
                    assertThat(after.get().look().background()).contains(ground);
                } else if (before.isPresent()) {
                    assertThat(after.map(Cells.Run::look)).contains(before.get().look());
                } else {
                    assertThat(after).isEmpty();
                }
            }
        }
        assertThat(text(drawn).replace(" ", "")).isEqualTo(text(cells).replace(" ", ""));
    }

    private static Optional<Cells.Run> runAt(Cells cells, int row, int col) {
        if (row >= cells.lines().size()) {
            return Optional.empty();
        }
        return cells.lines().get(row).runs().stream().filter(r -> r.column() <= col && r.end() > col).findFirst();
    }

    private static String text(Cells cells) {
        var out = new StringBuilder();
        for (var line : cells.lines()) {
            line.runs().forEach(r -> out.append(r.text()));
            out.append('\n');
        }
        return out.toString().stripTrailing();
    }

    @Example
    void wideCharactersAndCaseAreFound() {
        var s = screen("say 漢字 now\r\nSay it AGAIN");
        var wide = all(s, "字");
        assertThat(wide).hasSize(1);
        assertThat(wide.getFirst().to() - wide.getFirst().from()).isEqualTo(2);
        assertThat(all(s, "say")).hasSize(2);
        assertThat(all(s, "Say")).hasSize(1);
        assertThat(all(s, "again")).hasSize(1);
        assertThat(all(s, "")).isEmpty();
    }

    @Example
    void hitsInTheScrollbackStayOnTheirTextAsOutputGoesOn() {
        var t = Terminal.of(Screen.blank(20, 3, 50)).feed(Vt.bytes("needle one\r\n"));
        var hit = TermFind.step(t.screen(), "needle", Optional.empty(), true).orElseThrow();
        var later = t.feed(Vt.bytes("a\r\nb\r\nc\r\nd\r\n")).screen();
        assertThat(read(later, hit)).isEqualTo("needle");
        assertThat(TermFind.step(later, "needle", Optional.of(hit), false)).contains(hit);
    }
}
