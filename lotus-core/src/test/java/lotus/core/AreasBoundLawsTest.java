package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The editors' states the runtime keeps stay within {@link Interaction#AREAS} and {@link Interaction#AREA_CHARS},
 * dropping the least recently seen first and never one on screen.
 */
class AreasBoundLawsTest {

    private static final double NOW = 1000;

    /** An editor's last frame on screen and its text's length. */
    record Kept(double usedAt, int chars) {
    }

    @Provide
    Arbitrary<List<Kept>> kept() {
        var used = Arbitraries.integers().between(0, 20).map(i -> i == 20 ? NOW : (double) i);
        var chars = Arbitraries.integers().between(0, 6).map(i -> i * 2_000_000);
        return Combinators.combine(used, chars).as(Kept::new).list().ofMaxSize(90);
    }

    @Property(tries = 300)
    void keptStatesStayInBoundsOldestFirstAndThoseOnScreenStay(@ForAll("kept") List<Kept> kept) {
        var areas = new HashMap<NodeId, Interaction.Area>();
        var texts = new HashMap<Integer, Rope>();
        for (int i = 0; i < kept.size(); i++) {
            var k = kept.get(i);
            var text = texts.computeIfAbsent(k.chars(), n -> Rope.of("x".repeat(n)));
            areas.put(NodeId.ROOT.child(i), Interaction.Area.of(text, k.usedAt()));
        }
        var before = Map.copyOf(areas);
        Interaction.forgetUnseen(areas, NOW);
        long chars = areas.values().stream().mapToLong(a -> a.edit().text().length()).sum();
        boolean onlyOnScreen = areas.values().stream().allMatch(a -> a.usedAt() >= NOW);
        assertThat(areas.size() <= Interaction.AREAS && chars <= Interaction.AREA_CHARS || onlyOnScreen).isTrue();
        before.forEach((id, a) -> {
            if (a.usedAt() >= NOW) {
                assertThat(areas).as("an editor on screen keeps its state").containsKey(id);
            }
        });
        double newestDropped = before.entrySet().stream().filter(e -> !areas.containsKey(e.getKey()))
                .mapToDouble(e -> e.getValue().usedAt()).max().orElse(Double.NEGATIVE_INFINITY);
        double oldestKept = areas.values().stream().mapToDouble(Interaction.Area::usedAt).min()
                .orElse(Double.POSITIVE_INFINITY);
        assertThat(newestDropped).as("dropped no later than kept").isLessThanOrEqualTo(oldestKept);
    }
}
