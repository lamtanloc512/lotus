package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * An editor with a submit message is a chat box: Enter sends it, Shift+Enter breaks the line, lists
 * go on.
 */
class ChatBoxTest {

  private static final Ui<String> UI = Ui.of();

  private static List<String> sent(Interaction.Step<String> step) {
    var out = new ArrayList<String>();
    for (var e : step.effects()) {
      if (e instanceof Interaction.Send<String>(var message)) {
        out.add(message);
      }
    }
    return out;
  }

  private static Interaction.Step<String> key(
      Interaction.State<String> s, String stroke, Measured<String> m) {
    return Interaction.step(
        s,
        new Interaction.KeyDown(Keystroke.parse(stroke, Platform.MAC)),
        m,
        Trees.TEXT,
        Platform.MAC);
  }

  @Example
  void enterSendsAndShiftEnterContinuesTheList() {
    Node<String> tree =
        UI.column(
            UI.editor("- milk", t -> "text:" + t)
                .lineNumbers(false)
                .onSubmit("send")
                .lists(true)
                .style(Style.empty().height(80)));
    var m = Layout.measure(UI.column(tree).grow(1), Size.of(300, 100), Trees.TEXT);
    var click =
        Interaction.step(
            Interaction.<String>initial(),
            new Interaction.PointerInput(new Pointer.Down(Point.of(290, 5))),
            m,
            Trees.TEXT,
            Platform.MAC);
    var s =
        Interaction.step(
                click.state(),
                new Interaction.PointerInput(new Pointer.Up(Point.of(290, 5))),
                m,
                Trees.TEXT,
                Platform.MAC)
            .state();
    assertThat(sent(key(s, "enter", m))).containsExactly("send");
    assertThat(sent(key(s, "shift-enter", m))).containsExactly("text:- milk\n- ");
  }

  private static Interaction.Step<String> text(
      Interaction.State<String> s, String t, Measured<String> m) {
    return Interaction.step(s, new Interaction.TextInput(t, -1, -1), m, Trees.TEXT, Platform.MAC);
  }

  private static Interaction.State<String> focused(Node<String> tree, Measured<String> m) {
    var click =
        Interaction.step(
            Interaction.<String>initial(),
            new Interaction.PointerInput(new Pointer.Down(Point.of(290, 5))),
            m,
            Trees.TEXT,
            Platform.MAC);
    return Interaction.step(
            click.state(),
            new Interaction.PointerInput(new Pointer.Up(Point.of(290, 5))),
            m,
            Trees.TEXT,
            Platform.MAC)
        .state();
  }

  /**
   * Laws: the text a host sends for an Enter press (a lone {@code \r}) is not typed as well as the
   * key event that meant it — not after a submit, which would put the sent text back in the box,
   * and not after the newline the key itself inserted.
   */
  @Example
  void theEchoOfEnterIsNotTyped() {
    Node<String> chat =
        UI.column(
            UI.editor("- milk", t -> "text:" + t)
                .lineNumbers(false)
                .onSubmit("send")
                .lists(true)
                .style(Style.empty().height(80)));
    var m = Layout.measure(UI.column(chat).grow(1), Size.of(300, 100), Trees.TEXT);
    var s = focused(chat, m);
    var submitted = key(s, "enter", m);
    assertThat(sent(submitted)).containsExactly("send");
    assertThat(sent(text(submitted.state(), "\r", m))).as("no text after the submit").isEmpty();
    var shifted = key(s, "shift-enter", m);
    assertThat(sent(shifted)).containsExactly("text:- milk\n- ");
    assertThat(sent(text(shifted.state(), "\r\n", m))).as("no second newline").isEmpty();

    Node<String> plain =
        UI.column(
            UI.editor("one", t -> "text:" + t).lineNumbers(false).style(Style.empty().height(80)));
    var pm = Layout.measure(UI.column(plain).grow(1), Size.of(300, 100), Trees.TEXT);
    var ps = focused(plain, pm);
    var entered = key(ps, "enter", pm);
    assertThat(sent(entered)).as("Enter inserts one newline").containsExactly("text:one\n");
    assertThat(sent(text(entered.state(), "\n", pm))).as("its echo adds none").isEmpty();
  }
}
