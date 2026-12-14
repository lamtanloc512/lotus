package lotus.studio.application.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.DecorMessage;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The inlay hints' and semantic colours' handler and reaction (ADR 0139): the shown file asked once
 * its text rests, both questions in one request and each only while its switch is on, nothing asked
 * with both off or for a file no server serves, a stale answer dropped, an empty answer from a
 * loading server asked again, an answer placed and carried to the text typed since, and a failed
 * question keeping the last answers; in a long file only the hints of the lines around the editor's
 * top asked, asked again once it scrolls past them and rests, the tokens kept; a server's refresh
 * asking again.
 */
class DecorHandlerTest {

  private static final Path FILE = Path.of("/p/A.java");
  private static final Rope TEXT = Rope.of("class A {\n  void f(int x) {}\n}\n");

  private static final Decorations.Lines ALL = new Decorations.Lines(0, TEXT.lineCount());

  private final DecorHandler handler = new DecorHandler();
  private final DecorFollows follows = new DecorFollows();

  private static Studio served(String status) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    s = s.editors(EditorRules.opened(Editors.NONE, FILE, new Contents.Text(TEXT, "\n", "UTF-8")));
    return s.lsp(s.lsp().status(Map.of("java", status)));
  }

  private static Studio served() {
    return served("JDT LS ready");
  }

  private static Studio option(Studio s, String key, String value) {
    return s.settings(s.settings().option(key, value));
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

  private static List<Message> later(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.After<Message> a) {
            out.accept(a.message());
          }
        })
        .toList();
  }

  private Next<Studio, Message> follow(Studio s) {
    return follows.react(s, new DecorMessage.Due(Path.of("/none"), Rope.of(""), 0), Next.of(s));
  }

  private Studio dueAndAsked(Studio s) {
    var next = follow(s);
    assertThat(later(next)).containsExactly(new DecorMessage.Due(FILE, TEXT, 0));
    return next.state();
  }

  @Example
  void theShownFileIsAskedOnceItsTextRestsBothInOneRequest() {
    var s = dueAndAsked(served());
    assertThat(follow(s).state()).isSameAs(s);
    assertThat(later(follow(s))).isEmpty();
    var due = handler.update(s, new DecorMessage.Due(FILE, TEXT, 0));
    assertThat(asked(due)).containsExactly(new AskDecor(FILE, Decorations.whole(TEXT), true, true));
  }

  @Example
  void eachSwitchAsksOnlyItsOwnQuestionAndBothOffAskNothing() {
    var s = dueAndAsked(option(served(), "semantic_tokens.enabled", "false"));
    assertThat(asked(handler.update(s, new DecorMessage.Due(FILE, TEXT, 0))))
        .containsExactly(new AskDecor(FILE, Decorations.whole(TEXT), true, false));
    var off =
        option(
            option(served(), "semantic_tokens.enabled", "false"), "inlay_hints.enabled", "false");
    var next = follow(off);
    assertThat(next.state()).isSameAs(off);
    assertThat(later(next)).isEmpty();
    var asking =
        option(option(s, "semantic_tokens.enabled", "false"), "inlay_hints.enabled", "false");
    assertThat(asked(handler.update(asking, new DecorMessage.Due(FILE, TEXT, 0)))).isEmpty();
  }

  @Example
  void aFileNoServerServesIsNotAsked() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    s = s.editors(EditorRules.opened(Editors.NONE, FILE, new Contents.Text(TEXT, "\n", "UTF-8")));
    var next = follow(s);
    assertThat(next.state()).isSameAs(s);
    assertThat(later(next)).isEmpty();
  }

  @Example
  void anAnswerIsPlacedAndAStaleOneDropped() {
    var s = dueAndAsked(served());
    var hint = new Lsp.Hint(new Lsp.Pos(1, 13), "x:", Lsp.HintKind.PARAMETER, false, true);
    var token = new Lsp.Token(1, 13, 1, "parameter", List.of());
    var stale =
        handler.update(
            s,
            new DecorMessage.Answered(
                FILE,
                Rope.of("other"),
                ALL,
                true,
                Result.ok(new Decorations.Answer(List.of(hint), List.of(token)))));
    assertThat(stale.state()).isSameAs(s);
    var next =
        handler.update(
            s,
            new DecorMessage.Answered(
                FILE,
                TEXT,
                ALL,
                true,
                Result.ok(new Decorations.Answer(List.of(hint), List.of(token)))));
    var e = next.state().lsp().decorations().of(FILE).orElseThrow();
    assertThat(e.fresh()).isTrue();
    assertThat(e.asking()).isEmpty();
    assertThat(e.hints()).containsExactly(new Decorations.Placed(23, hint));
    assertThat(e.marks()).containsExactly(new Decorations.Mark(23, 24, "variable.parameter"));
    assertThat(follow(next.state()).state()).isSameAs(next.state());
  }

  @Example
  void anEmptyAnswerFromALoadingServerIsAskedAgain() {
    var s = dueAndAsked(served("jdtls: Importing projects"));
    var next =
        handler.update(
            s,
            new DecorMessage.Answered(
                FILE, TEXT, ALL, true, Result.ok(new Decorations.Answer(List.of(), List.of()))));
    assertThat(next.state()).isSameAs(s);
    assertThat(later(next)).containsExactly(new DecorMessage.Due(FILE, TEXT, 0));
  }

  @Example
  void aFailedQuestionKeepsTheLastAnswers() {
    var s = dueAndAsked(served());
    var next =
        handler.update(s, new DecorMessage.Answered(FILE, TEXT, ALL, true, Result.err("down")));
    var e = next.state().lsp().decorations().of(FILE).orElseThrow();
    assertThat(e.fresh()).isTrue();
    assertThat(e.asking()).isEmpty();
    assertThat(later(follow(next.state()))).isEmpty();
  }

  @Example
  void theDocIsTheShownOne() {
    assertThat(served().editors().current()).get().isInstanceOf(Tab.Doc.class);
  }

  private static final Rope LONG = Rope.of("int x;\n".repeat(2000));

  private static Studio long_(int top) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    s = s.editors(EditorRules.opened(Editors.NONE, FILE, new Contents.Text(LONG, "\n", "UTF-8")));
    s = s.lsp(s.lsp().status(Map.of("java", "JDT LS ready")));
    return s.workbench(s.workbench().viewed(FILE, new Viewport(top, List.of())));
  }

  private static Studio scrolled(Studio s, int top) {
    return s.workbench(s.workbench().viewed(FILE, new Viewport(top, List.of())));
  }

  private Studio answered(Studio s, int top) {
    var due = handler.update(s, new DecorMessage.Due(FILE, LONG, top));
    var ask = (AskDecor) asked(due).getFirst();
    var lines = Decorations.window(top, LONG);
    var token = new Lsp.Token(top, 4, 1, "variable", List.of());
    return handler
        .update(
            due.state(),
            new DecorMessage.Answered(
                FILE,
                LONG,
                lines,
                ask.tokens(),
                Result.ok(
                    new Decorations.Answer(List.of(), ask.tokens() ? List.of(token) : List.of()))))
        .state();
  }

  @Example
  void aLongFileIsAskedOnlyTheHintsAroundTheEditorsTop() {
    var s = follow(long_(1000)).state();
    var ask = asked(handler.update(s, new DecorMessage.Due(FILE, LONG, 1000)));
    assertThat(ask)
        .containsExactly(
            new AskDecor(
                FILE,
                new Lsp.Span(
                    new Lsp.Pos(1000 - Decorations.MARGIN, 0),
                    new Lsp.Pos(1000 + Decorations.SCREEN + Decorations.MARGIN, 0)),
                true,
                true));
  }

  @Example
  void scrollingWithinTheAskedLinesAsksNothingAndPastThemAsksOnlyTheHints() {
    var s = answered(follow(long_(1000)).state(), 1000);
    var marks = s.lsp().decorations().of(FILE).orElseThrow().marks();
    assertThat(marks).hasSize(1);
    var near = scrolled(s, 1050);
    assertThat(follow(near).state()).isSameAs(near);
    var far = follow(scrolled(s, 1500));
    assertThat(later(far)).containsExactly(new DecorMessage.Due(FILE, LONG, 1500));
    var ask =
        (AskDecor)
            asked(handler.update(far.state(), new DecorMessage.Due(FILE, LONG, 1500))).getFirst();
    assertThat(ask.hints()).isTrue();
    assertThat(ask.tokens()).isFalse();
    var after = answered(far.state(), 1500);
    var e = after.lsp().decorations().of(FILE).orElseThrow();
    assertThat(e.marks()).isEqualTo(marks);
    assertThat(e.lines()).isEqualTo(Decorations.window(1500, LONG));
    assertThat(e.covers(1500)).isTrue();
    assertThat(follow(after).state()).isSameAs(after);
  }

  @Example
  void aDueWhileTheEditorStillScrollsWaitsForItToRest() {
    var s = scrolled(follow(long_(1000)).state(), 1300);
    var next = handler.update(s, new DecorMessage.Due(FILE, LONG, 1000));
    assertThat(asked(next)).isEmpty();
    assertThat(later(next)).containsExactly(new DecorMessage.Due(FILE, LONG, 1300));
  }

  @Example
  void aServersRefreshAsksTheShownFileAgain() {
    var s = dueAndAsked(served());
    s =
        handler
            .update(
                s,
                new DecorMessage.Answered(
                    FILE, TEXT, ALL, true, Result.ok(new Decorations.Answer(List.of(), List.of()))))
            .state();
    assertThat(later(follow(s))).isEmpty();
    var refreshed = s.lsp(LspRules.event(s.lsp(), new Lsp.Refresh("java")));
    assertThat(later(follow(refreshed))).containsExactly(new DecorMessage.Due(FILE, TEXT, 0));
  }
}
