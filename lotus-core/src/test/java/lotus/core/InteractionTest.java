package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.api.Cursor;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.api.Update;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws and examples of focus, key dispatch and editing. */
class InteractionTest {

  private static final Platform MAC = Platform.MAC;

  @Provide
  Arbitrary<Node<String>> trees() {
    return Trees.trees();
  }

  @Provide
  Arbitrary<Size> viewports() {
    return Trees.viewports();
  }

  private static <M> Interaction.State<M> run(
      Interaction.State<M> s, Measured<M> m, Interaction.Event... events) {
    for (var e : events) {
      s = Interaction.step(s, e, m, Trees.TEXT, MAC).state();
    }
    return s;
  }

  private static final Interaction.Event TAB = new Interaction.KeyDown(Keystroke.parse("tab", MAC));
  private static final Interaction.Event BACKTAB =
      new Interaction.KeyDown(Keystroke.parse("shift-tab", MAC));

  @Property
  void tabVisitsEveryFocusableInTreeOrderAndWraps(
      @ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
    var m = Layout.measure(tree, viewport, Trees.TEXT);
    var all = FocusTree.focusables(m);
    Interaction.State<String> s = Interaction.initial();
    for (var target : all) {
      s = run(s, m, TAB);
      assertThat(s.focus().map(Interaction.Focus::id)).contains(target.id());
      assertThat(s.focus().orElseThrow().visible()).isTrue();
    }
    s = run(s, m, TAB);
    assertThat(s.focus().map(Interaction.Focus::id))
        .isEqualTo(all.isEmpty() ? Optional.empty() : Optional.of(all.getFirst().id()));
  }

  @Property
  void shiftTabUndoesTab(
      @ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport, @ForAll int presses) {
    var m = Layout.measure(tree, viewport, Trees.TEXT);
    Interaction.State<String> s = Interaction.initial();
    for (int i = 0; i < 1 + Math.floorMod(presses, 6); i++) {
      s = run(s, m, TAB);
    }
    var before = s.focus().map(Interaction.Focus::id);
    assertThat(run(s, m, TAB, BACKTAB).focus().map(Interaction.Focus::id)).isEqualTo(before);
  }

  @Property
  void typingIntoAFocusedFieldNeverFiresBindings(
      @ForAll("trees") Node<String> tree,
      @ForAll("viewports") Size viewport,
      @ForAll("letters") List<String> keys) {
    var m = Layout.measure(tree, viewport, Trees.TEXT);
    Interaction.State<String> s = Interaction.initial();
    var fields = FocusTree.focusables(m).stream().filter(t -> t.input().isPresent()).toList();
    if (fields.isEmpty()) {
      return;
    }
    while (s.focus().map(f -> !f.id().equals(fields.getFirst().id())).orElse(true)) {
      s = run(s, m, TAB);
    }
    for (var key : keys) {
      var step =
          Interaction.step(
              s, new Interaction.KeyDown(Keystroke.parse(key, MAC)), m, Trees.TEXT, MAC);
      assertThat(step.effects()).isEmpty();
      step = Interaction.step(step.state(), Interaction.TextInput.of(key), m, Trees.TEXT, MAC);
      assertThat(step.effects())
          .allMatch(
              e -> e instanceof Interaction.Send<String>(var msg) && msg.startsWith("change:"));
      s = step.state();
    }
  }

  @Provide
  Arbitrary<List<String>> letters() {
    return Arbitraries.of("a", "b", "x", "1", "space").list().ofMaxSize(8);
  }

