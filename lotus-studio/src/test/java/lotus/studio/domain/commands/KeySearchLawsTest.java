package lotus.studio.domain.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The Keymap section's search: an empty query keeps every command, a command is kept when every
 * word is in its name, id or keys, and a longer query keeps no more than a shorter one.
 */
class KeySearchLawsTest {

  private static final java.util.List<
          Command<lotus.studio.domain.Studio, lotus.studio.domain.Message>>
      ALL = StudioCommands.REGISTRY.palette("");

  @Provide
  Arbitrary<Platform> platforms() {
    return Arbitraries.of(Platform.MAC, Platform.LINUX, Platform.WINDOWS);
  }

  @Provide
  Arbitrary<String> queries() {
    return Arbitraries.of(
        "save", "ctrl", "ctrl+s", "mod-shift-p", "git", "palette", "view.", "zoom in", "⌘", "f12");
  }

  @Property
  void anEmptyQueryKeepsEveryCommand(@ForAll("platforms") Platform p) {
    assertThat(KeySearch.filter(ALL, StudioCommands.keys(p), p, "  ")).isEqualTo(ALL);
  }

  @Property
  void everyWordIsInWhatIsKept(@ForAll("platforms") Platform p, @ForAll("queries") String q) {
    var keymap = StudioCommands.keys(p);
    for (var c : KeySearch.filter(ALL, keymap, p, q)) {
      var hay = KeySearch.haystack(c, keymap, p);
      for (var w : q.toLowerCase(Locale.ROOT).split("\\s+")) {
        assertThat(hay).contains(w);
      }
    }
  }

  @Property
  void aLongerQueryKeepsNoMore(
      @ForAll("platforms") Platform p,
      @ForAll("queries") String q,
      @ForAll("queries") String more) {
    var keymap = StudioCommands.keys(p);
    assertThat(ALL).containsAll(KeySearch.filter(ALL, keymap, p, q + " " + more));
    assertThat(KeySearch.filter(ALL, keymap, p, q))
        .containsAll(KeySearch.filter(ALL, keymap, p, q + " " + more));
  }

  @Example
  void aCommandIsFoundByItsKeysAsLinuxWritesThem() {
    var keymap = StudioCommands.keys(Platform.LINUX);
    assertThat(KeySearch.filter(ALL, keymap, Platform.LINUX, "ctrl+shift+p"))
        .extracting(c -> c.id().value())
        .contains("view.command-palette");
    assertThat(KeySearch.filter(ALL, keymap, Platform.LINUX, "mod-shift-p"))
        .extracting(c -> c.id().value())
        .contains("view.command-palette");
  }
}
