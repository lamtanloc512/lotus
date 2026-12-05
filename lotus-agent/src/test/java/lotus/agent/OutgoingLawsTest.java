package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a request sends: a backend that forgot the conversation reads the replay, one that knows it reads the request. */
class OutgoingLawsTest {

    @Provide
    Arbitrary<Outgoing> outgoing() {
        return Combinators.combine(Arbitraries.strings().ofMaxLength(20), Arbitraries.strings().ofMaxLength(20),
                        backend())
                .as(Outgoing::new);
    }

    @Provide
    Arbitrary<Session.Backend> backend() {
        return Combinators.combine(Arbitraries.strings().ofMaxLength(8), Arbitraries.strings().ofMaxLength(8))
                .as(Session.Backend::new);
    }

    /** A backend with no memory of the conversation reads the replay when there is one, and the request when not. */
    @Property
    void theReplayStandsInForTheRequest(@ForAll("outgoing") Outgoing out) {
        assertThat(out.text()).isEqualTo(out.replay().isEmpty() ? out.request() : out.replay());
        assertThat(out.given()).isEqualTo(out.replay().isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(out.replay()));
    }

    /** Only a backend that names the conversation and an id on it says a backend knows it. */
    @Property
    void aBackendKnowsAConversationOnlyWithBoth(@ForAll("backend") Session.Backend b) {
        assertThat(b.known()).isEqualTo(!b.name().isEmpty() && !b.id().isEmpty());
        assertThat(Session.Backend.NONE.known()).isFalse();
    }

    /** A conversation named for this backend is resumed unless the backend heard one in this launch. */
    @Property
    void aNamedConversationIsResumed(@ForAll String request, @ForAll String replay, @ForAll("id") String id,
                                     @ForAll("heard") java.util.Optional<String> heard) {
        var out = new Outgoing(request, replay, new Session.Backend("CLAUDE_CODE", id));
        assertThat(out.resumes("CLAUDE_CODE", heard)).isEqualTo(heard.or(() -> java.util.Optional.of(id)));
    }

    /** With no conversation of this backend's named, a replay drops what it heard, and no replay keeps it. */
    @Property
    void aReplayWithoutAConversationStartsAfresh(@ForAll("outgoing") Outgoing out,
                                                 @ForAll("heard") java.util.Optional<String> heard) {
        var other = new Outgoing(out.request(), out.replay(), out.backend().name().equals("CLAUDE_CODE")
                ? Session.Backend.NONE : out.backend());
        assertThat(other.resumes("CLAUDE_CODE", heard)).isEqualTo(other.replay().isEmpty() ? heard
                : java.util.Optional.empty());
    }

    /**
     * A session run by a backend names it, keeping the conversation it knows there; only another backend's run says
     * the conversation was held elsewhere, and a backend that does not say its name changes nothing.
     */
    @Property
    void aSessionRunByABackendNamesIt(@ForAll("backend") Session.Backend b, @ForAll("id") String name) {
        var s0 = Session.start("s1", Session.Mode.ASK);
        var s = new Session(s0.id(), s0.title(), s0.items(), s0.phase(), s0.reply(), s0.changes(), s0.mode(),
                s0.usage(), b);
        var run = s.runBy(name);
        assertThat(run.backend()).isEqualTo(b.name().equals(name) ? b : new Session.Backend(name, ""));
        assertThat(run.ranElsewhere(name)).isFalse();
        assertThat(s.ranElsewhere(name)).isEqualTo(!b.name().isEmpty() && !b.name().equals(name));
        assertThat(s.runBy("")).isSameAs(s);
        assertThat(s.ranElsewhere("")).isFalse();
    }

    @Provide
    Arbitrary<String> id() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
    }

    @Provide
    Arbitrary<java.util.Optional<String>> heard() {
        return id().optional();
    }

    /** A request with nothing else sends the request alone: no replay, no backend. */
    @Property
    void aPlainRequestSendsItself(@ForAll String request) {
        var out = Outgoing.of(request);
        assertThat(out.text()).isEqualTo(request);
        assertThat(out.given()).isEmpty();
        assertThat(out.backend().known()).isFalse();
    }
}
