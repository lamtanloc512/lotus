package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/** The session model: streamed text, file changes, approvals and the end of a run. */
class SessionLawsTest {

    private static Session running() {
        return Session.start("s1", Session.Mode.ASK).ask("Add a test");
    }

    private static Session applyAll(Session s, List<AgentEvent> events) {
        for (var e : events) {
            s = Session.apply(s, e);
        }
        return s;
    }

    /** However the reply is cut into deltas, the transcript holds the same text. */
    @Property(tries = 300)
    void textArrivesTheSameInAnyChunking(@ForAll @Size(max = 12) List<@StringLength(max = 8) String> chunks) {
        var deltas = chunks.stream().map(c -> (AgentEvent) new AgentEvent.Text("b1", c)).toList();
        var whole = String.join("", chunks);
        var chunked = applyAll(running(), deltas);
        var once = Session.apply(running(), new AgentEvent.Text("b1", whole));
        assertThat(chunked.items()).isEqualTo(once.items());
    }

    @Provide
    Arbitrary<List<String>> versions() {
        return Arbitraries.of("", "a", "a\nb", "b", "a\nb\nc").list().ofMinSize(2).ofMaxSize(6);
    }

    /** A file changed again and again shows one change, from its first text to its last. */
    @Property(tries = 500)
    void changesComposeFromTheFirstTextToTheLast(@ForAll("versions") List<String> texts) {
        var events = new ArrayList<AgentEvent>();
        for (int i = 1; i < texts.size(); i++) {
            events.add(new AgentEvent.FileChanged("src/A.java", texts.get(i - 1), texts.get(i)));
        }
        var s = applyAll(running(), events);
        if (texts.getFirst().equals(texts.getLast())) {
            assertThat(s.changes()).isEmpty();
        } else {
            assertThat(s.changes()).containsEntry("src/A.java",
                    new FileChange("src/A.java", texts.getFirst(), texts.getLast()));
        }
    }

    @Example
    void approvalPausesTheAskedCallsUntilAnswered() {
        var s = applyAll(running(), List.of(
                new AgentEvent.ToolCall("c1", "read_file", "{}", "a.txt"),
                new AgentEvent.ToolResult("c1", "hello", AgentEvent.Outcome.DONE),
                new AgentEvent.ToolCall("c2", "write_file", "{}", "b.txt"),
                new AgentEvent.Approval("r1", List.of("c2"))));
        assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
        assertThat(s.reply()).isEqualTo("r1");
        assertThat(s.asking()).extracting(Session.Tool::call).containsExactly("c2");
        var answered = s.answered();
        assertThat(answered.phase()).isEqualTo(Session.Phase.RUNNING);
        assertThat(answered.asking()).isEmpty();
        var denied = Session.apply(answered, new AgentEvent.ToolResult("c2", "No", AgentEvent.Outcome.DENIED));
        assertThat(denied.items().get(2)).isEqualTo(new Session.Tool("c2", "write_file", "{}", "b.txt",
                Session.ToolState.DENIED, "No"));
    }

    @Example
    void stoppingEndsWhatIsStillRunning() {
        var s = applyAll(running(), List.of(new AgentEvent.ToolCall("c1", "execute", "{}", ""),
                new AgentEvent.Finished("", true)));
        assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
        assertThat(s.items().get(1)).isInstanceOfSatisfying(Session.Tool.class,
                t -> assertThat(t.state()).isEqualTo(Session.ToolState.DENIED));
        assertThat(s.items().getLast()).isEqualTo(new Session.Notice("Stopped", false));
    }

    @Example
    void theFirstRequestNamesTheSession() {
        var s = Session.start("s", Session.Mode.ASK).ask("Fix the failing test in Parser\nand explain");
        assertThat(s.title()).isEqualTo("Fix the failing test in Parser");
        assertThat(s.ask("another").title()).isEqualTo("Fix the failing test in Parser");
    }

    /**
     * The context in use is the last call that counted one (a call that counted none leaves it), the window the
     * last one reported, and what the model wrote adds up over the session.
     */
    @Property(tries = 300)
    void usageKeepsTheLastCountAndWindowAndSumsTheOutput(
            @ForAll @Size(min = 1, max = 20) List<@net.jqwik.api.constraints.IntRange(max = 200_000) Integer> contexts,
            @ForAll @Size(min = 1, max = 20) List<@net.jqwik.api.constraints.IntRange(max = 30_000) Integer> outputs,
            @ForAll @Size(min = 1, max = 20) List<@net.jqwik.api.constraints.IntRange(max = 1_000_000) Integer> windows) {
        var s = Session.start("s1", Session.Mode.ASK);
        int n = Math.min(contexts.size(), Math.min(outputs.size(), windows.size()));
        int written = 0;
        int context = 0;
        int window = 0;
        for (int i = 0; i < n; i++) {
            int cached = contexts.get(i) / 2;
            s = Session.apply(s, new AgentEvent.Usage(contexts.get(i), cached, outputs.get(i), windows.get(i)));
            written += outputs.get(i);
            context = contexts.get(i) > 0 ? contexts.get(i) : context;
            window = windows.get(i) > 0 ? windows.get(i) : window;
        }
        assertThat(s.usage().context()).isEqualTo(context);
        assertThat(s.usage().output()).isEqualTo(written);
        assertThat(s.usage().window()).isEqualTo(window);
        assertThat(s.usage().cached()).isBetween(0, s.usage().context());
    }

    /** Compacting empties the context and keeps what was written and the window. */
    @Example
    void compactingEmptiesTheContextButKeepsTheWindow() {
        var s = Session.apply(Session.start("s1", Session.Mode.ASK), new AgentEvent.Usage(900, 400, 50, 1000));
        assertThat(s.compacted("sum").usage()).isEqualTo(new Session.Usage(0, 0, 50, 1000));
    }

    /** Cached tokens are part of the context, never more than it, and never negative. */
    @Property
    void cachedIsPartOfTheContext(@ForAll int context, @ForAll int cached) {
        var u = new AgentEvent.Usage(context, cached, 0, 0);
        assertThat(u.cached()).isBetween(0, u.context());
    }

    /** Taking a summary in or out makes the model forget its window, never what the session wrote or cost. */
    @Property
    void aSummaryKeepsWhatTheSessionWroteAndSpent(@ForAll @net.jqwik.api.constraints.IntRange(min = 1) int context,
            @ForAll @net.jqwik.api.constraints.IntRange(min = 0) int output,
            @ForAll @net.jqwik.api.constraints.IntRange(min = 0) int window,
            @ForAll @net.jqwik.api.constraints.DoubleRange(min = 0, max = 1000) double spent,
            @ForAll @StringLength(max = 20) String summary) {
        var used = new Session.Usage(context, 0, output, window, spent);
        var s = new Session("s", "t", List.of(new Session.User("hi")), Session.Phase.IDLE, "", java.util.Map.of(),
                Session.Mode.ASK, used);
        var in = s.summedUp(summary, 1);
        var out = in.withoutSummary(1);
        for (var u : List.of(in.usage(), out.usage())) {
            assertThat(u).isEqualTo(new Session.Usage(0, 0, output, window, spent));
        }
    }
}
