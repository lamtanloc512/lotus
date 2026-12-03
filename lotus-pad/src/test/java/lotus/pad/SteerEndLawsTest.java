package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/**
 * Where the steers a turn never read go when it ends ({@link Harness#ended}): first in the queue, ahead of what was
 * queued, when the turn finished or failed; back into the composer, before what is written there, when the user
 * stopped it. Nothing is lost and the order is kept.
 */
class SteerEndLawsTest {

    private static Harness.State turn(List<String> steers, List<String> queued, String draft) {
        var h = Harness.State.initial(true, "scripted");
        var s = h.session().ask("Build it");
        for (var text : steers) {
            s = s.steer(text);
        }
        return h.put(s).draft(draft).layout(h.layout().queue(s.id(), queued));
    }

    @Property(tries = 500)
    void aFinishedOrFailedTurnPutsItsUnreadSteersFirstInTheQueue(
            @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> steers,
            @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
            @ForAll boolean failed) {
        var h = turn(steers, queued, "draft");
        var end = new AgentEvent.Finished(failed ? "It broke" : "", false);
        var after = Harness.ended(h, h.session(), end);
        var expected = new ArrayList<>(steers);
        expected.addAll(queued);
        assertThat(after.layout().queue(h.session().id())).isEqualTo(expected);
        assertThat(after.draft()).isEqualTo("draft");
        assertThat(after.session().waiting()).isEmpty();
        assertThat(after.session().busy()).isFalse();
    }

    @Property(tries = 500)
    void aStoppedTurnGivesItsUnreadSteersBackToTheComposer(
            @ForAll @Size(min = 1, max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> steers,
            @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
            @ForAll @AlphaChars @StringLength(max = 6) String draft) {
        var h = turn(steers, queued, draft);
        var after = Harness.ended(h, h.session(), new AgentEvent.Finished("", true));
        var parts = new ArrayList<>(steers);
        if (!draft.isBlank()) {
            parts.add(draft);
        }
        assertThat(after.draft().split("\n\n")).containsExactlyElementsOf(parts);
        assertThat(after.layout().queue(h.session().id())).isEqualTo(queued);
        assertThat(after.session().items()).noneMatch(i -> i instanceof Session.Steer);
    }
}
