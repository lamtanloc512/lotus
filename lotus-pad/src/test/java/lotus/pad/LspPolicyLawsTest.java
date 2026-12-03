package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;

/**
 * The laws of {@link LspPolicy}, and that Lotuspad follows them: a passive question superseded is cancelled and at most
 * one of each kind is in flight, a passive failure never makes a notification, a question the user asked for while
 * the server loads says so, Escape cancels it quietly, and a server that keeps stopping is started again a bounded
 * number of times.
 */
class LspPolicyLawsTest {

    /** One step on a server's flights: a question of a kind asked, or the {@code n}th one asked so far ending. */
    record Step(boolean ask, LspPolicy.Kind kind, int n) {
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        return Combinators.combine(Arbitraries.of(true, false), Arbitraries.of(LspPolicy.Kind.class),
                Arbitraries.integers().between(0, 40)).as(Step::new).list().ofMaxSize(60);
    }

    @Property
    void aQuestionSupersedesTheOneOfItsKindAndAtMostOneOfEachKindIsInFlight(@ForAll("steps") List<Step> steps) {
        var flights = LspPolicy.Flights.NONE;
        var asked = new ArrayList<Step>();
        var open = new java.util.EnumMap<LspPolicy.Kind, Long>(LspPolicy.Kind.class);
        long id = 0;
        for (var step : steps) {
            if (step.ask()) {
                id++;
                var admitted = flights.admit(step.kind(), id);
                assertThat(admitted.superseded()).as("the one superseded is the one of its kind that waited")
                        .isEqualTo(Optional.ofNullable(open.get(step.kind())));
                open.put(step.kind(), id);
                flights = admitted.flights();
                asked.add(step);
            } else if (step.n() < asked.size()) {
                long ended = step.n() + 1;
                var kind = asked.get(step.n()).kind();
                flights = flights.done(kind, ended);
                if (open.get(kind) != null && open.get(kind) == ended) {
                    open.remove(kind);
                }
            }
            assertThat(flights.open()).isEqualTo(open);
            long passiveKinds = java.util.Arrays.stream(LspPolicy.Kind.values()).filter(LspPolicy.Kind::passive).count();
            assertThat(flights.passive()).isLessThanOrEqualTo((int) passiveKinds);
            for (var e : flights.open().entrySet()) {
                assertThat(flights.holds(e.getKey(), e.getValue())).isTrue();
            }
            var now = flights;
            assertThat(now.explicit()).allMatch(x -> now.open().entrySet().stream()
                    .anyMatch(e -> e.getValue().equals(x) && !e.getKey().passive()));
        }
    }

    @Property
    void aQuestionAskedByHandWhileTheServerLoadsSaysItIsStillLoading(@ForAll("names") String server,
                                                                     @ForAll boolean started,
                                                                     @ForAll @IntRange(min = 0, max = 600) int seconds) {
        var why = started ? LspPolicy.Failure.TIMEOUT : LspPolicy.Failure.NOT_STARTED;
        assertThat(LspPolicy.failure(server, true, why, Duration.ofSeconds(seconds)))
                .isEqualTo(server + " is still loading the project");
        assertThat(LspPolicy.failure(server, false, LspPolicy.Failure.TIMEOUT, Duration.ofSeconds(seconds)))
                .isEqualTo(server + " did not answer in " + Math.max(1, seconds) + " s");
    }

    @Provide
    Arbitrary<String> names() {
        return Arbitraries.strings().withCharRange('a', 'z').numeric().withChars('-', '.').ofMinLength(1).ofMaxLength(20);
    }

    @Property
    void aServerIsStartedAgainAtMostOncePerDelayUnlessItRanLongEnough(
            @ForAll("uptimes") List<Duration> uptimes) {
        var r = LspPolicy.Restarts.DEFAULT;
        int stops = 0;
        int inARow = 0;
        for (var uptime : uptimes) {
            stops = r.count(stops, uptime);
            inARow = uptime.compareTo(r.stable()) >= 0 ? 1 : inARow + 1;
            assertThat(stops).isEqualTo(inARow);
            assertThat(r.delay(stops).isPresent()).isEqualTo(stops <= r.delays().size());
            if (r.delay(stops).isEmpty()) {
                break; // left stopped: only a restart by hand starts it again
            }
        }
        assertThat(r.delays()).isSorted();
    }

    @Provide
    Arbitrary<List<Duration>> uptimes() {
        return Arbitraries.longs().between(0, 300).map(Duration::ofSeconds).list().ofMaxSize(12);
    }

    @Property
    void escapeCancelsOnlyWhileAQuestionTheUserAskedForShowsItsProgress(@ForAll String notice) {
        assertThat(LspPolicy.waiting(notice)).isEqualTo(java.util.Arrays.stream(LspPolicy.Kind.values())
                .anyMatch(k -> !k.progress().isEmpty() && k.progress().equals(notice)));
        for (var k : LspPolicy.Kind.values()) {
            assertThat(LspPolicy.waiting(k.progress())).isEqualTo(!k.progress().isEmpty());
            assertThat(k.progress().isEmpty() || !k.passive()).as("a passive question shows no progress").isTrue();
        }
    }

