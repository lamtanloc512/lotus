package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.api.Anchor;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The language servers end to end, headless, with {@link FakeLanguages} in place of real servers: a
 * Java file opened, edited, saved and closed is told to its server in that order; a Kotlin file,
 * which no installed server serves, says so once.
 */
@QuarkusTest
class StudioLspTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private Path main;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    servers.reset();
    project = Files.createTempDirectory("studio-lsp").toRealPath();
    main = project.resolve("Main.java");
    Files.writeString(main, "class Main {\n  int x;\n}\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
  }

  static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> opened() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new FilesMessage.Select(main))
        .settle();
  }

  /** Feeds the inbox and runs the clock until {@code done}, or fails after a while. */
  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(100)).settle();
      Thread.sleep(20);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  @Test
  void aFileOpenedEditedSavedAndClosedIsToldInOrder() throws Exception {
    var app = opened();
    assertThat(servers.text(main)).contains("class Main {\n  int x;\n}\n");
    app.type("// ").settle();
    assertThat(servers.text(main)).contains("// class Main {\n  int x;\n}\n");
    app.key("mod-s").settle();
    app.key("mod-w").settle();
    assertThat(servers.told())
        .containsSubsequence(
            "open Main.java", "change Main.java", "save Main.java", "close Main.java");
    assertThat(servers.text(main)).isEmpty();
  }

  @Test
  void aServerReportsProblemsAndItsState() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    servers.report(
        new Lsp.Diagnostics(
            main,
            List.of(
                new Lsp.Diagnostic(
                    new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5)),
                    Lsp.Severity.ERROR,
                    "int is not allowed here",
                    "javac"))));
    until(app, s -> !s.lsp().of(main).isEmpty());
    assertThat(app.state().lsp().status()).containsEntry("java", "JDT LS ready");
    servers.report(new Lsp.Diagnostics(main, List.of()));
    until(app, s -> s.lsp().problems().isEmpty());
  }

  @Test
  void aLanguageWithNoServerIsSaidOnce() throws Exception {
    var kt = project.resolve("Main.kt");
    Files.writeString(kt, "fun main() {}\n");
    var other = project.resolve("Other.kt");
    Files.writeString(other, "val x = 1\n");
    var app = opened().send(new FilesMessage.Select(kt)).settle();
    assertThat(app.state().toasts().shown())
        .singleElement()
        .satisfies(t -> {
          assertThat(t.title()).isEqualTo("No language server for kotlin");
          assertThat(t.message()).contains("brew install kotlin-lsp");
        });
    assertThat(app.state().lsp().told()).containsExactly("kotlin");
    assertThat(Lsp.Status.stateOf(app.state().lsp().status().get("kotlin")))
        .isEqualTo(Lsp.ServerState.MISSING);
    var said = app.state().toasts();
    app.send(new FilesMessage.Select(other)).settle();
    assertThat(app.state().lsp().told()).containsExactly("kotlin");
    assertThat(app.state().toasts()).isEqualTo(said);
  }

  private static Lsp.Diagnostic error(int line, int from, int to, String message) {
    return new Lsp.Diagnostic(
        new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, to)),
        Lsp.Severity.ERROR,
        message,
        "javac");
  }

  private static Node.Editor<?> editor(Headless<Studio, Message> app) {
    return app.overlay().editors().values().stream()
        .map(v -> v.box().content())
        .filter(n -> n instanceof Node.Editor<?>)
        .map(n -> (Node.Editor<?>) n)
        .filter(Node.Editor::lineNumbers)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void problemsAreUnderlinedCountedAndGoneTo() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    servers.report(new Lsp.Diagnostics(main, List.of(error(1, 2, 5, "int is not allowed here"))));
    until(app, s -> !s.lsp().of(main).isEmpty());
    assertThat(editor(app).assist().squiggles()).hasSize(1);
    assertThat(editor(app).assist().squiggles().getFirst().range())
        .isEqualTo(new TextRange(15, 18));
    app.key("f8").settle();
    assertThat(app.state().editors().current().orElseThrow()).isInstanceOf(Tab.Doc.class);
    until(app, s -> ((Tab.Doc) s.editors().current().orElseThrow()).caret().line() == 2);
    assertThat(app.dump()).contains("int is not allowed here");
  }

  @Test
  void typingAWordListsCompletionsAndEnterTypesTheChosenOne() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> s.lsp().status().containsKey("java"));
    servers.completions(
        List.of(
            new Lsp.Completion(
                "print", "void print(String)", "print", Lsp.Kind.METHOD, Optional.empty(), "b"),
            new Lsp.Completion(
                "println",
                "void println(String)",
                "println",
                Lsp.Kind.METHOD,
                Optional.empty(),
                "a"),
            new Lsp.Completion("other", "", "other", Lsp.Kind.FIELD, Optional.empty(), "c")));
    app.type("p").settle();
    assertThat(CodeRules.completions(app.state().lsp())).isPresent();
    assertThat(app.dump()).contains("println").doesNotContain("other");
    app.key("down").settle().key("enter").settle();
    var d = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(d.text().toString()).startsWith("printclass Main");
    assertThat(app.state().lsp().popup()).isEmpty();
  }

  @Test
  void restingOnANameShowsWhatTheServerSaysOfIt() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> s.lsp().status().containsKey("java"));
    servers.hover("```java\nclass Main\n```\nThe program's **entry**.");
    app.send(new LspMessage.Hovered(7, new Anchor(100, 40, 1000, 700, 8, 16))).settle();
    var card = CodeRules.hover(app.state().lsp()).orElseThrow();
    assertThat(card.visible()).isTrue();
    assertThat(card.over()).isEqualTo(new TextRange(6, 10));
    assertThat(app.dump()).contains("entry");
    app.send(new LspMessage.Hovered(-1, new Anchor(0, 0, 1000, 700))).settle();
    app.advance(Duration.ofMillis(400)).settle();
    assertThat(app.state().lsp().popup()).isEmpty();
  }

  private static Lsp.Location at(Path file, int line, int from, int to) {
    return new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, to)));
  }

  private static Tab.Doc shown(Headless<Studio, Message> app) {
    return (Tab.Doc) app.state().editors().current().orElseThrow();
  }

  @Test
  void goToDefinitionOpensItsFileAndGoBackReturns() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  void run() {}\n}\n");
    var app = opened();
    servers.definitions(List.of(at(other, 1, 7, 10)));
    app.key("f12").settle();
    until(
        app, s -> s.editors().shown().equals(Optional.of(other)) && shown(app).caret().line() == 2);
    assertThat(shown(app).caret().column()).isEqualTo(11);
    assertThat(shown(app).caret().selected()).isEqualTo(3);
    assertThat(app.state().lsp().back()).hasSize(1);
    app.key("ctrl-minus").settle();
    until(app, s -> s.editors().shown().equals(Optional.of(main)));
    assertThat(app.state().lsp().forward()).hasSize(1);
    app.key("ctrl-shift-minus").settle();
    until(app, s -> s.editors().shown().equals(Optional.of(other)));
  }

  @Test
  void referencesOpenAsAResultsTabGroupedByFile() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  Main a;\n  Main b;\n}\n");
    var app = opened();
    servers.references(List.of(at(other, 1, 2, 6), at(other, 2, 2, 6)));
    app.key("alt-shift-f12").settle();
    until(app, s -> s.editors().current().filter(t -> t instanceof Tab.Results).isPresent());
    var tab = (Tab.Results) app.state().editors().current().orElseThrow();
    assertThat(tab.name()).startsWith("References");
    assertThat(tab.view().size()).isEqualTo(2);
    assertThat(app.dump()).contains("2 references in 1 file").contains("Other.java");
    app.send(new ReferencesMessage.Move(tab.file(), 1)).settle();
    app.send(new ReferencesMessage.Enter(tab.file())).settle();
    until(
        app, s -> s.editors().shown().equals(Optional.of(other)) && shown(app).caret().line() == 3);
    assertThat(app.state().lsp().back()).hasSize(1);
  }

  @Test
  void severalDefinitionsAreAChoiceAtTheCaret() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  Main a;\n  Main b;\n}\n");
    var app = opened();
    servers.definitions(List.of(at(other, 1, 2, 6), at(other, 2, 2, 6)));
    app.key("f12").settle();
    until(app, s -> CodeRules.choice(s.lsp()).isPresent());
    var choice = CodeRules.choice(app.state().lsp()).orElseThrow().choice();
    assertThat(choice.query().title()).isEqualTo("Definitions");
    assertThat(choice.rows()).hasSize(2);
    assertThat(app.dump()).contains("Other.java:2").contains("Other.java:3");
    app.key("down").settle().key("enter").settle();
    until(
        app, s -> s.editors().shown().equals(Optional.of(other)) && shown(app).caret().line() == 3);
  }

  @Test
  void showUsagesListsEveryUseInAPopupThatOpensTheTab() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  Main a;\n  Main b;\n}\n");
    var app = opened();
    servers.references(List.of(at(other, 1, 2, 6), at(other, 2, 2, 6), at(main, 0, 6, 10)));
    app.key("mod-alt-f7").settle();
    until(app, s -> CodeRules.choice(s.lsp()).isPresent());
    assertThat(CodeRules.choice(app.state().lsp()).orElseThrow().choice().usages()).isTrue();
    assertThat(app.dump()).contains("Usages of");
    app.key("mod-alt-f7").settle();
    assertThat(app.state().lsp().popup()).isEmpty();
    var tab = (Tab.Results) app.state().editors().current().orElseThrow();
    assertThat(tab.view().size()).isEqualTo(3);
    assertThat(tab.view().groups().getFirst().file()).isEqualTo(main);
  }

  @Test
  void callsOpenAsAResultsTabNamedByTheFunction() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  void go() {}\n}\n");
    var app = opened();
    servers.calls(List.of(new Lsp.Call("go", at(other, 1, 7, 9))));
    app.send(new ReferencesMessage.ShowCalls(true)).settle();
    until(app, s -> s.editors().current().filter(t -> t instanceof Tab.Results).isPresent());
    var tab = (Tab.Results) app.state().editors().current().orElseThrow();
    assertThat(tab.name()).startsWith("Incoming calls");
    assertThat(app.dump()).contains("1 incoming call");
  }

  @Test
  void theProblemsTabListsEveryProblemAndFollowsTheServers() throws Exception {
    var app = opened();
    var span = new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5));
    servers.report(
        new Lsp.Diagnostics(
            main, List.of(new Lsp.Diagnostic(span, Lsp.Severity.ERROR, "x is unused", "javac"))));
    until(app, s -> !s.lsp().of(main).isEmpty());
    app.key("mod-shift-m").settle();
    until(app, s -> s.editors().current().filter(t -> t instanceof Tab.Results).isPresent());
    assertThat(app.dump()).contains("1 error in 1 file").contains("x is unused");
    servers.report(new Lsp.Diagnostics(main, List.of()));
    until(app, s -> ((Tab.Results) s.editors().current().orElseThrow()).view().size() == 0);
    assertThat(app.dump()).contains("No problems");
  }

  @Test
  void typingAnOpeningParenthesisShowsTheSignatureUntilTheCallCloses() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> !s.lsp().status().isEmpty());
    servers.signature(new Lsp.Signature("go(int a, int b)", "Goes."));
    app.send(new FindMessage.Reveal(main, new TextRange(21, 21))).settle();
    app.type("(").settle();
    until(app, s -> CodeRules.signature(s.lsp()).isPresent());
    assertThat(app.dump()).contains("go(int a, int b)");
    app.type(")").settle();
    assertThat(CodeRules.signature(app.state().lsp())).isEmpty();
  }

  @Test
  void theOtherUsesOfTheSymbolAtTheCaretAreMarkedOnceItRests() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> !s.lsp().status().isEmpty());
    servers.highlights(
        List.of(
            new Lsp.Span(new Lsp.Pos(0, 6), new Lsp.Pos(0, 10)),
            new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5))));
    app.send(new FindMessage.Reveal(main, new TextRange(7, 7))).settle();
    until(app, s -> s.lsp().highlights().isPresent());
    assertThat(app.state().lsp().highlights().orElseThrow().ranges())
        .containsExactly(new TextRange(6, 10), new TextRange(15, 18));
  }

  @Test
  void formatSelectionAsksForTheTouchedLines() throws Exception {
    var app = opened();
    app.send(new FindMessage.Reveal(main, new TextRange(13, 16))).settle();
    app.send(new LspMessage.FormatSelection()).settle();
    until(app, s -> !servers.rangesFormatted().isEmpty());
    assertThat(servers.rangesFormatted()).containsExactly("1:0-1:8");
  }

  @Test
  void openLanguageServerSettingsMakesTheProjectsFileAndOpensIt() throws Exception {
    var app = opened();
    var file = project.resolve(".lotuspad/servers.json");
    app.send(new LspMessage.EditServerSettings()).settle();
    until(app, s -> s.editors().shown().equals(Optional.of(file)));
    assertThat(Files.readString(file)).contains("\"languageServers\"");
    Files.writeString(file, "{ \"languageServers\": { \"java\": {} } }");
    app.send(new LspMessage.EditServerSettings()).settle();
    until(app, s -> s.editors().shown().equals(Optional.of(file)));
    assertThat(Files.readString(file)).contains("\"java\"");
  }

  @Test
  void aCommandClickOnAnImportPathUnderlinesItWholeAndFollowsIt() throws Exception {
    Files.writeString(main, "import app.Other;\nclass Main {}\n");
    var other = project.resolve("Other.java");
    Files.writeString(other, "package app;\nclass Other {}\n");
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> !s.lsp().status().isEmpty());
    app.send(new LspMessage.LinkOver(9, new Anchor(0, 0, 1000, 700))).settle();
    assertThat(app.state().lsp().link())
        .get()
        .satisfies(l -> {
          assertThat(l.range()).isEqualTo(new TextRange(7, 16));
        });
    servers.definitions(List.of(at(other, 1, 6, 11)));
    app.send(new LspMessage.CommandClicked(13, new Anchor(0, 0, 1000, 700))).settle();
    until(app, s -> s.editors().shown().equals(Optional.of(other)));
  }

  @Test
  void anImportPathWithNoDefinitionFollowsTheServersDocumentLink() throws Exception {
    Files.writeString(main, "import app.Other;\nclass Main {}\n");
    var other = project.resolve("Other.java");
    Files.writeString(other, "package app;\nclass Other {}\n");
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> !s.lsp().status().isEmpty());
    servers.links(
        List.of(
            new Lsp.DocLink(
                new Lsp.Span(new Lsp.Pos(0, 7), new Lsp.Pos(0, 16)), other.toUri().toString())));
    app.send(new LspMessage.CommandClicked(13, new Anchor(0, 0, 1000, 700))).settle();
    until(app, s -> s.editors().shown().equals(Optional.of(other)));
  }

  @Test
  void aCommandClickOnAnImportsPackageRevealsItsFolder() throws Exception {
    var util = project.resolve("src/main/java/app/util");
    Files.createDirectories(util);
    Files.writeString(util.resolve("Tool.java"), "package app.util;\nclass Tool {}\n");
    Files.writeString(main, "package app;\nimport app.util.Tool;\nclass Main {}\n");
    var app = opened();
    until(app, s -> s.quickOpen().index().map(i -> i.files().size() >= 2).orElse(false));
    int onUtil = "package app;\nimport app.ut".length();
    app.send(new LspMessage.CommandClicked(onUtil, new Anchor(0, 0, 1000, 700))).settle();
    until(app, s -> s.folder().selected().equals(Optional.of(util)));
    assertThat(app.state().editors().shown()).contains(main);
  }

  @Test
  void nothingFoundIsSaid() throws Exception {
    var app = opened();
    app.key("f12").settle();
    assertThat(app.state().notice()).isEqualTo("No definition found");
    assertThat(app.state().editors().shown()).contains(main);
  }

  @Test
  void renamingChangesOpenFilesInMemoryAndTheOthersOnDisk() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  Main m;\n}\n");
    var app = opened();
    servers.renames(
        new Lsp.WorkspaceEdit(
            Map.of(
                main,
                List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 6), new Lsp.Pos(0, 10)), "App")),
                other,
                List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 6)), "App"))),
            List.of()));
    app.send(new FindMessage.Reveal(main, new TextRange(7, 7))).settle();
    app.key("f2").settle();
    assertThat(app.state().lsp().renaming()).isPresent();
    assertThat(app.state().lsp().renaming().get().name()).isEqualTo("Main");
    assertThat(app.dump()).contains("Rename Main to");
    app.send(new LspMessage.RenameText("App"))
        .settle()
        .send(new LspMessage.RenameConfirm())
        .settle();
    assertThat(shown(app).text().toString()).startsWith("class App {");
    assertThat(shown(app).dirty()).isTrue();
    until(
        app,
        s -> {
          try {
            return Files.readString(other).contains("App m;");
          } catch (IOException e) {
            return false;
          }
        });
    assertThat(app.state().notice()).contains("2 changes");
  }

  @Test
  void aQuickFixIsListedAndPickedMakesItsEdit() throws Exception {
    var app = opened();
    servers.actions(
        List.of(
            new Lsp.Action("Extract method", "refactor.extract", Optional.empty(), false, 0),
            new Lsp.Action(
                "Add a comment",
                "quickfix",
                Optional.of(
                    Lsp.WorkspaceEdit.of(
                        main,
                        List.of(
                            new Lsp.Edit(
                                new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)),
                                "// fixed\n")))),
                false,
                0)));
    app.key("mod-period").settle();
    var list = CodeRules.actions(app.state().lsp()).orElseThrow();
    assertThat(list.all()).hasSize(2);
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(app.dump()).contains("Extract method").contains("Add a comment");
    assertThat(list.all().getFirst().title()).isEqualTo("Add a comment");
    app.key("down").settle().key("up").settle().key("enter").settle();
    assertThat(shown(app).text().toString()).startsWith("// fixed\nclass Main");
  }

  private static Lsp.Symbol symbol(
      String name, Lsp.SymbolKind kind, Path file, int line, int depth) {
    return new Lsp.Symbol(name, kind, "", at(file, line, 2, 2 + name.length()), depth);
  }

  @Test
  void goToSymbolInTheFileAndInTheProject() throws Exception {
    var other = project.resolve("Other.java");
    Files.writeString(other, "class Other {\n  void run() {}\n}\n");
    var app = opened();
    servers.symbols(
        List.of(
            symbol("Main", Lsp.SymbolKind.CLASS, main, 0, 0),
            symbol("x", Lsp.SymbolKind.FIELD, main, 1, 1),
            symbol("run", Lsp.SymbolKind.FUNCTION, other, 1, 1)));
    app.key("mod-shift-o").settle();
    assertThat(app.state().lsp().symbols().orElseThrow().all()).hasSize(2);
    app.type("x").settle();
    assertThat(app.state().lsp().symbols().orElseThrow().shown())
        .extracting(Lsp.Symbol::name)
        .containsExactly("x");
    app.key("enter").settle();
    until(app, s -> shown(app).caret().line() == 2 && s.lsp().symbols().isEmpty());
    app.key("mod-t").settle().type("ru").settle();
    app.advance(Duration.ofMillis(300)).settle();
    assertThat(app.state().lsp().symbols().orElseThrow().shown())
        .extracting(Lsp.Symbol::name)
        .containsExactly("run");
    assertThat(app.dump()).contains("Other.java:2");
    app.key("enter").settle();
    until(app, s -> s.editors().shown().equals(Optional.of(other)));
  }

  @Test
  void formatDocumentAndFormatOnSaveUseTheServer() throws Exception {
    var app = opened();
    servers.formats(
        List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2)), "    ")));
    app.key("mod-shift-i").settle();
    assertThat(shown(app).text().toString()).isEqualTo("class Main {\n    int x;\n}\n");
    assertThat(app.state().notice()).isEqualTo("Formatted");
    app.send(new SettingsMessage.Set("format_on_save", "on")).settle();
    servers.formats(
        List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "final ")));
    app.key("mod-s").settle();
    until(
        app,
        s -> {
          try {
            return Files.readString(main).startsWith("final class Main");
          } catch (IOException e) {
            return false;
          }
        });
  }
}
