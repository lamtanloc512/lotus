package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Indent;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.files.Disk;
import lotus.pad.files.EditorConfig;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * What a save does first: .editorconfig, trimmed lines, a final line break, the server's
 * formatting.
 */
class SavesTest {

  @Provide
  Arbitrary<String> texts() {
    // a document's own line ends: lone CRs are the next example's
    return Arbitraries.of("a", " ", "\t", "\n", "\r\n", "b c", "  \n")
        .list()
        .ofMaxSize(20)
        .map(l -> String.join("", l));
  }

  /**
   * Laws: the fixes are idempotent, keep the lines' count and text, and leave no trailing space or
   * tab.
   */
  @Property
  void fixesAreIdempotentAndKeepTheLines(
      @ForAll("texts") String text, @ForAll boolean trim, @ForAll boolean last) {
    var f = new SaveFixes(trim, last);
    var once = f.apply(text);
    assertThat(f.apply(once)).isEqualTo(once);
    var before = text.split("\r\n|\r|\n", -1);
    var after = once.split("\r\n|\r|\n", -1);
    var base = trim ? SaveFixes.trimmed(text) : text; // a text of blanks alone trims to nothing
    int added = last && !base.isEmpty() && !base.endsWith("\n") && !base.endsWith("\r") ? 1 : 0;
    assertThat(after).hasSize(before.length + added);
    for (int i = 0; i < before.length; i++) {
      assertThat(after[i])
          .isEqualTo(trim ? before[i].stripTrailing().replaceAll("[ \t]+$", "") : before[i]);
      if (trim) {
        assertThat(after[i]).doesNotEndWith(" ").doesNotEndWith("\t");
      }
    }
  }

  @Example
  void blanksBetweenACarriageReturnAndALineFeedStay() {
    assertThat(new SaveFixes(true, false).apply("a \r \nb\r")).isEqualTo("a\r \nb\r");
    assertThat(new SaveFixes(true, true).apply("a\r")).isEqualTo("a\r");
    assertThat(new SaveFixes(true, true).apply("")).isEmpty();
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(6);
  }

  /**
   * Law: a glob without wild characters matches the name in any folder and nothing else of that
   * folder.
   */
  @Property
  void aPlainGlobMatchesItsNameAnywhere(
      @ForAll("names") String name, @ForAll("names") String folder, @ForAll("names") String other) {
    assertThat(EditorConfig.matches(name, name)).isTrue();
    assertThat(EditorConfig.matches(name, folder + "/" + name)).isTrue();
    assertThat(EditorConfig.matches(name, folder + "/" + name + "x")).isFalse();
    assertThat(EditorConfig.matches(folder + "/" + name, folder + "/" + name)).isTrue();
    assertThat(EditorConfig.matches("/" + folder + "/" + name, other + "/" + folder + "/" + name))
        .isFalse();
  }

  /** Law: what a file prints reads back, the last section winning. */
  @Property
  void sectionsReadBackLaterOnesWinning(
      @ForAll("names") String key, @ForAll("names") String a, @ForAll("names") String b) {
    var text =
        "root = true\n\n[*]\n"
            + key
            + " = "
            + a
            + "\n# a comment\n[*.md]\n"
            + key
            + " = "
            + b
            + "\n";
    var c = EditorConfig.parse(text);
    assertThat(c.root()).isTrue();
    assertThat(c.properties("x/y.md")).containsEntry(key, b);
    assertThat(c.properties("x/y.txt")).containsEntry(key, a);
  }

  @Example
  void globsAsTheSpecificationWritesThem() {
    assertThat(EditorConfig.matches("*.{js,ts}", "src/a.ts")).isTrue();
    assertThat(EditorConfig.matches("*.{js,ts}", "src/a.java")).isFalse();
    assertThat(EditorConfig.matches("lib/**.js", "lib/a/b/c.js")).isTrue();
    assertThat(EditorConfig.matches("lib/*.js", "lib/a/c.js")).isFalse();
    assertThat(EditorConfig.matches("src/**/*.java", "src/A.java")).isTrue();
    assertThat(EditorConfig.matches("file{1..3}.txt", "file2.txt")).isTrue();
    assertThat(EditorConfig.matches("file{1..3}.txt", "file4.txt")).isFalse();
    assertThat(EditorConfig.matches("[Mm]akefile", "Makefile")).isTrue();
    assertThat(EditorConfig.matches("[!M]akefile", "Makefile")).isFalse();
    assertThat(EditorConfig.matches("a?c", "abc")).isTrue();
    assertThat(EditorConfig.matches("{unclosed", "{unclosed")).isTrue();
  }

