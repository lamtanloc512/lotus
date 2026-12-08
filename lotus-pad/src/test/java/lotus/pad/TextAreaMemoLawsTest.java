package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TreeDump;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.BeforeContainer;

/**
 * The Editor view's text area reads nothing of the harness ({@link PadView#text}): drawn from the
 * model or from the model with {@link PadView#STILL} in its harness's place, it is the same; and
 * while only the harness changes, a reply streaming beside it, it is the same nodes.
 */
class TextAreaMemoLawsTest {

  private static final Theme THEME = Theme.light();
  private static Pad.Model editing;

  @BeforeContainer
  static void open() throws IOException {
    var root = Files.createTempDirectory("text-area");
    var file = root.resolve("Step.java");
    Files.writeString(file, FrameBench.java(200));
    var h =
        Headless.start(
                Lotuspad.program(root, THEME),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle()
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .send(new Pad.Open(file, true))
            .settle();
    editing = h.state();
    assertThat(editing.doc()).isPresent();
    assertThat(editing.harness().view()).isEqualTo(Harness.View.EDITOR);
  }

  /** Something that changes only the harness. */
  sealed interface Change {}

  record Put(int items, Session.Phase phase) implements Change {}

  record Stream(String text) implements Change {}

  record Right() implements Change {}

  record Shown(Harness.View view) implements Change {}

  record Draft(String text) implements Change {}

  @Provide
  Arbitrary<List<Change>> changes() {
    return Arbitraries.oneOf(
            Arbitraries.integers()
                .between(0, 40)
                .flatMap(n -> Arbitraries.of(Session.Phase.class).map(p -> (Change) new Put(n, p))),
            Arbitraries.strings().withChars("ab `\n").ofMaxLength(6).map(Stream::new),
            Arbitraries.just(new Right()),
            Arbitraries.of(Harness.View.class).map(Shown::new),
            Arbitraries.strings().alpha().ofMaxLength(5).map(Draft::new))
        .list()
        .ofMinSize(1)
        .ofMaxSize(8);
  }

  private static Harness.State apply(Harness.State h, Change c) {
    return switch (c) {
      case Put(var n, var phase) -> h.put(FrameBench.transcript(n, phase));
      case Stream(var text) ->
          h.byId("s1")
              .map(s -> h.put(Session.apply(s, new AgentEvent.Text("stream", text))))
              .orElse(h);
      case Right() -> h.layout(h.layout().right(!h.layout().right()));
      case Shown(var view) -> h.view(view);
      case Draft(var text) ->
          new Harness.State(
              h.view(),
              h.sessions(),
              h.current(),
              Map.of("s1", text),
              h.dialog(),
              h.ready(),
              h.keyDraft(),
              h.model(),
              h.made(),
              h.effort(),
              h.layout(),
              h.library(),
              h.suggest(),
              h.drop());
    };
  }

  private static List<String> dumps(PadView.TextArea a) {
    return List.of(dump(a.panel()), dump(a.assist()), dump(a.body()));
  }

  private static String dump(Node<Pad.Msg> node) {
    return TreeDump.of(Layout.measure(node, Size.of(900, 700), TextMeasurer.monospace()));
  }

  @Property(tries = 60)
  void theTextAreaReadsNothingOfTheHarness(@ForAll("changes") List<Change> changes) {
    var h = editing.harness();
    for (var c : changes) {
      h = apply(h, c);
    }
    var m = editing.harness(h);
    Ui<Pad.Msg> ui = Ui.of();
    assertThat(dumps(PadView.drawText(m, ui, THEME)))
        .isEqualTo(dumps(PadView.drawText(m.harness(PadView.STILL), ui, THEME)));
  }

  @Property(tries = 60)
  void whileOnlyTheHarnessChangesTheTextAreaIsTheSameNodes(
      @ForAll("changes") List<Change> changes) {
    Ui<Pad.Msg> ui = Ui.of();
    var first = PadView.text(editing, ui, THEME);
    var h = editing.harness();
    for (var c : changes) {
      h = apply(h, c);
      assertThat(PadView.text(editing.harness(h), ui, THEME)).isSameAs(first);
    }
  }

  @Example
  void aChangeOutsideTheHarnessDrawsItAgain() {
    Ui<Pad.Msg> ui = Ui.of();
    var first = PadView.text(editing, ui, THEME);
    var other = editing.sidebar(!editing.sidebar());
    assertThat(PadView.text(other, ui, THEME)).isNotSameAs(first);
  }
}
