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

    /**
     * The right panel lists every sub-agent at every depth, a row each, even when one agent is named under two
     * parents (a saved session where Codex's own thread came back inside each of its children).
     */
    @Property(tries = 300)
    void thePanelHasARowForEveryPlacedSubAgent(@ForAll("nestings") List<List<String>> paths) {
        var s = Session.start("s", Session.Mode.ASK).ask("go");
        for (var path : paths) {
            AgentEvent e = AgentEvent.SubAgent.state(path.getLast(), Session.AgentState.RUNNING);
            for (int i = path.size() - 2; i >= 0; i--) {
                e = new AgentEvent.Within(path.get(i), e);
            }
            s = Session.apply(s, e);
        }
        var placed = SubAgentsView.all(s);
        var panel = (lotus.api.Node.Box<Pad.Msg>) SubAgentsView.panelRows(s, lotus.kit.Kit.of(lotus.kit.Theme.light()));
        assertThat(panel.children()).hasSize(placed.size());
    }

    @Provide
    Arbitrary<List<List<String>>> nestings() {
        return Arbitraries.of("a", "b", "c", "root").list().ofMinSize(1).ofMaxSize(3).list().ofMaxSize(8);
    }

    @Example
    void anAgentNamedUnderTwoParentsHasTwoRows() {
        var s = Session.start("s", Session.Mode.ASK).ask("go");
        for (var parent : List.of("a", "b")) {
            s = Session.apply(s, AgentEvent.SubAgent.state(parent, Session.AgentState.RUNNING));
            s = Session.apply(s, new AgentEvent.Within(parent, AgentEvent.SubAgent.state("root", Session.AgentState.DONE)));
        }
        assertThat(SubAgentsView.all(s)).extracting(SubAgentsView.Placed::path)
                .containsExactly("a", "a/root", "b", "b/root");
        var panel = (lotus.api.Node.Box<Pad.Msg>) SubAgentsView.panelRows(s, lotus.kit.Kit.of(lotus.kit.Theme.light()));
        assertThat(panel.children()).hasSize(4);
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

    /** A sub-agent's usage line counts its own calls alone: the session's calls never reach it, nor its the session's. */
    @Property(tries = 300)
    void aSubAgentsUsageIsItsOwn(@ForAll("outputs") List<Integer> own, @ForAll("outputs") List<Integer> session) {
        var s = Session.start("s", Session.Mode.ASK).ask("go");
        s = Session.apply(s, AgentEvent.SubAgent.state("a", Session.AgentState.RUNNING));
        for (int i = 0; i < Math.max(own.size(), session.size()); i++) {
            if (i < own.size()) {
                s = Session.apply(s, new AgentEvent.Within("a", new AgentEvent.Usage(100, 0, own.get(i), 0)));
            }
            if (i < session.size()) {
                s = Session.apply(s, new AgentEvent.Usage(200, 0, session.get(i), 0));
            }
        }
        int ownSum = own.stream().mapToInt(Integer::intValue).sum();
        var a = s.agent("a").orElseThrow();
        assertThat(a.session().usage().output()).isEqualTo(ownSum);
        assertThat(s.usage().output()).isEqualTo(session.stream().mapToInt(Integer::intValue).sum());
        var spent = SubAgentsView.spent(a);
        if (own.isEmpty()) {
            assertThat(spent).isEmpty();
        } else {
            assertThat(spent).startsWith("100 context").endsWith(ownSum == 0 ? "context" : HarnessView.tokens(ownSum) + " out");
        }
    }

    @Provide
    Arbitrary<List<Integer>> outputs() {
        return Arbitraries.integers().between(0, 5_000).list().ofMaxSize(5);
    }
}
