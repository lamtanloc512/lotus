package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link SessionHeader.State}: what each session shows under the header. */
class SessionHeaderLawsTest {

  @Provide
  Arbitrary<String> ids() {
    return Arbitraries.of("s1", "s2", "s3", "s4");
  }

  @Provide
  Arbitrary<SessionHeader.Reading> readings() {
    return Combinators.combine(
            Arbitraries.of(SessionHeader.Tab.class),
            Arbitraries.of("a1", "a2").optional(),
            Arbitraries.of(SessionHeader.Tab.class).set())
        .as(SessionHeader.Reading::new);
  }

  @Provide
  Arbitrary<SessionHeader.State> states() {
    return Combinators.combine(ids(), readings())
        .as(List::of)
        .list()
        .ofMaxSize(6)
        .map(pairs -> {
          var s = SessionHeader.State.EMPTY;
          for (var p : pairs) {
            s = s.with((String) p.get(0), (SessionHeader.Reading) p.get(1));
          }
          return s;
        });
  }

  @Property
  void whatIsSetIsRead(
      @ForAll("states") SessionHeader.State s,
      @ForAll("ids") String id,
      @ForAll("readings") SessionHeader.Reading r) {
    assertThat(s.with(id, r).of(id)).isEqualTo(r);
  }

  @Property
  void settingOneLeavesTheOthers(
      @ForAll("states") SessionHeader.State s,
      @ForAll("ids") String a,
      @ForAll("ids") String b,
      @ForAll("readings") SessionHeader.Reading r) {
    if (!a.equals(b)) {
      assertThat(s.with(a, r).of(b)).isEqualTo(s.of(b));
    }
  }

  @Property
  void settingWhatIsThereChangesNothing(
      @ForAll("states") SessionHeader.State s, @ForAll("ids") String id) {
    assertThat(s.with(id, s.of(id))).isEqualTo(s);
  }

  @Property
  void aForgottenSessionShowsWhatItStartedWith(
      @ForAll("states") SessionHeader.State s, @ForAll("ids") String id) {
    assertThat(s.forgotten(id).of(id)).isEqualTo(SessionHeader.Reading.START);
    assertThat(s.with(id, SessionHeader.Reading.START).sessions()).doesNotContainKey(id);
  }

  @Property
  void theShownTabIsAlwaysAmongTheVisited(@ForAll("readings") SessionHeader.Reading r) {
    assertThat(r.visited()).contains(r.tab());
    assertThat(r.tab(SessionHeader.Tab.STATISTICS).visited())
        .containsAll(r.visited())
        .contains(SessionHeader.Tab.STATISTICS);
  }

  @Property
  void showingASubAgentKeepsTheTab(@ForAll("readings") SessionHeader.Reading r) {
    assertThat(r.agent(Optional.of("a9")).tab()).isEqualTo(r.tab());
    assertThat(r.agent(Optional.empty()).agent()).isEmpty();
    assertThat(Set.copyOf(r.agent(Optional.of("a9")).visited())).isEqualTo(r.visited());
  }
}
