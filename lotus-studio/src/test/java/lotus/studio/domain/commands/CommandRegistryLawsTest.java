package lotus.studio.domain.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import lotus.api.Platform;
import lotus.studio.domain.commands.Keymap.Context;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link CommandRegistry}: keys and problems agree with the key map; the palette. */
class CommandRegistryLawsTest {

  private static final String QUERY_CHARS = "asvefinoxl :";

  @Provide
  Arbitrary<CommandRegistry<Integer, String>> registries() {
    return CommandArbitraries.registries();
  }

  @Provide
  Arbitrary<Keymap> keymaps() {
    return CommandArbitraries.keymaps();
  }

  @Provide
  Arbitrary<Context> contexts() {
    return CommandArbitraries.contexts();
  }

  @Provide
  Arbitrary<Keymap.Keys> keys() {
    return CommandArbitraries.keys();
  }

  @Provide
  Arbitrary<String> queries() {
    return Arbitraries.strings().withChars(QUERY_CHARS).ofMaxLength(4);
  }

  @Provide
  Arbitrary<Character> queryChars() {
    return Arbitraries.chars().with(QUERY_CHARS.toCharArray());
  }

  @Property(tries = 500)
  void keysAreTheEnabledBindingsOfOneStrokeOrSeveral(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("keymaps") Keymap keymap,
      @ForAll("contexts") Context c,
      @ForAll @IntRange(min = 0, max = 6) int state) {
    var expected = new ArrayList<CommandRegistry.Key<String>>();
    for (var b : keymap.bindings()) {
      var command = registry.find(b.command());
      if (b.context().equals(c) && command.isPresent()) {
        command
            .get()
            .message(state)
            .ifPresent(m -> expected.add(new CommandRegistry.Key<>(b.keys().toString(), m)));
      }
    }
    assertThat(registry.keys(keymap, c, state)).isEqualTo(expected);
  }

  @Property(tries = 500)
  void boundIsTheBindingsOfRegisteredCommandsInKeymapOrder(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("keymaps") Keymap keymap,
      @ForAll("contexts") Context c) {
    var expected = new ArrayList<CommandRegistry.Bound<Integer, String>>();
    for (var b : keymap.bindings()) {
      var command = registry.find(b.command());
      if (b.context().equals(c) && command.isPresent()) {
        expected.add(new CommandRegistry.Bound<>(b.keys().toString(), command.get()));
      }
    }
    assertThat(registry.bound(keymap, c)).isEqualTo(expected);
  }

  @Property(tries = 300)
  void findIsTheCommandOfThatIdWhicheverRegistryWasAskedBefore(
      @ForAll("registries") CommandRegistry<Integer, String> a,
      @ForAll("registries") CommandRegistry<Integer, String> b,
      @ForAll("keymaps") Keymap keymap) {
    for (var bind : keymap.bindings()) {
      for (var registry : List.of(a, b, a)) {
        var walked =
            registry.commands().stream().filter(c -> c.id().equals(bind.command())).findFirst();
        var found = registry.find(bind.command());
        assertThat(found).isEqualTo(walked);
        found.ifPresent(c -> assertThat(c).isSameAs(walked.get()));
      }
    }
  }

  @Property(tries = 300)
  void unknownIdsAreProblems(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("keymaps") Keymap keymap,
      @ForAll("contexts") Context c,
      @ForAll("keys") Keymap.Keys t,
      @ForAll Platform p) {
    var ghost = "ghost.command";
    var withGhost = keymap.then(Keymap.of(List.of(new Keymap.Bind(c, t, Command.Id.of(ghost)))));
    assertThat(registry.problems(withGhost, p))
        .anySatisfy(line -> assertThat(line).contains(ghost));
  }

  @Property(tries = 500)
  void thePaletteIsASubset(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("queries") String query) {
    var found = registry.palette(query);
    assertThat(registry.commands()).containsAll(found);
    assertThat(new HashSet<>(found)).hasSameSizeAs(found);
  }

  @Property(tries = 500)
  void thePaletteIsStable(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("queries") String query) {
    var found = registry.palette(query);
    var q = query.strip().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      assertThat(found).isEqualTo(registry.commands());
      return;
    }
    for (int i = 1; i < found.size(); i++) {
      int before = rank(found.get(i - 1), q);
      int after = rank(found.get(i), q);
      assertThat(before).isLessThanOrEqualTo(after);
      if (before == after) {
        assertThat(registry.commands().indexOf(found.get(i - 1)))
            .isLessThan(registry.commands().indexOf(found.get(i)));
      }
    }
  }

  @Property(tries = 500)
  void thePaletteNarrows(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll("queries") String query,
      @ForAll("queryChars") char c) {
    assertThat(registry.palette(query)).containsAll(registry.palette(query + c));
  }

  @Example
  void ofRejectsARepeatedId() {
    assertThatThrownBy(() ->
            CommandRegistry.of(
                Command.<Integer, String>send("file.save", "Save", "File", "a"),
                Command.send("file.save", "Save As", "File", "b")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("file.save");
  }

  private static int rank(Command<?, ?> command, String query) {
    var title = command.title().toLowerCase(Locale.ROOT);
    if (title.startsWith(query)) {
      return 0;
    }
    if (title.contains(query)) {
      return 1;
    }
    if ((command.category() + " " + title).toLowerCase(Locale.ROOT).contains(query)) {
      return 2;
    }
    int at = 0;
    for (int i = 0; i < title.length() && at < query.length(); i++) {
      if (title.charAt(i) == query.charAt(at)) {
        at++;
      }
    }
    return at == query.length() ? 3 : 4;
  }
}
