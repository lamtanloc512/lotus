package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** How the Customize section shows: which groups are folded, and the row whose trash button shows. */
class CustomizeFoldLawsTest {

    @Property
    void turningAGroupTwiceGivesTheStateBack(@ForAll("shown") Customize.Shown shown, @ForAll Customize.Group g) {
        assertThat(shown.turn(g).turn(g)).isEqualTo(shown);
        assertThat(shown.turn(g)).isNotEqualTo(shown);
    }

    @Property
    void turningOneGroupLeavesTheOthersAlone(@ForAll("shown") Customize.Shown shown, @ForAll Customize.Group g,
                                             @ForAll Customize.Group other, @ForAll @IntRange(min = 0, max = 30) int rows) {
        if (g != other) {
            assertThat(Customize.open(shown.turn(g), other, rows)).isEqualTo(Customize.open(shown, other, rows));
        }
    }

    @Property
    void aTurnFlipsAGroupFromItsDefault(@ForAll Customize.Group g, @ForAll @IntRange(min = 0, max = 30) int rows) {
        boolean byDefault = rows <= Customize.FOLD_ABOVE;
        assertThat(Customize.open(Customize.Shown.EMPTY, g, rows)).isEqualTo(byDefault);
        assertThat(Customize.open(Customize.Shown.EMPTY.turn(g), g, rows)).isEqualTo(!byDefault);
    }

    @Property
    void thePointerEnteringARowAndLeavingItLeavesNoRow(@ForAll("shown") Customize.Shown shown,
                                                       @ForAll("rows") String row) {
        var cleared = new Customize.Shown(shown.turned(), java.util.Optional.empty());
        assertThat(cleared.hot(row, true).hot()).contains(row);
        assertThat(cleared.hot(row, true).hot(row, false)).isEqualTo(cleared);
    }

    @Property
    void leavingARowThePointerHasMovedOffToAnotherChangesNothing(@ForAll("rows") String row, @ForAll("rows") String next) {
        var on = Customize.Shown.EMPTY.hot(row, true).hot(next, true);
        assertThat(on.hot()).contains(next);
        if (!row.equals(next)) {
            assertThat(on.hot(row, false)).isEqualTo(on);
        }
    }

    @Property
    void theChatKeepsHowTheSectionShows(@ForAll("shown") Customize.Shown shown) {
        assertThat(Chat.EMPTY.customize(shown).customize()).isEqualTo(shown);
        assertThat(Chat.EMPTY.customize(shown).fold(Chat.Section.PLAN).customize()).isEqualTo(shown);
    }

    @Provide
    Arbitrary<String> rows() {
        return Arbitraries.of(Customize.Group.values()).flatMap(g -> Arbitraries.strings().alpha().ofMinLength(1)
                .ofMaxLength(6).map(g::row));
    }

    @Provide
    Arbitrary<Customize.Shown> shown() {
        return Arbitraries.subsetOf(Customize.Group.values()).flatMap(groups -> Arbitraries.oneOf(
                Arbitraries.just(java.util.Optional.<String>empty()), rows().map(java.util.Optional::of))
                .map(hot -> new Customize.Shown(Set.copyOf(groups), hot)));
    }
}
