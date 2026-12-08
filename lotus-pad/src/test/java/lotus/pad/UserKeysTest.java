package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.commands.CommandArbitraries;
import lotus.pad.commands.Keymap;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The user's key map: its file, read and written purely, its problems, and saving it in Lotuspad.
 */
class UserKeysTest {

  @Provide
  Arbitrary<Keymap> keymaps() {
    return CommandArbitraries.keymaps();
  }

  /** Law: the file a key map renders reads back as that key map. */
  @Property(tries = 500)
  void aKeyMapReadsBackAsWritten(@ForAll("keymaps") Keymap k) {
    assertThat(UserKeys.parse(UserKeys.render(k))).isEqualTo(Result.ok(k));
  }

  @Property
  void anyTextReadsWithoutThrowing(@ForAll String text) {
    UserKeys.parse(text);
    UserKeys.read(Optional.empty(), text, Platform.MAC);
  }

  @Example
  void commentsSectionsAndUnbindingRead() {
    var text =
        "# mine\n"
            + "alt-shift-b = view.folder-panel\n\n"
            + "[composer]\n"
            + "  mod-k mod-s = file.save  \n"
            + "mod-b = -\n";
    assertThat(UserKeys.parse(text))
        .isEqualTo(
            Result.ok(
                Keymap.of(
                    List.of(
                        Keymap.bind(Keymap.Context.APP, "alt-shift-b", "view.folder-panel"),
                        Keymap.bind(new Keymap.Context("composer"), "mod-k mod-s", "file.save"),
                        Keymap.unbind(new Keymap.Context("composer"), "mod-b")))));
    assertThat(UserKeys.parse(UserKeys.TEMPLATE)).isEqualTo(Result.ok(Keymap.empty()));
  }

  @Example
  void linesThatDoNotReadAreNamedByNumber() {
    var read =
        UserKeys.parse(
            "mod-s file.save\n"
                + "mod-q = Not An Id\n"
                + "[Bad Context]\n"
                + "mod-x = edit.cut\n"
                + "mod-x = file.save\n");
    assertThat(read).isInstanceOf(Result.Err.class);
    var why = ((Result.Err<Keymap>) read).message();
    assertThat(why).contains("line 1:", "line 2:", "line 3:");
    var twice = UserKeys.parse("mod-j = file.save\nmod-j = view.folder-panel\n");
    assertThat(((Result.Err<Keymap>) twice).message()).contains("two rules for mod-j");
    var kept = UserKeys.read(Optional.empty(), "nonsense", Platform.MAC);
    assertThat(kept.keys()).isEqualTo(Keymap.empty()); // the defaults stay
    assertThat(kept.problems()).hasSize(1);
  }

  /**
   * Laying no rules over the defaults causes no problem, so a launch without a key map file checks
   * nothing.
   */
  @Property(tries = 10)
  void noRulesCauseNoProblems(@ForAll Platform platform) {
    assertThat(
            PadCommands.REGISTRY.problems(
                PadCommands.KEYS.then(Keymap.empty()), PadCommands.MENU_BAR, platform))
        .isEqualTo(PadCommands.REGISTRY.problems(PadCommands.KEYS, PadCommands.MENU_BAR, platform));
    assertThat(UserKeys.read(Optional.empty(), "", platform).problems()).isEmpty();
  }

  @Example
  void problemsAreOnlyTheOnesTheUsersRulesCause() {
    assertThat(UserKeys.problems(Keymap.empty(), Platform.MAC)).isEmpty();
    var unknown =
        UserKeys.problems(
            Keymap.of(List.of(Keymap.bind(Keymap.Context.APP, "alt-j", "nope.nothing"))),
            Platform.MAC);
    assertThat(unknown)
        .singleElement()
        .asString()
        .contains("nope.nothing", "not a registered command");
    var menuless =
        UserKeys.problems(
            Keymap.of(List.of(Keymap.unbind(Keymap.Context.APP, "mod-s"))), Platform.MAC);
    assertThat(menuless).singleElement().asString().contains("file.save", "no one-stroke binding");
    var clash =
        UserKeys.problems(
            Keymap.of(List.of(Keymap.bind(Keymap.Context.APP, "mod-s", "view.folder-panel"))),
            Platform.MAC);
    assertThat(clash)
        .noneMatch(p -> p.contains("view.folder-panel") && p.contains("same keys")); // replaced
  }

  // ---- in the app -------------------------------------------------------------------------------

  private Path root;
  private Path file;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("user-keys").toAbsolutePath().normalize();
    file = root.resolve("settings/keymap");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(UserKeys keys) {
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                Pad.Env.quitting(() -> {}),
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT,
                keys),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  @Example
  void openingTheKeyMapWritesTheTemplateAndSavingItAppliesTheRules() throws IOException {
    var app = pad(new UserKeys(Optional.of(file), Keymap.empty(), List.of()));
    boolean shown = app.state().sidebar();
    app.send(new UserKeys.Edit()).settle();
    assertThat(Files.readString(file)).isEqualTo(UserKeys.TEMPLATE);
    var d = app.state().doc().orElseThrow();
    assertThat(d.path()).contains(file);
    app.send(Pad.Edit.of("alt-shift-b = view.folder-panel\nmod-b = -\n")).key("mod-s").settle();
    assertThat(app.state().keys().keys().rules()).hasSize(2);
    assertThat(app.dump()).contains("Key map applied");
    app.key("mod-b").settle();
    assertThat(app.state().sidebar()).isEqualTo(shown); // taken away
    app.key("alt-shift-b").settle();
    assertThat(app.state().sidebar()).isEqualTo(!shown);
    // the menus and the palette show the user's keys
    assertThat(PadCommands.keyLabel("view.folder-panel", app.state().keymap(), Platform.MAC))
        .contains("⌥⇧B");
    // a key map with a problem still applies, and says what is wrong
    app.send(Pad.Edit.of("alt-shift-b = view.folder-panel\nalt-j = nope.nothing\n"))
        .key("mod-s")
        .settle();
    assertThat(app.dump()).contains("1 problem in the key map", "nope.nothing");
    assertThat(app.state().keys().problems()).hasSize(1);
    // one that does not read leaves the defaults alone
    app.send(Pad.Edit.of("this is not a rule\n")).key("mod-s").settle();
    assertThat(app.state().keys().keys()).isEqualTo(Keymap.empty());
    app.key("mod-b").settle();
    assertThat(app.state().sidebar()).isEqualTo(shown); // ⌘B toggles again
  }

  @Example
  void withoutAFileOpeningSaysSo() {
    var app = pad(UserKeys.NONE);
    app.send(new UserKeys.Edit()).settle();
    assertThat(app.dump()).contains("No key map file here");
    assertThat(app.state().docs()).isEmpty();
  }
}
