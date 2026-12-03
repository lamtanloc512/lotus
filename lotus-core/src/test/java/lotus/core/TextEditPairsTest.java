package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import lotus.api.Indent;
import lotus.api.Syntax;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Closing brackets and quotes as they are typed: the rules, one example each, and their laws. */
class TextEditPairsTest {

    static final Syntax CODE = Syntax.of("()[]{}", "\"'`");
    static final Indent TABS = Indent.TABS;

    /** {@code text} with the caret where {@code |} stands (or the selection between two of them). */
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

    static String typed(String marked, String c) {
        return shown(at(marked).type(c, TABS, CODE));
    }

    // ---- opening ------------------------------------------------------------------------------

    @Example
    void anOpenerBringsItsCloserAndTheCaretStandsBetween() {
        assertThat(typed("|", "(")).isEqualTo("(|)");
        assertThat(typed("|", "[")).isEqualTo("[|]");
        assertThat(typed("|", "{")).isEqualTo("{|}");
        assertThat(typed("call|", "(")).isEqualTo("call(|)");
        assertThat(typed("a|\nb", "(")).isEqualTo("a(|)\nb");
    }

    @Example
    void itPairsBeforeWhiteSpaceAndBeforeACloser() {
        assertThat(typed("|  x", "(")).isEqualTo("(|)  x");
        assertThat(typed("a|\tb", "[")).isEqualTo("a[|]\tb");
        assertThat(typed("f(|)", "[")).isEqualTo("f([|])");
        assertThat(typed("[|]", "{")).isEqualTo("[{|}]");
    }

    @Example
    void beforeAWordOrAnOpenerNothingExtraIsInserted() {
        assertThat(typed("|word", "(")).isEqualTo("(|word");
        assertThat(typed("|1", "[")).isEqualTo("[|1");
        assertThat(typed("|(", "(")).isEqualTo("(|(");
        assertThat(typed("|\"", "(")).isEqualTo("(|\"");
    }

    @Example
    void aQuoteIsNotPairedAfterALetterOrDigit() {
        assertThat(typed("don|", "'")).isEqualTo("don'|");
        assertThat(typed("x2|", "\"")).isEqualTo("x2\"|");
        assertThat(typed("é|", "'")).isEqualTo("é'|");
    }

    @Example
    void aQuoteIsPairedAfterOtherCharactersAndAtTheLineStart() {
        assertThat(typed("|", "\"")).isEqualTo("\"|\"");
        assertThat(typed("say |", "'")).isEqualTo("say '|'");
        assertThat(typed("f(|)", "\"")).isEqualTo("f(\"|\")");
        assertThat(typed("a = |", "`")).isEqualTo("a = `|`");
        assertThat(typed("x\n|", "\"")).isEqualTo("x\n\"|\"");
    }

    @Example
    void aQuoteBeforeAWordIsNotPaired() {
        assertThat(typed("|word", "\"")).isEqualTo("\"|word");
    }

    // ---- stepping over ------------------------------------------------------------------------

    @Example
    void aCloserTypedBeforeTheSameCloserStepsOverIt() {
        assertThat(typed("f(x|)", ")")).isEqualTo("f(x)|");
        assertThat(typed("[|]", "]")).isEqualTo("[]|");
        assertThat(typed("{|}", "}")).isEqualTo("{}|");
        assertThat(typed("(a)|)", ")")).isEqualTo("(a))|");
    }

    @Example
    void aCloserWithAMarkOnItIsNotTheCloserAndIsNotSteppedOver() {
        assertThat(typed("a|)\u0301", ")")).as("not the same grapheme").isEqualTo("a)|)\u0301");
        assertThat(typed("\"|\"\u0301", "\"")).isEqualTo("\"\"|\"\u0301");
        assertThat(typed("a|)\uD83D\uDE00", ")")).as("a character after it is another one").isEqualTo("a)|\uD83D\uDE00");
        assertThat(typed("a|)", ")")).isEqualTo("a)|");
    }

    @Example
    void steppingOverAClosureFollowedByAMarkOnTheNextCharacterLandsOnABoundary() {
        var stepped = at("a|)b\u0301").type(")", TABS, CODE);
        assertThat(stepped.caret()).isEqualTo(2);
        onBoundaries(stepped);
    }

    @Example
    void aCloserBeforeAnotherCharacterIsInserted() {
        assertThat(typed("a|b", ")")).isEqualTo("a)|b");
        assertThat(typed("(|]", ")")).isEqualTo("()|]");
        assertThat(typed("|", ")")).isEqualTo(")|");
    }

