package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import lotus.api.Drag;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Session tabs dragged to another place: the same tabs in another order, the shown session left
 * shown.
 */
class SessionTabOrderLawsTest {

  /** {@code count} sessions open as tabs, session {@code shown} shown. */
  static Harness.State state(int count, int shown) {
    var h = Harness.State.initial(true, "m");
    for (int i = 1; i < count; i++) {
      h = h.fresh(Session.Mode.ASK);
    }
    return h.current(shown % count);
  }

  /** Law: a moved tab list holds the same tabs, each once, the moved one at its new place. */
  @Property
  void movingIsAPermutation(
      @ForAll @IntRange(min = 1, max = 6) int count,
      @ForAll @IntRange(min = 0, max = 5) int which,
      @ForAll @IntRange(min = -2, max = 8) int to) {
    var layout = state(count, 0).layout();
    var id = layout.tabs().get(which % count);
    var moved = layout.moved(id, to);
    assertThat(moved.tabs()).containsExactlyInAnyOrderElementsOf(layout.tabs());
    assertThat(moved.tabs().indexOf(id)).isEqualTo(Math.clamp(to, 0, count - 1));
    var others = layout.tabs().stream().filter(x -> !x.equals(id)).toList();
    assertThat(moved.tabs().stream().filter(x -> !x.equals(id)).toList()).isEqualTo(others);
  }

  /** Law: a tab moved to its own place, or a tab that is not open, leaves the tabs as they were. */
  @Property
  void movingToItsOwnPlaceIsIdentity(
      @ForAll @IntRange(min = 1, max = 6) int count,
      @ForAll @IntRange(min = 0, max = 5) int which) {
    var layout = state(count, 0).layout();
    var id = layout.tabs().get(which % count);
    assertThat(layout.moved(id, which % count)).isSameAs(layout);
    assertThat(layout.moved("not-open", which)).isSameAs(layout);
  }

  /** Law: a drag dropped on another pill leaves the shown session shown, and the drag over. */
  @Property
  void droppingKeepsTheShownSession(
      @ForAll @IntRange(min = 1, max = 6) int count,
      @ForAll @IntRange(min = 0, max = 5) int shown,
      @ForAll @IntRange(min = 0, max = 5) int which,
      @ForAll @IntRange(min = 0, max = 5) int onto) {
    var h = state(count, shown);
    var tabs = h.layout().tabs();
    var id = tabs.get(which % count);
    var target = tabs.get(onto % count);
    var over = List.<Object>of(PadView.sessionKey(target), "title-bar");
    var dragging =
        Harness.dropping(h, id, new Drag(Drag.Phase.MOVE, 10, 0, 50, 5, Drag.Room.NONE, over));
    assertThat(dragging.drop())
        .contains(
            new Harness.TabDrop(
                id,
                target.equals(id) ? java.util.Optional.empty() : java.util.Optional.of(target)));
    var dropped =
        Harness.dropping(
            dragging, id, new Drag(Drag.Phase.END, 10, 0, 50, 5, Drag.Room.NONE, over));
    assertThat(dropped.session().id()).isEqualTo(h.session().id());
    assertThat(dropped.drop()).isEmpty();
    assertThat(dropped.layout().tabs()).containsExactlyInAnyOrderElementsOf(tabs);
    assertThat(dropped.layout().tabs().indexOf(id)).isEqualTo(tabs.indexOf(target));
  }

  /**
   * Law: a move over the pill the drag is already over gives back the same state, so nothing is
   * drawn anew.
   */
  @Property
  void aMoveThatChangesNothingIsTheSameState(
      @ForAll @IntRange(min = 2, max = 6) int count,
      @ForAll @IntRange(min = 0, max = 5) int which,
      @ForAll @IntRange(min = 0, max = 5) int onto,
      @ForAll float x) {
    var h = state(count, 0);
    var tabs = h.layout().tabs();
    var over = List.<Object>of(PadView.sessionKey(tabs.get(onto % count)));
    var once =
        Harness.dropping(
            h,
            tabs.get(which % count),
            new Drag(Drag.Phase.MOVE, 1, 0, 5, 5, Drag.Room.NONE, over));
    var twice =
        Harness.dropping(
            once,
            tabs.get(which % count),
            new Drag(Drag.Phase.MOVE, x, 0, x, 5, Drag.Room.NONE, over));
    assertThat(twice).isSameAs(once);
    assertThat(
            Harness.dropping(
                h, tabs.get(0), new Drag(Drag.Phase.END, 0, 0, 0, 0, Drag.Room.NONE, List.of())))
        .isSameAs(h);
  }

  /** Law: a new drag replaces one whose end never came. */
  @Property
  void aNewDragReplacesOneThatNeverEnded(
      @ForAll @IntRange(min = 2, max = 6) int count,
      @ForAll @IntRange(min = 0, max = 5) int first,
      @ForAll @IntRange(min = 0, max = 5) int second) {
    var h = state(count, 0);
    var tabs = h.layout().tabs();
    var stale =
        Harness.dropping(
            h,
            tabs.get(first % count),
            new Drag(
                Drag.Phase.MOVE,
                30,
                0,
                30,
                5,
                Drag.Room.NONE,
                List.of(PadView.sessionKey(tabs.get((first + 1) % count)))));
    var next =
        Harness.dropping(
            stale,
            tabs.get(second % count),
            new Drag(
                Drag.Phase.START,
                0,
                0,
                0,
                5,
                Drag.Room.NONE,
                List.of(PadView.sessionKey(tabs.get(second % count)))));
    assertThat(next.drop())
        .contains(new Harness.TabDrop(tabs.get(second % count), java.util.Optional.empty()));
  }
}
