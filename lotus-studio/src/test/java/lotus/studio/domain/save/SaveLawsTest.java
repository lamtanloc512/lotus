package lotus.studio.domain.save;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import lotus.api.Indent;
import lotus.api.Rope;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Saving;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The save's fixes and the {@code .editorconfig}: their laws. */
class SaveLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \t\n\r").ofMaxLength(40);
  }

  @Provide
  Arbitrary<SaveFixes> fixes() {
    return Arbitraries.of(
        SaveFixes.NONE,
        new SaveFixes(true, false),
        new SaveFixes(false, true),
        new SaveFixes(true, true));
  }

  /** Law: making the fixes twice is making them once. */
  @Property
  void fixesAreIdempotent(@ForAll("texts") String text, @ForAll("fixes") SaveFixes f) {
    var once = f.apply(text);
    assertThat(f.apply(once)).isEqualTo(once);
  }

  /** Law: the fixes keep every line break, adding at most the last. */
  @Property
  void fixesKeepTheLines(@ForAll("texts") String text, @ForAll("fixes") SaveFixes f) {
    var out = f.apply(text);
    long before = text.chars().filter(c -> c == '\n').count();
    long after = out.chars().filter(c -> c == '\n').count();
    assertThat(after - before).isBetween(0L, 1L);
    assertThat(out.replace(" ", "").replace("\t", "").replace("\n", ""))
        .isEqualTo(text.replace(" ", "").replace("\t", "").replace("\n", ""));
  }

  /** Law: no fix gives the text back. */
  @Property
  void noFixChangesNothing(@ForAll("texts") String text) {
    assertThat(SaveFixes.NONE.apply(text)).isEqualTo(text);
  }

  /** Law: parsing any text never throws. */
  @Property
  void parsingNeverThrows(@ForAll String text) {
    assertThat(EditorConfig.parse(text)).isNotNull();
  }

  @Example
  void theFilesOwnSayWinsOverTheSettings() {
    var saving = Saving.DEFAULT.trim(true).finalNewline(false);
    var f = SaveFixes.of(saving, Map.of("trim_trailing_whitespace", "false"));
    assertThat(f).isEqualTo(new SaveFixes(false, false));
    assertThat(new SaveFixes(true, true).apply("a  \nb\t")).isEqualTo("a\nb\n");
  }

  @Example
  void aNearerFileWinsNothingPastARootAndUnsetTakesAway() {
    var root = Path.of("/p");
    var sub = Path.of("/p/src");
    var far = Map.entry(Path.of("/"), EditorConfig.parse("[*]\ncharset = latin1\n"));
    var top =
        Map.entry(
            root,
            EditorConfig.parse(
                "root = true\n[*]\nindent_style = space\nindent_size = 2\nend_of_line = crlf\n"
                    + "[*.md]\ntrim_trailing_whitespace = false\n"));
    var near =
        Map.entry(sub, EditorConfig.parse("[*.java]\nindent_size = 4\nend_of_line = unset\n"));
    var p = EditorConfig.resolve(Path.of("/p/src/A.java"), List.of(near, top, far));
    assertThat(p).containsEntry("indent_size", "4").doesNotContainKey("end_of_line");
    assertThat(p).doesNotContainKey("charset");
    var md = EditorConfig.resolve(Path.of("/p/src/R.md"), List.of(near, top, far));
    assertThat(EditorConfig.flag(md, "trim_trailing_whitespace")).contains(false);
    assertThat(EditorConfig.eol(md)).contains("\r\n");
    assertThat(EditorConfig.indent(md, Indent.TABS)).contains(Indent.TABS.unit(Indent.spaces(2)));
  }

  /** Law: preparing twice is preparing once. */
  @Property
  void preparingIsIdempotent(@ForAll("texts") String text, @ForAll("fixes") SaveFixes f) {
    var d = doc(text.replace("\r", ""));
    var saving = Saving.DEFAULT.trim(f.trim()).finalNewline(f.finalNewline());
    var config = Map.of("end_of_line", "crlf");
    var once = SaveRules.prepared(d, saving, config);
    assertThat(SaveRules.prepared(once, saving, config)).isEqualTo(once);
    assertThat(once.eol()).isEqualTo("\r\n");
  }

  /** Law: with no setting on and no {@code .editorconfig}, preparing changes nothing. */
  @Property
  void preparingWithNothingAskedChangesNothing(@ForAll("texts") String text) {
    var d = doc(text.replace("\r", ""));
    assertThat(SaveRules.prepared(d, Saving.DEFAULT, Map.of())).isSameAs(d);
  }

  /**
   * Law: with {@code line_ending} enforcing a break and no {@code .editorconfig}, a prepared text
   * breaks its lines with it; preferring one changes no save, only new files.
   */
  @Property
  void anEnforcedLineEndingIsWhatEverySaveMakes(
      @ForAll("texts") String text, @ForAll("endings") String ending, @ForAll("ends") String eol) {
    var d = Tab.Doc.read(Path.of("/p/a.txt"), Rope.of(text.replace("\r", "")), eol, "UTF-8");
    var ready = SaveRules.prepared(d, Saving.DEFAULT, ending, Map.of());
    switch (ending) {
      case "enforce_lf" -> assertThat(ready.eol()).isEqualTo("\n");
      case "enforce_crlf" -> assertThat(ready.eol()).isEqualTo("\r\n");
      default -> assertThat(ready).isSameAs(d);
    }
    assertThat(SaveRules.newEol(ending)).isEqualTo(ending.endsWith("crlf") ? "\r\n" : "\n");
    var config = Map.of("end_of_line", "lf");
    assertThat(SaveRules.prepared(d, Saving.DEFAULT, ending, config).eol()).isEqualTo("\n");
  }

  @Provide
  Arbitrary<String> endings() {
    return Arbitraries.of("detect", "prefer_lf", "prefer_crlf", "enforce_lf", "enforce_crlf");
  }

  @Provide
  Arbitrary<String> ends() {
    return Arbitraries.of("\n", "\r\n");
  }

  private static Tab.Doc doc(String text) {
    return Tab.Doc.read(Path.of("/p/a.txt"), Rope.of(text), "\n", "UTF-8");
  }
}
