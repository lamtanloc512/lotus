package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import lotus.api.Syntax.Comment;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Toggle comment: line tokens and block pairs, by example and by law. */
class TextEditCommentTest {

    static final Comment SLASHES = new Comment.Line("//");
    static final Comment HASH = new Comment.Line("#");
    static final Comment HTML = new Comment.Block("<!--", "-->");

    /** {@code text} with the caret where {@code |} stands, or the selection between two of them. */
    static TextEdit at(String marked) {
        int first = marked.indexOf('|');
        int second = marked.indexOf('|', first + 1);
        var text = marked.replace("|", "");
        return second < 0 ? TextEdit.multiline(text).select(first, first)
                : TextEdit.multiline(text).select(first, second - 1);
    }

    static String shown(TextEdit e) {
        var sb = new StringBuilder(e.text().toString());
        if (e.hasSelection()) {
            sb.insert(e.selectionEnd(), '|').insert(e.selectionStart(), '|');
        } else {
            sb.insert(e.caret(), '|');
        }
        return sb.toString();
    }

    static String toggled(String marked, Comment how) {
        return shown(at(marked).toggleComment(how));
    }

    // ---- line comments -----------------------------------------------------------------------

    @Example
    void aBareCaretCommentsItsLineAndStaysOnItsCharacter() {
        assertThat(toggled("int x|;", SLASHES)).isEqualTo("// int x|;");
        assertThat(toggled("|int x;", SLASHES)).isEqualTo("// |int x;");
        assertThat(toggled("a\nint x;|\nb", SLASHES)).isEqualTo("a\n// int x;|\nb");
    }

    @Example
    void aCommentedLineUncommentsWithOneSpaceRemoved() {
        assertThat(toggled("// int x|;", SLASHES)).isEqualTo("int x|;");
        assertThat(toggled("//int x|;", SLASHES)).isEqualTo("int x|;");
        assertThat(toggled("//  two|", SLASHES)).isEqualTo(" two|");
        assertThat(toggled("# a|", HASH)).isEqualTo("a|");
    }

    @Example
    void theTokenGoesAtTheSmallestIndentSoTheyLineUp() {
        assertThat(toggled("|  a\n    b\n  c|", SLASHES)).isEqualTo("|  // a\n  //   b\n  // c|");
        assertThat(toggled("|\ta\n\t\tb|", HASH)).isEqualTo("|\t# a\n\t# \tb|");
    }

    @Example
    void blankLinesAreNeverChanged() {
        assertThat(toggled("|a\n\n  \nb|", SLASHES)).isEqualTo("// |a\n\n  \n// b|");
        assertThat(toggled("// |a\n\n  \n// b|", SLASHES)).isEqualTo("|a\n\n  \nb|");
        var blank = at("|  \n|");
        assertThat(blank.toggleComment(SLASHES)).isEqualTo(blank);
    }

    @Example
    void anyLineWithoutTheTokenMakesItACommentingNotAnUncommenting() {
        assertThat(toggled("|// a\nb|", SLASHES)).isEqualTo("// |// a\n// b|");
        assertThat(toggled("|// a\n\n// b|", SLASHES)).as("blank lines do not count").isEqualTo("|a\n\nb|");
    }

    @Example
    void aSelectionEndingAtALineStartLeavesThatLineOut() {
        assertThat(toggled("|a\nb\n|c", SLASHES)).isEqualTo("// |a\n// b\n|c");
        assertThat(toggled("|a\nb\nc|", SLASHES)).isEqualTo("// |a\n// b\n// c|");
        assertThat(toggled("a\n|b\n|c", SLASHES)).isEqualTo("a\n// |b\n|c");
    }

    @Example
    void theSelectionStaysOnTheSameText() {
        var e = at("x\n  one |two\n  three| four\ny");
        var commented = e.toggleComment(SLASHES);
        assertThat(commented.text().toString()).isEqualTo("x\n  // one two\n  // three four\ny");
        assertThat(commented.selected()).isEqualTo("two\n  // three");
        assertThat(shown(commented)).isEqualTo("x\n  // one |two\n  // three| four\ny");
        assertThat(commented.toggleComment(SLASHES)).isEqualTo(e);
    }

    @Example
    void aBackwardsSelectionKeepsItsDirection() {
        var e = TextEdit.multiline("a\nb").select(3, 0);
        var c = e.toggleComment(SLASHES);
        assertThat(c.text().toString()).isEqualTo("// a\n// b");
        assertThat(c.anchor()).isGreaterThan(c.caret());
    }

    @Example
    void noCommentSyntaxChangesNothing() {
        var e = at("a|b");
        assertThat(e.toggleComment(Comment.NONE)).isEqualTo(e);
    }

    // ---- block comments ----------------------------------------------------------------------

