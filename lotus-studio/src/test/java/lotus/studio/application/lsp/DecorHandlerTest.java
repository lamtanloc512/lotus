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
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The inlay hints' and semantic colours' handler and reaction (ADR 0139): the shown file asked once
 * its text rests, both questions in one request and each only while its switch is on, nothing asked
 * with both off or for a file no server serves, a stale answer dropped, an empty answer from a
 * loading server asked again, an answer placed and carried to the text typed since, and a failed
 * question keeping the last answers.
 */
class DecorHandlerTest {

  private static final Path FILE = Path.of("/p/A.java");
  private static final Rope TEXT = Rope.of("class A {\n  void f(int x) {}\n}\n");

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
    return follows.react(s, new DecorMessage.Due(Path.of("/none"), Rope.of("")), Next.of(s));
  }

  private Studio dueAndAsked(Studio s) {
    var next = follow(s);
    assertThat(later(next)).containsExactly(new DecorMessage.Due(FILE, TEXT));
    return next.state();
  }

  @Example
  void theShownFileIsAskedOnceItsTextRestsBothInOneRequest() {
    var s = dueAndAsked(served());
    assertThat(follow(s).state()).isSameAs(s);
    assertThat(later(follow(s))).isEmpty();
    var due = handler.update(s, new DecorMessage.Due(FILE, TEXT));
    assertThat(asked(due)).containsExactly(new AskDecor(FILE, Decorations.whole(TEXT), true, true));
  }

  @Example
  void eachSwitchAsksOnlyItsOwnQuestionAndBothOffAskNothing() {
    var s = dueAndAsked(option(served(), "semantic_tokens.enabled", "false"));
    assertThat(asked(handler.update(s, new DecorMessage.Due(FILE, TEXT))))
        .containsExactly(new AskDecor(FILE, Decorations.whole(TEXT), true, false));
    var off =
        option(
            option(served(), "semantic_tokens.enabled", "false"), "inlay_hints.enabled", "false");
    var next = follow(off);
    assertThat(next.state()).isSameAs(off);
    assertThat(later(next)).isEmpty();
    var asking =
        option(option(s, "semantic_tokens.enabled", "false"), "inlay_hints.enabled", "false");
    assertThat(asked(handler.update(asking, new DecorMessage.Due(FILE, TEXT)))).isEmpty();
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
                Result.ok(new Decorations.Answer(List.of(hint), List.of(token)))));
    assertThat(stale.state()).isSameAs(s);
    var next =
        handler.update(
            s,
            new DecorMessage.Answered(
                FILE, TEXT, Result.ok(new Decorations.Answer(List.of(hint), List.of(token)))));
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
                FILE, TEXT, Result.ok(new Decorations.Answer(List.of(), List.of()))));
    assertThat(next.state()).isSameAs(s);
    assertThat(later(next)).containsExactly(new DecorMessage.Due(FILE, TEXT));
  }

  @Example
  void aFailedQuestionKeepsTheLastAnswers() {
    var s = dueAndAsked(served());
    var next = handler.update(s, new DecorMessage.Answered(FILE, TEXT, Result.err("down")));
    var e = next.state().lsp().decorations().of(FILE).orElseThrow();
    assertThat(e.fresh()).isTrue();
    assertThat(e.asking()).isEmpty();
    assertThat(later(follow(next.state()))).isEmpty();
  }

  @Example
  void theDocIsTheShownOne() {
    assertThat(served().editors().current()).get().isInstanceOf(Tab.Doc.class);
  }
}
