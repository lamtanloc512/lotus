package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * Alt with a letter in a focused text field (ADR 0138): off macOS a shortcut, whose binding runs
 * and whose stray text is dropped; on macOS Option types the character it makes.
 */
class AltShortcutTest {

  private static final Ui<String> UI = Ui.of();

  /** State: what the field holds, then "!" for each time the binding ran. */
  private static Headless<String, String> app(Platform platform) {
    Program<String, String> p =
        Program.of(
            "",
            (s, ui) ->
                UI.column(UI.input(s.replace("!", ""), "Name", v -> "text:" + v).width(200))
                    .onKey("alt-c", "toggle")
                    .grow(1),
            (s, m) ->
                Next.of(
                    m.equals("toggle")
                        ? s + "!"
                        : m.substring(5) + s.substring(s.replace("!", "").length())));
    return Headless.start(p, Size.of(400, 200), TextMeasurer.monospace(), platform)
        .settle()
        .key("tab")
        .settle();
  }

  @Example
  void offMacAltCRunsItsBindingAndTypesNothing() {
    for (var platform : new Platform[] {Platform.LINUX, Platform.WINDOWS}) {
      var app = app(platform);
      app.key("alt-c").type("c").settle();
      assertThat(app.state()).as(platform.name()).isEqualTo("!");
    }
  }

  @Example
  void onMacOptionCTypesTheCharacterItMakes() {
    var app = app(Platform.MAC);
    app.key("alt-c").type("ç").settle();
    assertThat(app.state()).isEqualTo("ç");
  }

  @Property
  void altIsAShortcutExactlyOffMac(
      @ForAll Platform platform,
      @ForAll @net.jqwik.api.constraints.CharRange(from = 'a', to = 'z') char c) {
    var k = Keystroke.parse("alt-" + Character.toLowerCase(c), platform);
    assertThat(k.has(Modifier.ALT)).isTrue();
    assertThat(k.isShortcut(platform)).isEqualTo(platform != Platform.MAC);
    assertThat(Keystroke.parse("ctrl-" + Character.toLowerCase(c), platform).isShortcut(platform))
        .isTrue();
  }
}
