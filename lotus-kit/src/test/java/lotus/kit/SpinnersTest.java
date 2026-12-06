package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import lotus.api.Color;
import lotus.api.Drawing;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The waiting icons: one round each, square, in one colour and its shades, the same for the same kind and colour. */
class SpinnersTest {

    @Provide
    Arbitrary<Color> colors() {
        return Arbitraries.integers().between(0, 0xFFFFFF).map(Color::hex);
    }

    @Property
    void everyKindDrawsItsRoundSquareInItsColourAndItsShades(@ForAll Spinners.Kind kind, @ForAll("colors") Color color) {
        var frames = Spinners.draw(kind, color);
        assertThat(frames).hasSize(kind.frames());
        for (var frame : frames) {
            assertThat(frame.width()).isEqualTo(Spinners.SIDE);
            assertThat(frame.height()).isEqualTo(Spinners.SIDE);
            assertThat(frame.shapes()).isNotEmpty().allSatisfy(shape -> {
                var path = (Drawing.Path) shape;
                var fill = path.fill().orElseThrow();
                assertThat(fill.red()).isEqualTo(color.red());
                assertThat(fill.green()).isEqualTo(color.green());
                assertThat(fill.blue()).isEqualTo(color.blue());
                assertThat(fill.alpha()).isPositive();
                assertThat(path.d()).doesNotContain("NaN", "Infinity", "E");
            });
        }
    }

    @Property
    void theSameKindAndColourGiveTheSameFrames(@ForAll Spinners.Kind kind, @ForAll("colors") Color color) {
        assertThat(Spinners.draw(kind, color)).isEqualTo(Spinners.draw(kind, color));
        assertThat(Spinners.frames(kind, color)).isSameAs(Spinners.frames(kind, color));
        assertThat(Spinners.frames(kind, color).period()).isEqualTo(kind.period());
    }

    @Property
    void everyKindMoves(@ForAll Spinners.Kind kind) {
        assertThat(new HashSet<>(Spinners.draw(kind, Color.BLACK))).hasSizeGreaterThan(kind.frames() / 2);
    }

    @Property
    void aKindIsFoundByItsName(@ForAll Spinners.Kind kind) {
        assertThat(Spinners.Kind.named(" " + kind.name().toLowerCase() + " ")).hasValue(kind);
    }

    @Example
    void seedsPickEveryKind() {
        var seen = new HashSet<Spinners.Kind>();
        for (long seed = 0; seed < 200; seed++) {
            seen.add(Spinners.Kind.pick(seed));
            assertThat(Spinners.Kind.pick(seed)).isEqualTo(Spinners.Kind.pick(seed));
        }
        assertThat(seen).containsExactlyInAnyOrder(Spinners.Kind.values());
        assertThat(Spinners.Kind.named("nothing")).isEmpty();
    }
}
