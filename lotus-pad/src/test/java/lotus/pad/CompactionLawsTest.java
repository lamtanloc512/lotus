package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.CompactAt;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Summing a conversation up in the background: what a summary covers, where it goes, and when it is offered. */
class CompactionLawsTest {

    /** A session made by a run of steps: 0 asks (or steers while busy), 1 replies, 2 ends the turn, 3 sums up. */
    @Provide
    Arbitrary<Session> sessions() {
        return Arbitraries.integers().between(0, 3).list().ofMaxSize(30).map(steps -> {
            var s = Session.start("s", Session.Mode.ASK);
            int n = 0;
            for (int step : steps) {
                n++;
                s = switch (step) {
                    case 0 -> s.busy() ? s.steer("steer " + n) : s.ask("ask " + n);
                    case 1 -> s.busy() ? Session.apply(s, new AgentEvent.Text("b" + n, "reply " + n)) : s;
                    case 2 -> s.busy() ? Session.apply(s, new AgentEvent.Finished("", false)) : s;
                    default -> s.busy() ? s : s.compacted("summary " + n);
                };
            }
            return s;
        });
    }

    private static Compaction.Ready ready(Session s, Compaction.Reason reason) {
        var running = Compaction.start(s, reason).orElseThrow();
        return (Compaction.Ready) Compaction.made(running, "the summary", s);
    }

    @Property
    void aSummaryCoversEveryItemButTheUnreadSteersAndOnlyWhenSomethingWasSaid(@ForAll("sessions") Session s) {
        var running = Compaction.start(s, Compaction.Reason.ASKED);
        assertThat(running.isPresent()).isEqualTo(Compaction.said(s, s.items().size() - s.waiting().size()));
        running.ifPresent(r -> {
            assertThat(r.upTo()).isEqualTo(s.items().size() - s.waiting().size());
            assertThat(s.first(r.upTo()).items()).noneMatch(i -> i instanceof Session.Steer st && !st.delivered());
            assertThat(Compaction.fits(r.upTo(), r.last(), s)).isTrue();
        });
    }

    @Property
    void takingASummaryInAddsOneItemAtItsPlaceAndMovesNothing(@ForAll("sessions") Session s) {
        var start = Compaction.start(s, Compaction.Reason.FULL);
        Assume.that(start.isPresent());
        var r = ready(s, Compaction.Reason.FULL);
        var taken = Compaction.take(r, s);
        assertThat(taken.items()).hasSize(s.items().size() + 1);
        assertThat(taken.items().get(r.upTo())).isEqualTo(new Session.Summary("the summary"));
        for (int i = 0; i < s.items().size(); i++) {
            assertThat(taken.items().get(i < r.upTo() ? i : i + 1)).isSameAs(s.items().get(i));
        }
        assertThat(taken.waiting()).isEqualTo(s.waiting());
        assertThat(Compaction.said(taken, taken.items().size())).isFalse();
    }

    @Property
    void aSummaryGoesInOnlyWhileTheConversationItSumsUpIsThere(@ForAll("sessions") Session s,
                                                              @ForAll @IntRange(max = 40) int at) {
        Assume.that(!s.busy() && Compaction.start(s, Compaction.Reason.FULL).isPresent());
        var requests = java.util.stream.IntStream.range(0, s.items().size())
                .filter(i -> s.items().get(i) instanceof Session.User).toArray();
        int index = requests[at % requests.length];
        var r = ready(s, Compaction.Reason.FULL);
        var rewound = s.rewind(index).session();
        assertThat(Compaction.fits(r.upTo(), r.last(), rewound)).isEqualTo(index >= r.upTo());
        assertThat(Compaction.waiting(new Compaction.Declined(0, java.util.Optional.of(r)), rewound).isPresent())
                .isEqualTo(index >= r.upTo());
        if (index < r.upTo()) {
            assertThat(Compaction.take(r, rewound)).isSameAs(rewound);
            assertThat(Compaction.made(new Compaction.Running(r.upTo(), r.last(), r.reason()), "x", rewound))
                    .isEqualTo(Compaction.IDLE);
        }
    }

