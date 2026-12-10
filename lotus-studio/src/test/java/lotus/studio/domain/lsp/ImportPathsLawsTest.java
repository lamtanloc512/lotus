package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Which import path a place of a source file is on. */
class ImportPathsLawsTest {

  /** A source file holding an import of {@code path} at {@code from}. */
  record Placed(String file, String text, String path, int from) {}

  @Provide
  Arbitrary<String> segments() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(6);
  }

  @Provide
  Arbitrary<String> slashed() {
    return segments().list().ofMinSize(1).ofMaxSize(4).map(s -> String.join("/", s));
  }

  @Provide
  Arbitrary<String> dotted() {
    return segments().list().ofMinSize(1).ofMaxSize(4).map(s -> String.join(".", s));
  }

  private static Placed placed(String file, String before, String path, String after) {
    return new Placed(file, before + path + after, path, before.length());
  }

  @Provide
  Arbitrary<Placed> imports() {
    var go =
        slashed()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.go", "package a\n\nimport \"", p, "\"\n"),
                    placed("a.go", "package a\n\nimport u \"", p, "\" // why\n"),
                    placed("a.go", "package a\n\nimport (\n\t\"fmt\"\n\t_ \"", p, "\"\n)\n"),
                    placed("a.go", "package a\n\nimport (\n\t`", p, "`\n\t\"os\"\n)\n")));
    var script =
        slashed()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.ts", "import { x } from \"", p, "\";\n"),
                    placed("a.tsx", "import React from '", p, "'\n"),
                    placed("a.js", "const x = require(\"", p, "\");\n"),
                    placed("a.mjs", "export * from '", p, "';\n"),
                    placed("a.ts", "import '", p, "';\n"),
                    placed("a.ts", "import {\n  a,\n} from \"", p, "\"\n"),
                    placed("a.ts", "const m = await import(\"", p, "\")\n")));
    var python =
        dotted()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.py", "import ", p, "\n"),
                    placed("a.py", "import ", p, " as q\n"),
                    placed("a.py", "import sys, ", p, "\n"),
                    placed("a.py", "from ", p, " import thing\n")));
    var jvm =
        dotted()
            .flatMap(p ->
                Arbitraries.of(
                    placed("A.java", "package x;\n\nimport ", p, ";\n"),
                    placed("A.java", "import static ", p, ";\n"),
                    placed("A.java", "import ", p, ".*;\n"),
                    placed("A.kt", "import ", p, " as B\n")));
    var rust =
        segments()
            .list()
            .ofMinSize(1)
            .ofMaxSize(4)
            .map(l -> String.join("::", l))
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.rs", "use ", p, ";\n"),
                    placed("a.rs", "pub(crate) use ", p, "::{A, B};\n"),
                    placed("a.rs", "extern crate ", p, ";\n")));
    var c =
        slashed()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.c", "#include <", p + ".h", ">\n"),
                    placed("a.cpp", "#include \"", p + ".hpp", "\"\n"),
                    placed("a.m", "#import <", p, ">\n")));
    var named =
        dotted()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.cs", "using ", p, ";\n"),
                    placed("a.cs", "global using static ", p, ";\n"),
                    placed("a.swift", "@testable import ", p, "\n"),
                    placed("a.hs", "import qualified ", p, " as M\n"),
                    placed("a.scala", "import ", p, "\n")));
    var php =
        segments()
            .list()
            .ofMinSize(1)
            .ofMaxSize(4)
            .map(l -> String.join("\\", l))
            .map(p -> placed("a.php", "<?php\nuse ", p, ";\n"));
    var strings =
        slashed()
            .flatMap(p ->
                Arbitraries.of(
                    placed("a.rb", "require \"", p, "\"\n"),
                    placed("a.rb", "require_relative '", p, "'\n"),
                    placed("a.dart", "import '", "package:" + p + ".dart", "';\n"),
                    placed("a.lua", "local m = require(\"", p, "\")\n"),
                    placed("a.zig", "const std = @import(\"", p, "\");\n"),
                    placed("a.php", "require_once '", p + ".php", "';\n")));
    return Arbitraries.oneOf(go, script, python, jvm, rust, c, named, php, strings);
  }

  @Property(tries = 400)
  void everyIndexOfThePathGivesTheWholePath(@ForAll("imports") Placed p) {
    var whole = new TextRange(p.from(), p.from() + p.path().length());
    for (int i = whole.start(); i < whole.end(); i++) {
      assertThat(ImportPaths.at(p.file(), p.text(), i))
          .as("index %d of %s", i, p.text())
          .contains(whole);
    }
    assertThat(p.text().substring(whole.start(), whole.end())).isEqualTo(p.path());
  }

  @Property(tries = 400)
  void justOutsideThePathIsNotIt(@ForAll("imports") Placed p) {
    int end = p.from() + p.path().length();
    assertThat(ImportPaths.at(p.file(), p.text(), p.from() - 1)).isEmpty();
    assertThat(ImportPaths.at(p.file(), p.text(), end)).isEmpty();
  }

  @Provide
  Arbitrary<Placed> notImports() {
    return slashed()
        .flatMap(p ->
            Arbitraries.of(
                placed("a.go", "package a\n\nfunc f() {\n\tx := \"", p, "\"\n}\n"),
                placed("a.go", "package a\n\nimport (\n\t\"os\"\n)\n\nvar s = \"", p, "\"\n"),
                placed("a.ts", "const s = \"", p, "\";\n"),
                placed("a.ts", "console.log('", p, "')\n"),
                placed("a.py", "s = '", p, "'\n"),
                placed("A.java", "String s = \"", p, "\";\n"),
                placed("a.txt", "import \"", p, "\"\n"),
                placed("a.rs", "let s = \"", p, "\";\n"),
                placed("a.c", "printf(\"", p, "\");\n"),
                placed("a.rb", "puts \"", p, "\"\n"),
                placed("a.lua", "print(\"", p, "\")\n")));
  }

  @Property(tries = 300)
  void aStringOnALineThatImportsNothingIsNoPath(@ForAll("notImports") Placed p) {
    for (int i = p.from(); i < p.from() + p.path().length(); i++) {
      assertThat(ImportPaths.at(p.file(), p.text(), i)).isEmpty();
    }
  }

  @Provide
  Arbitrary<String> files() {
    return Arbitraries.of(
        "a.go", "a.ts", "a.py", "A.java", "a.kt", "a.rs", "a.c", "a.cs", "a.swift", "a.hs", "a.php",
        "a.rb", "a.dart", "a.lua", "a.zig", "a.txt");
  }

  @Property(tries = 1000)
  void anyTextGivesAnAnswerOnTheIndexLine(
      @ForAll("files") String file,
      @ForAll("anyText") String text,
      @ForAll @IntRange(min = -2, max = 80) int index) {
    Optional<TextRange> r = ImportPaths.at(file, text, index);
    r.ifPresent(range -> {
      assertThat(range.start()).isLessThanOrEqualTo(index);
      assertThat(range.end()).isGreaterThan(index).isLessThanOrEqualTo(text.length());
      assertThat(text.substring(range.start(), range.end())).doesNotContain("\n");
    });
  }

  @Provide
  Arbitrary<String> anyText() {
    var pieces =
        Arbitraries.of(
            "import ",
            "from ",
            "\"",
            "'",
            "`",
            "(",
            ")",
            "\n",
            " ",
            "a",
            ".",
            "/",
            "require(",
            "as ",
            ";",
            "//",
            "\\",
            "x",
            "#include ",
            "<",
            ">",
            "use ",
            "::",
            "using ",
            "@import(");
    return Combinators.combine(pieces.list().ofMaxSize(30), Arbitraries.just(""))
        .as((l, s) -> String.join("", l) + s);
  }

  @Provide
  Arbitrary<List<String>> fileNames() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .map(n -> n + ".go")
        .list()
        .ofMinSize(1)
        .ofMaxSize(8);
  }

  private static List<Lsp.Location> places(List<String> names) {
    var at = new Lsp.Pos(0, 0);
    return names.stream()
        .map(n -> new Lsp.Location(Path.of("/src/pkg").resolve(n), new Lsp.Span(at, at)))
        .toList();
  }

  @Property(tries = 300)
  void aPackagesEntryIsOneOfItsPlacesAndItsDocFirst(
      @ForAll("fileNames") List<String> names, @ForAll("slashed") String path) {
    var all = places(names);
    var one = ImportPaths.entry(all, path).orElseThrow();
    assertThat(all).contains(one);
    if (names.contains("doc.go")) {
      assertThat(one.file().getFileName().toString()).isEqualTo("doc.go");
    }
    if (all.size() == 1) {
      assertThat(one).isEqualTo(all.getFirst());
    }
    assertThat(ImportPaths.entry(List.of(), path)).isEmpty();
  }

  @Example
  void aPackageWithoutDocGoesToTheFileNamedAfterIt() {
    var all = places(List.of("decode.go", "toml.go", "encode.go"));
    assertThat(ImportPaths.entry(all, "github.com/BurntSushi/toml"))
        .map(l -> l.file().getFileName().toString())
        .contains("toml.go");
  }

  @Example
  void aGoImportInABlockIsTheWholePath() {
    var text =
        "package main\n\nimport (\n\t\"github.com/micro-editor/micro/v2/internal/util\"\n)\n";
    int at = text.indexOf("micro/v2");
    var start = text.indexOf("github.com");
    assertThat(ImportPaths.at("main.go", text, at))
        .contains(
            new TextRange(
                start, start + "github.com/micro-editor/micro/v2/internal/util".length()));
  }

  @Example
  void aPythonFromImportsNameIsNotThePath() {
    var text = "from os.path import join\n";
    assertThat(ImportPaths.at("a.py", text, text.indexOf("join"))).isEmpty();
    assertThat(ImportPaths.at("a.py", text, 6)).contains(new TextRange(5, 12));
  }

  @Example
  void anAliasIsNotThePath() {
    var text = "import numpy as np\n";
    assertThat(ImportPaths.at("a.py", text, text.indexOf("np\n"))).isEmpty();
    assertThat(ImportPaths.at("a.py", text, 8)).contains(new TextRange(7, 12));
    assertThat(List.of(ImportPaths.at("A.kt", "import a.b.C as D\n", 16)))
        .containsOnly(Optional.empty());
  }

  @Property
  void aModulePathMeansItselfFirstThenFilesBesideOrInsideIt(
      @ForAll("moduleSegments") List<String> segments) {
    var target = Path.of("/", segments.toArray(String[]::new));
    var files = ImportPaths.files(target);
    assertThat(files.getFirst()).isEqualTo(target);
    assertThat(files).doesNotHaveDuplicates();
    for (var f : files.subList(1, files.size())) {
      boolean beside =
          target.getParent().equals(f.getParent())
              && f.getFileName().toString().startsWith(target.getFileName() + ".");
      boolean inside =
          target.equals(f.getParent()) && f.getFileName().toString().startsWith("index.");
      assertThat(beside || inside).isTrue();
    }
  }

  @Provide
  Arbitrary<List<String>> moduleSegments() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars('_', '-', '.')
        .ofMinLength(1)
        .ofMaxLength(8)
        .filter(x -> !x.equals(".") && !x.equals(".."))
        .list()
        .ofMinSize(1)
        .ofMaxSize(5);
  }
}
