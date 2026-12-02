package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Reviewing a change hunk by hunk: accepting moves a hunk into the reviewed text, rejecting takes it out. */
class ReviewLawsTest {

    @Provide
    Arbitrary<String> text() {
        var line = Arbitraries.of("a", "b", "c", "d", "e", "f", "", "x", "y");
        return line.list().ofMaxSize(30).map(l -> l.isEmpty() ? "" : String.join("\n", l) + "\n");
    }

    @Property(tries = 400)
    void acceptingEveryHunkLeavesNothingToReview(@ForAll("text") String before, @ForAll("text") String after) {
        var c = new FileChange("f", before, after);
        int n = c.hunks().size();
        for (int i = 0; i < n + 1 && !c.reviewed(); i++) {
            var next = c.accept(0);
            assertThat(next.after()).isEqualTo(after);
            assertThat(next.before()).isEqualTo(before);
            assertThat(next.hunks().size()).isLessThan(c.hunks().size());
            c = next;
        }
        assertThat(c.reviewed()).isTrue();
        assertThat(c.accepted()).isEqualTo(after);
    }

    @Property(tries = 400)
    void rejectingEveryHunkGivesTheReviewedText(@ForAll("text") String before, @ForAll("text") String after) {
        var c = new FileChange("f", before, after);
        int n = c.hunks().size();
        for (int i = 0; i < n + 1 && !c.reviewed(); i++) {
            var next = c.reject(c.hunks().size() - 1);
            assertThat(next.accepted()).isEqualTo(before);
            assertThat(next.hunks().size()).isLessThan(c.hunks().size());
            c = next;
        }
        assertThat(c.after()).isEqualTo(before);
    }

    /** Accepting one hunk and rejecting the other keeps the first change and drops the second. */
    @Example
    void oneKeptOneDropped() {
        var before = "1\n2\n3\n4\n5\n6\n7\n8\n9\n10\n11\n12\n";
        var after = "one\n2\n3\n4\n5\n6\n7\n8\n9\n10\n11\ntwelve\n";
        var c = new FileChange("f", before, after);
        assertThat(c.hunks()).hasSize(2);
        var accepted = c.accept(0);
        assertThat(accepted.hunks()).hasSize(1);
        var done = accepted.reject(0);
        assertThat(done.after()).isEqualTo("one\n2\n3\n4\n5\n6\n7\n8\n9\n10\n11\n12\n");
        assertThat(done.reviewed()).isTrue();
    }

    /** The session drops a file rejected back to its first text, and keeps reviews across the agent's edits. */
    @Example
    void theSessionKeepsReviews() {
        var s = Session.apply(Session.start("s", Session.Mode.AUTO).ask("go"),
                new AgentEvent.FileChanged("f", "a\n", "b\n"));
        var change = s.changes().get("f");
        assertThat(s.review(change.reject(0)).changes()).isEmpty();
        var reviewed = s.review(change.accept(0));
        assertThat(reviewed.changes().get("f").reviewed()).isTrue();
        var more = Session.apply(reviewed, new AgentEvent.FileChanged("f", "b\n", "b\nc\n"));
        assertThat(more.changes().get("f").accepted()).isEqualTo("b\n");
        assertThat(more.changes().get("f").counts()).containsExactly(1, 0);
    }
}
