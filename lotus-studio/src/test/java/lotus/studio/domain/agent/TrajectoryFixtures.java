package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Tuple;

/**
 * Sessions for the Trajectory and Statistics tabs: arbitrary transcripts for the laws, a realistic
 * run for the views and the shots, a long one, and an orchestrator's run with four sub-agents for
 * the header.
 */
public final class TrajectoryFixtures {

  private TrajectoryFixtures() {}

  public static final List<String> TOOLS =
      List.of(
          "execute", "read_file", "edit_file", "grep_files", "web_fetch", "general › read_file");

  public static Arbitrary<Session.Tool> tools() {
    return Combinators.combine(
            Arbitraries.integers().between(1, 40),
            Arbitraries.of(TOOLS),
            Arbitraries.of(Session.ToolState.values()),
            Arbitraries.strings().alpha().ofMaxLength(6))
        .as((call, name, state, out) ->
            new Session.Tool("c" + call, name, "{\"command\":\"x" + call + "\"}", "", state, out));
  }

  /** An item that is not a sub-agent. */
  public static Arbitrary<Session.Item> plain() {
    var text = Arbitraries.strings().alpha().ofMaxLength(5);
    return Arbitraries.oneOf(
        tools().map(t -> (Session.Item) t),
        tools().map(t -> (Session.Item) t),
        text.map(t -> (Session.Item) new Session.User(t)),
        text.map(t -> (Session.Item) new Session.Steer("s" + t, t, true)),
        text.map(t -> (Session.Item) new Session.Reply("b", t)),
        text.map(t -> (Session.Item) new Session.Reply("b", t)),
        text.map(t -> (Session.Item) new Session.Thought("t", t)),
        text.map(t -> (Session.Item) new Session.Notice(t, false)),
        text.map(t -> (Session.Item) new Session.Summary(t)),
        Arbitraries.just((Session.Item) new Session.Plan(List.of())),
        text.map(t -> (Session.Item) new Session.Checkpoint(t, "")));
  }

  /** Any item, a sub-agent holding a few items of its own among them. */
  public static Arbitrary<Session.Item> items() {
    var agent =
        Combinators.combine(
                plain().list().ofMaxSize(4),
                Arbitraries.of(Session.AgentState.values()),
                Arbitraries.integers().between(0, 90))
            .as((inner, state, seconds) -> {
              var s = Session.start("sub", Session.Mode.AUTO);
              s = new Session(s.id(), "", inner, s.phase(), "", s.changes(), s.mode(), s.usage());
              return (Session.Item)
                  new Session.SubAgent("a1", "reviewer", "general", "check", "", state, seconds, s);
            });
    return Arbitraries.frequencyOf(Tuple.of(9, plain()), Tuple.of(1, agent));
  }

  public static Arbitrary<List<Session.Item>> transcripts() {
    return items().list().ofMaxSize(40);
  }

  /** A model call's figures, some not reported, its times within a few seconds of {@link #T0}. */
  public static Arbitrary<Session.Item> calls() {
    var tokens = Arbitraries.integers().between(-1, 60_000);
    var at = Arbitraries.longs().between(-1, 9_000).map(ms -> ms < 0 ? 0 : T0 + ms);
    return Combinators.combine(Arbitraries.of("m1", "m2", ""), tokens, tokens, tokens, at, at, at)
        .as((id, context, cached, output, began, first, last) ->
            new Session.Call(new AgentEvent.Call(id, context, cached, output, began, first, last)));
  }

  /**
   * A session as a backend that reports times makes one: any items with model calls among them,
   * each item begun after the one before (some with no time), a call's result some time after it.
   */
  public static Arbitrary<Session> timedSessions() {
    var item = Arbitraries.frequencyOf(Tuple.of(5, items()), Tuple.of(1, calls()));
    return Combinators.combine(
            item.list().ofMaxSize(40),
            Arbitraries.longs().between(-400, 3_000).list().ofSize(80),
            Arbitraries.of(true, false))
        .as((items, gaps, busy) -> {
          var times = new ArrayList<Session.Stamp>(items.size());
          long now = T0;
          for (int i = 0; i < items.size(); i++) {
            long gap = gaps.get(2 * i);
            long took = gaps.get(2 * i + 1);
            if (gap < 0) {
              times.add(Session.Stamp.NONE);
              continue;
            }
            now += gap;
            boolean ends = items.get(i) instanceof Session.Tool && took >= 0;
            times.add(new Session.Stamp(now, ends ? now + took : 0));
          }
          var s = session(items, busy, 9_000, 4_000);
          return new Session(
              s.id(),
              s.title(),
              s.items(),
              s.phase(),
              s.reply(),
              s.changes(),
              s.mode(),
              s.usage(),
              s.backend(),
              times);
        });
  }

