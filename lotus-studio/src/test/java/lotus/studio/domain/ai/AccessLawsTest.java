package lotus.studio.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.scope.AgentSettings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.NumericChars;
import net.jqwik.api.constraints.StringLength;

/**
 * Laws of {@link Access}: a masked key is never longer than the key, never the key itself once the
 * key is longer than eight characters, and keeps only its ends; the command lines are the ones with
 * a sign-in and an install line, the services the others.
 */
class AccessLawsTest {

  @Property
  void aMaskedKeyIsNeverLongerThanTheKey(@ForAll String key) {
    assertThat(Access.masked(key).length()).isLessThanOrEqualTo(key.strip().length());
  }

  @Property
  void aLongKeyIsNeverShownWhole(
      @ForAll @AlphaChars @NumericChars @StringLength(min = 9, max = 120) String key) {
    var m = Access.masked(key);
    assertThat(m)
        .isNotEqualTo(key)
        .isEqualTo(key.substring(0, 4) + "…" + key.substring(key.length() - 4));
  }

  @Property
  void aShortKeyIsHiddenWhole(
      @ForAll @AlphaChars @NumericChars @StringLength(min = 1, max = 8) String key) {
    assertThat(Access.masked(key)).isEqualTo("•".repeat(key.length()));
  }

  @Property
  void onlyCommandLinesSignInAndInstall(@ForAll AgentSettings.Provider p) {
    assertThat(Access.signIn(p).isEmpty()).isEqualTo(!Access.commandLine(p));
    assertThat(Access.install(p).isEmpty()).isEqualTo(!Access.commandLine(p));
  }

  @Property
  void aServiceReachedByAKeyAlwaysHasDistinctSuggestions(@ForAll AgentSettings.Provider p) {
    var suggested = Access.suggested(p);
    assertThat(suggested).doesNotHaveDuplicates().allMatch(m -> !m.isBlank());
    if (!Access.commandLine(p)) {
      assertThat(suggested).isNotEmpty();
    }
  }

  @Property
  void theModelsOfferedAreFewListedAndKeepTheOneInUse(
      @ForAll("models") List<String> models,
      @ForAll @IntRange(min = 1, max = 10) int most,
      @ForAll @IntRange(min = 0, max = 12) int pick) {
    var current = pick < models.size() ? models.get(pick) : "none";
    var offered = Access.offered(models, current, most);
    assertThat(offered.size()).isLessThanOrEqualTo(most);
    assertThat(models).containsAll(offered);
    if (models.contains(current)) {
      assertThat(offered).contains(current);
    }
  }

  @Provide
  Arbitrary<List<String>> models() {
    return Arbitraries.strings()
        .alpha()
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .uniqueElements()
        .ofMaxSize(12);
  }
}
