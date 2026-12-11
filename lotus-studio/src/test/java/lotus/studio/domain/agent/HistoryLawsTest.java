package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import lotus.agent.Session;
import lotus.studio.domain.agent.ProjectSessionsLawsTest.Folder;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of what History lists ({@link History}) and of a session put away ({@link
 * AgentRules#putAway}): every session kept and not open once while there is room, and no open one,
 * newest first, at most the number asked, the days in order with no heading twice; a session put
 * away leaves the open ones and, once written, is listed with its title, while one at work or the
 * last one stays.
 */
class HistoryLawsTest {

  private static final ZoneId UTC = ZoneOffset.UTC;

  @Provide
  Arbitrary<Folder> folders() {
    return new ProjectSessionsLawsTest().folders();
  }

  private static List<ProjectSessions.Entry> flat(List<History.Day> days) {
    var out = new ArrayList<ProjectSessions.Entry>();
    days.forEach(d -> out.addAll(d.entries()));
    return out;
  }

  /** Law: the kept sessions not open are listed, newest first, each once, at most the number. */
  @Property
  void theKeptSessionsNotOpenAreListedNewestFirstOnceAndNoMore(
      @ForAll("folders") Folder f, @ForAll @IntRange(min = 0, max = 50) int limit) {
    var a = ProjectSessionsLawsTest.agent(f);
    var listed = flat(History.earlier(a, UTC, limit));
    var expected =
        ProjectSessions.latest(a, Integer.MAX_VALUE).entries().stream()
            .filter(e -> !e.live())
            .limit(limit)
            .toList();
    assertThat(listed).isEqualTo(expected);
    assertThat(listed).allMatch(e -> !e.live());
    assertThat(listed.stream().map(ProjectSessions.Entry::id).toList()).doesNotHaveDuplicates();
  }

  /** Law: no day is empty, and no heading comes twice. */
  @Property
  void theDaysAreNeverEmptyAndNoHeadingComesTwice(@ForAll("folders") Folder f) {
    var days = History.earlier(ProjectSessionsLawsTest.agent(f), UTC, History.SHOWN);
    var seen = new HashSet<String>();
    for (var d : days) {
      assertThat(d.entries()).isNotEmpty();
      assertThat(seen.add(d.heading())).isTrue();
    }
  }

  /** Law: a time on the clock's own day is under Today, the day before under Yesterday. */
  @Property
  void theClocksOwnDayIsTodayAndTheOneBeforeYesterday(
      @ForAll @IntRange(min = 0, max = 86_399) int second) {
    long midnight = 1_764_720_000_000L;
    long now = midnight + 86_399_000L;
    assertThat(History.day(now, midnight + second * 1000L, UTC)).isEqualTo("Today");
    assertThat(History.day(now, midnight - 1 - second * 1000L, UTC)).isEqualTo("Yesterday");
    assertThat(History.day(now, 0, UTC)).isEqualTo("Earlier");
  }

  /**
   * Law: a session put away leaves the open ones; once written it is listed with its title, and one
   * never written is not.
   */
  @Property
  void aSessionPutAwayLeavesTheOpenOnesAndIsListedOnceWritten(
      @ForAll("folders") Folder f, @ForAll boolean written) {
    var a = ProjectSessionsLawsTest.agent(f).start();
    var id = a.session().id();
    a = a.with(a.session().titled("Put away"));
    if (written) {
      a = a.library(a.library().written(id, ProjectSessionsLawsTest.NOW));
    }
    var after = AgentRules.putAway(a, id, "/p");
    assertThat(after.find(id)).isEmpty();
    assertThat(after.sessions()).hasSize(a.sessions().size() - 1);
    var listed = flat(History.earlier(after, UTC, Integer.MAX_VALUE));
    var mine = listed.stream().filter(e -> e.id().equals(id)).toList();
    if (written) {
      assertThat(mine)
          .singleElement()
          .extracting(ProjectSessions.Entry::title)
          .isEqualTo("Put away");
    } else {
      assertThat(mine).isEmpty();
    }
  }

  /** Law: the last session, or one not open, is never put away. */
  @Property
  void theLastSessionOrOneNotOpenStays(@ForAll("folders") Folder f) {
    var a = ProjectSessionsLawsTest.agent(f);
    assertThat(AgentRules.putAway(a, "not-open", "/p")).isSameAs(a);
    var one = Agent.starting("", Session.Mode.ASK);
    assertThat(AgentRules.putAway(one, one.session().id(), "/p")).isSameAs(one);
  }

  @Example
  void aSessionAtWorkStays() {
    var a = Agent.starting("", Session.Mode.ASK).start();
    var id = a.session().id();
    a = a.with(a.session().ask("Look"));
    assertThat(a.session().busy()).isTrue();
    assertThat(AgentRules.putAway(a, id, "/p")).isSameAs(a);
  }
}
