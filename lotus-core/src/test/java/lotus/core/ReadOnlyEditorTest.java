package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Syntax;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A read-only editor: the caret, the selection and Copy work; no edit by the user changes its text.
 */
class ReadOnlyEditorTest {

  private static final String TEXT = "class A {\n    int x;\n    void f() { }\n}\n";
  private static final Ui<Object> UI = Ui.of();

  private static Headless<String, Object> editor(String text, boolean readOnly) {
    Program<String, Object> program =
        Program.of(
            text,
            Cmd.none(),
            (t, ui) ->
                UI.column(
                        UI.editor(t, x -> x)
                            .autofocus(true)
                            .readOnly(readOnly)
                            .syntax(
                                Syntax.of("()[]{}", "\"'`").comment(new Syntax.Comment.Line("//")))
                            .grow(1))
                    .grow(1),
            (t, msg) -> Next.of((String) msg));
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static Interaction.Area area(Headless<String, Object> app) {
    return app.interaction().area().orElseThrow();
  }

  /** Every key that edits, and some that do not, as the keymap spells them. */
  private static final List<String> KEYS =
      List.of(
          "backspace",
          "delete",
          "enter",
          "tab",
          "shift-tab",
          "mod-x",
          "mod-v",
          "mod-z",
          "mod-shift-z",
          "alt-backspace",
          "alt-delete",
          "mod-backspace",
          "mod-delete",
          "mod-slash",
          "alt-up",
          "alt-down",
          "alt-shift-up",
          "alt-shift-down",
          "mod-shift-k",
          "mod-j",
          "mod-d",
          "ctrl-k",
          "left",
          "right",
          "up",
          "down",
          "mod-a",
          "mod-c",
          "mod-left",
          "mod-right",
          "shift-right",
          "home",
          "end");

  @Provide
  Arbitrary<List<String>> script() {
    var key = Arbitraries.of(KEYS).map(k -> "key:" + k);
    var typed = Arbitraries.of("a", "(", "\"", " ", "é", "日本").map(t -> "type:" + t);
    var composed = Arbitraries.of("に", "x").map(t -> "compose:" + t);
    return Arbitraries.oneOf(key, key, typed, composed).list().ofMinSize(1).ofMaxSize(25);
  }

  /**
   * Law: whatever the user types, pastes, composes or presses, a read-only editor's text is never
   * changed.
   */
  @Property(tries = 150)
  void noEditChangesTheText(@ForAll("script") List<String> script) {
    var app = editor(TEXT, true).clipboard("pasted");
    for (var step : script) {
      var at = step.indexOf(':');
      var arg = step.substring(at + 1);
      switch (step.substring(0, at)) {
        case "key" -> app.key(arg);
        case "type" -> app.type(arg);
        default -> app.compose(arg);
      }
      app.frame();
    }
    assertThat(app.state()).isEqualTo(TEXT);
    assertThat(area(app).edit().text().toString()).isEqualTo(TEXT);
    assertThat(area(app).history().canUndo()).isFalse();
  }

  @Property(tries = 40)
  void noEditChangesTheTextWithSeveralSelections(@ForAll("script") List<String> script) {
    var app = editor("ab ab ab", true).key("mod-d").key("mod-d").key("mod-d").frame();
    for (var step : script) {
      var at = step.indexOf(':');
      var arg = step.substring(at + 1);
      switch (step.substring(0, at)) {
        case "key" -> app.key(arg);
        case "type" -> app.type(arg);
        default -> app.compose(arg);
      }
      app.frame();
    }
    assertThat(app.state()).isEqualTo("ab ab ab");
  }

  @Example
  void anEditableEditorTakesTheSameKeys() {
    var app = editor("ab", false).type("x").frame();
    assertThat(app.state()).as("the law is about the flag, not the keys").isEqualTo("xab");
  }

  @Example
  void theCaretMovesTheSelectionGrowsAndCopyGivesTheText() {
    var app = editor(TEXT, true).key("down").key("right").frame();
    int caret = area(app).edit().caret();
    assertThat(caret).isGreaterThan(0);
    app.key("shift-right").key("shift-right").frame();
    assertThat(area(app).edit().hasSelection()).isTrue();
    var picked = area(app).edit().selected();
    app.key("mod-c").frame();
    assertThat(app.clipboard()).isEqualTo(picked);
    app.key("mod-a").key("mod-c").frame();
    assertThat(app.clipboard()).isEqualTo(TEXT);
    assertThat(app.state()).isEqualTo(TEXT);
  }

  @Example
  void theProgramCanStillReplaceTheText() {
    var app = editor("one", true).send("two").frame();
    assertThat(app.state()).isEqualTo("two");
    assertThat(area(app).edit().text().toString()).isEqualTo("two");
  }

  @Example
  void tabStillWalksPastItInsteadOfIndenting() {
    var app = editor("one", true).key("tab").frame();
    assertThat(app.state()).isEqualTo("one");
  }

  @Example
  void theDumpShowsIt() {
    assertThat(editor("x", true).dump()).contains("readOnly");
    assertThat(editor("x", false).dump()).doesNotContain("readOnly");
  }
}
