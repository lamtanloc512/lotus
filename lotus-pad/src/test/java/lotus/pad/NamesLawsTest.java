package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link Languages#names}, which decides what the command key may turn into a link: only words the lexer
 * does not take for a keyword, a literal, a string or a comment.
 */
class NamesLawsTest {

    private static final String[] JAVA_KEYWORDS = {"public", "class", "return", "static", "if", "else", "this", "void",
            "new", "for", "while", "int", "final", "true", "null"};
    private static final String[] PYTHON_KEYWORDS = {"def", "return", "import", "from", "class", "if", "None", "True"};

    @Provide
    Arbitrary<String> lowerNames() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(3).ofMaxLength(10)
                .filter(s -> !java.util.Arrays.asList(JAVA_KEYWORDS).contains(s)
                        && !java.util.Arrays.asList(PYTHON_KEYWORDS).contains(s)
                        && !Languages.highlighter(Languages.of("a.java"), lotus.kit.Theme.light()).line(s, 0).tokens()
                        .stream().findAny().isPresent()
                        && !Languages.highlighter(Languages.of("a.py"), lotus.kit.Theme.light()).line(s, 0).tokens()
                        .stream().findAny().isPresent()); // a keyword of either ("not", "and") is no name
    }

    private static boolean namesAll(String file, String text, int from, int to) {
        var language = Languages.of(file);
        for (int i = from; i < to; i++) {
            if (!Languages.names(language, text, i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean namesNone(String file, String text, int from, int to) {
        var language = Languages.of(file);
        for (int i = from; i < to; i++) {
            if (Languages.names(language, text, i)) {
                return false;
            }
        }
        return true;
    }

    @Property
    void aKeywordIsNeverAName(@ForAll("lowerNames") String before, @ForAll("lowerNames") String after) {
        for (var word : JAVA_KEYWORDS) {
            var text = "int " + before + " = 0;\n" + word + " " + after + ";\n";
            int at = text.indexOf("\n" + word + " ") + 1;
            assertThat(namesNone("A.java", text, at, at + word.length())).as(word).isTrue();
        }
        for (var word : PYTHON_KEYWORDS) {
            var text = before + " = 1\n" + word + " " + after + "\n";
            int at = text.indexOf("\n" + word + " ") + 1;
            assertThat(namesNone("a.py", text, at, at + word.length())).as(word).isTrue();
        }
    }

    @Property
    void aPlainWordIsANameAndTheWordsAroundItDoNotChangeThat(@ForAll("lowerNames") String name,
                                                             @ForAll("lowerNames") String other) {
        var text = "int " + other + " = " + name + "(" + other + ");\n";
        int at = text.indexOf(name);
        assertThat(namesAll("A.java", text, at, at + name.length())).isTrue();
        var python = other + " = " + name + "(" + other + ")\n";
        int py = python.indexOf(name);
        assertThat(namesAll("a.py", python, py, py + name.length())).isTrue();
    }

    @Property
    void nothingInACommentOrAStringIsAName(@ForAll("lowerNames") String word) {
        for (var text : new String[] {"// " + word + "\n", "/* " + word + " */", "x = \"" + word + "\";", "x = '" + word + "';",
                "/*\n" + word + "\n*/ int y;"}) {
            int at = text.indexOf(word);
            assertThat(namesNone("A.java", text, at, at + word.length())).as(text).isTrue();
        }
        for (var text : new String[] {"# " + word + "\n", "x = \"" + word + "\"\n"}) {
            int at = text.indexOf(word);
            assertThat(namesNone("a.py", text, at, at + word.length())).as(text).isTrue();
        }
    }

    @Property
    void aNumberIsNeverAName(@ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 99999) int n) {
        var text = "int x = " + n + ";\n";
        int at = text.indexOf(String.valueOf(n), 8);
        assertThat(namesNone("A.java", text, at, at + String.valueOf(n).length())).isTrue();
    }

    @Example
    void aTypeAnAnnotationAndTheEndOfTheTextAreHandledAsNamesAndNothing() {
        var java = Languages.of("A.java");
        var text = "@Override\nString s;\n";
        assertThat(Languages.names(java, text, 3)).as("an annotation").isTrue();
        assertThat(Languages.names(java, text, 12)).as("a type").isTrue();
        assertThat(Languages.names(java, text, text.length())).as("past the end").isFalse();
        assertThat(Languages.names(java, text, -1)).isFalse();
    }
}