    @Example
    void aQuoteTypedBeforeTheSameQuoteStepsOver() {
        assertThat(typed("\"abc|\"", "\"")).isEqualTo("\"abc\"|");
        assertThat(typed("\"|\"", "\"")).isEqualTo("\"\"|");
        assertThat(typed("'|'", "'")).isEqualTo("''|");
        assertThat(typed("\"abc|'", "\"")).as("another quote is not stepped over").isEqualTo("\"abc\"|'");
    }

    @Example
    void typingTheOpenerAndTheCloserLeavesOnePair() {
        var e = at("|").type("(", TABS, CODE).type("x", TABS, CODE).type(")", TABS, CODE);
        assertThat(shown(e)).isEqualTo("(x)|");
        e = at("|").type("\"", TABS, CODE).type("hi", TABS, CODE).type("\"", TABS, CODE);
        assertThat(shown(e)).isEqualTo("\"hi\"|");
    }

    // ---- wrapping -----------------------------------------------------------------------------

    @Example
    void anOpenerOverASelectionWrapsItAndTheSameTextStaysSelected() {
        assertThat(typed("a|bc|d", "(")).isEqualTo("a(|bc|)d");
        assertThat(typed("|abc|", "[")).isEqualTo("[|abc|]");
        assertThat(typed("x |one\ntwo| y", "{")).isEqualTo("x {|one\ntwo|} y");
        assertThat(typed("a|bc|d", "\"")).isEqualTo("a\"|bc|\"d");
        assertThat(typed("a|bc|d", "`")).isEqualTo("a`|bc|`d");
    }

    @Example
    void wrappingKeepsTheDirectionOfTheSelection() {
        var backwards = TextEdit.multiline("abcd").select(3, 1);
        var wrapped = backwards.type("(", TABS, CODE);
        assertThat(wrapped.text().toString()).isEqualTo("a(bc)d");
        assertThat(wrapped.anchor()).isEqualTo(4);
        assertThat(wrapped.caret()).isEqualTo(2);
    }

    @Example
    void aCloserOverASelectionReplacesIt() {
        assertThat(typed("a|bc|d", ")")).isEqualTo("a)|d");
    }

    @Example
    void anOtherCharacterOverASelectionReplacesItAsBefore() {
        assertThat(typed("a|bc|d", "x")).isEqualTo("ax|d");
    }

    // ---- backspace ----------------------------------------------------------------------------

    static String backspaced(String marked) {
        return shown(at(marked).backspace(TABS, CODE));
    }

    @Example
    void backspaceBetweenAnEmptyPairDeletesBoth() {
        assertThat(backspaced("(|)")).isEqualTo("|");
        assertThat(backspaced("a[|]b")).isEqualTo("a|b");
        assertThat(backspaced("{|}")).isEqualTo("|");
        assertThat(backspaced("x\"|\"y")).isEqualTo("x|y");
        assertThat(backspaced("`|`")).isEqualTo("|");
    }

    @Example
    void backspaceBetweenAPairWhoseCharacterCarriesAMarkDeletesOneCharacter() {
        assertThat(backspaced("a(|)\u0301")).as("the closer is a longer grapheme").isEqualTo("a|)\u0301");
        assertThat(backspaced("a(\u0301|)")).as("the mark is what is before the caret").isEqualTo("a|)");
        assertThat(backspaced("a\"|\"\u0301")).isEqualTo("a|\"\u0301");
        assertThat(backspaced("a(|)\uD83D\uDE00")).as("a whole character after the closer is fine").isEqualTo("a|\uD83D\uDE00");
    }

    @Example
    void backspaceElsewhereDeletesOneCharacter() {
        assertThat(backspaced("(a|)")).isEqualTo("(|)");
        assertThat(backspaced("(|]")).isEqualTo("|]");
        assertThat(backspaced("a|)")).isEqualTo("|)");
        assertThat(backspaced("(|")).isEqualTo("|");
        assertThat(backspaced("(a|b)")).isEqualTo("(|b)");
        assertThat(backspaced("|()")).isEqualTo("|()");
    }

    @Example
    void backspaceWithASelectionDeletesTheSelection() {
        assertThat(backspaced("(|)|")).isEqualTo("(|");
    }

