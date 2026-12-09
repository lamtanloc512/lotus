package lotus.studio.domain.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import lotus.api.Highlighter;
import lotus.api.Syntax;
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

  static final String[] FILES = {
    "a.java",
    "a.ts",
    "a.c",
    "a.rs",
    "a.go",
    "a.swift",
    "a.kt",
    "a.py",
    "a.sh",
    "a.yml",
    "a.toml",
    "a.json",
    "a.md",
    "a.xml",
    "a.html",
    "a.css",
    "a.txt",
    "a.cs",
    "a.php",
    "a.sql",
    "a.lua",
    "a.hs",
    "a.clj",
    "a.erl",
    "a.tex",
    "a.vb",
    "a.bat",
    "a.ps1",
    "a.rb",
    "a.jl",
    "a.coffee",
    "a.ml",
    "a.fs",
    "a.pas",
    "a.tf",
    "a.diff",
    "Dockerfile",
    ".gitignore",
    "a.puml",
    "a.vim",
    "a.f90",
    "a.asm",
    "a.dart"
  };

  @Provide
  Arbitrary<String> sources() {
    return Arbitraries.of(
            "class",
            " ",
            "\n",
            "\"",
            "'",
            "`",
            "/*",
            "*/",
            "//",
            "#",
            "<",
            ">",
            "<!--",
            "-->",
            "\"\"\"",
            "```",
            "@Override",
            "42",
            "0x1F",
            "if",
            "=",
            ":",
            "[",
            "](x)",
            "- ",
            "\\",
            "Map",
            "ệ",
            "😀",
            "\t",
            "--",
            "--[[",
            "]]",
            "{-",
            "-}",
            "(*",
            "*)",
            "#|",
            "|#",
            ";",
            "%",
            "REM ",
            "<#",
            "#>",
            "=begin",
            "+",
            "@@")
        .list()
        .ofMaxSize(80)
        .map(l -> String.join("", l));
  }

  @Provide
  Arbitrary<String> files() {
    return Arbitraries.of(FILES);
  }

  @Property(tries = 500)
  void tokensLieInsideTheirLineSortedAndApart(
      @ForAll("files") String file, @ForAll("sources") String text) {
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
  void everyLanguageSaysHowItComments() {
    var line =
        Map.of(
            "//",
            List.of(
                "A.java", "a.kt", "a.scala", "a.js", "a.ts", "a.c", "a.cpp", "a.rs", "a.go",
                "a.swift"),
            "#",
            List.of("a.py", "a.sh", "a.yml", "a.toml", "a.ini"));
    line.forEach((token, files) ->
        files.forEach(f ->
            assertThat(Languages.of(f).syntax().comment())
                .as(f)
                .isEqualTo(new Syntax.Comment.Line(token))));
    for (var f : List.of("a.html", "a.xml", "a.md")) {
      assertThat(Languages.of(f).syntax().comment())
          .as(f)
          .isEqualTo(new Syntax.Comment.Block("<!--", "-->"));
    }
    assertThat(Languages.of("a.css").syntax().comment())
        .isEqualTo(new Syntax.Comment.Block("/*", "*/"));
    for (var f : List.of("a.json", "a.txt", "README", "a.weird")) {
      assertThat(Languages.of(f).syntax().comment()).as(f).isEqualTo(Syntax.Comment.NONE);
    }
  }

  @Example
  void everyLanguageSaysWhichQuotesItHas() {
    assertThat(Languages.of("a.java").syntax().quotes()).isEqualTo("\"'");
    assertThat(Languages.of("a.js").syntax().quotes()).isEqualTo("\"'`");
    assertThat(Languages.of("a.json").syntax().quotes()).isEqualTo("\"");
    assertThat(Languages.of("a.json").syntax().brackets()).isEqualTo("[]{}");
    assertThat(Languages.of("a.rs").syntax().quotes())
        .as("an apostrophe is a lifetime")
        .isEqualTo("\"");
    assertThat(Languages.of("a.txt").syntax()).as("nothing for plain text").isEqualTo(Syntax.NONE);
  }

  @Example
  void javaColoursKeywordsStringsCommentsAndTextBlocks() {
    var h = Languages.highlighter(Languages.of("Main.java"), Theme.light());
    var p = Languages.Palette.of(Theme.light());
    var line = h.line("public String s = \"hi\"; // note", Highlighter.START);
    assertThat(line.tokens())
        .extracting(Highlighter.Token::style)
        .containsExactly(p.keyword(), p.type(), p.string(), p.comment());
    var open = h.line("var t = \"\"\"", Highlighter.START);
    assertThat(open.end()).isEqualTo(Languages.TEXT_BLOCK); // the next line is still the string
    assertThat(h.line("  still text", open.end()).tokens().getFirst().style())
        .isEqualTo(p.string());
    assertThat(Languages.highlighter(Languages.of("A.java"), Theme.light()))
        .isSameAs(h); // one per language
    assertThat(Languages.of("notes.txt").name()).isEqualTo("Plain Text");
    assertThat(Languages.of("README.md").name()).isEqualTo("Markdown");
  }

  @Example
  void aLanguageHasOneSyntaxPerAutoCloseSettingMadeOnce() {
    assertThat(Languages.of("a.java").syntax(true))
        .isSameAs(Languages.of("b.java").syntax(true))
        .isSameAs(Languages.of("a.java").syntax());
    assertThat(Languages.of("a.java").syntax(false)).isSameAs(Languages.of("b.java").syntax(false));
    assertThat(Languages.of("a.java").syntax(false).autoClose()).isFalse();
    assertThat(Languages.of("a.java").syntax(false).brackets())
        .isEqualTo(Languages.of("a.java").syntax().brackets());
  }

  @Example
  void filesAreKnownByTheirExtensionOrTheirWholeName() {
    var names =
        Map.ofEntries(
            Map.entry("Program.cs", "C#"),
            Map.entry("index.php", "PHP"),
            Map.entry("schema.sql", "SQL"),
            Map.entry("init.lua", "Lua"),
            Map.entry("Main.hs", "Haskell"),
            Map.entry("core.clj", "Clojure"),
            Map.entry("app.rb", "Ruby"),
            Map.entry("Gemfile", "Ruby"),
            Map.entry("Dockerfile", "Dockerfile"),
            Map.entry("Dockerfile.dev", "Dockerfile"),
            Map.entry("Makefile", "Makefile"),
            Map.entry("CMakeLists.txt", "CMake"),
            Map.entry(".gitignore", "Ignore"),
            Map.entry(".env.local", "Config"),
            Map.entry("src/main.tf", "HCL"),
            Map.entry("fix.patch", "Diff"),
            Map.entry("App.vue", "HTML"),
            Map.entry("build.gradle", "Groovy"),
            Map.entry("Jenkinsfile", "Groovy"),
            Map.entry("go.mod", "Go Module"),
            Map.entry("tsconfig.json", "JSON"),
            Map.entry("notes.txt", "Plain Text"),
            Map.entry("deploy.ps1", "PowerShell"),
            Map.entry("paper.tex", "LaTeX"));
    names.forEach((file, name) -> assertThat(Languages.of(file).name()).as(file).isEqualTo(name));
    assertThat(Languages.ofFence("csharp").name()).isEqualTo("C#");
    assertThat(Languages.ofFence("postgresql").name()).isEqualTo("SQL");
    assertThat(Languages.ofFence("dockerfile").name()).isEqualTo("Dockerfile");
    assertThat(Languages.ofFence("diff").name()).isEqualTo("Diff");
    assertThat(Languages.of("Program.cs").scope()).isEqualTo("source.cs");
  }

  @Example
  void catalogLanguagesCommentAsTheirFamilyWrites() {
    var line =
        Map.of(
            "//",
            List.of("a.cs", "a.dart", "a.zig", "a.php", "a.fs"),
            "#",
            List.of("a.rb", "a.r", "a.ex", "Dockerfile", ".gitignore", "a.tf"),
            "--",
            List.of("a.sql", "a.lua", "a.hs", "a.adb"),
            ";",
            List.of("a.clj", "a.lisp"),
            "%",
            List.of("a.erl", "a.tex"),
            "'",
            List.of("a.vb"));
    line.forEach((token, files) ->
        files.forEach(f ->
            assertThat(Languages.of(f).syntax().comment())
                .as(f)
                .isEqualTo(new Syntax.Comment.Line(token))));
    assertThat(Languages.of("a.ml").syntax().comment())
        .isEqualTo(new Syntax.Comment.Block("(*", "*)"));
    assertThat(Languages.of("a.sql").syntax().quotes()).isEqualTo("\"'`");
  }

  @Example
  void aFamilyLexerFindsCommentsKeywordsAndBlocksAcrossLines() {
    var h = Languages.highlighter(Languages.of("q.sql"), Theme.light());
    var first = h.line("SELECT name FROM t -- all", Highlighter.START);
    assertThat(first.tokens()).extracting(Highlighter.Token::start).contains(0, 12, 19);
    var lua = Languages.highlighter(Languages.of("a.lua"), Theme.light());
    var open = lua.line("local x = 1 --[[ starts", Highlighter.START);
    assertThat(open.end()).isEqualTo(Languages.FAMILY_BLOCK);
    var close = lua.line("ends ]] return x", open.end());
    assertThat(close.end()).isEqualTo(Highlighter.START);
    assertThat(close.tokens().getFirst().end()).isEqualTo(7);
    var bat = Languages.highlighter(Languages.of("a.bat"), Theme.light());
    assertThat(bat.line("set remote=1", Highlighter.START).tokens())
        .noneMatch(t -> t.end() == 12 && t.start() == 0);
    assertThat(bat.line("  rem a note", Highlighter.START).tokens())
        .anyMatch(t -> t.start() == 2 && t.end() == 12);
  }

  @Example
  void aDiffColoursAddedAndRemovedLines() {
    var h = Languages.highlighter(Languages.of("a.diff"), Theme.light());
    var t = Theme.light();
    assertThat(h.line("+added", Highlighter.START).tokens().getFirst().style().color())
        .hasValue(t.success());
    assertThat(h.line("-gone", Highlighter.START).tokens().getFirst().style().color())
        .hasValue(t.destructive());
    assertThat(h.line(" same", Highlighter.START).tokens()).isEmpty();
  }
}
