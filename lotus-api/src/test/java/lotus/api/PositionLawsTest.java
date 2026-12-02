package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** A position knows the selection's bounds whichever way it was made. */
class PositionLawsTest {

    @Property
    void theBoundsOfASelectionAreItsCaretAndItsAnchorInOrder(@ForAll @IntRange(min = 0, max = 500) int caret,
                                                             @ForAll @IntRange(min = 0, max = 500) int anchor) {
        var p = new Position(1, 1, caret, Math.abs(caret - anchor), anchor);
        assertThat(p.start()).isEqualTo(Math.min(caret, anchor));
        assertThat(p.end()).isEqualTo(Math.max(caret, anchor));
        assertThat(p.end() - p.start()).isEqualTo(p.selected());
        assertThat(p.backwards()).isEqualTo(caret < anchor);
    }

    @Property
    void aSelectionWithoutAnAnchorWasMadeForwards(@ForAll @IntRange(min = 0, max = 500) int caret,
                                                  @ForAll @IntRange(min = 0, max = 500) int selected) {
        int before = Math.min(caret, selected);
        var p = new Position(1, 1, caret, before);
        assertThat(p.end()).isEqualTo(caret);
        assertThat(p.start()).isEqualTo(caret - before);
        assertThat(p.backwards()).isFalse();
    }

    @Example
    void aSelectionThatDisagreesWithItsAnchorIsRefused() {
        assertThatThrownBy(() -> new Position(1, 1, 10, 3, 5)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("anchor at 5");
    }

    @Example
    void aBareCaretIsItsOwnAnchor() {
        assertThat(new Position(2, 3, 7, 0)).isEqualTo(new Position(2, 3, 7, 0, 7));
    }
}
