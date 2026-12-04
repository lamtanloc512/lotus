package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.EditorOptions;
import lotus.api.EditorOptions.AutoIndent;
import lotus.api.Indent;
import lotus.api.Syntax;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Enter and typed pairs as {@link EditorOptions} say: indent, comments carried on, surrounding a selection. */
class TextEditOptionsTest {

    static final Syntax JAVA = Syntax.of("()[]{}", "\"'").comment(new Syntax.Comment.Line("//"));
    static final Indent FOUR = Indent.spaces(4);

    private static TextEdit at(String text, int caret) {
        return TextEdit.multiline(text).placeCaret(caret, false);
    }

    private static EditorOptions typing(boolean surround, AutoIndent indent, boolean comments) {
        return EditorOptions.DEFAULT.typing(surround, indent, comments, false);
    }

    @Example
    void enterIndentsAsAsked() {
        var text = "    if (x) {";
        var e = at(text, text.length());
        assertThat(e.newline(FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, false)).text().toString())
                .isEqualTo(text + "\n        ");
        assertThat(e.newline(FOUR, JAVA, typing(true, AutoIndent.PRESERVE, false)).text().toString())
                .isEqualTo(text + "\n    ");
        assertThat(e.newline(FOUR, JAVA, typing(true, AutoIndent.NONE, false)).text().toString())
                .isEqualTo(text + "\n");
    }

    @Example
    void enterInALineCommentCarriesItOn() {
        var text = "    // a note";
        var e = at(text, text.length());
        assertThat(e.newline(FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, true)).text().toString())
                .isEqualTo(text + "\n    // ");
        assertThat(e.newline(FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, false)).text().toString())
                .isEqualTo(text + "\n    ");
        var before = at(text, 2);
        assertThat(before.newline(FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, true)).text().toString())
                .isEqualTo("  \n  " + text.substring(2));
        var code = "x(); // later";
        assertThat(at(code, code.length()).newline(FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, true)).text()
                .toString()).isEqualTo(code + "\n");
    }

    @Example
    void anOpenerWrapsTheSelectionOnlyWhenItSurrounds() {
        var e = TextEdit.multiline("word").placeCaret(0, false).placeCaret(4, true);
        assertThat(e.type("(", FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, false)).text().toString())
                .isEqualTo("(word)");
        assertThat(e.type("(", FOUR, JAVA, typing(false, AutoIndent.SYNTAX_AWARE, false)).text().toString())
                .isEqualTo("(");
    }

    @Example
    void aCloserKeepsItsIndentUnlessIndentingBySyntax() {
        var e = at("{\n        ", 10);
        assertThat(e.type("}", FOUR, JAVA, typing(true, AutoIndent.SYNTAX_AWARE, false)).text().toString())
                .isEqualTo("{\n    }");
        assertThat(e.type("}", FOUR, JAVA, typing(true, AutoIndent.PRESERVE, false)).text().toString())
                .isEqualTo("{\n        }");
    }

    @Property
    void theDefaultOptionsTypeAsBefore(@ForAll("typed") String typed) {
        var e = TextEdit.multiline("ab (cd) ef").placeCaret(3, false).placeCaret(6, true);
        assertThat(e.type(typed, FOUR, JAVA, EditorOptions.DEFAULT).text())
                .isEqualTo(e.type(typed, FOUR, JAVA).text());
        var c = TextEdit.multiline("  {x}").placeCaret(3, false);
        assertThat(c.newline(FOUR, JAVA, EditorOptions.DEFAULT).text()).isEqualTo(c.newline(FOUR).text());
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> typed() {
        return net.jqwik.api.Arbitraries.of("(", ")", "[", "{", "}", "\"", "'", "a", " ", "xy");
    }

    @Example
    void pastedLinesTakeTheCaretsIndent() {
        var e = at("class A {\n        \n}", 18);
        var pasted = "void f() {\n    a();\n\n}";
        assertThat(e.pasteIndented(pasted).text().toString())
                .isEqualTo("class A {\n        void f() {\n            a();\n\n        }\n}");
        var deep = "    if (x) {\n        y();\n    }";
        assertThat(e.pasteIndented(deep).text().toString())
                .isEqualTo("class A {\n        if (x) {\n            y();\n        }\n}");
        var afterText = at("x = ", 4);
        assertThat(afterText.pasteIndented("a\n    b").text().toString()).isEqualTo("x = a\n    b");
    }

    @Property
    void pastingIndentedKeepsTheLinesWords(@ForAll("pastes") String pasted, @ForAll @net.jqwik.api.constraints.IntRange(max = 8) int indent) {
        var e = at(" ".repeat(indent), indent);
        var after = e.pasteIndented(pasted).text().toString();
        assertThat(java.util.Arrays.stream(after.split("\n", -1)).map(String::strip).toList())
                .isEqualTo(java.util.Arrays.stream((" ".repeat(indent) + pasted).split("\n", -1)).map(String::strip)
                        .toList());
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> pastes() {
        return net.jqwik.api.Arbitraries.strings().withChars(" \tab\n").ofMaxLength(40);
    }
}