    @Example
    void backspaceKeepsTheSpaceIndentRule() {
        var spaces = Indent.spaces(4);
        var e = TextEdit.multiline("        x").select(8, 8);
        assertThat(e.backspace(spaces, CODE).text().toString()).isEqualTo("    x");
    }

    // ---- when it does nothing extra -----------------------------------------------------------

    @Example
    void withoutPairsOrWithAutoCloseOffTypingIsPlain() {
        for (var syntax : new Syntax[] {Syntax.NONE, CODE.autoClose(false)}) {
            assertThat(shown(at("|").type("(", TABS, syntax))).isEqualTo("(|");
            assertThat(shown(at("f(|)").type(")", TABS, syntax))).isEqualTo("f()|)");
            assertThat(shown(at("a|bc|d").type("(", TABS, syntax))).isEqualTo("a(|d");
            assertThat(shown(at("(|)").backspace(TABS, syntax))).isEqualTo("|)");
        }
    }

    @Example
    void textThatIsNotOneTypedCharacterIsNotPaired() {
        assertThat(shown(at("|").type("()", TABS, CODE))).isEqualTo("()|");
        assertThat(shown(at("|").insert("("))).as("paste is insert").isEqualTo("(|");
        assertThat(shown(at("|").compose("(", 1, -1, -1).commit("(", -1, -1))).isEqualTo("(|");
    }

    @Example
    void whileAnInputMethodComposesTypingIsNotPaired() {
        var composing = at("|").compose("a", 1, -1, -1);
        assertThat(composing.type("(", TABS, CODE).text().toString()).isEqualTo(composing.type("(", TABS).text().toString());
    }

    @Example
    void aCloserTypedOnItsOwnIndentedLineStillTakesTheIndentOff() {
        var e = TextEdit.multiline("{\n\t\n}").select(3, 3);
        assertThat(e.type("}", TABS, CODE).text().toString()).isEqualTo("{\n}\n}");
    }

    // ---- laws ---------------------------------------------------------------------------------

    /** Pieces of text: ASCII, a combining acute accent (which joins the character before it) and an astral character. */
    static final String[] ALPHABET = {"a", "b", "1", " ", "\n", "(", ")", "[", "]", "{", "}", "\"", "'", "`",
            "\u0301", "\uD83D\uDE00"};

    @Provide
    Arbitrary<String> documents() {
        return Arbitraries.of(ALPHABET).list().ofMaxSize(10).map(cs -> String.join("", cs));
    }

    /** Caret and anchor stand between user-perceived characters. */
    static void onBoundaries(TextEdit e) {
        assertThat(Graphemes.isBoundary(e.text().toString(), e.caret())).as("caret %d in %s", e.caret(), e.text().toString()).isTrue();
        assertThat(Graphemes.isBoundary(e.text().toString(), e.anchor())).as("anchor %d in %s", e.anchor(), e.text().toString()).isTrue();
    }

    @Provide
    Arbitrary<Character> typedChars() {
        return Arbitraries.of('(', ')', '[', ']', '{', '}', '"', '\'', '`', 'a', '1', ' ', '<', '-');
    }

    static TextEdit edit(String text, int a, int b) {
        int n = text.length() + 1;
        return TextEdit.multiline(text).select(Math.floorMod(a, n), Math.floorMod(b, n));
    }

    static TextEdit caret(String text, int a) {
        return edit(text, a, a);
    }

    @Property(tries = 500)
    void aCharacterOfNoPairTypesAsBefore(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                         @ForAll boolean selected) {
        var e = selected ? edit(text, a, b) : caret(text, a);
        for (var c : new String[] {"a", "1", " ", "<", "-"}) {
            assertThat(e.type(c, TABS, CODE)).isEqualTo(e.type(c, TABS));
        }
    }

    @Property(tries = 500)
    void withoutPairsTypingAndBackspaceAreAsBefore(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                                   @ForAll("typedChars") char c) {
        var e = edit(text, a, b);
        for (var off : new Syntax[] {Syntax.NONE, CODE.autoClose(false)}) {
            assertThat(e.type("" + c, TABS, off)).isEqualTo(e.type("" + c, TABS));
            assertThat(e.backspace(TABS, off)).isEqualTo(e.backspace(TABS));
        }
    }

    @Property(tries = 500)
    void aPairedOpenerThenItsCloserIsTheOpenerAndCloserInserted(@ForAll("documents") String text, @ForAll int a,
                                                                @ForAll("typedChars") char c) {
        var e = caret(text, a);
        var paired = e.pair(c, CODE);
        Assume.that(paired.isPresent());
        var closer = CODE.closerOf(c);
        var done = paired.get().type("" + closer, TABS, CODE);
        assertThat(done.text().toString()).isEqualTo(e.insert("" + c + closer).text().toString());
        assertThat(done.caret()).isEqualTo(e.caret() + 2);
    }

