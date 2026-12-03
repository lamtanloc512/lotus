package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a session keeps of a tool's output: bounded, head and tail, the same when done twice. */
class OutputCapLawsTest {

    /** Texts around the limit, with and without line breaks, with astral characters at any place. */
    @Provide
    Arbitrary<String> outputs() {
        var piece = Arbitraries.of("x", "line of output\n", "\n", "🙂", "日本語 ", "tab\tand \\ slash\n");
        return Combinators.combine(piece, Arbitraries.integers().between(0, 30_000), Arbitraries.of("", "end\n", "🙂"))
                .as((p, n, tail) -> p.repeat(n) + tail);
    }

    @Property
    void aKeptOutputNeverExceedsTheLimit(@ForAll("outputs") String text) {
        assertThat(OutputCap.of(text).length()).isLessThanOrEqualTo(OutputCap.LIMIT);
    }

    @Property
    void cappingIsIdempotent(@ForAll("outputs") String text) {
        var once = OutputCap.of(text);
        assertThat(OutputCap.of(once)).isEqualTo(once);
    }

    @Property
    void whatFitsIsKeptAsItIs(@ForAll String text) {
        assertThat(OutputCap.of(text)).isEqualTo(text);
    }

    @Property
    void aCutOutputKeepsItsHeadAndItsTailAndSaysHowMuchWasCut(@ForAll("outputs") String text) {
        var kept = OutputCap.of(text);
        if (text.length() <= OutputCap.LIMIT) {
            assertThat(kept).isEqualTo(text);
            return;
        }
        int marker = kept.indexOf("\n… ");
        assertThat(marker).isPositive();
        var after = kept.indexOf(" cut …\n", marker) + " cut …\n".length();
        var head = kept.substring(0, marker);
        var tail = kept.substring(after);
        assertThat(text).startsWith(head).endsWith(tail);
        assertThat(head.length()).isGreaterThan(OutputCap.LIMIT / 4);
        assertThat(tail.length()).isGreaterThan(OutputCap.LIMIT / 4);
        assertThat(kept.substring(marker, after)).contains(" lines (");
    }

    @Property
    void aCutNeverSplitsASurrogatePair(@ForAll("outputs") String text) {
        var kept = OutputCap.of(text);
        for (int i = 0; i < kept.length(); i++) {
            if (Character.isHighSurrogate(kept.charAt(i))) {
                assertThat(i + 1).isLessThan(kept.length());
                assertThat(Character.isLowSurrogate(kept.charAt(++i))).isTrue();
            } else {
                assertThat(Character.isLowSurrogate(kept.charAt(i))).isFalse();
            }
        }
    }

    @Example
    void theMarkerCountsTheLinesLeftOut() {
        var line = "0123456789".repeat(9) + "\n"; // 91 characters
        var text = line.repeat(20_000);
        var kept = OutputCap.of(text);
        assertThat(kept).contains(" lines (").contains(") cut …");
        int lines = Integer.parseInt(kept.substring(kept.indexOf("\n… ") + 3, kept.indexOf(" lines (")));
        long keptLines = kept.lines().filter(l -> l.equals(line.strip())).count();
        assertThat(keptLines + lines).isBetween(19_998L, 20_003L);
    }

    @Example
    void aToolResultInASessionIsKeptCapped() {
        var s = Session.start("s", Session.Mode.AUTO);
        var big = "output line\n".repeat(100_000);
        s = Session.apply(s, new AgentEvent.ToolCall("c", "execute", "{}", ""));
        s = Session.apply(s, new AgentEvent.ToolResult("c", big, AgentEvent.Outcome.DONE));
        var tool = (Session.Tool) s.items().getFirst();
        assertThat(tool.output()).isEqualTo(OutputCap.of(big)).hasSizeLessThanOrEqualTo(OutputCap.LIMIT);
        assertThat(tool.output()).startsWith("output line\n").endsWith("output line\n");
    }

    @Example
    void aSessionOfHugeOutputsIsSavedInBoundedSizeAndReadsBackEqual() {
        var s = Session.start("s", Session.Mode.AUTO);
        var big = "output line\n".repeat(100_000); // 1.2 MB each
        for (int i = 0; i < 100; i++) {
            s = Session.apply(s, new AgentEvent.ToolCall("c" + i, "execute", "{}", ""));
            s = Session.apply(s, new AgentEvent.ToolResult("c" + i, big, AgentEvent.Outcome.DONE));
        }
        var text = SessionCodec.encode(new SavedSession(s, "/p", 1L));
        assertThat(text.length()).isLessThan(100 * (2 * OutputCap.LIMIT + 200) + 1_000); // escapes at most double it
        var back = SessionCodec.decode(text).fold(x -> x, e -> {
            throw new AssertionError(e);
        });
        assertThat(back.session()).isEqualTo(s);
    }

    @Example
    void aToolMadeWithAHugeOutputIsCappedWhereverItIsBuilt() {
        var tool = new Session.Tool("c", "execute", "{}", "", Session.ToolState.DONE, "x\n".repeat(500_000));
        assertThat(tool.output().length()).isLessThanOrEqualTo(OutputCap.LIMIT);
        var s = new Session("s", "t", List.of(tool), Session.Phase.IDLE, "", Map.of(), Session.Mode.ASK, Session.Usage.NONE);
        Session back = SessionCodec.decode(SessionCodec.encode(new SavedSession(s, "/p", 1L))).fold(x -> x.session(), e -> null);
        assertThat(back).isEqualTo(s);
    }

    @Example
    void anEventCarriesNoMoreThanTheLimitEither() {
        var e = new AgentEvent.ToolResult("c", "x\n".repeat(1_000_000), AgentEvent.Outcome.DONE);
        assertThat(e.output().length()).isLessThanOrEqualTo(OutputCap.LIMIT);
    }
}
