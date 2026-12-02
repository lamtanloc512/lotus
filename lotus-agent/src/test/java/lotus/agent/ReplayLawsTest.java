package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** A conversation replayed to a model that forgot it: bounded, oldest lines first to go, the request last. */
class ReplayLawsTest {

    @Provide
    Arbitrary<List<String>> requests() {
        return Arbitraries.strings().ofMinLength(1).ofMaxLength(300).list().ofMaxSize(12);
    }

    @Property(tries = 300)
    void theRequestComesLastAndTheReplayIsBounded(@ForAll("requests") List<String> earlier, @ForAll String request,
                                                   @ForAll @IntRange(min = 50, max = 3000) int limit) {
        var s = Session.start("s", Session.Mode.ASK);
        for (var r : earlier) {
            s = Session.apply(Session.apply(s.ask(r), new AgentEvent.Text("b", "answer to " + r)),
                    new AgentEvent.Finished("", false));
        }
        var message = Replay.message(s, request, limit);
        assertThat(message).endsWith(request);
        if (earlier.isEmpty()) {
            assertThat(message).isEqualTo(request);
        } else {
            assertThat(Replay.replayed(message)).isLessThanOrEqualTo(limit + Replay.CUT.length() + 1);
            assertThat(message).startsWith(Replay.HEAD);
        }
    }

    @Example
    void theReplayReadsAsAConversation() {
        var s = Session.start("s", Session.Mode.ASK).ask("Rename foo to bar");
        s = Session.apply(s, new AgentEvent.Thinking("t", "secret reasoning"));
        s = Session.apply(s, new AgentEvent.ToolCall("c", "edit_file", "{}", "A.java"));
        s = Session.apply(s, new AgentEvent.ToolResult("c", "ok", AgentEvent.Outcome.DONE));
        s = Session.apply(s, new AgentEvent.Text("b", "Renamed."));
        s = Session.apply(s, new AgentEvent.Finished("", false));
        var m = Replay.message(s, "Now add a test");
        assertThat(m).contains("User: Rename foo to bar\nTool edit_file A.java: done\nAgent: Renamed.")
                .doesNotContain("secret").endsWith(Replay.NEXT + "\nNow add a test");
        var cut = Replay.message(s, "x", 30);
        assertThat(cut).contains(Replay.CUT).contains("Agent: Renamed.").doesNotContain("User: Rename");
    }
}
