package lotus.studio.application.inline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.kit.Kit;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.AgentHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.inline.InlineAssist;
import lotus.studio.domain.inline.InlineMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * Inline Assist's handler: it begins on the selected lines of a named file, asks the model once
 * with the user's words, shows the cleaned answer, puts it in as one edit only while the lines are
 * as they were, and closes, changing nothing, when discarded.
 */
class InlineHandlerTest {

  private final InlineHandler handler = new InlineHandler();

  private static final Path ROOT = Path.of("/p").toAbsolutePath();
  private static final Path FILE = ROOT.resolve("A.java");
  private static final String TEXT = "class A {\n  int a = 1;\n  int b = 2;\n}\n";

  /**
   * A studio on {@code ROOT} with {@code A.java} shown, its caret on {@code int a}, the model
   * ready.
   */
  private static Studio opened(boolean ready) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var editors =
        EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of(TEXT), "\n", "UTF-8"));
    editors = EditorRules.caret(editors, FILE, new Position(2, 5, 14, 0));
    return s.folder(folder).editors(editors).agent(s.agent().ready(ready));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, sink) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            sink.accept(a.request());
          }
        })
        .toList();
  }

  private static String text(Studio s) {
    return ((Tab.Doc) s.editors().tab(FILE).orElseThrow()).text().toString();
  }

  private Studio typed(Studio s, String words) {
    s = handler.update(s, new InlineMessage.Show()).state();
    return handler.update(s, new InlineMessage.Text(words)).state();
  }

  @Example
  void itBeginsOnTheCaretsLine() {
    var s = handler.update(opened(true), new InlineMessage.Show()).state();
    var p = s.inline().orElseThrow();
    assertThat(p.original()).isEqualTo("  int a = 1;\n");
    assertThat(p.phase()).isEqualTo(InlineAssist.Phase.TYPING);
  }

  @Example
  void askingSendsTheWordsOnceAndOnlyWithAModel() {
    var s = typed(opened(true), "make it final");
    var next = handler.update(s, new InlineMessage.Ask());
    assertThat(asked(next)).singleElement().isInstanceOf(AskRewrite.class);
    assertThat(((AskRewrite) asked(next).getFirst()).prompt()).contains("make it final");
    assertThat(next.state().inline().orElseThrow().phase()).isEqualTo(InlineAssist.Phase.ASKING);
    assertThat(asked(handler.update(next.state(), new InlineMessage.Ask()))).isEmpty();

    var blank =
        handler.update(
            handler.update(opened(true), new InlineMessage.Show()).state(),
            new InlineMessage.Ask());
    assertThat(asked(blank)).isEmpty();

    var none = handler.update(typed(opened(false), "make it final"), new InlineMessage.Ask());
    assertThat(asked(none)).isEmpty();
    assertThat(none.state().notice()).isEqualTo(AgentHandler.NO_MODEL);
  }

  @Example
  void anAcceptedAnswerGoesInAsOneEdit() {
    var s = handler.update(typed(opened(true), "make it final"), new InlineMessage.Ask()).state();
    s =
        handler
            .update(s, new InlineMessage.Answered(Result.ok("```java\n  final int a = 1;\n```")))
            .state();
    assertThat(s.inline().orElseThrow().proposal()).isEqualTo("  final int a = 1;\n");
    s = handler.update(s, new InlineMessage.Accept()).state();
    assertThat(s.inline()).isEmpty();
    assertThat(text(s)).isEqualTo("class A {\n  final int a = 1;\n  int b = 2;\n}\n");
  }

  @Example
  void linesChangedMeanwhileAreLeftAlone() {
    var s = handler.update(typed(opened(true), "make it final"), new InlineMessage.Ask()).state();
    s = handler.update(s, new InlineMessage.Answered(Result.ok("  final int a = 1;"))).state();
    s = s.editors(EditorRules.edited(s.editors(), FILE, Rope.of("class A {\n  int a = 9;\n}\n")));
    var next = handler.update(s, new InlineMessage.Accept()).state();
    assertThat(text(next)).isEqualTo("class A {\n  int a = 9;\n}\n");
    assertThat(next.inline()).isEmpty();
    assertThat(next.toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.tone()).isEqualTo(Kit.Tone.WARNING));
  }

  @Example
  void aFailureIsSaidAndTheWordsKeptToAskAgain() {
    var s = handler.update(typed(opened(true), "make it final"), new InlineMessage.Ask()).state();
    var next = handler.update(s, new InlineMessage.Answered(Result.err("no key"))).state();
    var p = next.inline().orElseThrow();
    assertThat(p.phase()).isEqualTo(InlineAssist.Phase.TYPING);
    assertThat(p.instruction()).isEqualTo("make it final");
    assertThat(next.toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.tone()).isEqualTo(Kit.Tone.ERROR));
  }

  @Example
  void theWordsChangedOverAnAnswerAskAgain() {
    var s = handler.update(typed(opened(true), "make it final"), new InlineMessage.Ask()).state();
    s = handler.update(s, new InlineMessage.Answered(Result.ok("  final int a = 1;"))).state();
    s = handler.update(s, new InlineMessage.Text("make it final and long")).state();
    var again = handler.update(s, new InlineMessage.Ask());
    assertThat(asked(again)).singleElement().isInstanceOf(AskRewrite.class);
    assertThat(again.state().inline().orElseThrow().phase()).isEqualTo(InlineAssist.Phase.ASKING);
    assertThat(again.state().inline().orElseThrow().original()).isEqualTo("  int a = 1;\n");
  }

  @Example
  void discardingClosesItAndChangesNothing() {
    var s = typed(opened(true), "make it final");
    var next = handler.update(s, new InlineMessage.Discard()).state();
    assertThat(next.inline()).isEmpty();
    assertThat(text(next)).isEqualTo(TEXT);
  }
}