    @Property(tries = 500)
    void backspaceTakesBackAPairExactly(@ForAll("documents") String text, @ForAll int a,
                                        @ForAll("typedChars") char c) {
        var e = caret(text, a);
        var paired = e.pair(c, CODE);
        Assume.that(paired.isPresent());
        assertThat(paired.get().backspace(TABS, CODE)).isEqualTo(e);
    }

    @Property(tries = 500)
    void pairingNeverChangesWhatIsAroundTheCaret(@ForAll("documents") String text, @ForAll int a,
                                                 @ForAll("typedChars") char c) {
        var e = caret(text, a);
        var paired = e.pair(c, CODE);
        Assume.that(paired.isPresent());
        var p = paired.get();
        assertThat(p.text().toString().substring(0, e.caret())).isEqualTo(text.substring(0, e.caret()));
        assertThat(p.text().toString().substring(e.caret() + 2)).isEqualTo(text.substring(e.caret()));
        assertThat(p.hasSelection()).isFalse();
    }

    @Property(tries = 500)
    void wrappingKeepsTheSelectedText(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                      @ForAll("typedChars") char c) {
        var e = edit(text, a, b);
        var wrapped = e.wrap(c, CODE);
        Assume.that(wrapped.isPresent());
        var w = wrapped.get();
        assertThat(w.selected()).isEqualTo(e.selected());
        assertThat(w.text().toString()).hasSize(text.length() + 2);
        assertThat(w.text().toString().charAt(w.selectionStart() - 1)).isEqualTo(c);
        assertThat(w.text().toString().charAt(w.selectionEnd())).isEqualTo(CODE.closerOf(c));
        assertThat(w.anchor() < w.caret()).isEqualTo(e.anchor() < e.caret());
    }

    @Property(tries = 500)
    void steppingOverMovesOnlyTheCaretOneCharacter(@ForAll("documents") String text, @ForAll int a) {
        var e = caret(text, a);
        Assume.that(e.caret() < text.length());
        var over = e.overtype(text.charAt(e.caret()), CODE);
        Assume.that(over.isPresent());
        assertThat(over.get().text().toString()).isEqualTo(text);
        assertThat(over.get().caret()).isEqualTo(e.caret() + 1);
    }

    @Property(tries = 500)
    void aTypedCharacterNeverAddsMoreThanItsPairAndKeepsTheCaretInTheText(@ForAll("documents") String text,
                                                                         @ForAll int a, @ForAll int b,
                                                                         @ForAll("typedChars") char c) {
        var e = edit(text, a, b);
        var next = e.type("" + c, TABS, CODE);
        assertThat(next.text().toString().length()).isLessThanOrEqualTo(text.length() + 2);
        onBoundaries(next);
    }

    @Property(tries = 500)
    void backspaceLeavesCaretAndAnchorBetweenCharacters(@ForAll("documents") String text, @ForAll int a,
                                                        @ForAll int b) {
        onBoundaries(edit(text, a, b).backspace(TABS, CODE));
    }

    @Property(tries = 500)
    void aPairedOpenerLeavesCaretAndAnchorBetweenCharacters(@ForAll("documents") String text, @ForAll int a,
                                                            @ForAll("typedChars") char c) {
        var paired = caret(text, a).pair(c, CODE);
        Assume.that(paired.isPresent());
        onBoundaries(paired.get());
        onBoundaries(paired.get().backspace(TABS, CODE));
    }

    @Property(tries = 500)
    void steppingOverNeedsTheWholeCharacterAfterTheCaretToBeTheCloser(@ForAll("documents") String text,
                                                                     @ForAll int a, @ForAll("typedChars") char c) {
        var e = caret(text, a);
        boolean closerAlone = e.caret() < text.length() && text.charAt(e.caret()) == c
                && Graphemes.next(text, e.caret()) == e.caret() + 1;
        var over = e.overtype(c, CODE);
        if (over.isPresent()) {
            assertThat(closerAlone).isTrue();
            onBoundaries(over.get());
        } else if (closerAlone && (CODE.isCloser(c) || CODE.isQuote(c))) {
            fail("a closer alone after the caret is stepped over");
        }
    }
}
