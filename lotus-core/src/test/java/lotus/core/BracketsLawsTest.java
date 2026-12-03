package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import lotus.api.Syntax;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Tuple;
import net.jqwik.api.Provide;

/** Matching brackets: the partner of a partner, nothing past the reach, nothing outside the text. */
class BracketsLawsTest {

    static final Syntax CODE = Syntax.of("()[]{}", "\"'`");

    /** Text whose brackets nest properly, with letters, quotes and blanks between. */
    @Provide
    Arbitrary<String> nested() {
        return nested(4);
    }

    static Arbitrary<String> nested(int depth) {
        var leaf = Arbitraries.of("", "a", " ", "\n", "\"", "'", "x1", "\u0301", "\uD83D\uDE00");
        if (depth == 0) {
            return leaf;
        }
        var inner = nested(depth - 1);
        var wrapped = Arbitraries.of("()", "[]", "{}").flatMap(p -> inner.map(x -> p.charAt(0) + x + p.charAt(1)));
        var joined = inner.flatMap(x -> inner.map(y -> x + y));
        return Arbitraries.frequencyOf(Tuple.of(2, leaf), Tuple.of(3, wrapped), Tuple.of(3, joined));
    }

    /** Any text over the alphabet of brackets, letters and quotes: nesting not guaranteed. */
    @Provide
    Arbitrary<String> anything() {
        return Arbitraries.of("(", ")", "[", "]", "{", "}", "a", " ", "\"", "\n", "\u0301", "\uD83D\uDE00")
                .list().ofMaxSize(24).map(cs -> String.join("", cs));
    }

    static boolean bracket(char c) {
        return CODE.isOpener(c) || CODE.isCloser(c);
    }

