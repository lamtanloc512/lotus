package lotus.studio.application.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.domain.lsp.MissingServer;
import lotus.studio.domain.lsp.Outline;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The language servers' handler and reactions: the open files told to the servers, a missing server
 * said once, what a question found gone to or listed, Go Back, Restart, and the project's symbol
 * picker asking only once typing rests.
 */
class LspHandlerTest {

  private static final Path FILE = Path.of("/p/A.java");
  private static final Path OTHER = Path.of("/p/B.java");

  private final LspHandler handler = new LspHandler();
  private final LspFollows follows = new LspFollows();
  private final CodeFollows code = new CodeFollows();

  private static Studio start() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Studio withFile() {
    var s = start();
    return s.editors(
        EditorRules.opened(
            Editors.NONE, FILE, new Contents.Text(Rope.of("class A {}\n"), "\n", "UTF-8")));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  @Example
  void aFileOpenedIsToldToItsServerAndNothingElseIs() {
    var before = start();
    var after = withFile();
    var msg = new EditorMessage.Show(FILE);
    var next = follows.react(before, msg, Next.of(after));
    assertThat(asked(next)).singleElement().isInstanceOf(SyncDocs.class);
    assertThat(next.state().lsp().seq()).isEqualTo(1);
    var again = follows.react(after, msg, Next.of(after));
    assertThat(asked(again)).isEmpty();
  }

  @Example
  void aMissingServerIsSaidOnce() {
    var missing =
        List.of(new MissingServer("kotlin", "kotlin-lsp", Optional.empty(), false, false));
    var once = handler.update(start(), new LspMessage.Synced(Result.ok(missing))).state();
    assertThat(once.toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.title()).isEqualTo("No language server for kotlin"));
    var twice = handler.update(once, new LspMessage.Synced(Result.ok(missing))).state();
    assertThat(twice.toasts()).isEqualTo(once.toasts());
  }