    @Property
    void anAskedSummaryIsTakenAndAFullOneIsOfferedButOnlyWhileIdle(@ForAll("sessions") Session s,
                                                                  @ForAll @IntRange(max = 200_000) int used) {
        Assume.that(Compaction.start(s, Compaction.Reason.ASKED).isPresent());
        var use = ContextUse.of(new Session.Usage(used, 0, 0, 200_000), "x", List.of());
        var asked = ready(s, Compaction.Reason.ASKED);
        var full = ready(s, Compaction.Reason.FULL);
        assertThat(asked.take()).isTrue();
        assertThat(full.take()).isFalse();
        assertThat(Compaction.due(asked, s, use)).isEqualTo(!s.busy());
        assertThat(Compaction.due(full, s, use)).isEqualTo(!s.busy() && used >= Compaction.FORCE * 200_000);
        assertThat(Compaction.due(Compaction.chosen(full), s, use)).isEqualTo(!s.busy());
    }

    @Property
    void nothingStartsWhileASummaryIsBusyAndADeclinedOneWaitsForAStep(@ForAll("sessions") Session s,
                                                                      @ForAll @IntRange(max = 128_000) int declined,
                                                                      @ForAll @IntRange(max = 128_000) int used) {
        Assume.that(Compaction.start(s, Compaction.Reason.FULL).isPresent());
        var use = ContextUse.of(new Session.Usage(used, 0, 0, 128_000), "x", List.of());
        var r = ready(s, Compaction.Reason.FULL);
        var running = Compaction.start(s, Compaction.Reason.FULL).orElseThrow();
        var at = CompactAt.DEFAULT;
        assertThat(Compaction.wanted(r, s, use, at, "x")).isFalse();
        assertThat(Compaction.wanted(running, s, use, at, "x")).isFalse();
        boolean due = Compaction.said(s, s.items().size()) && at.due(used, 128_000, "x");
        assertThat(Compaction.wanted(Compaction.IDLE, s, use, at, "x")).isEqualTo(due);
        assertThat(Compaction.wanted(new Compaction.Declined(declined), s, use, at, "x"))
                .isEqualTo(due && used >= declined + Compaction.STEP * 128_000);
    }

    @Property
    void takingASummaryOutGivesBackTheSessionAndTakingItInAgainGivesBackTheSummary(@ForAll("sessions") Session s) {
        Assume.that(Compaction.start(s, Compaction.Reason.FULL).isPresent());
        var r = ready(s, Compaction.Reason.FULL);
        var taken = Compaction.take(r, s);
        var undone = Compaction.undo(taken, r.upTo()).orElseThrow();
        assertThat(undone.session().items()).hasSize(s.items().size());
        for (int i = 0; i < s.items().size(); i++) {
            assertThat(undone.session().items().get(i)).isSameAs(s.items().get(i));
        }
        assertThat(undone.summary().take()).isFalse();
        assertThat(Compaction.waiting(new Compaction.Declined(0, java.util.Optional.of(undone.summary())),
                undone.session())).contains(undone.summary());
        assertThat(Compaction.take(Compaction.chosen(undone.summary()), undone.session()).items())
                .isEqualTo(taken.items());
    }

    @Property
    void onlyTheLastSummaryCanBeTakenOut(@ForAll("sessions") Session s, @ForAll @IntRange(max = 40) int at) {
        var items = s.items();
        boolean last = at >= 1 && at < items.size() && items.get(at) instanceof Session.Summary
                && items.subList(at + 1, items.size()).stream().noneMatch(i -> i instanceof Session.Summary);
        assertThat(Compaction.undo(s, at).isPresent()).isEqualTo(last);
        assertThat(s.withoutSummary(at).items()).hasSize(items.size() - (at < items.size()
                && items.get(at) instanceof Session.Summary ? 1 : 0));
    }
}
