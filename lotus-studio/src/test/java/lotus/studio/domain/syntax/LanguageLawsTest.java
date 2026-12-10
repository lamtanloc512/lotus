package lotus.studio.domain.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import lotus.api.Highlighter;
import lotus.api.Indent;
import lotus.api.Rope;
import lotus.kit.Look;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A file's language follows from its name alone: not its folder, not the case of its letters; a
 * Java, Markdown or JSON file is coloured in every bundled look, by one highlighter per language
 * and look.
 */
class LanguageLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of(LanguagesTest.FILES)
        .flatMap(n ->
            Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(6)
                .map(stem -> n.startsWith("a.") ? stem + n.substring(1) : n));
  }

  @Provide
  Arbitrary<String> folders() {
    return Arbitraries.strings()
        .alpha()
        .numeric()
        .withChars('.', '-')
        .ofMaxLength(8)
        .list()
        .ofMaxSize(4)
        .map(parts -> String.join("/", parts));
  }

  @Provide
  Arbitrary<Look> looks() {
    return Arbitraries.of(Look.bundled());
  }

  /** Law: the folder a file is in does not change its language, with either separator. */
  @Property
  void theFolderDoesNotMatter(@ForAll("names") String name, @ForAll("folders") String folder) {
    var alone = Languages.of(name);
    assertThat(Languages.of(folder + "/" + name)).isEqualTo(alone);
    assertThat(Languages.of(folder.replace('/', '\\') + "\\" + name)).isEqualTo(alone);
  }

  /** Law: the case of a name's letters does not change its language. */
  @Property
  void caseDoesNotMatter(@ForAll("names") String name) {
    assertThat(Languages.of(name.toUpperCase(Locale.ROOT))).isEqualTo(Languages.of(name));
  }

  /** Law: a tab's language is its file name's, wherever the file is. */
  @Property
  void aTabSpeaksItsFileNamesLanguage(
      @ForAll("names") String name, @ForAll("folders") String folder) {
    var tab = Tab.Doc.read(Path.of("/", folder, name), Rope.of(""), "\n", "UTF-8");
    assertThat(tab.language()).isEqualTo(Languages.of(name));
  }

  /** Law: one language in one look has one highlighter, the same instance each time asked. */
  @Property
  void oneHighlighterPerLanguageAndLook(@ForAll("names") String name, @ForAll("looks") Look look) {
    var language = Languages.of(name);
    assertThat(Languages.highlighter(Languages.of(name), look.syntax()))
        .isSameAs(Languages.highlighter(language, look.syntax()));
  }

  /** Java, Markdown and JSON are coloured in every bundled look. */
  @Property
  void javaMarkdownAndJsonAreColoured(@ForAll("looks") Look look) {
    for (var name : List.of("Main.java", "README.md", "package.json")) {
      assertThat(Languages.highlighter(Languages.of(name), look.syntax()))
          .as(name + " in " + look.name())
          .isNotSameAs(Highlighter.NONE);
    }
  }

  @Example
  void plainTextIsNotColoured() {
    assertThat(Languages.highlighter(Languages.of("notes.txt"), Look.modern(false).syntax()))
        .isSameAs(Highlighter.NONE);
  }

  @Example
  void aTabIndentsAsItsLinesDo() {
    var tabs =
        Tab.Doc.read(Path.of("/p/Main.java"), Rope.of("class A {\n\tint x;\n}\n"), "\n", "UTF-8");
    var two =
        Tab.Doc.read(
            Path.of("/p/a.json"), Rope.of("{\n  \"a\": {\n    \"b\": 1\n  }\n}\n"), "\n", "UTF-8");
    var none = Tab.Doc.read(Path.of("/p/a.txt"), Rope.of("flat\n"), "\n", "UTF-8");
    assertThat(tabs.indent().tabs()).isTrue();
    assertThat(two.indent().columns()).isEqualTo(2);
    assertThat(none.indent()).isEqualTo(Tab.Doc.DEFAULT_INDENT);
    assertThat(tabs.language().name()).isEqualTo("Java");
    assertThat(two.language().name()).isEqualTo("JSON");
  }

  @Example
  void indentStaysAcrossEdits() {
    var doc = Tab.Doc.read(Path.of("/p/Main.java"), Rope.of("\tx\n"), "\n", "UTF-8");
    assertThat(doc.text(Rope.of("y")).saved(Rope.of("z")).indent()).isEqualTo(Indent.TABS);
  }
}
