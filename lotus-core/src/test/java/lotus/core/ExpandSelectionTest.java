package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.FoldRanges;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.SelectionRanges;
import lotus.api.TextRange;
import net.jqwik.api.Example;

/**
 * Expand and Shrink Selection in the editor, headless (ADR 0120): the keys, every caret, the
 * question to the program and its answer, and folds by the ranges a program gives.
 */
class ExpandSelectionTest {

  static final String EXPAND = "mod-ctrl-shift-right";
  static final String SHRINK = "mod-ctrl-shift-left";

  /**
   * An editor whose program answers Expand Selection with {@code ranges}, logging each question.
   */
  record Model(
      String text,
      List<SelectionRanges.Ask> asked,
      Optional<SelectionRanges> answer,
      boolean asks) {}

  sealed interface Msg permits Edit, Ask, Answer {}

  record Edit(String text) implements Msg {}

  record Ask(SelectionRanges.Ask ask) implements Msg {}

  record Answer(SelectionRanges ranges) implements Msg {}

  static Headless<Model, Msg> editor(String text, boolean asks, FoldRanges folds) {
    Program<Model, Msg> p =
        Program.of(
            new Model(text, List.of(), Optional.empty(), asks),
            (m, ui) -> {
              Node.Editor<Msg> ed =
                  ui.editor(m.text(), Edit::new)
                      .autofocus(true)
                      .grow(1)
                      .lineNumbers(true)
                      .folding(true)
                      .foldRanges(folds)
                      .selectionRanges(m.answer());
              if (m.asks()) {
                ed = ed.onSelectionRanges(Ask::new);
              }
              return ui.column(ed);
            },
            (m, msg) ->
                switch (msg) {
                  case Edit(var t) -> Next.of(new Model(t, m.asked(), m.answer(), m.asks()));
                  case Ask(var ask) -> {
                    var asked = new ArrayList<>(m.asked());
                    asked.add(ask);
                    yield Next.of(new Model(m.text(), asked, m.answer(), m.asks()));
                  }
                  case Answer(var r) ->
                      Next.of(new Model(m.text(), m.asked(), Optional.of(r), m.asks()));
                });
    return Headless.start(p, Size.of(500, 300), TextMeasurer.monospace(), Platform.MAC).settle();
  }

  static Headless<Model, Msg> editor(String text) {
    return editor(text, false, FoldRanges.NONE);
  }

  static List<String> selected(Headless<Model, Msg> app) {
    var a = app.interaction().area().orElseThrow();
    var out = new ArrayList<String>();
    for (var r : Multi.selections(a.edit(), a.extra()).ranges()) {
      out.add(a.edit().text().toString().substring(r.start(), r.end()));
    }
    return out;
  }

  static Selections selections(Headless<Model, Msg> app) {
    var a = app.interaction().area().orElseThrow();
    return Multi.selections(a.edit(), a.extra());
  }

  static Headless<Model, Msg> caretAt(Headless<Model, Msg> app, int index) {
    for (int i = 0; i < index; i++) {
      app.key("right");
    }
    return app.frame();
  }

  @Example
  void expandGrowsThroughTheShapeAndShrinkWalksBackToTheCaret() {
    var app = caretAt(editor("go(bar, baz)\n"), 4);
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("bar");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("bar, baz");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("(bar, baz)");
    app.key(SHRINK).key(SHRINK).frame();
    assertThat(selected(app)).containsExactly("bar");
    app.key(SHRINK).frame();
    assertThat(selections(app)).isEqualTo(Selections.single(4, 4));
  }

  @Example
  void everyCaretGrowsAndShrinks() {
    var app = caretAt(editor("one(aa)\none(bb)\n"), 5).key("mod-alt-down").frame();
    assertThat(selections(app).ranges()).hasSize(2);
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("aa", "bb");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("(aa)", "(bb)");
    app.key(SHRINK).key(SHRINK).frame();
    assertThat(selections(app).ranges())
        .containsExactly(Selections.Range.caret(5), Selections.Range.caret(13));
  }

  @Example
  void aCaretMoveOrAnEditForgetsTheChain() {
    var app = caretAt(editor("go(bar, baz)\n"), 4).key(EXPAND).key(EXPAND).frame();
    app.key("shift-left").frame(); // the user's own selection now
    app.key(SHRINK).frame();
    assertThat(selected(app)).containsExactly("bar, ba");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("bar, baz");
    app.type("x").frame();
    app.key(SHRINK).frame();
    assertThat(selections(app).main().empty()).isTrue();
  }

