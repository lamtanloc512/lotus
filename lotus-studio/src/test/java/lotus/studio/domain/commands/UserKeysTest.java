package lotus.studio.domain.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The user's key map file, read and written purely, and its problems. */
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
            + "alt-shift-b = file.save\n\n"
            + "[composer]\n"
            + "  mod-k mod-s = file.save  \n"
            + "mod-b = -\n";
    assertThat(UserKeys.parse(text))
        .isEqualTo(
            Result.ok(
                Keymap.of(
                    List.of(
                        Keymap.bind(Keymap.Context.APP, "alt-shift-b", "file.save"),
                        Keymap.bind(new Keymap.Context("composer"), "mod-k mod-s", "file.save"),
                        Keymap.unbind(new Keymap.Context("composer"), "mod-b")))));
  }

  @Example
  void linesThatDoNotReadAreNamedByNumberAndLeaveTheDefaults() {
    var read =
        UserKeys.read(
            Optional.of(Path.of("/keymap")),
            "mod-s file.save\nmod-q = Not An Id\n[Bad Context]\n",
            Platform.MAC);
    assertThat(read.keys()).isEqualTo(Keymap.empty());
    assertThat(String.join("\n", read.problems())).contains("line 1:", "line 2:", "line 3:");
  }

  @Example
  void anUnknownCommandAndAConflictAreProblemsButTheKeysStillApply() {
    var read =
        UserKeys.read(Optional.empty(), "mod-j = ghost.command\nmod-k = file.save\n", Platform.MAC);
    assertThat(read.problems())
        .anySatisfy(p -> assertThat(p).contains("ghost.command"))
        .anySatisfy(p -> assertThat(p).contains("mod-k (file.save)", "is a prefix of"));
    assertThat(read.keys().rules()).hasSize(2);
  }

  @Example
  void theUsersKeysWinOverTheDefaults() {
    var c =
        Commands.initial(Platform.MAC)
            .user(UserKeys.read(Optional.empty(), "mod-t = view.theme-selector\n", Platform.MAC));
    assertThat(
            c.keymap()
                .match(
                    Platform.MAC,
                    List.of(Keymap.Context.APP),
                    Keymap.Keys.parse("mod-t").resolve(Platform.MAC)))
        .isEqualTo(new Keymap.Run(Command.Id.of("view.theme-selector")));
  }
}
