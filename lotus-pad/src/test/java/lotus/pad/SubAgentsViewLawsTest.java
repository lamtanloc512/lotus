package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the sub-agents' card and rows say: a tally that counts each once, one plain line of what each does. */
class SubAgentsViewLawsTest {

    @Provide
    Arbitrary<List<Session.AgentState>> states() {
        return Arbitraries.of(Session.AgentState.class).list().ofMaxSize(8);
    }

    private static List<Session.SubAgent> agents(List<Session.AgentState> states) {
        var s = Session.start("s", Session.Mode.ASK).ask("go");
        for (int i = 0; i < states.size(); i++) {
            s = Session.apply(s, AgentEvent.SubAgent.state("a" + i, Session.AgentState.RUNNING));
            s = Session.apply(s, AgentEvent.SubAgent.state("a" + i, states.get(i)));
        }
        return s.agents();
    }

    /** The tally's numbers add up to the number of sub-agents, each state named at most once. */
    @Property(tries = 300)
    void theTallyCountsEachSubAgentOnce(@ForAll("states") List<Session.AgentState> states) {
        var tally = SubAgentsView.tally(agents(states));
        int sum = 0;
        var named = new ArrayList<String>();
        for (var part : tally.isEmpty() ? new String[0] : tally.split(" · ")) {
            var words = part.split(" ");
            sum += Integer.parseInt(words[0]);
            named.add(words[1]);
        }
        assertThat(sum).isEqualTo(states.size());
        assertThat(named).doesNotHaveDuplicates();
    }

    /** A row's line is one line, bounded, and plain words come out as they went in. */
    @Property(tries = 500)
    void aLineIsOneBoundedLine(@ForAll String text) {
        var line = SubAgentsView.firstLine(text);
        assertThat(line).doesNotContain("\n").doesNotContain("\r");
        assertThat(line.length()).isLessThanOrEqualTo(120);
    }

    @Property(tries = 300)
    void plainWordsAreKept(@ForAll("words") String words) {
        assertThat(SubAgentsView.firstLine(words)).isEqualTo(words);
    }

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8).list().ofMinSize(1)
                .ofMaxSize(10).map(l -> String.join(" ", l));
    }

    @Example
    void markdownMarksAreDropped() {
        assertThat(SubAgentsView.firstLine("I found **3 tests** in `HealthCheckTest.java`:\n- a"))
                .isEqualTo("I found 3 tests in HealthCheckTest.java:");
        assertThat(SubAgentsView.firstLine("## Done: see [the file](a.txt) and *this*")).isEqualTo("Done: see the file and this");
    }
}