  @Example
  void theOtherPlatformsUseShiftAlt() {
    Program<Notes.Model, Notes.Msg> p = Notes.program("go(bar)");
    var app = Headless.start(p, Size.of(400, 200), TextMeasurer.monospace(), Platform.LINUX);
    for (int i = 0; i < 4; i++) {
      app.key("right");
    }
    app.key("alt-shift-right").frame();
    var a = app.interaction().area().orElseThrow();
    assertThat(a.edit().selected()).isEqualTo("bar");
    app.key("alt-shift-left").frame();
    assertThat(app.interaction().area().orElseThrow().edit().selected()).isEmpty();
  }

  @Example
  void anEditorThatAsksWaitsForTheAnswerAndClimbsItWithoutAskingAgain() {
    var app = caretAt(editor("go(bar, baz)\n", true, FoldRanges.NONE), 4);
    app.key(EXPAND).frame();
    assertThat(app.state().asked()).hasSize(1);
    var ask = app.state().asked().getFirst();
    assertThat(ask.at()).containsExactly(4);
    assertThat(selections(app)).isEqualTo(Selections.single(4, 4)); // waiting
    app.key(EXPAND).frame();
    assertThat(app.state().asked()).as("asked once").hasSize(1);
    app.send(
            new Answer(
                new SelectionRanges(
                    ask,
                    List.of(
                        List.of(new TextRange(3, 6), new TextRange(2, 12), new TextRange(0, 12))))))
        .frame();
    assertThat(selected(app)).containsExactly("bar");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("(bar, baz)");
    app.key(EXPAND).frame();
    assertThat(selected(app)).containsExactly("go(bar, baz)");
    assertThat(app.state().asked()).hasSize(1);
    app.key(SHRINK).key(SHRINK).key(SHRINK).frame();
    assertThat(selections(app)).isEqualTo(Selections.single(4, 4));
  }

  @Example
  void anAnswerWithNoRangesGrowsByTheShapeAndAnAnswerToAnOldQuestionIsIgnored() {
    var app = caretAt(editor("go(bar, baz)\n", true, FoldRanges.NONE), 4);
    app.key(EXPAND).frame();
    var ask = app.state().asked().getFirst();
    app.key("right").frame(); // moved before the answer came
    app.send(new Answer(SelectionRanges.none(ask))).frame();
    assertThat(selections(app)).isEqualTo(Selections.single(5, 5));
    app.key(EXPAND).frame();
    var second = app.state().asked().getLast();
    assertThat(second.at()).containsExactly(5);
    app.send(new Answer(SelectionRanges.none(second))).frame();
    assertThat(selected(app)).containsExactly("bar");
  }

  @Example
  void foldsFollowTheGivenRangesAndIndentationWithoutThem() {
    var text = "a {\nb\nc\n}\nd {\n  e\n}\n";
    var given = FoldRanges.of(List.of(new FoldRanges.Range(0, 2), new FoldRanges.Range(4, 5)));
    var app = editor(text, false, given).frame();
    var marks = new ArrayList<Interaction.FoldMark>();
    for (var row : app.overlay().editors().values().iterator().next().rows()) {
      marks.add(row.fold());
    }
    assertThat(marks.subList(0, 7))
        .containsExactly(
            Interaction.FoldMark.OPEN,
            Interaction.FoldMark.NONE,
            Interaction.FoldMark.NONE,
            Interaction.FoldMark.NONE,
            Interaction.FoldMark.OPEN,
            Interaction.FoldMark.NONE,
            Interaction.FoldMark.NONE);
    app.key("down").key("mod-alt-bracketleft").frame();
    assertThat(app.interaction().area().orElseThrow().folds())
        .containsExactly(new DisplayMap.Fold(0, 2));
    app.key("mod-alt-shift-bracketleft").frame();
    assertThat(app.interaction().area().orElseThrow().folds())
        .containsExactly(new DisplayMap.Fold(0, 2), new DisplayMap.Fold(4, 5));
    var plain = editor(text).frame();
    plain.key("mod-alt-shift-bracketleft").frame();
    assertThat(plain.interaction().area().orElseThrow().folds())
        .containsExactly(new DisplayMap.Fold(4, 5));
  }
}