  @Example
  void nearerFilesWinAndARootStopsTheWalk() {
    var top = Path.of("/p");
    var outer = EditorConfig.parse("[*]\nindent_style = tab\ncharset = latin1\n");
    var root =
        EditorConfig.parse(
            "root = true\n[*]\nindent_style = space\nindent_size = 2\n"
                + "trim_trailing_whitespace = true\n");
    var inner = EditorConfig.parse("[*.py]\nindent_size = 4\ntrim_trailing_whitespace = unset\n");
    var props =
        EditorConfig.resolve(
            Path.of("/p/src/a.py"),
            List.of(
                Map.entry(Path.of("/p/src"), inner),
                Map.entry(top, root),
                Map.entry(Path.of("/"), outer)));
    assertThat(props)
        .containsEntry("indent_style", "space")
        .containsEntry("indent_size", "4")
        .doesNotContainKey("trim_trailing_whitespace")
        .doesNotContainKey("charset");
    assertThat(EditorConfig.indent(props, Indent.TABS)).contains(Indent.spaces(4));
    assertThat(EditorConfig.indent(Map.of("indent_style", "tab"), Indent.spaces(2)))
        .contains(Indent.TABS);
    assertThat(EditorConfig.indent(Map.of(), Indent.TABS)).isEmpty();
    assertThat(EditorConfig.eol(Map.of("end_of_line", "crlf"))).contains(Disk.Eol.CRLF);
    assertThat(
            SaveFixes.of(
                Prefs.DEFAULT.saving(new Prefs.Saving(true, true, false)),
                Map.of("trim_trailing_whitespace", "false")))
        .isEqualTo(new SaveFixes(false, true));
  }

  // ---- in the app -------------------------------------------------------------------------------

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("saves");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(Prefs.Saving saving, LanguagePort languages) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            languages,
            SessionStore.NONE);
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT.saving(saving)),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  @Example
  void anEditorconfigShapesTheFileAsItOpensAndAsItIsSaved() throws IOException {
    Files.writeString(
        root.resolve(".editorconfig"),
        "root = true\n[*.txt]\nindent_style = tab\n"
            + "end_of_line = crlf\ntrim_trailing_whitespace = true\ninsert_final_newline = true\n");
    Files.writeString(root.resolve("a.txt"), "one  \ntwo\t");
    var app = pad(Prefs.Saving.NONE, LanguagePort.NONE).doubleClick("a.txt").settle();
    var d = app.state().doc().orElseThrow();
    assertThat(d.indent().tabs()).isTrue();
    assertThat(d.eol()).isEqualTo(Disk.Eol.CRLF);
    app.key("mod-s").settle();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("one\r\ntwo\r\n");
    assertThat(app.state().doc().orElseThrow().text().toString())
        .isEqualTo("one\ntwo\n"); // the editor shows it
    assertThat(app.state().doc().orElseThrow().dirty()).isFalse();
  }

  @Example
  void anEditorconfigCharsetIsTheEncodingASaveWrites() throws IOException {
    Files.writeString(root.resolve(".editorconfig"), "root = true\n[*.txt]\ncharset = latin1\n");
    Files.writeString(root.resolve("a.txt"), "caf\n");
    var app = pad(Prefs.Saving.NONE, LanguagePort.NONE).doubleClick("a.txt").settle();
    app.key("end").type("é").key("mod-s").settle();
    assertThat(Files.readAllBytes(root.resolve("a.txt")))
        .isEqualTo("café\n".getBytes("ISO-8859-1"));
    assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("ISO-8859-1");
    assertThat(EditorConfig.charset(Map.of("charset", "utf-16le"))).contains("UTF-16LE");
    assertThat(EditorConfig.charset(Map.of("charset", "ebcdic"))).isEmpty();
  }

  @Example
  void settingsTrimAndEndTheTextWithoutAnEditorconfig() throws IOException {
    Files.writeString(root.resolve("b.txt"), "x \ny");
    var app =
        pad(new Prefs.Saving(true, true, false), LanguagePort.NONE).doubleClick("b.txt").settle();
    app.key("mod-s").settle();
    assertThat(Files.readString(root.resolve("b.txt"))).isEqualTo("x\ny\n");
    var off = pad(Prefs.Saving.NONE, LanguagePort.NONE).doubleClick("b.txt").settle();
    off.type("z ").key("mod-s").settle();
    assertThat(Files.readString(root.resolve("b.txt"))).isEqualTo("z x\ny\n");
  }

  @Example
  void formatOnSaveAsksTheServerFirst() throws IOException {
    Files.writeString(root.resolve("c.py"), "x=1\n");
    var server = new CodeTest().new Scripted();
    var app = pad(new Prefs.Saving(false, false, true), server).doubleClick("c.py").settle();
    app.key("mod-s").settle();
    assertThat(Files.readString(root.resolve("c.py"))).isEqualTo("# formatted\nx=1\n");
    assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("# formatted\nx=1\n");
    // off: written as it is
    Files.writeString(root.resolve("d.py"), "y=2\n");
    var off = pad(Prefs.Saving.NONE, new CodeTest().new Scripted()).doubleClick("d.py").settle();
    off.type("z").key("mod-s").settle();
    assertThat(Files.readString(root.resolve("d.py"))).isEqualTo("zy=2\n");
  }
}
