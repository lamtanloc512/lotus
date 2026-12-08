package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lotus.agent.SessionCodec;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * What History lists: every kept session once, newest first, in the days it was kept, never showing
 * the parser's words.
 */
class SessionListLawsTest {

  static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  static final long NOW = 1_764_759_071_000L; // 3 Dec 2025

  @Provide
  Arbitrary<List<SessionStore.Entry>> entries() {
    var when = Arbitraries.longs().between(NOW - 90L * 86_400_000L, NOW + 3_600_000L);
    var one =
        Combinators.combine(
                when, Arbitraries.of(true, false), Arbitraries.integers().between(0, 9999))
            .as((at, ok, n) -> {
              var stamp =
                  DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                      .withZone(ZoneOffset.UTC)
                      .format(Instant.ofEpochMilli(at));
              var file = stamp + "-" + n + "-s1";
              Result<SessionCodec.Summary> summary =
                  ok
                      ? Result.ok(
                          new SessionCodec.Summary("s1", "Task " + n, "/p/proj-" + n, at, 3, n % 3))
                      : Result.err("line 10: a count of \"54\" does not fit the text");
              return new SessionStore.Entry(file, summary, Path.of("/kept", file + ".session"));
            });
    return one.list()
        .ofMaxSize(30)
        .map(l ->
            l.stream()
                .collect(Collectors.toMap(SessionStore.Entry::file, e -> e, (a, b) -> a))
                .values()
                .stream()
                .toList());
  }

  /** Law: the days hold every entry once, newest first. */
  @Property
  void theDaysHoldEveryEntryOnceNewestFirst(@ForAll("entries") List<SessionStore.Entry> entries) {
    var groups = SessionList.days(entries, NOW, ZONE);
    var flat = groups.stream().flatMap(g -> g.entries().stream()).toList();
    assertThat(flat).containsExactlyInAnyOrderElementsOf(entries);
    assertThat(flat.stream().map(SessionList::when).toList())
        .isSortedAccordingTo(Comparator.reverseOrder());
  }

  /** Law: a day's heading is used once, and every entry in a group is of that day. */
  @Property
  void eachDayHasOneHeadingAndItsOwnEntries(@ForAll("entries") List<SessionStore.Entry> entries) {
    var groups = SessionList.days(entries, NOW, ZONE);
    assertThat(groups.stream().map(SessionList.Group::heading).toList()).doesNotHaveDuplicates();
    for (var g : groups) {
      assertThat(g.entries()).isNotEmpty();
      assertThat(
              g.entries().stream()
                  .map(e -> SessionList.day(NOW, SessionList.when(e), ZONE))
                  .distinct())
          .containsExactly(g.heading());
    }
  }

  /** Law: a file's name gives back the second its run started. */
  @Property
  void aFileNameGivesBackWhenItsRunStarted(@ForAll long at) {
    long ms = Math.floorMod(at, 4_000_000_000_000L);
    var files = new SessionFiles(Path.of("/nowhere"), ms, () -> ms);
    assertThat(SessionList.stamp(files.name("s1"))).contains(ms / 1000 * 1000);
  }

  /**
   * Law: a session that cannot be read is named by its time and never by its file or the parser's
   * words.
   */
  @Property
  void anUnreadableRowShowsNoInternals(@ForAll("entries") List<SessionStore.Entry> entries) {
    for (var e : entries) {
      if (e.summary() instanceof Result.Err<SessionCodec.Summary>) {
        var label = SessionList.unreadable(e, ZONE);
        assertThat(label)
            .startsWith("Session from ")
            .endsWith(" \u2014 cannot be read")
            .doesNotContain(e.file())
            .doesNotContain("count");
      }
    }
  }

  @Property
  void noStampMeansNoTime(@ForAll String name) {
    if (SessionList.stamp(name).isEmpty()) {
      assertThat(
              SessionList.unreadable(
                  new SessionStore.Entry(name, Result.err("x"), Path.of("/k")), ZONE))
          .isEqualTo("Session \u2014 cannot be read");
    }
  }

  @Example
  void relativeTimesReadAsPeopleSayThem() {
    assertThat(SessionList.ago(NOW, NOW - 5_000, ZONE)).isEqualTo("just now");
    assertThat(SessionList.ago(NOW, NOW - 12 * 60_000, ZONE)).isEqualTo("12 min ago");
    assertThat(SessionList.ago(NOW, NOW - 3 * 3_600_000L, ZONE)).isEqualTo("3 h ago");
    assertThat(SessionList.ago(NOW, NOW - 2 * 86_400_000L, ZONE)).isEqualTo("2 d ago");
    assertThat(SessionList.ago(NOW, NOW - 30 * 86_400_000L, ZONE)).isEqualTo("3 Nov");
    assertThat(SessionList.day(NOW, NOW - 3_600_000L, ZONE)).isEqualTo("Today");
    assertThat(SessionList.day(NOW, NOW - 26 * 3_600_000L, ZONE)).isEqualTo("Yesterday");
    assertThat(SessionList.day(NOW, NOW - 4 * 86_400_000L, ZONE)).isEqualTo("Saturday 29 Nov");
  }

  @Example
  void aStampIsReadInUtcAndShownInTheLocalZone() {
    var e = new SessionStore.Entry("20261203-103111-d3ba-s1", Result.err("x"), Path.of("/k"));
    assertThat(SessionList.unreadable(e, ZONE))
        .isEqualTo("Session from 3 Dec, 17:31 \u2014 cannot be read");
    assertThat(SessionList.unreadable(e, ZoneId.of("UTC")))
        .isEqualTo("Session from 3 Dec, 10:31 \u2014 cannot be read");
  }
}
