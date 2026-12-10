package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Settings laid over settings form a monoid, and the layer laid on top wins. */
class LayerLawsTest {

  private static final List<String> KEYS = SettingsCatalog.ALL.stream().map(Setting::key).toList();

  @Provide
  Arbitrary<Layer> layers() {
    var value =
        Arbitraries.of(
            "true", "false", "platform_default", "close_window", "keep_window_open", "x", "on");
    var entry = Combinators.combine(Arbitraries.of(KEYS), value).as(Map::entry);
    return entry
        .list()
        .ofMaxSize(6)
        .map(es -> {
          var m = new HashMap<String, String>();
          es.forEach(e -> m.put(e.getKey(), e.getValue()));
          return new Layer(m);
        });
  }

  @Provide
  Arbitrary<Settings> settings() {
    return layers()
        .list()
        .ofMaxSize(2)
        .map(ls -> {
          var s = Settings.DEFAULT;
          for (var l : ls) {
            for (var e : l.values().entrySet()) {
              s = SettingsCatalog.set(s, e.getKey(), e.getValue());
            }
          }
          return SettingsCatalog.set(s, "autosave", "after_delay");
        });
  }

  /** Law: the empty layer is the identity on both sides. */
  @Property
  void emptyIsTheIdentity(@ForAll("layers") Layer a) {
    assertThat(Layer.EMPTY.combine(a)).isEqualTo(a);
    assertThat(a.combine(Layer.EMPTY)).isEqualTo(a);
  }

  /** Law: combining is associative. */
  @Property
  void combiningIsAssociative(
      @ForAll("layers") Layer a, @ForAll("layers") Layer b, @ForAll("layers") Layer c) {
    assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
  }

  /** Law: the layer on top wins; a key only the one below sets keeps its value. */
  @Property
  void theLayerOnTopWins(@ForAll("layers") Layer a, @ForAll("layers") Layer b) {
    var both = a.combine(b);
    b.values().forEach((k, v) -> assertThat(both.values()).containsEntry(k, v));
    a.values().entrySet().stream()
        .filter(e -> !b.sets(e.getKey()))
        .forEach(e -> assertThat(both.values()).containsEntry(e.getKey(), e.getValue()));
  }

  /**
   * Law: laid over settings, the project wins every key it sets, every other key reads as the
   * user's settings had it; laying two layers is laying their combination.
   */
  @Property
  void theProjectWinsOverTheUser(@ForAll("layers") Layer p, @ForAll("settings") Settings user) {
    var used = p.over(user);
    for (var s : SettingsCatalog.ALL) {
      assertThat(s.value(used))
          .isEqualTo(p.sets(s.key()) ? p.values().get(s.key()) : s.value(user));
    }
    assertThat(Layer.EMPTY.over(user)).isEqualTo(user);
  }

  @Property
  void layingTwoIsLayingTheirCombination(
      @ForAll("layers") Layer a, @ForAll("layers") Layer b, @ForAll("settings") Settings user) {
    assertThat(a.combine(b).over(user)).isEqualTo(b.over(a.over(user)));
  }

  /** A project sets only what is kept per project; values its setting does not allow are left. */
  @Example
  void aProjectSetsOnlyWhatIsKeptPerProject() {
    var read =
        SettingsJson.read(
            "{\"autosave\": \"after_delay\", \"confirm_quit\": true,"
                + " \"close_on_file_delete\": \"maybe\"}");
    var p = Layer.project(read);
    assertThat(p.values()).containsExactly(Map.entry("confirm_quit", "true"));
  }
}