    /** Whether every bracket of the text has a partner of its own kind and they nest (a stack per kind). */
    static Map<Integer, Integer> oracle(String text) {
        var pairs = new HashMap<Integer, Integer>();
        var stacks = new HashMap<Character, ArrayDeque<Integer>>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (CODE.isOpener(c)) {
                stacks.computeIfAbsent(c, k -> new ArrayDeque<>()).push(i);
            } else if (CODE.isCloser(c)) {
                char open = CODE.brackets().charAt(CODE.brackets().indexOf(c) - 1);
                var stack = stacks.get(open);
                if (stack != null && !stack.isEmpty()) {
                    int from = stack.pop();
                    pairs.put(from, i);
                    pairs.put(i, from);
                }
            }
        }
        return pairs;
    }

    @Property(tries = 400)
    void thePartnerOfThePartnerIsTheBracket(@ForAll("nested") String text) {
        for (int i = 0; i < text.length(); i++) {
            if (bracket(text.charAt(i))) {
                var partner = Brackets.partner(text, i, CODE);
                if (partner.isPresent()) {
                    assertThat(Brackets.partner(text, partner.getAsInt(), CODE)).hasValue(i);
                }
            }
        }
    }

    @Property(tries = 400)
    void inNestedTextEveryBracketHasAPartner(@ForAll("nested") String text) {
        var pairs = oracle(text);
        for (int i = 0; i < text.length(); i++) {
            if (bracket(text.charAt(i)) && pairs.containsKey(i)) {
                assertThat(Brackets.partner(text, i, CODE)).hasValue(pairs.get(i));
            }
        }
    }

    @Property(tries = 600)
    void itAgreesWithMatchingEachKindOnItsOwn(@ForAll("anything") String text) {
        var pairs = oracle(text);
        for (int i = 0; i < text.length(); i++) {
            var found = Brackets.partner(text, i, CODE);
            if (bracket(text.charAt(i))) {
                assertThat(found.isPresent()).isEqualTo(pairs.containsKey(i));
                if (found.isPresent()) {
                    assertThat(found.getAsInt()).isEqualTo(pairs.get(i));
                }
            } else {
                assertThat(found).isEmpty();
            }
        }
    }

    @Property(tries = 400)
    void aBracketWhoseKindIsNeverClosedHasNoPartner(@ForAll("anything") String text, @ForAll int at) {
        var onlyOpeners = text.replace(")", "").replace("]", "").replace("}", "");
        Assume.that(!onlyOpeners.isEmpty());
        int i = Math.floorMod(at, onlyOpeners.length());
        assertThat(Brackets.partner(onlyOpeners, i, CODE)).isEmpty();
    }

    @Property(tries = 600)
    void aResultIsAlwaysAnotherIndexInTheText(@ForAll("anything") String text, @ForAll int index) {
        var partner = Brackets.partner(text, index, CODE);
        partner.ifPresent(p -> {
            assertThat(p).isBetween(0, text.length() - 1);
            assertThat(p).isNotEqualTo(index);
        });
        var caret = Math.floorMod(index, text.length() + 1);
        Brackets.at(text, caret, CODE).ifPresent(m -> {
            assertThat(m.bracket()).isBetween(0, text.length() - 1);
            assertThat(m.partner()).isBetween(0, text.length() - 1);
            assertThat(Math.abs(m.bracket() - caret)).isLessThanOrEqualTo(1);
        });
    }

    @Property(tries = 300)
    void aCaretAfterABracketPrefersItAndOtherwiseTheBracketAfterIt(@ForAll("nested") String text, @ForAll int at) {
        int caret = Math.floorMod(at, text.length() + 1);
        var match = Brackets.at(text, caret, CODE);
        boolean before = caret > 0 && bracket(text.charAt(caret - 1));
        boolean after = caret < text.length() && bracket(text.charAt(caret));
        assertThat(match.isPresent()).isEqualTo(before || after);
        match.ifPresent(m -> assertThat(m.bracket()).isEqualTo(before ? caret - 1 : caret));
    }

    @Example
    void aBracketBeforeTheCaretWithoutAPartnerLeavesTheOneAfterIt() {
        assertThat(Brackets.at("x)(y)", 2, CODE)).hasValue(new Brackets.Match(2, 4));
        assertThat(Brackets.at("(]|)", 2, CODE)).as("the closer before has none: the one after has none either").isEmpty();
        assertThat(Brackets.at("x)(y)", 3, CODE)).as("the opener before the caret has its partner").hasValue(new Brackets.Match(2, 4));
        assertThat(Brackets.at("(a)(", 3, CODE)).as("the closer before it wins when it has a partner")
                .hasValue(new Brackets.Match(2, 0));
        var e = TextEdit.multiline("x)(y)").select(2, 2);
        assertThat(e.goToBracket(CODE).caret()).isEqualTo(4);
    }

    @Property(tries = 600)
    void theBracketBeforeTheCaretWinsOnlyWhenItHasAPartnerAndElseTheOneAfterIsTried(
            @ForAll("anything") String text, @ForAll int at) {
        int caret = Math.floorMod(at, text.length() + 1);
        var expected = java.util.stream.IntStream.of(caret - 1, caret)
                .filter(i -> i >= 0 && i < text.length() && bracket(text.charAt(i)))
                .filter(i -> Brackets.partner(text, i, CODE).isPresent()).boxed().findFirst();
        var match = Brackets.at(text, caret, CODE);
        assertThat(match.map(Brackets.Match::bracket)).isEqualTo(expected);
        match.ifPresent(m -> assertThat(m.partner()).isEqualTo(Brackets.partner(text, m.bracket(), CODE).getAsInt()));
    }

    @Example
    void goingToABracketFollowedByAMarkLandsAfterTheWholeCharacter() {
        var e = TextEdit.multiline("f(a)\u0301").select(2, 2);
        assertThat(e.goToBracket(CODE).caret()).as("after the closer and its accent").isEqualTo(5);
    }

    @Example
    void examples() {
        assertThat(Brackets.partner("f(a[1], (b))", 1, CODE)).hasValue(11);
        assertThat(Brackets.partner("f(a[1], (b))", 11, CODE)).hasValue(1);
        assertThat(Brackets.partner("f(a[1], (b))", 3, CODE)).hasValue(5);
        assertThat(Brackets.partner("( ] )", 0, CODE)).as("other kinds are not counted").hasValue(4);
        assertThat(Brackets.partner("(()", 0, CODE)).isEmpty();
        assertThat(Brackets.partner("())", 2, CODE)).isEmpty();
        assertThat(Brackets.partner("abc", 1, CODE)).isEmpty();
        assertThat(Brackets.partner("(\"", 1, CODE)).as("a quote is not a bracket").isEmpty();
        assertThat(Brackets.partner("()", 0, Syntax.NONE)).isEmpty();
        assertThat(Brackets.partner("()", -1, CODE)).isEmpty();
        assertThat(Brackets.partner("()", 2, CODE)).isEmpty();
    }

    @Example
    void aPartnerFartherThanTheReachIsNotFound() {
        var far = "(" + "x".repeat(Brackets.REACH) + ")"; // the closer is REACH + 1 away
        assertThat(Brackets.partner(far, 0, CODE)).isEmpty();
        assertThat(Brackets.partner(far, far.length() - 1, CODE)).isEmpty();
        var near = "(" + "x".repeat(Brackets.REACH - 1) + ")"; // exactly REACH away
        assertThat(Brackets.partner(near, 0, CODE)).hasValue(near.length() - 1);
        assertThat(Brackets.partner(near, near.length() - 1, CODE)).hasValue(0);
    }

    @Example
    void anUnclosedBracketInASixteenMegabyteFileCostsOnlyTheReach() {
        var big = "(" + "x".repeat(16 * 1024 * 1024);
        long start = System.nanoTime();
        assertThat(Brackets.partner(big, 0, CODE)).isEmpty();
        assertThat(Brackets.at(big, 1, CODE)).isEmpty();
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(1000);
    }

    @Example
    void goingToTheBracketLandsOnTheSameSideOfThePartnerAndBack() {
        var e = TextEdit.multiline("f(a)").select(2, 2); // after the opener
        assertThat(e.goToBracket(CODE).caret()).isEqualTo(4); // after the closer
        assertThat(e.goToBracket(CODE).goToBracket(CODE).caret()).isEqualTo(2);
        var before = TextEdit.multiline("f(a)").select(1, 1); // before the opener
        assertThat(before.goToBracket(CODE).caret()).isEqualTo(3); // before the closer
        assertThat(TextEdit.multiline("f(a)").select(0, 0).goToBracket(CODE).caret()).isZero();
        assertThat(TextEdit.multiline("f(a)").select(1, 3).goToBracket(CODE).hasSelection()).as("a selection collapses").isFalse();
    }

    @Property(tries = 400)
    void goingToTheBracketKeepsTheTextAndLandsBesideThePartner(@ForAll("nested") String text, @ForAll int at) {
        int caret = Math.floorMod(at, text.length() + 1);
        var e = TextEdit.multiline(text).select(caret, caret);
        caret = e.caret();
        var there = e.goToBracket(CODE);
        assertThat(there.text().toString()).isEqualTo(text);
        assertThat(there.hasSelection()).isFalse();
        assertThat(Graphemes.isBoundary(text, there.caret())).as("caret %d in %s", there.caret(), text).isTrue();
        assertThat(Graphemes.isBoundary(text, there.anchor())).as("anchor").isTrue();
        var match = Brackets.at(text, caret, CODE);
        if (match.isPresent()) {
            assertThat(there.caret()).isIn(match.get().partner(), Graphemes.next(text, match.get().partner()));
            assertThat(there.caret() > match.get().partner()).isEqualTo(caret > match.get().bracket());
        } else {
            assertThat(there).isEqualTo(e);
        }
    }

    @Example
    void noBracketsMeansNothingToGoTo() {
        var e = TextEdit.multiline("f(a)").select(2, 2);
        assertThat(e.goToBracket(Syntax.NONE)).isEqualTo(e);
    }
}