  @Property
  void theCaretStaysInsideItsField(
      @ForAll("trees") Node<String> tree,
      @ForAll("viewports") Size viewport,
      @ForAll("words") String typed) {
    var m = Layout.measure(tree, viewport, Trees.TEXT);
    Interaction.State<String> s = Interaction.initial();
    var fields = FocusTree.focusables(m).stream().filter(t -> t.input().isPresent()).toList();
    if (fields.isEmpty()) {
      return;
    }
    while (s.focus().map(f -> !f.id().equals(fields.getFirst().id())).orElse(true)) {
      s = run(s, m, TAB);
    }
    s = run(s, m, Interaction.TextInput.of(typed));
    var field = Interaction.overlay(s, m, Trees.TEXT, MAC).field().orElseThrow();
    var box = field.box().bounds();
    if (box.width() >= Interaction.CARET_WIDTH) {
      assertThat(field.caret().x())
          .isBetween(box.x() - 0.01f, box.right() - Interaction.CARET_WIDTH + 0.01f);
    }
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withCharRange('a', 'z').withChars(' ').ofMaxLength(80);
  }

  // ---- the form, end to end --------------------------------------------------------------

  private static Headless<Forms.Model, Forms.Msg> form() {
    return Headless.start(Forms.PROGRAM, Size.of(400, 300), TextMeasurer.monospace(), MAC);
  }

  @Example
  void autofocusTypingAndEnterSubmit() {
    var app = form();
    assertThat(app.dump()).contains("focus /0/0 input \"|\"");
    app.type("Lan").frame();
    assertThat(app.state().name()).isEqualTo("Lan");
    app.key("enter").frame();
    assertThat(app.state().log()).isEqualTo("submit:Lan;");
    assertThat(app.state().name()).isEmpty();
    assertThat(app.dump())
        .contains("focus /0/0 input \"|\""); // the program cleared it: the field follows
  }

  /** A field that appears focused holds its text selected, so typing replaces it. */
  @Example
  void aFieldThatAppearsFocusedSelectsItsText() {
    record Rename(boolean open, String name) {}
    Ui<Update<Rename>> ui = Ui.of();
    var program =
        Program.<Rename>simple(
            new Rename(false, "Docs"),
            (s, u) ->
                u.column(
                    u.button("open", r -> new Rename(true, r.name())),
                    s.open()
                        ? u.input(s.name(), "", v -> r -> new Rename(true, v)).autofocus(true)
                        : u.row()));
    var app = Headless.start(program, Size.of(400, 300), TextMeasurer.monospace(), MAC);
    var button = FocusTree.focusables(app.measured()).getFirst().box().bounds().center();
    app.click(button.x(), button.y()).frame();
    app.type("Tests").frame();
    assertThat(app.state().name()).isEqualTo("Tests");
  }

  @Example
  void keysBetweenFramesAreNotLost() {
    var app = form().type("a").type("b").key("left").type("c");
    assertThat(app.pending()).isEqualTo(3);
    app.frame();
    assertThat(app.state().name()).isEqualTo("acb");
    assertThat(app.dump()).contains("input \"ac|b\"");
  }

  @Example
  void theDeepestBindingWinsAndBindingsBubble() {
    var app = form().key("escape").frame();
    assertThat(app.state().log())
        .isEqualTo("escape;"); // the field's row binds escape before the root
    app.key("mod-k").frame();
    assertThat(app.state().log()).isEqualTo("escape;global;"); // bubbled to the root
    app.key("tab").key("escape").frame();
    assertThat(app.state().log())
        .isEqualTo("escape;global;clear;"); // from the filter, only the root's
  }

  @Example
  void aControlledFieldShowsWhatTheProgramKeeps() {
    var app = form().key("tab").type("HeLLo").frame();
    assertThat(app.state().filter()).isEqualTo("hello");
    assertThat(app.dump()).contains("input \"hello|\"");
  }

  @Example
  void shortcutsEditAndNeverType() {
    var app = form().type("hello world").frame();
    app.key("alt-left").key("alt-shift-left");
    assertThat(app.dump()).contains("[hello ]world");
    app.key("mod-x").frame();
    assertThat(app.clipboard()).isEqualTo("hello ");
    assertThat(app.state().name()).isEqualTo("world");
    app.key("cmd-right").key("mod-v").frame();
    assertThat(app.state().name()).isEqualTo("worldhello ");
    app.key("mod-a").type("a").frame(); // the system may still send "a" after ⌘A: it is dropped
    assertThat(app.dump()).contains("[worldhello ]");
    app.type("x").frame();
    assertThat(app.state().name()).isEqualTo("x");
  }

