package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** A program's {@link Cmd#copy} reaches the host's clipboard, and sends no message (ADR 0141). */
class CopyCmdTest {

  private static final Ui<String> UI = Ui.of();

  @Property(tries = 50)
  void aCopyPutsItsTextOnTheClipboard(@ForAll String text) {
    Program<Integer, String> p =
        Program.of(
            0,
            (s, ui) -> UI.column(),
            (s, m) -> Next.of(s + 1, Cmd.<String>copy(m).combine(Cmd.none())));
    var app = Headless.start(p, Size.of(100, 100), TextMeasurer.monospace(), Platform.LINUX);
    app.send(text).settle();
    assertThat(app.clipboard()).isEqualTo(text);
    assertThat(app.state()).as("the copy itself sends nothing").isEqualTo(1);
  }
}
