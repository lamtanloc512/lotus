package lotus.studio.domain.toasts;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.kit.Kit;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The notifications' laws: at most four show; the same one again moves to the end; ids are never
 * reused; closing one not shown changes nothing; a pinned one is replaced in its place.
 */
class ToastsLawsTest {

  /** A change: show, pin or close. */
  sealed interface Step {}

  record Show(Kit.Tone tone, String title, String message) implements Step {}

  record Pin(String title) implements Step {}

  record Close(int id) implements Step {}

  @Provide
  Arbitrary<List<Step>> steps() {
    var title = Arbitraries.of("a", "b", "c", "d", "e", "f");
    var show =
        Combinators.combine(Arbitraries.of(Kit.Tone.class), title, Arbitraries.of("", "x"))
            .as((tone, t, m) -> (Step) new Show(tone, t, m));
    var pin = title.map(t -> (Step) new Pin(t));
    var close = Arbitraries.integers().between(0, 30).map(i -> (Step) new Close(i));
    return Arbitraries.oneOf(show, pin, close).list().ofMaxSize(40);
  }

  private static Toasts run(List<Step> steps) {
    var t = Toasts.NONE;
    for (var s : steps) {
      t =
          switch (s) {
            case Show(var tone, var title, var message) ->
                t.show(tone, title, message, Optional.empty());
            case Pin(var title) -> t.pin(Kit.Tone.INFO, title, "…");
            case Close(var id) -> t.close(id);
          };
    }
    return t;
  }

  @Property
  void atMostFourShowAndIdsAreUnique(@ForAll("steps") List<Step> steps) {
    var t = run(steps);
    assertThat(t.shown()).hasSizeLessThanOrEqualTo(Toasts.MAX);
    var ids = new HashSet<Integer>();
    t.shown().forEach(x -> assertThat(ids.add(x.id())).isTrue());
    t.shown().forEach(x -> assertThat(x.id()).isLessThan(t.next()));
  }

  @Property
  void theSameNotificationAgainShowsOnceAtTheEnd(
      @ForAll("steps") List<Step> steps, @ForAll Kit.Tone tone) {
    var t = run(steps).show(tone, "same", "text", Optional.empty());
    var again = t.show(tone, "same", "text", Optional.empty());
    assertThat(again.shown().stream().filter(x -> x.title().equals("same")).count()).isEqualTo(1);
    assertThat(again.shown().getLast().id()).isEqualTo(t.next());
  }

  @Property
  void closingOneNotShownChangesNothing(@ForAll("steps") List<Step> steps) {
    var t = run(steps);
    assertThat(t.close(t.next())).isEqualTo(t);
  }

  @Example
  void aPinnedNotificationIsReplacedInItsPlaceAndClosedByItsId() {
    var t = Toasts.NONE.show(Kit.Tone.INFO, "first", "", Optional.empty());
    int pinned = t.next();
    t = t.pin(Kit.Tone.INFO, "Installing", "Downloading");
    t = t.show(Kit.Tone.INFO, "last", "", Optional.empty());
    var replaced = t.replace(pinned, Kit.Tone.SUCCESS, "Ready", "1.0", Optional.empty());
    assertThat(replaced.shown().get(1).title()).isEqualTo("Ready");
    assertThat(replaced.shown().get(1).id()).isEqualTo(pinned);
    assertThat(replaced.close(pinned).showing(pinned)).isFalse();
  }

  @Example
  void informationGoesByItselfAndAnErrorStays() {
    assertThat(Toasts.stays(Kit.Tone.INFO)).isPresent();
    assertThat(Toasts.stays(Kit.Tone.ERROR)).isEmpty();
    assertThat(Toasts.stays(Kit.Tone.WARNING).orElseThrow())
        .isGreaterThan(Toasts.stays(Kit.Tone.SUCCESS).orElseThrow());
  }
}
