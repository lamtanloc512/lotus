package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Highlighter;
import lotus.core.Highlights;
import lotus.core.Lines;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Every language's tokens are well formed, on any text. */
class LanguagesTest {

    static final String[] FILES = {"a.java", "a.ts", "a.c", "a.rs", "a.go", "a.swift", "a.kt", "a.py", "a.sh",
            "a.yml", "a.toml", "a.json", "a.md", "a.xml", "a.html", "a.css", "a.txt"};

    @Provide
    Arbitrary<String> sources() {
        return Arbitraries.of("class", " ", "\n", "\"", "'", "`", "/*", "*/", "//", "#", "<", ">", "<!--", "-->",
                "\"\"\"", "```", "@Override", "42", "0x1F", "if", "=", ":", "[", "](x)", "- ", "\\", "Map", "ệ", "😀", "\t")
                .list().ofMaxSize(80).map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<String> files() {
        return Arbitraries.of(FILES);
    }

    @Property(tries = 500)
    void tokensLieInsideTheirLineSortedAndApart(@ForAll("files") String file, @ForAll("sources") String text) {
        var h = Languages.highlighter(Languages.of(file), Theme.light());
        var lines = Lines.of(text);
        var all = Highlights.full(h, lines);
        for (int i = 0; i < lines.count(); i++) {
            int at = 0;
            for (var t : all.get(i).tokens()) {
                assertThat(t.start()).as("%s line %s", file, i).isGreaterThanOrEqualTo(at);
                assertThat(t.end()).isLessThanOrEqualTo(lines.line(i).length());
                at = t.end();
            }
        }
    }

    @Example
    void javaColoursKeywordsStringsCommentsAndTextBlocks() {
        var h = Languages.highlighter(Languages.of("Main.java"), Theme.light());
        var p = Languages.Palette.of(Theme.light());
        var line = h.line("public String s = \"hi\"; // note", Highlighter.START);
        assertThat(line.tokens()).extracting(Highlighter.Token::style)
                .containsExactly(p.keyword(), p.type(), p.string(), p.comment());
        var open = h.line("var t = \"\"\"", Highlighter.START);
        assertThat(open.end()).isEqualTo(Languages.TEXT_BLOCK); // the next line is still the string
        assertThat(h.line("  still text", open.end()).tokens().getFirst().style()).isEqualTo(p.string());
        assertThat(Languages.highlighter(Languages.of("A.java"), Theme.light())).isSameAs(h); // one per language
        assertThat(Languages.of("notes.txt").name()).isEqualTo("Plain Text");
        assertThat(Languages.of("README.md").name()).isEqualTo("Markdown");
    }
}
