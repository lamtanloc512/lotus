package lotus.pad.commands;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import lotus.pad.commands.Keymap.Context;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Tuple;

/**
 * Small, bounded generators for key maps and command registries. The strokes never collide on macOS
 * unless they are spelled the same, so a property that needs a conflict-free key map can test on
 * {@code MAC}.
 */
public final class CommandArbitraries {

  static final List<String> STROKES =
      List.of("a", "b", "mod-a", "shift-b", "ctrl-a", "alt-shift-b", "f2");
  static final List<Context> CONTEXTS =
      List.of(Context.APP, new Context("composer"), new Context("vim.normal"));
  static final List<String> IDS =
      List.of(
          "file.save",
          "file.open",
          "find.next",
          "find.go-to-line",
          "edit.undo",
          "edit.copy",
          "view.zoom-in",
          "agent.new-session");
  static final List<String> TITLES =
      List.of(
          "Save",
          "Save All",
          "Open",
          "Find Next",
          "Go to Line",
          "Undo",
          "Copy",
          "Zoom In",
          "New Session");
  static final List<String> CATEGORIES = List.of("File", "Edit", "Find", "View", "Agent");

  private CommandArbitraries() {}

  static Arbitrary<Context> contexts() {
    return Arbitraries.of(CONTEXTS);
  }

  public static Arbitrary<Command.Id> ids() {
    return Arbitraries.of(IDS).map(Command.Id::of);
  }

  static Arbitrary<Keymap.Keys> keys() {
    return Arbitraries.of(STROKES)
        .list()
        .ofMinSize(1)
        .ofMaxSize(2)
        .map(strokes -> Keymap.Keys.parse(String.join(" ", strokes)));
  }

  static Arbitrary<Keymap.Rule> rules() {
    Arbitrary<Keymap.Rule> bind =
        Combinators.combine(contexts(), keys(), ids()).as(Keymap.Bind::new);
    Arbitrary<Keymap.Rule> unbind = Combinators.combine(contexts(), keys()).as(Keymap.Unbind::new);
    return Arbitraries.frequencyOf(Tuple.of(3, bind), Tuple.of(1, unbind));
  }

  public static Arbitrary<Keymap> keymaps() {
    return rules().list().ofMaxSize(8).map(CommandArbitraries::firstPerKeys);
  }

  /** The rules with every later rule for the same context and keys left out. */
  static Keymap firstPerKeys(List<Keymap.Rule> rules) {
    var first = new LinkedHashMap<List<Object>, Keymap.Rule>();
    for (var rule : rules) {
      first.putIfAbsent(List.of(rule.context(), rule.keys()), rule);
    }
    return Keymap.of(List.copyOf(first.values()));
  }

  private record Spec(int kind, String title, String category, String stroke, int every) {}

  /**
   * Registries over {@code S = Integer}, {@code M = String}: always-enabled {@code send} commands,
   * {@code when} commands enabled only for states divisible by 2 or 3, and {@code press} commands.
   */
  public static Arbitrary<CommandRegistry<Integer, String>> registries() {
    var spec =
        Combinators.combine(
                Arbitraries.integers().between(0, 2),
                Arbitraries.of(TITLES),
                Arbitraries.of(CATEGORIES),
                Arbitraries.of(STROKES),
                Arbitraries.integers().between(2, 3))
            .as(Spec::new);
    return Combinators.combine(
            Arbitraries.shuffle(IDS),
            spec.list().ofSize(IDS.size()),
            Arbitraries.integers().between(0, IDS.size()))
        .as((ids, specs, n) -> {
          var commands = new ArrayList<Command<Integer, String>>();
          for (int i = 0; i < n; i++) {
            commands.add(command(ids.get(i), specs.get(i)));
          }
          return CommandRegistry.of(commands);
        });
  }

  private static Command<Integer, String> command(String id, Spec spec) {
    return switch (spec.kind()) {
      case 0 -> Command.send(id, spec.title(), spec.category(), "send " + id);
      case 1 ->
          Command.when(
              id,
              spec.title(),
              spec.category(),
              s -> s % spec.every() == 0 ? Optional.of(id + " in " + s) : Optional.empty());
      default -> Command.press(id, spec.title(), spec.category(), spec.stroke());
    };
  }
}