  @Example
  void onePlaceIsGoneToAndMoreAreListed() {
    var s = withFile();
    var here = new Lsp.Location(OTHER, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)));
    var there = new Lsp.Location(OTHER, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 1)));
    var one =
        handler.update(
            s, new LspMessage.Found(Goal.DEFINITION, FILE, 0, Result.ok(List.of(here, here))));
    assertThat(sent(one)).containsExactly(new EditorMessage.Open(OTHER));
    assertThat(one.state().lsp().reveal()).contains(here);
    assertThat(one.state().lsp().back()).hasSize(1);
    var two =
        handler.update(
            s, new LspMessage.Found(Goal.DEFINITION, FILE, 0, Result.ok(List.of(here, there))));
    assertThat(asked(two)).singleElement().isInstanceOf(LoadPlaces.class);
    var load = (LoadPlaces) asked(two).getFirst();
    assertThat(load.query().kind()).isEqualTo(References.Kind.PLACES);
    assertThat(load.query().title()).isEqualTo("Definitions");
    var none =
        handler.update(s, new LspMessage.Found(Goal.DEFINITION, FILE, 0, Result.ok(List.of())));
    assertThat(none.state().notice()).isEqualTo("No definition found");
    var references = handler.update(s, new LspMessage.Find(Goal.REFERENCES));
    assertThat(sent(references)).containsExactly(new ReferencesMessage.FindReferences());
  }

  @Example
  void goBackReturnsWhereTheJumpCameFrom() {
    var s = withFile();
    var from = new Lsp.Location(OTHER, new Lsp.Span(new Lsp.Pos(3, 0), new Lsp.Pos(3, 0)));
    s = s.lsp(s.lsp().history(List.of(from), List.of()));
    var back = handler.update(s, new LspMessage.Back());
    assertThat(sent(back)).containsExactly(new EditorMessage.Open(OTHER));
    assertThat(back.state().lsp().back()).isEmpty();
    assertThat(back.state().lsp().forward())
        .singleElement()
        .extracting(Lsp.Location::file)
        .isEqualTo(FILE);
  }

  @Example
  void aPlaceWaitingIsSelectedOnceItsFileIsShown() {
    var s = withFile();
    var place = new Lsp.Location(FILE, new Lsp.Span(new Lsp.Pos(0, 6), new Lsp.Pos(0, 7)));
    var waiting = s.lsp(s.lsp().reveal(Optional.of(place)));
    var next = code.react(s, new EditorMessage.Show(FILE), Next.of(waiting));
    assertThat(next.state().lsp().reveal()).isEmpty();
    assertThat(sent(next)).hasSize(1);
  }

  @Example
  void restartForgetsProblemsAndOpensTheFilesAgain() {
    var s = withFile();
    s = s.lsp(s.lsp().status(Map.of("java", "JDT LS ready")));
    var next = handler.update(s, new LspMessage.Restart());
    assertThat(next.state().lsp().status()).isEmpty();
    assertThat(asked(next))
        .singleElement()
        .isInstanceOfSatisfying(RestartServers.class, r -> assertThat(r.reopen()).hasSize(1));
  }

  @Example
  void theProjectsSymbolsAreAskedOnlyOnceTypingRests() {
    var s = handler.update(withFile(), new LspMessage.Symbols(true)).state();
    var typed = handler.update(s, new LspMessage.SymbolTyped("ru"));
    assertThat(asked(typed)).isEmpty();
    long g = typed.state().lsp().symbols().orElseThrow().generation();
    var later = handler.update(typed.state(), new LspMessage.SymbolTyped("run"));
    assertThat(handler.update(later.state(), new LspMessage.SymbolsDue(g)).cmd().leaves())
        .isEmpty();
    var due =
        handler.update(
            later.state(),
            new LspMessage.SymbolsDue(later.state().lsp().symbols().orElseThrow().generation()));
    assertThat(asked(due)).containsExactly(new ProjectSymbols("run"));
  }

  @Example
  void aHoverAnswerForATextNoLongerShownChangesNothing() {
    var s = withFile();
    var d = (Tab.Doc) s.editors().tab(FILE).orElseThrow();
    var said =
        handler.update(
            s,
            new LspMessage.HoverShown(
                FILE, Rope.of("other"), new TextRange(0, 1), 0, Result.ok(Optional.of("x"))));
    assertThat(said.state()).isSameAs(s);
    assertThat(d.text().toString()).startsWith("class");
    assertThat(LspState.NONE.popup()).isEmpty();
  }

  /**
   * The outline follows the shown file of a served language: asked once its text rests, answered
   * only for the text it was asked for, and asked again when the text changes, keeping the last
   * symbols meanwhile.
   */
  @Example
  void theOutlineFollowsTheShownTextAndKeepsItsSymbolsMeanwhile() {
    var outline = new OutlineFollows();
    var s = withFile();
    s = s.lsp(s.lsp().status(Map.of("java", "JDT LS ready")));
    var d = (Tab.Doc) s.editors().tab(FILE).orElseThrow();
    var text = d.text();
    var msg = new EditorMessage.Show(FILE);
    var followed = outline.react(s, msg, Next.of(s));
    assertThat(followed.state().lsp().outline()).isInstanceOf(Outline.Asking.class);
    assertThat(outline.react(s, msg, followed).state()).isSameAs(followed.state());
    var due = handler.update(followed.state(), new LspMessage.OutlineDue(FILE, text));
    assertThat(asked(due)).singleElement().isEqualTo(new FileSymbols(FILE));
    var stale = handler.update(followed.state(), new LspMessage.OutlineDue(FILE, Rope.of("x")));
    assertThat(asked(stale)).isEmpty();
    var symbol =
        new Lsp.Symbol(
            "A",
            Lsp.SymbolKind.CLASS,
            "",
            new Lsp.Location(FILE, new Lsp.Span(new Lsp.Pos(0, 6), new Lsp.Pos(0, 7))),
            0);
    var ready =
        handler
            .update(
                followed.state(),
                new LspMessage.OutlineListed(FILE, text, Result.ok(List.of(symbol))))
            .state();
    assertThat(ready.lsp().outline().symbols(FILE)).containsExactly(symbol);
    var late =
        handler.update(ready, new LspMessage.OutlineListed(FILE, text, Result.ok(List.of())));
    assertThat(late.state()).isSameAs(ready);
    var edited =
        ready.editors(
            EditorRules.opened(
                Editors.NONE, FILE, new Contents.Text(Rope.of("class A { }\n"), "\n", "UTF-8")));
    var again = outline.react(ready, msg, Next.of(edited));
    assertThat(again.state().lsp().outline()).isInstanceOf(Outline.Asking.class);
    assertThat(again.state().lsp().outline().symbols(FILE)).containsExactly(symbol);
  }
}