  @Example
  void anInputMethodComposesBeforeItCommits() {
    var app = form().type("Xin ").frame();
    app.compose("ch").compose("chà");
    assertThat(app.pending()).isZero(); // nothing reaches the program while composing
    assertThat(app.dump()).contains("input \"Xin _chà_\"");
    app.key("enter"); // the input method's key, not the form's
    assertThat(app.pending()).isZero();
    app.type("chào").frame();
    assertThat(app.state().name()).isEqualTo("Xin chào");
    assertThat(app.state().log()).isEmpty();
  }

  @Example
  void tabSelectsAFieldsTextAndEnterPressesAFocusedButton() {
    var app = form().type("Lan").frame().key("tab").key("shift-tab");
    assertThat(app.dump()).contains("input \"[Lan]\"");
    app.key("tab").key("tab"); // Send
    assertThat(app.dump()).contains("pressable");
    app.key("enter").frame();
    assertThat(app.state().log()).isEqualTo("submit:Lan;");
    app.key("tab").key("space").frame(); // Clear
    assertThat(app.state().log()).isEqualTo("submit:Lan;clear;");
  }

  @Example
  void clickingAButtonKeepsTheFieldFocusedAndClickingAwayBlurs() {
    var app = form().type("Lan").frame();
    app.press("Send").frame();
    assertThat(app.state().log()).isEqualTo("submit:Lan;");
    assertThat(app.focused()).isPresent();
    var log = app.measured().root().children().get(3).bounds(); // the log text: not focusable
    app.click(log.x() + 1, log.y() + 1).frame();
    assertThat(app.focused()).isEmpty();
    assertThat(app.resize(Size.of(410, 300)).focused())
        .isEmpty(); // no autofocus once the user blurred
  }

  @Example
  void clickingInAFieldPlacesTheCaret() {
    var app = form().type("hello").frame();
    var field = FocusTree.focusables(app.measured()).getFirst().box().bounds();
    app.click(field.x() + 2 * 7 + 1, field.center().y()); // monospace: 7 px per character
    assertThat(app.dump()).contains("input \"he|llo\"");
    assertThat(app.overlay().ring()).isPresent(); // around the bordered row
    assertThat(app.overlay().ring().orElseThrow().bounds())
        .isEqualTo(app.measured().root().children().getFirst().bounds());
  }

  @Example
  void hoveringAFieldShowsTheIBeam() {
    var app = form();
    var field = FocusTree.focusables(app.measured()).getFirst().box().bounds().center();
    var step =
        Interaction.step(
            Interaction.<Forms.Msg>initial(),
            new Interaction.PointerInput(new Pointer.Move(field)),
            app.measured(),
            Trees.TEXT,
            MAC);
    assertThat(step.effects()).containsExactly(new Interaction.SetCursor<>(Cursor.TEXT));
  }

  @Example
  void focusOnAFieldTurnsTheSystemTextInputOnAndOff() {
    var m = form().measured();
    var on =
        Interaction.step(
            Interaction.<Forms.Msg>initial(), new Interaction.Refresh(), m, Trees.TEXT, MAC);
    assertThat(on.effects()).containsExactly(new Interaction.TextInputEnabled<>(true));
    var off =
        Interaction.step(
            on.state(), new Interaction.KeyDown(Keystroke.parse("tab", MAC)), m, Trees.TEXT, MAC);
    off =
        Interaction.step(
            off.state(), new Interaction.KeyDown(Keystroke.parse("tab", MAC)), m, Trees.TEXT, MAC);
    assertThat(off.effects())
        .containsExactly(new Interaction.TextInputEnabled<>(false)); // now on Send
  }
}
