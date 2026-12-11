package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The folds of the conversation's parts: a part is as its default says until flipped, flipping
 * twice changes nothing, flipping one part leaves every other as it was, and the keys of different
 * parts differ.
 */
class AgentFoldLawsTest {

  private static final Agent EMPTY = Agent.starting("", Session.Mode.ASK);

  @Provide
  Arbitrary<String> keys() {
    var session = Arbitraries.of("s1", "s2");
    return Arbitraries.oneOf(
        Arbitraries.integers().between(0, 9).flatMap(i -> session.map(s -> Agent.turn(s, i))),
        Arbitraries.integers().between(0, 9).flatMap(i -> session.map(s -> Agent.thought(s, i))),
        Arbitraries.of("c1", "c2").flatMap(c -> session.map(s -> Agent.steps(s, c))),
        Arbitraries.of("c1", "c2").flatMap(c -> session.map(s -> Agent.call(s, c))));
  }

  @Provide
  Arbitrary<List<String>> someKeys() {
    return keys().list().ofMaxSize(6);
  }

  @Property
  void aPartIsAsItsDefaultSaysUntilFlipped(@ForAll("keys") String key, @ForAll boolean byDefault) {
    assertThat(EMPTY.open(key, byDefault)).isEqualTo(byDefault);
    assertThat(EMPTY.flip(key).open(key, byDefault)).isEqualTo(!byDefault);
  }

  @Property
  void flippingTwiceChangesNothing(
      @ForAll("someKeys") List<String> before, @ForAll("keys") String key) {
    var a = EMPTY;
    for (var k : before) {
      a = a.flip(k);
    }
    assertThat(a.flip(key).flip(key)).isEqualTo(a);
  }

  @Property
  void flippingOnePartLeavesTheOthers(
      @ForAll("keys") String key, @ForAll("keys") String other, @ForAll boolean byDefault) {
    if (!key.equals(other)) {
      assertThat(EMPTY.flip(key).open(other, byDefault)).isEqualTo(byDefault);
    }
  }

  @Property
  void theKeysOfDifferentPartsDiffer(@ForAll int index) {
    var keys =
        List.of(
            Agent.turn("s", index),
            Agent.thought("s", index),
            Agent.steps("s", "c" + index),
            Agent.call("s", "c" + index));
    assertThat(keys).doesNotHaveDuplicates();
  }
}
