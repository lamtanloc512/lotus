package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Format 9 (ADR 0125): times and model calls written into the existing lines and blocks, files of
 * format 8 still read, and a block as large as what changed.
 */
class SessionCodecTimesLawsTest {

  @Provide
  Arbitrary<Session.Item> item() {
    var t = Arbitraries.strings().alpha().ofMaxLength(6);
    return Arbitraries.oneOf(
        t.map(Session.User::new),
        Combinators.combine(t, t).as(Session.Reply::new),
        Combinators.combine(t, t).as(Session.Thought::new),
        Combinators.combine(t, t, t, t, Arbitraries.of(Session.ToolState.DONE), t)
            .as(Session.Tool::new),
        Combinators.combine(t, Arbitraries.of(true, false)).as(Session.Notice::new),
        Combinators.combine(t, t).as(Session.Checkpoint::new));
  }

  @Provide
  Arbitrary<Session> timed() {
    return item()
        .list()
        .ofMaxSize(12)
        .flatMap(items ->
            SessionCodecLawsTest.stamps(items.size())
                .map(times ->
                    new Session(
                        "s",
                        "title",
                        items,
                        Session.Phase.IDLE,
                        "",
                        Map.of(),
                        Session.Mode.ASK,
                        Session.Usage.NONE,
                        Session.Backend.NONE,
                        times)));
  }

  /** Each item's time is read back as it was written. */
  @Property
  void timesRoundTrip(@ForAll("timed") Session s) {
    var back = SessionCodec.decode(SessionCodec.encode(new SavedSession(s, "/p", 7)));
    assertThat(back).isEqualTo(Result.ok(new SavedSession(s, "/p", 7)));
    assertThat(((Result.Ok<SavedSession>) back).value().session().times()).isEqualTo(s.times());
  }

  /**
   * A file of format 8 (no {@code at} lines, no calls) reads as the same session with no time
   * recorded for any item.
   */
  @Property
  void aFormat8FileReadsWithNoTimes(@ForAll("timed") Session s) {
    var text = SessionCodec.encode(new SavedSession(s, "/p", 7));
    var old = new StringBuilder();
    for (var line : text.split("\n", -1)) {
      if (line.startsWith("at\t")) {
        continue;
      }
      old.append(line.equals("lotus-session\t9") ? "lotus-session\t8" : line).append('\n');
    }
    old.setLength(old.length() - 1);
    var untimed =
        new Session(
            s.id(),
            s.title(),
            s.items(),
            s.phase(),
            s.reply(),
            s.changes(),
            s.mode(),
            s.usage(),
            s.backend());
    assertThat(SessionCodec.decode(old.toString()))
        .isEqualTo(Result.ok(new SavedSession(untimed, "/p", 7)));
  }

  /** A real format 8 file, as Lotuspad wrote it before times, reads with every stamp empty. */
  @Example
  void aWrittenFormat8FileReads() {
    var text =
        String.join(
            "\n",
            "lotus-session\t8",
            "id\ts",
            "title\tFix it",
            "root\t/p",
            "saved\t5",
            "phase\tIDLE",
            "reply\t",
            "mode\tASK",
            "backend\t\t",
            "usage\t10\t5\t3\t0\t0.0",
            "items\t2",
            "changes\t0",
            "item\tuser\tFix it",
            "item\treply\tb\tDone.",
            "end\t5\tFix it\t2\t0",
            "");
    var s = ((Result.Ok<SavedSession>) SessionCodec.decode(text)).value().session();
    assertThat(s.items()).containsExactly(new Session.User("Fix it"), new Session.Reply("b", "Done."));
    assertThat(s.times()).containsExactly(Session.Stamp.NONE, Session.Stamp.NONE);
  }

  /** A call item in a file older than format 9 is an error, as any unknown item. */
  @Example
  void aCallBeforeFormat9IsUnknown() {
    var text =
        String.join(
            "\n",
            "lotus-session\t8",
            "id\ts",
            "title\tt",
            "root\t/p",
            "saved\t5",
            "phase\tIDLE",
            "reply\t",
            "mode\tASK",
            "backend\t\t",
            "usage\t0\t0\t0\t0\t0.0",
            "items\t1",
            "changes\t0",
            "item\tcall\tm\t1\t1\t1\t0\t0\t0",
            "end\t5\tt\t1\t0",
            "");
    assertThat(SessionCodec.decode(text)).isInstanceOf(Result.Err.class);
  }

  /**
   * Appending one streamed piece writes a block of the same size however long the session is: the
   * changed item and its time, never the items before it.
   */
  @Property(tries = 30)
  void aBlockIsAsLargeAsTheChange(@ForAll @IntRange(min = 1, max = 2_000) int n) {
    var items = new ArrayList<Session.Item>();
    var times = new ArrayList<Session.Stamp>();
    for (int i = 0; i < n; i++) {
      items.add(new Session.Reply("b" + i, "word " + i));
      times.add(new Session.Stamp(1_700_000_000_000L + i, 0));
    }
    var s =
        new Session(
            "s",
            "t",
            items,
            Session.Phase.RUNNING,
            "",
            Map.of(),
            Session.Mode.ASK,
            Session.Usage.NONE,
            Session.Backend.NONE,
            times);
    var first = SessionCodec.write(new SavedSession(s, "/p", 1));
    var next = Session.apply(s, new AgentEvent.Text("b" + (n - 1), " more"), 1_800_000_000_000L);
    var block = SessionCodec.append(first.written(), new SavedSession(next, "/p", 2)).text();
    assertThat(block.lines().toList())
        .hasSize(5)
        .satisfies(l -> assertThat(l.get(2)).startsWith("at\t"))
        .satisfies(l -> assertThat(l.get(3)).startsWith("item\treply"));
    var added = Session.apply(next, new AgentEvent.Call("m", 9, 8, 7, 1, 2, 3), 1_900_000_000_000L);
    var again =
        SessionCodec.append(
                SessionCodec.append(first.written(), new SavedSession(next, "/p", 2)).written(),
                new SavedSession(added, "/p", 3))
            .text();
    assertThat(again.lines().toList()).hasSize(5);
    assertThat(
            SessionCodec.decode(
                first.text()
                    + block
                    + again))
        .isEqualTo(SessionCodec.decode(SessionCodec.encode(new SavedSession(added, "/p", 3))));
  }

  /** A call keeps every figure, the ones not reported as such. */
  @Example
  void aCallRoundTrips() {
    var call = new Session.Call(new AgentEvent.Call("msg_1", 12_000, -1, 300, 0, 1_700, 1_900));
    var s =
        new Session(
            "s",
            "t",
            List.of(new Session.User("go"), call),
            Session.Phase.IDLE,
            "",
            Map.of(),
            Session.Mode.ASK,
            Session.Usage.NONE,
            Session.Backend.NONE,
            List.of(new Session.Stamp(1_000, 0), new Session.Stamp(1_950, 0)));
    var saved = new SavedSession(s, "/p", 3);
    assertThat(SessionCodec.decode(SessionCodec.encode(saved))).isEqualTo(Result.ok(saved));
  }
}
