package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Steering, over any order of what the user and the backend do in one turn: a steered request is never lost and
 * never read twice (read in the turn, given back by a refusal, or left over when the turn ends), and the order in
 * which steers were sent is kept wherever they end up.
 */
class SteeringLawsTest {

    /** What happens next in a turn. */
    sealed interface Step {
    }

    /** The user sends a steer. */
    record Send() implements Step {
    }

    /** The backend says the model read steer number {@code n} (of those sent so far, wrapping; or one never sent). */
    record Read(int n, boolean known) implements Step {
    }

    /**
     * The backend answers the oldest steer it was not answered about yet ({@code taken}: it is in the turn), as Lotuspad
     * asks it one steer at a time, in order; a refusal gives back that steer and every one sent after it.
     */
    record Answer(boolean taken) implements Step {
    }

    /** The agent does something. */
    record Agent(AgentEvent event) implements Step {
    }

    @Provide
    Arbitrary<List<Step>> turns() {
        Arbitrary<AgentEvent> events = Arbitraries.oneOf(
                Arbitraries.of("one ", "two ", "").map(t -> new AgentEvent.Text("b1", t)),
                Arbitraries.of("t1", "t2").map(c -> new AgentEvent.ToolCall(c, "execute", "{}", "")),
                Arbitraries.of("t1", "t2").map(c -> new AgentEvent.ToolResult(c, "ok", AgentEvent.Outcome.DONE)),
                Arbitraries.just(new AgentEvent.Note("a note")),
                Arbitraries.just(new AgentEvent.Approval("r", List.of("t1"))),
                Arbitraries.just(new AgentEvent.FileChanged("a.txt", "", "x")),
                Arbitraries.just(new AgentEvent.Todos(List.of(new Todo("do it", Todo.State.PENDING)))),
                Arbitraries.just(new AgentEvent.Usage(10, 0, 2, 100)));
        Arbitrary<Step> step = Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(4, Arbitraries.just(new Send())),
                net.jqwik.api.Tuple.of(3, Combinators.combine(Arbitraries.integers().between(0, 20),
                        Arbitraries.of(true, true, true, false)).as(Read::new)),
                net.jqwik.api.Tuple.of(2, Arbitraries.of(true, true, false).map(Answer::new)),
                net.jqwik.api.Tuple.of(4, events.map(Agent::new)));
        return step.list().ofMaxSize(40);
    }

    @Provide
    Arbitrary<AgentEvent.Finished> ends() {
        return Arbitraries.of(new AgentEvent.Finished("", false), new AgentEvent.Finished("", true),
                new AgentEvent.Finished("The model failed", false));
    }

    /** Where every steer of a turn went. */
    record Outcome(Session session, List<String> sent, List<String> refused, List<String> unsent) {

        /** The steers the model read, in transcript order. */
        List<String> read() {
            return session.items().stream().filter(i -> i instanceof Session.Steer st && st.delivered())
                    .map(i -> ((Session.Steer) i).text()).toList();
        }

        List<String> waiting() {
            return session.waiting().stream().map(Session.Steer::text).toList();
        }
    }

    /** Runs {@code steps} in a fresh turn, then {@code end} when given. */
    static Outcome play(List<Step> steps, AgentEvent.Finished end) {
        var s = Session.start("s1", Session.Mode.ASK).ask("Build it");
        var sent = new ArrayList<String>();
        var ids = new ArrayList<String>();
        var refused = new ArrayList<String>();
        int answered = 0;
        for (var step : steps) {
            switch (step) {
                case Send() -> {
                    var text = "m" + sent.size();
                    s = s.steer(text);
                    sent.add(text);
                    ids.add(s.waiting().getLast().id());
                }
                case Read(var n, var known) -> s = Session.apply(s, new AgentEvent.Steered(
                        known && !ids.isEmpty() ? ids.get(n % ids.size()) : "never-sent"));
                case Answer(var taken) -> {
                    if (answered < ids.size() && !taken) {
                        var back = s.withdraw(ids.get(answered));
                        s = back.session();
                        refused.addAll(back.requests());
                        answered = ids.size();
                    } else if (answered < ids.size()) {
                        answered++;
                    }
                }
                case Agent(var event) -> s = Session.apply(s, event);
            }
            assertThat(s.waiting()).as("waiting steers are the transcript's last items")
                    .isEqualTo(s.items().subList(s.items().size() - s.waiting().size(), s.items().size()));
        }
        var unsent = List.<String>of();
        if (end != null) {
            var ended = Session.end(s, end);
            s = ended.session();
            unsent = ended.requests();
        }
        return new Outcome(s, sent, refused, unsent);
    }

    /** Every steer is in exactly one place: read, waiting, refused, or left over at the end. */
    @Property(tries = 1000)
    void aSteerIsNeverLostAndNeverReadTwice(@ForAll("turns") List<Step> steps, @ForAll("ends") AgentEvent.Finished end) {
        for (var e : java.util.Arrays.asList(null, end)) {
            var o = play(steps, e);
            var everywhere = new ArrayList<String>();
            everywhere.addAll(o.read());
            everywhere.addAll(o.waiting());
            everywhere.addAll(o.refused());
            everywhere.addAll(o.unsent());
            Collections.sort(everywhere);
            var sent = new ArrayList<>(o.sent());
            Collections.sort(sent);
            assertThat(everywhere).isEqualTo(sent);
        }
    }

    /** Steers are read, wait, are refused and are left over in the order they were sent. */
    @Property(tries = 1000)
    void theOrderOfSteersIsKept(@ForAll("turns") List<Step> steps, @ForAll("ends") AgentEvent.Finished end) {
        var o = play(steps, null);
        assertThat(o.read()).isSortedAccordingTo(SteeringLawsTest::bySending);
        assertThat(o.waiting()).isSortedAccordingTo(SteeringLawsTest::bySending);
        assertThat(o.refused()).isSortedAccordingTo(SteeringLawsTest::bySending);
        if (!o.read().isEmpty() && !o.waiting().isEmpty()) {
            assertThat(bySending(o.read().getLast(), o.waiting().getFirst())).isNegative();
        }
        var ended = play(steps, end);
        assertThat(ended.unsent()).isEqualTo(o.waiting());
    }

    /** A turn that ends before the model read its steers leaves none waiting and gives them all back, in order. */
    @Property(tries = 500)
    void theEndOfATurnGivesBackEveryUnreadSteer(@ForAll("turns") List<Step> steps, @ForAll("ends") AgentEvent.Finished end) {
        var before = play(steps, null);
        var after = play(steps, end);
        assertThat(after.session().busy()).isFalse();
        assertThat(after.session().waiting()).isEmpty();
        assertThat(after.unsent()).isEqualTo(before.waiting());
        assertThat(after.read()).isEqualTo(before.read());
        assertThat(Session.apply(before.session(), end)).isEqualTo(after.session());
    }

    /** Hearing twice that a steer was read changes nothing more. */
    @Property(tries = 500)
    void readingIsIdempotent(@ForAll("turns") List<Step> steps, @ForAll int pick) {
        var s = play(steps, null).session();
        var ids = s.items().stream().filter(i -> i instanceof Session.Steer).map(i -> ((Session.Steer) i).id()).toList();
        if (ids.isEmpty()) {
            return;
        }
        var read = new AgentEvent.Steered(ids.get(Math.floorMod(pick, ids.size())));
        var once = Session.apply(s, read);
        assertThat(Session.apply(once, read)).isEqualTo(once);
    }

    /** What the turn does while a steer waits lands before it; the steer stays where it is read. */
    @Example
    void whatTheTurnDoesMeanwhileGoesBeforeTheWaitingSteer() {
        var s = Session.start("s1", Session.Mode.ASK).ask("Build it");
        s = Session.apply(s, new AgentEvent.ToolCall("t1", "execute", "{}", ""));
        s = s.steer("Also add a test");
        var id = s.waiting().getFirst().id();
        s = Session.apply(s, new AgentEvent.ToolResult("t1", "ok", AgentEvent.Outcome.DONE));
        s = Session.apply(s, new AgentEvent.Text("b1", "Running the next one."));
        assertThat(s.items().getLast()).isEqualTo(new Session.Steer(id, "Also add a test", false));
        s = Session.apply(s, new AgentEvent.Steered(id));
        s = Session.apply(s, new AgentEvent.Text("b2", "Adding the test."));
        assertThat(s.items()).extracting(i -> i.getClass().getSimpleName())
                .containsExactly("User", "Tool", "Reply", "Steer", "Reply");
        assertThat(s.waiting()).isEmpty();
        assertThat(s.title()).isEqualTo("Build it");
    }

    /** A refused steer comes back with every steer sent after it; those before it still wait. */
    @Example
    void aRefusalTakesBackTheSteerAndThoseAfterIt() {
        var s = Session.start("s1", Session.Mode.ASK).ask("Build it").steer("a").steer("b").steer("c");
        var b = s.waiting().get(1).id();
        var back = s.withdraw(b);
        assertThat(back.requests()).containsExactly("b", "c");
        assertThat(back.session().waiting()).extracting(Session.Steer::text).containsExactly("a");
        assertThat(back.session().withdraw(b).requests()).isEmpty();
    }

    @Example
    void anIdleSessionCannotBeSteered() {
        var idle = Session.start("s1", Session.Mode.ASK);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> idle.steer("x"))
                .isInstanceOf(IllegalStateException.class);
    }

    private static int bySending(String a, String b) {
        return Integer.compare(Integer.parseInt(a.substring(1)), Integer.parseInt(b.substring(1)));
    }
}