    @Property
    void aServersLoadingRestartingAndStoppedStatusReadBack(@ForAll("names") String name,
                                                           @ForAll("work") String what,
                                                           @ForAll @IntRange(min = 1, max = 99) int n) {
        assertThat(Lsp.Status.loading("java", name, what).state()).isEqualTo(Lsp.ServerState.LOADING);
        assertThat(Lsp.Status.restarting("java", name, n).state()).isEqualTo(Lsp.ServerState.STARTING);
        assertThat(Lsp.Status.stopped("java", name, n).state()).isEqualTo(Lsp.ServerState.FAILED);
        assertThat(Lsp.Status.stopped("java", name, n).text()).doesNotContain("failed"); // told in the status bar only
        assertThat(Lsp.Status.ready("java", name).state()).isEqualTo(Lsp.ServerState.READY);
    }

    @Provide
    Arbitrary<String> work() {
        return Arbitraries.strings().alpha().numeric().withChars(' ', '%', '(', ')', '.').ofMaxLength(40)
                .filter(s -> !s.endsWith(" ready") && !s.contains(" server failed: "));
    }

    // ---- in Lotuspad -------------------------------------------------------------------------------

    private static Path root;
    private static Headless<Pad.Model, Pad.Msg> app;
    private static final Quiet PORT = new Quiet();

    /** A server that serves Python files and answers nothing; it counts the cancels Escape sends. */
    static final class Quiet implements LanguagePort {
        int cancels;
        String failure = "";

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
        }

        @Override
        public void open(Path r, Path file, String text, long seq) {
        }

        @Override
        public void change(Path r, Path file, lotus.api.Rope text, long seq) {
        }

        @Override
        public void save(Path file, long seq) {
        }

        @Override
        public void close(Path file, long seq) {
        }

        @Override
        public List<Lsp.Completion> complete(Path file, Lsp.Pos at) throws Exception {
            throw new java.io.IOException(failure);
        }

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) throws Exception {
            throw new java.io.IOException(failure);
        }

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) throws Exception {
            throw new java.io.IOException(failure);
        }

        @Override
        public List<Lsp.Location> references(Path file, Lsp.Pos at) throws Exception {
            throw new java.io.IOException(failure);
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            return List.of();
        }

        @Override
        public void cancel() {
            cancels++;
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    @BeforeContainer
    static void open() throws Exception {
        root = Files.createTempDirectory("policy").toRealPath();
        Files.writeString(root.resolve("main.py"), "import os\nos.path\n");
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, PORT);
        app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                        Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle().doubleClick("main.py").settle();
    }

    @AfterContainer
    static void remove() throws Exception {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static int toasts() {
        return app.state().toasts().shown().size();
    }

    @Property(tries = 60)
    void aPassiveQuestionThatFailsNeverMakesANotification(@ForAll String why, @ForAll @IntRange(min = 0, max = 17) int at) {
        var d = app.state().doc().orElseThrow();
        var text = d.text();
        int index = Math.min(at, text.length());
        var anchor = new Anchor(0, 0, 0, 0, 0, 0);
        var span = new TextRange(Lsp.wordStart(text, index), Math.max(Lsp.wordStart(text, index), index));
        int before = toasts();
        app.send(new Code.HoverShown(d.id(), text, span, index, anchor, Result.err(why))).settle();
        app.send(new Code.LinkProbed(new Code.Link(d.id(), span), text, Result.err(why))).settle();
        app.send(new Code.Highlighted(d.id(), text, d.caret().index(), Result.err(why))).settle();
        app.send(new Code.Signed(d.id(), text, d.caret().index(), false, Result.err(why))).settle();
        app.send(new Code.Completed(d.id(), d.caret().index(), Result.err(why))).settle();
        PORT.failure = why;
        app.send(new Code.Hovered(index, anchor)).settle();
        app.send(new Code.Complete()).settle();
        assertThat(toasts()).isEqualTo(before);
    }

    @Example
    void aQuestionTheUserAskedForIsCancelledByEscapeWithoutANotification() {
        int before = toasts();
        int cancels = PORT.cancels;
        PORT.failure = LspPolicy.CANCELLED; // what the port answers for a question Escape cancelled
        app.send(new Code.FindReferences()).settle();
        assertThat(toasts()).isEqualTo(before);
        assertThat(app.state().notice()).isEmpty();

        var waiting = app.state().notice(LspPolicy.Kind.REFERENCES.progress());
        var next = Pad.update(waiting, new Code.CancelAsk(), env());
        assertThat(next.state().notice()).isEmpty();
        assertThat(next.cmd().leaves()).singleElement().isInstanceOfSatisfying(lotus.api.Cmd.Perform.class, p -> {
            try {
                p.work().call();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(PORT.cancels).isEqualTo(cancels + 1);

        var query = new References.Query(References.Kind.REFERENCES, "reference", "References", "os",
                java.nio.file.Path.of("a.py"), new Lsp.Pos(0, 0));
        app.send(new References.Found(query, 0, false, Result.err("pyright did not answer in 60 s"))).settle();
        assertThat(toasts()).isEqualTo(before + 1);
    }

    private static Pad.Env env() {
        return new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, PORT);
    }
}
