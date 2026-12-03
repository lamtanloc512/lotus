package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Indent;
import lotus.api.Syntax;
import lotus.core.Graphemes;
import lotus.core.TextEdit;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Completion and signature help react to one typed character, also when typing it closed a pair. */
class TypedPairsTest {

    static final Syntax CODE = Languages.of("A.java").syntax();

    @Example
    void oneCharacterOrAPairWithItsCloserIsTyping() {
        assertThat(Code.typedOne("f", "f(", CODE)).isTrue();
        assertThat(Code.typedOne("f", "f()", CODE)).isTrue();
        assertThat(Code.typedOne("f)", "f())", CODE)).isTrue();
        assertThat(Code.typedOne("(x", "()(x", CODE)).isTrue();
        assertThat(Code.typedOne("a", "a\"\"", CODE)).isTrue();
    }

    @Example
    void otherGrowthIsNot() {
        assertThat(Code.typedOne("f", "fab", CODE)).as("a paste of two").isFalse();
        assertThat(Code.typedOne("f", "f(]", CODE)).isFalse();
        assertThat(Code.typedOne("f", "f()x", CODE)).isFalse();
        assertThat(Code.typedOne("f", "f", CODE)).isFalse();
        assertThat(Code.typedOne("f", "f()", Syntax.NONE)).isFalse();
    }

    @Provide
    Arbitrary<String> documents() {
        return Arbitraries.of("a", "(", ")", "\"", " ", "\n", "x1", "\u0301", "\uD83D\uDE00").list().ofMaxSize(8).map(l -> String.join("", l));
    }

    @Property(tries = 500)
    void whateverTheEditorDoesForOneTypedCharacterReadsAsTyping(@ForAll("documents") String text, @ForAll int at,
                                                               @ForAll("typed") String c) {
        var edit = TextEdit.multiline(text);
        int caret = Math.floorMod(at, text.length() + 1);
        var next = edit.select(caret, caret).type(c, Indent.TABS, CODE);
        assertThat(Graphemes.isBoundary(next.text().toString(), next.caret())).as("caret").isTrue();
        assertThat(Graphemes.isBoundary(next.text().toString(), next.anchor())).as("anchor").isTrue();
        Assume.that(next.text().toString().length() > text.length()); // a closer at a line's start takes its indent off instead
        assertThat(Code.typedOne(text, next.text().toString(), CODE)).isTrue();
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.of("(", ")", "[", "{", "\"", "'", "a", " ");
    }
}
