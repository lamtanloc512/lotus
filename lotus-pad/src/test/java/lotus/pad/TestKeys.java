package lotus.pad;

import lotus.core.Headless;
import lotus.pad.commands.Command;
import lotus.pad.commands.Keymap;

/** The key a command has in the default key map on this platform, for tests that press it. */
final class TestKeys {

  private TestKeys() {}

  /** The first one-stroke key of command {@code id} in {@code app}, as the key map writes it. */
  static String of(String id) {
    return PadCommands.KEYS
        .first(Keymap.Context.APP, Command.Id.of(id))
        .map(Keymap.Keys::toString)
        .orElseThrow(() -> new AssertionError(id + " has no one-stroke key on this platform"));
  }

  /**
   * Presses the keys of command {@code id}: its one stroke, or each stroke of its first sequence.
   */
  static <S, M> Headless<S, M> press(Headless<S, M> app, String id) {
    var keys = PadCommands.KEYS.shownAnywhere(Command.Id.of(id)).orElseThrow();
    for (var stroke : keys.strokes()) {
      app.key(stroke);
    }
    return app;
  }
}