  /** A session of {@code items}, idle or busy, with a last call's counts. */
  public static Session session(List<Session.Item> items, boolean busy, int context, int cached) {
    var s = Session.start("s1", Session.Mode.AUTO);
    return new Session(
        s.id(),
        "t",
        items,
        busy ? Session.Phase.RUNNING : Session.Phase.IDLE,
        "",
        s.changes(),
        s.mode(),
        new Session.Usage(context, cached, 0, 200_000));
  }

  /** {@code s} after {@code events}. */
  public static Session apply(Session s, AgentEvent... events) {
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  /** {@code s} after {@code events}, each received at {@code at} when {@code timed}. */
  private static Session at(Session s, boolean timed, long at, AgentEvent... events) {
    for (var e : events) {
      s = Session.apply(s, e, timed ? at : 0);
    }
    return s;
  }

  /**
   * A run as a user would have one: six turns of reading, editing and running tests, a command that
   * failed, a sub-agent that reviewed the change, and the last call's counts. Nothing timed: a
   * session as saved before format 9.
   */
  public static Session realistic() {
    return realistic(false);
  }

  /**
   * {@link #realistic()} as a backend that reports its calls tells it (ADR 0125): each event
   * received at its time, the request sent at its own, and each model call with its tokens, its
   * start, its first token and its last; the fourth turn's second call missed the cache.
   */
  public static Session timed() {
    return realistic(true);
  }

  /** When the timed run starts: 2026-12-11 09:00 UTC. */
  public static final long T0 = 1_796_979_600_000L;

  private static Session realistic(boolean timed) {
    var s = Session.start("realistic", Session.Mode.AUTO);
    int call = 0;
    long now = T0;
    int context = 18_400;
    String[] requests = {
      "Add a placeholder engine that fills DOCX templates from JSON",
      "Read the paragraphs of a .docx and keep the runs' formatting",
      "Make find and replace work across runs",
      "Register the tools and rebuild the bundle",
      "continue",
      "Spawn one sub-agent to check it, and build again"
    };
    for (int turn = 0; turn < requests.length; turn++) {
      s = s.ask(requests[turn]).sent(timed ? now : 0);
      int steps = 2 + turn % 3 + (turn == 4 ? 6 : 0);
      for (int step = 0; step < steps; step++) {
        long began = now;
        long first = began + 650 + (turn * 7 + step * 13) % 9 * 110;
        long last = first + 1_400 + (turn * 5 + step * 11) % 7 * 420;
        int wrote = 180 + (turn * 31 + step * 17) % 9 * 70;
        context += 1_100 + (step * 37) % 5 * 260;
        boolean miss = turn == 3 && step == 1;
        s =
            at(
                s,
                timed,
                first,
                new AgentEvent.Thinking(
                    "t" + turn + step, "Look at what the last command printed before going on."));
        s =
            at(
                s,
                timed,
                first + 240,
                new AgentEvent.Text(
                    "b" + turn + step,
                    step == 0
                        ? "I'll start by reading the engine and its tests."
                        : "The build is green so far; next I run the whole suite."));
        if (timed) {
          s =
              Session.apply(
                  s,
                  new AgentEvent.Call(
                      "msg_" + turn + "_" + step,
                      context,
                      miss ? 2_048 : context - 1_300,
                      wrote,
                      began,
                      first,
                      last),
                  last);
        }
        now = last;
        int calls = 1 + (turn + step) % 3;
        for (int c = 0; c < calls; c++) {
          call++;
          var id = "c" + call;
          String name;
          String input;
          String output;
          switch ((turn + step + c) % 5) {
            case 0 -> {
              name = "execute";
              input = "{\"command\":\"cd /work/vanban && npm test -- --run\"}";
              output = "Test Files  8 passed (8)\nTests  66 passed (66)";
            }
            case 1 -> {
              name = "read_file";
              input = "{\"path\":\"src/engine/TextEdit.ts\"}";
              output = "export function paragraph(doc: Doc, at: number) {\n".repeat(40);
            }
            case 2 -> {
              name = "edit_file";
              input = "{\"path\":\"src/engine/TextEdit.ts\",\"old\":\"run\",\"new\":\"runs\"}";
              output = "Edited src/engine/TextEdit.ts";
            }
            case 3 -> {
              name = "grep_files";
              input = "{\"pattern\":\"replaceAcrossRuns\"}";
              output = "src/engine/TextEdit.ts:42: export function replaceAcrossRuns(";
            }
            default -> {
              name = "execute";
              input = "{\"command\":\"npm run build:bundle\"}";
              output = "gen-tool-catalog: wrote docs/tool-catalog.md. exit=0";
            }
          }
          boolean fails = turn == 2 && step == 1 && c == 0;
          long ran =
              switch (name) {
                case "execute" -> 2_600 + (call * 53) % 7 * 900;
                case "read_file" -> 40 + (call * 17) % 5 * 30;
                case "edit_file" -> 25;
                default -> 140;
              };
          s = at(s, timed, now, new AgentEvent.ToolCall(id, name, input, ""));
          now += ran;
          s =
              at(
                  s,
                  timed,
                  now,
                  new AgentEvent.ToolResult(
                      id,
                      fails ? "error TS2345: Argument of type 'Run' is not assignable" : output,
                      fails ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE));
        }
      }
      if (turn == requests.length - 1) {
        s =
            at(
                s,
                timed,
                now,
                new AgentEvent.SubAgent(
                    "rev",
                    "vanban-reviewer",
                    "general",
                    "Review and rebuild vanban edit",
                    "",
                    Session.AgentState.RUNNING,
                    ""),
                new AgentEvent.Within("rev", new AgentEvent.Text("r1", "Reading the engine.")),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolCall("r2", "read_file", "{\"path\":\"src/engine.ts\"}", "")),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolResult(
                        "r2", "export const engine = 1", AgentEvent.Outcome.DONE)),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolCall("r3", "execute", "{\"command\":\"npm test\"}", "")),
                new AgentEvent.Within(
                    "rev", new AgentEvent.ToolResult("r3", "66 passed", AgentEvent.Outcome.DONE)),
                new AgentEvent.Within(
                    "rev", new AgentEvent.Text("r4", "Both checks pass; nothing to change.")));
        for (int tick = 0; tick < 25; tick++) {
          s = s.tick();
        }
        now += 25_000;
        s = at(s, timed, now, AgentEvent.SubAgent.state("rev", Session.AgentState.DONE));
        long first = now + 900;
        s =
            at(
                s,
                timed,
                first,
                new AgentEvent.Text(
                    "end",
                    "A sub-agent (vanban-reviewer) reviewed the engine and rebuilt it; all 66 tests"
                        + " pass."));
        if (timed) {
          context += 2_400;
          s =
              Session.apply(
                  s,
                  new AgentEvent.Call(
                      "msg_end", context, context - 1_100, 160, now, first, first + 1_700),
                  first + 1_700);
        }
        now = first + 1_700;
      }
      now += 400;
      s =
          at(
              s,
              timed,
              now,
              new AgentEvent.Usage(209_400 + turn * 900, 200_000 + turn * 500, 3_200, 400_000),
              new AgentEvent.Finished("", false));
      now += 95_000; // the user reads and writes the next request
    }
    return s;
  }

  /** {@code s} under the id {@code id}. */
  public static Session withId(Session s, String id) {
    return new Session(
        id,
        s.title(),
        s.items(),
        s.phase(),
        s.reply(),
        s.changes(),
        s.mode(),
        s.usage(),
        s.backend(),
        s.times());
  }

  private static AgentEvent in(String agent, AgentEvent e) {
    return new AgentEvent.Within(agent, e);
  }

  /**
   * What an orchestrator reports while it hands a change to four sub-agents: Ada (done), Bo (asking
   * before it runs the tests), Cy (at work) and Dee (failed), as the events of one run of session
   * {@code session}.
   */
  public static List<AgentEvent> orchestrating(String session) {
    return List.of(
        new AgentEvent.Thinking(
            "t1",
            "Four pieces that do not touch each other: the client, the checkout flow, the tests"
                + " and a review. Each can go to a helper while I keep the plan."),
        new AgentEvent.Todos(
            List.of(
                new Todo("Map every call to the old payments client", Todo.State.DONE),
                new Todo("Port PaymentsClient to the v2 API", Todo.State.ACTIVE),
                new Todo("Update Checkout to the new client", Todo.State.ACTIVE),
                new Todo("Cover refunds and retries with tests", Todo.State.ACTIVE),
                new Todo("Review the change as a whole", Todo.State.PENDING))),
        new AgentEvent.SubAgent(
            "a1",
            "Ada",
            "explorer",
            "Find every call to PaymentsClient v1",
            "claude-haiku",
            Session.AgentState.RUNNING,
            ""),
        new AgentEvent.SubAgent(
            "a2",
            "Bo",
            "worker",
            "Port PaymentsClient to the v2 API\n"
                + "Keep the old method names; map the new error codes",
            "claude-sonnet",
            Session.AgentState.RUNNING,
            ""),
        new AgentEvent.SubAgent(
            "a3",
            "Cy",
            "tester",
            "Write tests for refunds and retries",
            "claude-sonnet",
            Session.AgentState.RUNNING,
            ""),
        new AgentEvent.SubAgent(
            "a4",
            "Dee",
            "worker",
            "Update Checkout to the new client",
            "claude-sonnet",
            Session.AgentState.RUNNING,
            ""),
        in("a1", new AgentEvent.ToolCall("x1", "grep", "{\"pattern\":\"PaymentsClient\"}", "")),
        in("a1", new AgentEvent.ToolResult("x1", "7 matches in 4 files", AgentEvent.Outcome.DONE)),
        in(
            "a1",
            new AgentEvent.Text("r1", "Seven calls in four files; Checkout holds five of them.")),
        AgentEvent.SubAgent.state("a1", Session.AgentState.DONE),
        in(
            "a2",
            new AgentEvent.Thinking(
                "b0",
                "v2 returns a Result body instead of throwing; the "
                    + "old names can wrap it so callers stay as they are.")),
        in(
            "a2",
            new AgentEvent.ToolCall(
                "b1",
                "read_file",
                "{\"path\":\"src/main/java/acme/pay/PaymentsClient.java\"}",
                "src/main/java/acme/pay/PaymentsClient.java")),
        in(
            "a2",
            new AgentEvent.ToolResult(
                "b1", "public final class PaymentsClient { ... }", AgentEvent.Outcome.DONE)),
        in(
            "a2",
            new AgentEvent.Text(
                "b2", "Ported `charge` and `refund`; mapping the v2 error codes now.")),
        in(
            "a2",
            new AgentEvent.ToolCall(
                "b3", "execute", "{\"command\":\"mvn -q -pl payments test\"}", "")),
        in(
            "a3",
            new AgentEvent.Thinking(
                "c0", "Refunds can be partial; a retry must never refund twice.")),
        in(
            "a3",
            new AgentEvent.ToolCall(
                "c1",
                "write_file",
                "{\"path\":\"src/test/java/acme/pay/RefundProperties.java\"}",
                "src/test/java/acme/pay/RefundProperties.java")),
        in(
            "a4",
            new AgentEvent.ToolCall(
                "d1", "execute", "{\"command\":\"mvn -q -pl checkout compile\"}", "")),
        in(
            "a4",
            new AgentEvent.ToolResult(
                "d1",
                "Checkout.java:42: cannot find symbol: method charge(Cart)",
                AgentEvent.Outcome.FAILED)),
        new AgentEvent.SubAgent(
            "a4",
            "",
            "",
            "",
            "",
            Session.AgentState.FAILED,
            "Checkout needs the ported client first"),
        new AgentEvent.Usage(84_200, 60_000, 5_100, 200_000),
        new AgentEvent.Approval(session, List.of("b3")));
  }
}