    @Example
    void aBlockPairWrapsTheLinesAndTakesOffAgain() {
        assertThat(toggled("  <p>hi|</p>", HTML)).isEqualTo("  <!-- <p>hi|</p> -->");
        assertThat(toggled("  <!-- <p>hi|</p> -->", HTML)).isEqualTo("  <p>hi|</p>");
        assertThat(toggled("<!--x|-->", HTML)).isEqualTo("x|");
        assertThat(toggled("<!-- | -->", HTML)).isEqualTo("|");
    }

    @Example
    void aBlockPairAroundSeveralLinesGoesBeforeTheFirstTextAndAfterTheLast() {
        assertThat(toggled("|  a\n  b  \n\n  c  |\nd", HTML)).isEqualTo("|  <!-- a\n  b  \n\n  c -->  |\nd");
        assertThat(toggled("|  <!-- a\n  b -->  |\nd", HTML)).isEqualTo("|  a\n  b  |\nd");
        assertThat(toggled("\n|\n  a\n\n|", new Comment.Block("/*", "*/"))).isEqualTo("\n|\n  /* a */\n\n|");
    }

    @Example
    void textThatOnlyStartsWithTheOpenerIsWrappedNotUnwrapped() {
        assertThat(toggled("<!-- a|", HTML)).isEqualTo("<!-- <!-- a| -->");
    }

    @Example
    void textHoldingTheCloserIsNotWrappedForItWouldEndTheCommentEarly() {
        assertThat(toggled("a|-->", HTML)).isEqualTo("a|-->");
        assertThat(toggled("a --> b|", HTML)).isEqualTo("a --> b|");
        assertThat(toggled("<!-->|", HTML)).as("opener and closer would overlap").isEqualTo("<!-->|");
        var css = new Comment.Block("/*", "*/");
        assertThat(toggled("|b();\n*/ c();|", css)).isEqualTo("|b();\n*/ c();|");
    }

    @Example
    void severalCommentsAreNotOneAndTheKeyLeavesThemAlone() {
        assertThat(toggled("<!-- a --> b <!-- c -->|", HTML)).isEqualTo("<!-- a --> b <!-- c -->|");
        var css = new Comment.Block("/*", "*/");
        assertThat(toggled("|/* a */\nb();\n/* c */|", css)).isEqualTo("|/* a */\nb();\n/* c */|");
        assertThat(toggled("<!-- a --><!-- b -->|", HTML)).isEqualTo("<!-- a --><!-- b -->|");
    }

    @Example
    void anOpenerInsideOneCommentIsNotAnotherComment() {
        assertThat(toggled("<!-- <!-- a|", HTML)).isEqualTo("<!-- <!-- <!-- a| -->");
        assertThat(toggled("<!-- <!-- a| -->", HTML)).isEqualTo("<!-- a|");
    }

    @Example
    void blankLinesAreLeftAloneByBlocksToo() {
        var blank = at("|  \n|");
        assertThat(blank.toggleComment(HTML)).isEqualTo(blank);
    }

    // ---- laws --------------------------------------------------------------------------------

    @Provide
    Arbitrary<String> documents() {
        var line = Arbitraries.of("a", "bb", "", "  c", "d e", "\tf", "   ", "    g", " // h", "# i", "<!-- j -->");
        return line.list().ofMinSize(1).ofMaxSize(6).map(ls -> String.join("\n", ls));
    }

    /** Lines no comment token is in, so that toggling can only comment. */
    @Provide
    Arbitrary<String> plain() {
        var line = Arbitraries.of("a", "bb", "", "  c", "d e", "\tf", "   ", "    g", "\t\th i");
        return line.list().ofMinSize(1).ofMaxSize(6).map(ls -> String.join("\n", ls));
    }

    @Provide
    Arbitrary<Comment> comments() {
        return Arbitraries.of(SLASHES, HASH, HTML, new Comment.Block("/*", "*/"));
    }

    static TextEdit edit(String text, int a, int b) {
        int n = text.length() + 1;
        return TextEdit.multiline(text).select(Math.floorMod(a, n), Math.floorMod(b, n));
    }

    @Property(tries = 500)
    void theNumberOfLinesNeverChanges(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                      @ForAll("comments") Comment how) {
        var next = edit(text, a, b).toggleComment(how);
        assertThat(next.text().toString().split("\n", -1)).hasSize(text.split("\n", -1).length);
        assertThat(next.anchor()).isBetween(0, next.text().toString().length());
        assertThat(next.caret()).isBetween(0, next.text().toString().length());
    }

    @Property(tries = 500)
    void blankLinesNeverChange(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                               @ForAll("comments") Comment how) {
        var before = text.split("\n", -1);
        var after = edit(text, a, b).toggleComment(how).text().toString().split("\n", -1);
        for (int i = 0; i < before.length; i++) {
            if (before[i].isBlank()) {
                assertThat(after[i]).isEqualTo(before[i]);
            }
        }
    }

