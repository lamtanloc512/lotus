package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;

/** What a request carries: grouped without loss, summed honestly, estimated monotonically. */
class ContextLawsTest {

    @Provide
    Arbitrary<Context> contexts() {
        var part = Combinators.combine(Arbitraries.of(Context.Kind.class), Arbitraries.strings().alpha().ofMaxLength(8),
                        Arbitraries.integers().between(-1, 100_000), Arbitraries.of(Context.Sent.class))
                .as((kind, name, chars, sent) -> new Context.Part(kind, name, "src", chars, sent, ""));
        return part.list().ofMaxSize(30).map(parts -> new Context(parts, ""));
    }

    @Property
    void theGroupsHoldEveryPartOnceInKindOrderKeepingTheirOrder(@ForAll("contexts") Context c) {
        var groups = c.groups();
        var flat = new ArrayList<Context.Part>();
        groups.forEach(g -> flat.addAll(g.parts()));
        assertThat(flat).hasSameSizeAs(c.parts());
        for (int i = 1; i < groups.size(); i++) {
            assertThat(groups.get(i - 1).kind().ordinal()).isLessThan(groups.get(i).kind().ordinal());
        }
        for (var g : groups) {
            assertThat(g.parts()).isNotEmpty().allMatch(p -> p.kind() == g.kind());
            assertThat(g.parts()).isEqualTo(c.parts().stream().filter(p -> p.kind() == g.kind()).toList());
        }
    }

    @Property
    void sizesAreTheSumsOfWhatIsMeasuredAndSent(@ForAll("contexts") Context c) {
        long expected = c.parts().stream().filter(p -> p.chars() >= 0 && p.sent().counts())
                .mapToLong(Context.Part::chars).sum();
        assertThat(c.chars()).isEqualTo(expected);
        assertThat(c.groups().stream().mapToLong(Context.Group::chars).sum()).isEqualTo(expected);
        assertThat(c.partial()).isEqualTo(c.parts().stream().anyMatch(p -> p.chars() < 0 && p.sent().counts()));
    }

    @Property
    void theEstimateGrowsWithTheCharactersAndIsZeroForNone(@ForAll @LongRange(max = 1L << 40) long a,
                                                          @ForAll @LongRange(max = 1L << 40) long b) {
        assertThat(Context.tokens(0)).isZero();
        assertThat(Context.tokens(Math.min(a, b))).isLessThanOrEqualTo(Context.tokens(Math.max(a, b)));
        assertThat(Context.tokens(a) * 4).isBetween(a, a + 3);
    }

    @Example
    void aSessionAddsItsSummaryTheConversationSinceItItsUnreadSteersAndItsPictures() {
        var s = Session.start("s", Session.Mode.ASK).ask("first question")
                .compacted("what was said");
        s = Session.apply(Session.apply(s.ask("look at @shot.png"), new AgentEvent.Text("b", "a reply")),
                new AgentEvent.Note("n"));
        s = s.steer("and this");
        var parts = Context.conversation(s, false);
        assertThat(parts).extracting(Context.Part::name).containsExactly("Summary", "Messages", "Steer", "shot.png");
        assertThat(parts.get(0).chars()).isEqualTo("what was said".length());
        assertThat(parts.get(1).chars()).isEqualTo("look at @shot.png".length() + "a reply".length());
        assertThat(parts.get(2).sent()).isEqualTo(Context.Sent.NEXT);
        assertThat(Context.conversation(Session.start("t", Session.Mode.ASK), true)).isEmpty();
        assertThat(Context.conversation(s, true).get(1).note()).contains("sent again");
        assertThat(List.of(Context.Sent.values())).filteredOn(Context.Sent::counts)
                .containsExactly(Context.Sent.EVERY, Context.Sent.NEXT);
    }
}
