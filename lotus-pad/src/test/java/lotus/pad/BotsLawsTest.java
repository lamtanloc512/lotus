package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The bots' text and what a session sees of them. */
class BotsLawsTest {

    @Provide
    Arbitrary<Bots.Bot> bot() {
        var id = Arbitraries.strings().withChars("abcdefghij0123456789-").ofMinLength(1).ofMaxLength(12)
                .filter(s -> s.matches("[a-z0-9][a-z0-9-]*"));
        var line = Arbitraries.strings().withChars("abc XYZ:é/\\#-").ofMaxLength(20);
        var text = Arbitraries.strings().withChars("ab \n\r\\nz").ofMaxLength(40);
        var how = Combinators.combine(Arbitraries.of(AgentSettings.Provider.values()),
                Arbitraries.of("", "http://localhost:11434/v1"), Arbitraries.of("", "claude-sonnet-4-6", "gpt 6"),
                Arbitraries.of(AgentSettings.Effort.values()), Arbitraries.of(Session.Mode.values()),
                Arbitraries.of(true, false)).as(net.jqwik.api.Tuple::of);
        return Combinators.combine(id, line, line, text, how, Arbitraries.of("", "Set up a team")).as(
                (i, n, r, ins, h, o) -> new Bots.Bot(i, n, r, ins, h.get1(), h.get2(), h.get3(), h.get4(), h.get5(),
                        h.get6(), o));
    }

    @Provide
    Arbitrary<List<Bots.Bot>> bots() {
        return bot().list().ofMaxSize(5).uniqueElements(Bots.Bot::id);
    }

    /** Law: decoding the bots gives back what was encoded, instructions with line breaks and backslashes too. */
    @Property
    void botsReadBackAsWritten(@ForAll("bots") List<Bots.Bot> bots) {
        assertThat(Bots.decode(Bots.encode(bots))).isEqualTo(Result.ok(bots));
    }

    /** Law: any text cut from a list of bots reads as bots or an error, never an exception. */
    @Property
    void cutTextNeverThrows(@ForAll("bots") List<Bots.Bot> bots, @ForAll double cut) {
        var text = Bots.encode(bots);
        Bots.decode(text.substring(0, (int) (Math.abs(cut) % 1 * text.length())));
    }

    /**
     * Law: a session sees exactly the bots it did not turn off, in order, each with its overrides and nothing else
     * changed; another session sees them all as they are.
     */
    @Property
    void aSessionSeesTheBotsItKeptAsItHasThem(@ForAll("bots") List<Bots.Bot> bots, @ForAll boolean[] off,
                                              @ForAll("efforts") Optional<AgentSettings.Effort> effort) {
        var state = Bots.State.EMPTY.bots(bots);
        for (int i = 0; i < bots.size() && i < off.length; i++) {
            state = state.override("s1", bots.get(i).id(), new Bots.Override(off[i], Optional.of("m-" + i), effort));
        }
        var seen = state.usable("s1");
        int k = 0;
        for (int i = 0; i < bots.size(); i++) {
            boolean turnedOff = i < off.length && off[i];
            if (turnedOff) {
                continue;
            }
            var b = bots.get(i);
            var s = seen.get(k++);
            assertThat(s.id()).isEqualTo(b.id());
            assertThat(s.model()).isEqualTo(i < off.length ? "m-" + i : b.model());
            assertThat(s.effort()).isEqualTo(i < off.length ? effort.orElse(b.effort()) : b.effort());
            assertThat(s.instructions()).isEqualTo(b.instructions());
            assertThat(s.mode()).isEqualTo(b.mode());
        }
        assertThat(seen).hasSize(k);
        assertThat(state.usable("s2")).isEqualTo(bots);
    }

    @Provide
    Arbitrary<Optional<AgentSettings.Effort>> efforts() {
        return Arbitraries.of(AgentSettings.Effort.values()).optional(0.5);
    }

    /** Law: a new bot's id is free and readable, whatever its name. */
    @Property
    void aNewIdIsFree(@ForAll("bots") List<Bots.Bot> bots, @ForAll String name) {
        var id = Bots.id(name, bots);
        assertThat(id).matches("[a-z0-9][a-z0-9-]{0,39}");
        assertThat(bots).noneMatch(b -> b.id().equals(id));
    }
}