    @Property(tries = 500)
    void linesOutsideTheSelectionNeverChange(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                             @ForAll("comments") Comment how) {
        var e = edit(text, a, b);
        int[] span = TextEditLinesLawsTest.touched(e);
        var before = text.split("\n", -1);
        var after = e.toggleComment(how).text().toString().split("\n", -1);
        for (int i = 0; i < before.length; i++) {
            if (i < span[0] || i > span[1]) {
                assertThat(after[i]).isEqualTo(before[i]);
            }
        }
    }

    @Property(tries = 600)
    void whereNoLineHasTheTokenTogglingTwiceGivesBackTheTextAndTheSelection(@ForAll("plain") String text,
                                                                           @ForAll int a, @ForAll int b,
                                                                           @ForAll boolean slashes) {
        var e = edit(text, a, b);
        var how = slashes ? SLASHES : HASH;
        var twice = e.toggleComment(how).toggleComment(how);
        assertThat(twice).isEqualTo(e);
    }

    /** Lines with openers and closers of both block syntaxes, whole and in pieces, and no doubled spaces. */
    @Provide
    Arbitrary<String> withDelimiters() {
        var line = Arbitraries.of("a", "bb", "", "  c", "d e", "\tf", "   ", "<!--", "-->", "<!-- j -->", "x --> y",
                "<!-- k", "m -->", "/*", "*/", "/* n */", "  /* o */", "p */ q /* r", "<!-->", "/*/", "-- >");
        return line.list().ofMinSize(1).ofMaxSize(6).map(ls -> String.join("\n", ls));
    }

    @Property(tries = 2000)
    void whenTogglingABlockCommentedTogglingAgainGivesBackTheTextAndTheSelection(
            @ForAll("withDelimiters") String text, @ForAll int a, @ForAll int b, @ForAll boolean html) {
        var e = edit(text, a, b);
        var how = html ? HTML : new Comment.Block("/*", "*/");
        var once = e.toggleComment(how);
        Assume.that(once.text().toString().length() > text.length());
        assertThat(once.toggleComment(how)).isEqualTo(e);
    }

    /**
     * Taking a comment off is not one to one ({@code <!--a-->} and {@code <!-- a -->} both give {@code a}), so
     * what it gives back is not always the original; it is a text that the next two toggles leave as it is.
     */
    @Property(tries = 2000)
    void whenTogglingABlockChangedAnythingTogglingTwiceMoreChangesNothingMore(
            @ForAll("withDelimiters") String text, @ForAll int a, @ForAll int b, @ForAll boolean html) {
        var e = edit(text, a, b);
        var how = html ? HTML : new Comment.Block("/*", "*/");
        var once = e.toggleComment(how);
        Assume.that(!once.equals(e));
        assertThat(once.toggleComment(how).toggleComment(how)).isEqualTo(once);
    }

    @Property(tries = 2000)
    void togglingABlockNeverLeavesAStrayCloserOrOpenerThatWasNotThere(@ForAll("withDelimiters") String text,
                                                                     @ForAll int a, @ForAll int b) {
        Assume.that(!text.contains("<!-->")); // an opener and a closer sharing characters cannot be counted apart
        var e = edit(text, a, b);
        var once = e.toggleComment(HTML);
        Assume.that(!once.equals(e));
        assertThat(count(once.text().toString(), "-->") - count(once.text().toString(), "<!--"))
                .as("closers minus openers").isEqualTo(count(text, "-->") - count(text, "<!--"));
    }

    private static int count(String text, String what) {
        int n = 0;
        for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1)) {
            n++;
        }
        return n;
    }

    @Property(tries = 600)
    void afterCommentingEveryNonBlankTouchedLineStartsWithTheTokenAfterItsIndent(@ForAll("documents") String text,
                                                                                @ForAll int a, @ForAll int b,
                                                                                @ForAll boolean slashes) {
        var e = edit(text, a, b);
        var token = slashes ? "//" : "#";
        int[] span = TextEditLinesLawsTest.touched(e);
        var lines = text.split("\n", -1);
        boolean allCommented = true;
        boolean anyText = false;
        for (int i = span[0]; i <= span[1]; i++) {
            if (!lines[i].isBlank()) {
                anyText = true;
                allCommented &= lines[i].stripLeading().startsWith(token);
            }
        }
        Assume.that(anyText && !allCommented);
        var after = e.toggleComment(new Comment.Line(token)).text().toString().split("\n", -1);
        for (int i = span[0]; i <= span[1]; i++) {
            if (!lines[i].isBlank()) {
                assertThat(after[i].stripLeading()).startsWith(token);
            }
        }
    }

    @Property(tries = 600)
    void commentingKeepsTheSelectedTextAndABareCaretOnItsCharacter(@ForAll("plain") String text, @ForAll int a,
                                                                   @ForAll int b) {
        var e = edit(text, a, b);
        var c = e.toggleComment(SLASHES);
        assertThat(c.selected().replace("// ", "")).isEqualTo(e.selected());
        if (!e.hasSelection() && e.caret() < text.length() && !c.equals(e)) {
            assertThat(c.text().toString().charAt(c.caret())).isEqualTo(text.charAt(e.caret()));
        }
    }
}
