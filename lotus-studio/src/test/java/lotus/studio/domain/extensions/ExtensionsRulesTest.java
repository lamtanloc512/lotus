package lotus.studio.domain.extensions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** The extensions picker: stale answers dropped, the chosen row kept on a row, filters narrow. */
class ExtensionsRulesTest {

  private static Studio initial() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Listing listing(int i) {
    return new Listing("acme", "theme" + i, "Theme " + i, "", new Semver(1, 0, i, ""), i);
  }

  private static Installed installed(String name) {
    var version = new Semver(1, 0, 0, "");
    var id = "acme." + name;
    return new Installed(
        new ExtensionIndex.Entry(
            id, version, ExtensionIndex.folderOf(id, version), true, ExtensionIndex.Source.FILE),
        new ExtensionManifest(
            id, version, name, "", ExtensionManifest.Format.VSCODE, Semver.Range.ANY, List.of()));
  }

  @Provide
  Arbitrary<String> typed() {
    return Arbitraries.strings().withCharRange('a', 'f').ofMaxLength(4);
  }

  @Property
  void anAnswerToAnOlderSearchLeavesTheState(
      @ForAll @Size(max = 6) List<@From("typed") String> typing, @ForAll int stale) {
    var s = ExtensionsRules.open(initial(), ExtensionsPanel.Mode.BROWSE);
    for (var t : typing) {
      s = ExtensionsRules.typed(s, t);
    }
    int newest = s.extensions().orElseThrow().attempt();
    if (stale == newest) {
      return;
    }
    var before = s;
    assertThat(ExtensionsRules.searched(s, stale, Result.ok(List.of(listing(1)))))
        .isEqualTo(before);
    var answered = ExtensionsRules.searched(s, newest, Result.ok(List.of(listing(1))));
    assertThat(answered.extensions().orElseThrow().rows()).hasSize(1);
  }

  @Property
  void typingSomethingNewNumbersANewSearch(@ForAll("typed") String a, @ForAll("typed") String b) {
    var s = ExtensionsRules.typed(ExtensionsRules.open(initial(), ExtensionsPanel.Mode.BROWSE), a);
    int before = s.extensions().orElseThrow().attempt();
    int after = ExtensionsRules.typed(s, b).extensions().orElseThrow().attempt();
    assertThat(after).isEqualTo(a.equals(b) ? before : before + 1);
  }

  @Property
  void theChosenRowStaysOnARow(
      @ForAll("sizes") int size, @ForAll List<@IntRange(min = -5, max = 5) Integer> moves) {
    var found = new ArrayList<Listing>();
    for (int i = 0; i < size; i++) {
      found.add(listing(i));
    }
    var s = ExtensionsRules.open(initial(), ExtensionsPanel.Mode.BROWSE);
    s = ExtensionsRules.searched(s, 1, Result.ok(found));
    for (var m : moves) {
      s = ExtensionsRules.move(s, m);
      int chosen = s.extensions().orElseThrow().selected();
      assertThat(chosen).isBetween(0, Math.max(0, size - 1));
    }
  }

  @Provide
  Arbitrary<Integer> sizes() {
    return Arbitraries.integers().between(0, 8);
  }

  @Property
  void aFilterNarrowsTheInstalledRows(@ForAll("typed") String q) {
    var s = ExtensionsRules.open(initial(), ExtensionsPanel.Mode.INSTALLED);
    s =
        ExtensionsRules.listed(
            s, List.of(installed("abc"), installed("bcd"), installed("cde"), installed("fab")));
    var all = s.extensions().orElseThrow().rows();
    var some = ExtensionsRules.typed(s, q).extensions().orElseThrow().rows();
    assertThat(all).containsAll(some);
  }

  @Property
  void aClosedPickerStaysClosed(@ForAll("typed") String q, @ForAll int delta) {
    var s = initial();
    assertThat(ExtensionsRules.typed(s, q)).isEqualTo(s);
    assertThat(ExtensionsRules.move(s, delta)).isEqualTo(s);
    assertThat(ExtensionsRules.searched(s, 1, Result.ok(List.of()))).isEqualTo(s);
    assertThat(ExtensionsRules.listed(s, List.of())).isEqualTo(s);
  }
}
