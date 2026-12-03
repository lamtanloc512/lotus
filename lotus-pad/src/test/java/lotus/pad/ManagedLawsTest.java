package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The state machine of a managed server: failures keep what was usable, one fetch at a time, odd events change nothing. */
class ManagedLawsTest {

    private static final Managed.Progress SOME = new Managed.Progress(Managed.Phase.DOWNLOADING, 5, 10);

    @Provide
    Arbitrary<String> versions() {
        return Arbitraries.of("1.0.0", "1.2.0", "1.64.0-202612022318", "2.0.0-RC1", "271.3588.0");
    }

    @Provide
    Arbitrary<Managed.Status> statuses() {
        return Arbitraries.oneOf(Arbitraries.just(new Managed.Missing()),
                versions().map(Managed.Installed::new),
                net.jqwik.api.Combinators.combine(versions(), versions()).as(Managed.UpdateAvailable::new),
                versions().optional().map(p -> new Managed.Fetching(p, SOME)),
                versions().optional().map(p -> new Managed.Failed("no network", p)));
    }

    @Provide
    Arbitrary<Managed.Event> events() {
        return Arbitraries.oneOf(versions().optional().map(Managed.Scanned::new), versions().map(Managed.Latest::new),
                Arbitraries.just(new Managed.Begin()), Arbitraries.just(new Managed.Advance(SOME)),
                versions().map(Managed.Finished::new), Arbitraries.just(new Managed.Broke("boom")),
                Arbitraries.just(new Managed.Removed()));
    }

    @Provide
    Arbitrary<List<Managed.Event>> eventLists() {
        return events().list().ofMaxSize(12);
    }

    @Property
    void aFailureLeavesTheUsableVersionUsable(@ForAll("statuses") Managed.Status s) {
        var failed = Managed.step(Managed.step(s, new Managed.Begin()), new Managed.Broke("sum does not match"));
        assertThat(failed).isInstanceOf(Managed.Failed.class);
        assertThat(failed.usable()).isEqualTo(s.usable());
    }

    @Property
    void whileFetchingTheUsableVersionStaysUsable(@ForAll("statuses") Managed.Status s) {
        var fetching = Managed.step(s, new Managed.Begin());
        assertThat(fetching.usable()).isEqualTo(s.usable());
        assertThat(Managed.step(fetching, new Managed.Advance(new Managed.Progress(Managed.Phase.UNPACKING, 1, 2))).usable())
                .isEqualTo(s.usable());
    }

    @Property
    void aSecondBeginChangesNothing(@ForAll("statuses") Managed.Status s) {
        var fetching = Managed.step(s, new Managed.Begin());
        assertThat(Managed.step(fetching, new Managed.Begin())).isEqualTo(fetching);
    }

    @Property
    void aFinishedFetchLeavesThatVersionInstalled(@ForAll("statuses") Managed.Status s, @ForAll("versions") String v) {
        var done = Managed.step(Managed.step(s, new Managed.Begin()), new Managed.Finished(v));
        assertThat(done).isEqualTo(new Managed.Installed(v));
    }

    @Property
    void progressOutsideAFetchChangesNothing(@ForAll("statuses") Managed.Status s) {
        if (!s.busy()) {
            assertThat(Managed.step(s, new Managed.Advance(SOME))).isEqualTo(s);
            assertThat(Managed.step(s, new Managed.Finished("9.9.9"))).isEqualTo(s);
            assertThat(Managed.step(s, new Managed.Broke("late"))).isEqualTo(s);
        }
    }

    @Property
    void aScanNeverDisturbsAFetchOrAFailure(@ForAll("statuses") Managed.Status s, @ForAll("versions") String v) {
        if (s.busy() || s instanceof Managed.Failed) {
            assertThat(Managed.step(s, new Managed.Scanned(Optional.of(v)))).isEqualTo(s);
            assertThat(Managed.step(s, new Managed.Scanned(Optional.empty()))).isEqualTo(s);
        }
    }

    @Property
    void onlyANewerVersionMakesAnUpdateAvailable(@ForAll("versions") String installed, @ForAll("versions") String latest) {
        var s = Managed.step(new Managed.Installed(installed), new Managed.Latest(latest));
        if (new Version(latest).newerThan(new Version(installed))) {
            assertThat(s).isEqualTo(new Managed.UpdateAvailable(installed, latest));
        } else {
            assertThat(s).isEqualTo(new Managed.Installed(installed));
        }
    }

    @Property
    void removingNeverRemovesWhatAFetchIsMaking(@ForAll("statuses") Managed.Status s) {
        var after = Managed.step(s, new Managed.Removed());
        assertThat(after).isEqualTo(s.busy() ? s : new Managed.Missing());
    }

    @Property
    void noSequenceOfEventsBreaksTheStateOrTwoFetches(@ForAll("statuses") Managed.Status start,
                                                      @ForAll("eventLists") List<Managed.Event> events) {
        var s = start;
        int begins = 0;
        for (var e : events) {
            var before = s;
            s = Managed.step(s, e);
            if (e instanceof Managed.Begin && !before.busy()) {
                begins++;
            }
            if (e instanceof Managed.Begin && before.busy()) {
                assertThat(s).isEqualTo(before);
            }
            assertThat(s).isNotNull();
        }
        assertThat(begins).isLessThanOrEqualTo(events.size());
    }

    @Example
    void percentIsWithinBounds() {
        assertThat(new Managed.Progress(Managed.Phase.DOWNLOADING, 50, 200).percent()).isEqualTo(25);
        assertThat(new Managed.Progress(Managed.Phase.DOWNLOADING, 500, 200).percent()).isEqualTo(100);
        assertThat(new Managed.Progress(Managed.Phase.LOOKING, 0, 0).percent()).isEqualTo(-1);
    }
}
