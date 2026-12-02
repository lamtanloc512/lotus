package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Position;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Go to Line's rule: what a typed place means in a document. */
class GoToLineTest {

    private static final String TEXT = "alpha\n  beta\n\ngamma";

    @Example
    void aLineGoesToItsFirstColumn() {
        assertThat(GoToLine.target("2", TEXT)).contains(new Position(2, 1, 6, 0));
    }

    @Example
    void aLineAndColumnGoThere() {
        // line 2 starts at index 6: column 4 is index 9
        assertThat(GoToLine.target("2:4", TEXT)).contains(new Position(2, 4, 9, 0));
        assertThat(GoToLine.target(" 4:2 ", TEXT)).contains(new Position(4, 2, 15, 0));
    }

    @Example
    void aLinePastTheEndGoesToTheLastLine() {
        assertThat(GoToLine.target("99", TEXT)).contains(new Position(4, 1, 14, 0));
        assertThat(GoToLine.target("99999999999999999999999", TEXT)).contains(new Position(4, 1, 14, 0));
    }

    @Example
    void aColumnPastTheEndGoesToTheEndOfTheLine() {
        assertThat(GoToLine.target("1:99", TEXT)).contains(new Position(1, 6, 5, 0));
        assertThat(GoToLine.target("3:5", TEXT)).contains(new Position(3, 1, 13, 0)); // empty line
    }

    @Example
    void zeroAndNegativeNumbersGoToOne() {
        assertThat(GoToLine.target("0", TEXT)).contains(new Position(1, 1, 0, 0));
        assertThat(GoToLine.target("-7:-2", TEXT)).contains(new Position(1, 1, 0, 0));
    }

    @Example
    void aLineStartingWithTabsCountsDisplayColumns() {
        // one tab is 4 columns: "\tx" has x at column 5, index 7 in "a\n\tx" (line 2 starts at 2)
        var text = "a\n\tx";
        assertThat(GoToLine.target("2:5", text)).contains(new Position(2, 5, 3, 0));
        assertThat(GoToLine.target("2:1", text)).contains(new Position(2, 1, 2, 0));
        var twoTabs = "a\n\t\tx";
        assertThat(GoToLine.target("2:9", twoTabs)).contains(new Position(2, 9, 4, 0));
        assertThat(GoToLine.target("2:4", twoTabs)).contains(new Position(2, 1, 2, 0)); // inside the 1st tab
        assertThat(GoToLine.target("2:6", twoTabs)).contains(new Position(2, 5, 3, 0)); // inside the 2nd tab
    }

    @Example
    void aColumnInsideATabGoesToTheTab() {
        // "\tx": the tab covers columns 1-4, x is at column 5; columns 2-4 go to the tab
        var text = "\tx";
        assertThat(GoToLine.target("1:3", text)).contains(new Position(1, 1, 0, 0));
        assertThat(GoToLine.target("1:4", text)).contains(new Position(1, 1, 0, 0));
        assertThat(GoToLine.target("1:5", text)).contains(new Position(1, 5, 1, 0));
    }

    @Example
    void aTabInTheMiddleOfALine() {
        // "ab\tcd": a=1, b=2, tab covers 3-4, c=5, d=6
        var text = "ab\tcd";
        assertThat(GoToLine.target("1:3", text)).contains(new Position(1, 3, 2, 0));
        assertThat(GoToLine.target("1:4", text)).contains(new Position(1, 3, 2, 0));
        assertThat(GoToLine.target("1:5", text)).contains(new Position(1, 5, 3, 0));
        assertThat(GoToLine.target("1:99", text)).contains(new Position(1, 7, 5, 0));
    }

    @Example
    void textThatIsNotAPlaceGivesNothing() {
        assertThat(GoToLine.target("", TEXT)).isEmpty();
        assertThat(GoToLine.target("abc", TEXT)).isEmpty();
        assertThat(GoToLine.target("4:", TEXT)).isEmpty();
        assertThat(GoToLine.target("1:2:3", TEXT)).isEmpty();
        assertThat(GoToLine.target("4 5", TEXT)).isEmpty();
    }

    @Example
    void anEmptyDocumentHasOnePlace() {
        assertThat(GoToLine.target("3:3", "")).contains(new Position(1, 1, 0, 0));
    }

    @Property
    void theIndexIsAlwaysInsideTheDocumentAndOnTheLineAsked(
            @ForAll("documents") String text, @ForAll int line, @ForAll int column) {
        var at = GoToLine.target(line + ":" + column, text).orElseThrow();
        assertThat(at.index()).isBetween(0, text.length());
        assertThat(text.substring(0, at.index()).chars().filter(c -> c == '\n').count())
                .isEqualTo(at.line() - 1);
        assertThat(at.line()).isBetween(1, GoToLine.lineCount(text));
        assertThat(at.index() - GoToLine.lineStart(text, at.line())).isEqualTo(at.column() - 1);
    }

    @Property
    void aValidLineAndColumnSitOnThatLine(@ForAll("documents") String text, @ForAll("lineAndColumn") int[] lc) {
        int line = Math.min(lc[0], GoToLine.lineCount(text));
        var at = GoToLine.target(lc[0] + ":" + lc[1], text).orElseThrow();
        assertThat(at.line()).isEqualTo(line);
        assertThat(text.substring(0, at.index()).split("\n", -1)).hasSize(line);
    }

    @Property
    void aColumnWithTabsGoesToTheLargestReachableDisplayColumnNotPastIt(
            @ForAll("tabbedDocuments") String text, @ForAll("tabbedColumns") int column) {
        int line = 1;
        var at = GoToLine.target(line + ":" + column, text).orElseThrow();
        int start = GoToLine.lineStart(text, line);
        int end = text.indexOf('\n', start) < 0 ? text.length() : text.indexOf('\n', start);
        // every index a caret can rest on in this line, with the display column it shows
        int bestIndex = start;
        int bestColumn = 1;
        int col = 1;
        int k = start;
        while (k < end) {
            if (col <= column) {
                bestIndex = k;
                bestColumn = col;
            }
            int c = text.charAt(k);
            col += c == '\t' ? 4 - (col - 1) % 4 : 1;
            k++;
        }
        if (col <= column) {
            bestIndex = end;
            bestColumn = col;
        }
        assertThat(at.index()).isEqualTo(bestIndex);
        assertThat(at.column()).isEqualTo(bestColumn);
        assertThat(at.index()).isBetween(start, end);
    }

    @Provide
    Arbitrary<String> tabbedDocuments() {
        return Arbitraries.strings().withChars("ab\t\n").ofMaxLength(30);
    }

    @Provide
    Arbitrary<Integer> tabbedColumns() {
        return Arbitraries.integers().between(1, 30);
    }

    @Provide
    Arbitrary<String> documents() {
        return Arbitraries.strings().withChars("ab \n").ofMaxLength(40);
    }

    @Provide
    Arbitrary<int[]> lineAndColumn() {
        return Arbitraries.integers().between(1, 12).tuple2().map(t -> new int[] {t.get1(), t.get2()});
    }
}
