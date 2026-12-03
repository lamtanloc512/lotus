package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the user starred and hid in the model menu. */
class ModelPicksLawsTest {

    @Provide
    Arbitrary<String> key() {
        return Arbitraries.of("a|x", "a|y", "b|x", "b|z", "c|w", "localhost:9999|m").injectNull(0);
    }

    @Provide
    Arbitrary<ModelPicks> picks() {
        var keys = Arbitraries.of("a|x", "a|y", "b|x", "b|z", "c|w", " ", "", "d\ne").list().ofMaxSize(8);
        return Combinators.combine(keys, keys).as(ModelPicks::new);
    }

    @Property
    void picksNeverRepeatAKeyOrPassTheirBoundOrHoldBlanksAndLineBreaks(@ForAll("picks") ModelPicks p) {
        for (var list : List.of(p.favourites(), p.hidden())) {
            assertThat(list).doesNotHaveDuplicates().allSatisfy(k -> assertThat(k).isNotBlank().doesNotContain("\n"));
        }
        assertThat(p.favourites()).hasSizeLessThanOrEqualTo(ModelPicks.FAVOURITES_MAX);
        assertThat(p.hidden()).hasSizeLessThanOrEqualTo(ModelPicks.HIDDEN_MAX);
    }

    @Property
    void starringTwiceGivesTheSamePicksAndAStarredKeyIsFirst(@ForAll("picks") ModelPicks p, @ForAll("key") String key) {
        if (key == null) {
            return;
        }
        var once = p.toggleFavourite(key);
        assertThat(once.favourite(key)).isNotEqualTo(p.favourite(key));
        if (once.favourite(key)) {
            assertThat(once.favourites().getFirst()).isEqualTo(key);
        }
        var twice = once.toggleFavourite(key);
        assertThat(twice.favourite(key)).isEqualTo(p.favourite(key));
        assertThat(twice.favourites().stream().filter(k -> !k.equals(key)).toList()).isEqualTo(
                p.favourites().stream().filter(k -> !k.equals(key)).toList()); // the others keep their order
        if (!p.favourite(key)) {
            assertThat(twice).isEqualTo(p);
        }
        assertThat(once.hidden()).isEqualTo(p.hidden());
    }

    @Property
    void hidingTwiceGivesTheSamePicksBack(@ForAll("picks") ModelPicks p, @ForAll("key") String key) {
        if (key == null) {
            return;
        }
        var once = p.toggleHidden(key);
        assertThat(once.hidden(key)).isNotEqualTo(p.hidden(key));
        var twice = once.toggleHidden(key);
        assertThat(twice.hidden(key)).isEqualTo(p.hidden(key));
        assertThat(twice.hidden()).containsExactlyInAnyOrderElementsOf(p.hidden());
        assertThat(once.favourites()).isEqualTo(p.favourites());
    }

    @Property
    void starringPastTheBoundDropsTheOldestAndKeepsTheNewest() {
        var p = ModelPicks.NONE;
        for (int i = 0; i < ModelPicks.FAVOURITES_MAX + 5; i++) {
            p = p.toggleFavourite("h|m" + i);
        }
        assertThat(p.favourites()).hasSize(ModelPicks.FAVOURITES_MAX);
        assertThat(p.favourites().getFirst()).isEqualTo("h|m" + (ModelPicks.FAVOURITES_MAX + 4));
    }
}
