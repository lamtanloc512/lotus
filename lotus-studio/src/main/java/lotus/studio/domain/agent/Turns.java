package lotus.studio.domain.agent;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.StringJoiner;
import lotus.agent.Session;

/**
 * A conversation's turns: a request and all that follows it up to the next request. What a turn's
 * head and end say, and the line under the composer. Pure functions on values.
 *
 * <p>Laws ({@code TurnsLawsTest}): every item's turn begins at a request, or at the first item when
 * none comes before it; a part ends a turn exactly when the item after it is a request, or it is
 * the last and the session is idle; {@link #answer} holds every reply of the turn, in order.
 */
public final class Turns {

  private Turns() {}

  /**
   * Where the turn that item {@code index} of {@code items} is in begins: the request at or before
   * it, or the first item when there is none.
   */
  public static int start(List<Session.Item> items, int index) {
    int first = index;
    while (first > 0 && !(items.get(first) instanceof Session.User)) {
      first--;
    }
    return first;
  }

  /**
   * Whether the turn of {@code s} that holds item {@code last} ends with it: the next item is a
   * request, or it is the last and the session is idle.
   */
  public static boolean ends(Session s, int last) {
    var items = s.items();
    return last == items.size() - 1 ? !s.busy() : items.get(last + 1) instanceof Session.User;
  }

  /** Whether the request at {@code index} of {@code items} has a later request after it. */
  public static boolean newest(List<Session.Item> items, int index) {
    for (int i = index + 1; i < items.size(); i++) {
      if (items.get(i) instanceof Session.User) {
        return false;
      }
    }
    return true;
  }

  /**
   * Whether the turn that item {@code index} of {@code s} is in has been closed in {@code a}, its
   * process folded away ({@link Agent#turn}).
   */
  public static boolean folded(Agent a, Session s, int index) {
    var items = s.items();
    for (int i = index; i >= 0; i--) {
      if (items.get(i) instanceof Session.User) {
        return !a.open(Agent.turn(s.id(), i), true);
      }
    }
    return false;
  }

  /**
   * What a turn's head says: {@code Working…} while the agent works on it, then {@code Completed in
   * 12s} when how long it took is known ({@link #clock}), else {@code Completed}.
   */
  public static String label(boolean working, Optional<Integer> took) {
    return working ? "Working…" : took.map(n -> "Completed in " + clock(n)).orElse("Completed");
  }

  /** {@code seconds} as a clock: {@code 9s}, {@code 1m 05s}, {@code 1h 02m}. */
  public static String clock(int seconds) {
    if (seconds < 60) {
      return seconds + "s";
    }
    if (seconds < 3600) {
      return seconds / 60 + "m " + String.format(Locale.ROOT, "%02ds", seconds % 60);
    }
    return seconds / 3600 + "h " + String.format(Locale.ROOT, "%02dm", seconds / 60 % 60);
  }

  /** What the agent answered in the turn from item {@code first} to {@code last}: its replies. */
  public static String answer(List<Session.Item> items, int first, int last) {
    var answer = new StringBuilder();
    for (int i = first; i <= last; i++) {
      if (items.get(i) instanceof Session.Reply(var _, var text)) {
        answer.append(answer.isEmpty() ? "" : "\n\n").append(text.strip());
      }
    }
    return answer.toString();
  }

  /**
   * The line under the composer: session {@code s}'s turns, the tokens in its context and the part
   * of them served from the cache; empty before the first request.
   */
  public static String stats(Session s) {
    int turns = 0;
    for (var item : s.items()) {
      if (item instanceof Session.User) {
        turns++;
      }
    }
    if (turns == 0) {
      return "";
    }
    var u = s.usage();
    var line = new StringJoiner(" · ");
    line.add(turns == 1 ? "1 turn" : turns + " turns");
    if (u.context() > 0) {
      line.add(ContextUse.tokens(u.context()) + " tok");
      line.add("Cache hit " + Math.round(100.0 * u.cached() / u.context()) + "%");
    }
    return line.toString();
  }

  /**
   * The files the turn from item {@code first} to {@code last} of {@code s} changed that the
   * session still holds a change of, in the order first changed.
   */
  public static List<String> changed(Session s, int first, int last) {
    var out = new LinkedHashSet<String>();
    for (int i = Math.max(0, first); i <= last && i < s.items().size(); i++) {
      if (s.items().get(i) instanceof Session.Checkpoint c && s.changes().containsKey(c.path())) {
        out.add(c.path());
      }
    }
    return List.copyOf(out);
  }

  /**
   * What a working session is doing now, from its transcript: the tool it runs, else thinking,
   * writing the answer, waiting for its sub-agents or for the model.
   */
  public static String doing(Session s) {
    var items = s.items();
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.User) {
        break;
      }
      if (items.get(i) instanceof Session.Tool tool && tool.state() == Session.ToolState.RUNNING) {
        return Calls.running(tool);
      }
    }
    for (int i = items.size() - 1; i >= 0; i--) {
      switch (items.get(i)) {
        case Session.Checkpoint _, Session.Call _, Session.Plan _, Session.Steer _ -> {}
        case Session.Thought _ -> {
          return "Thinking";
        }
        case Session.SubAgent _ -> {
          long n = s.agents().stream().filter(a -> a.state() == Session.AgentState.RUNNING).count();
          return n == 0
              ? "Waiting for the model"
              : n == 1 ? "Waiting for 1 subagent" : "Waiting for " + n + " subagents";
        }
        case Session.Reply _ -> {
          return "Writing the answer";
        }
        default -> {
          return "Waiting for the model";
        }
      }
    }
    return "Waiting for the model";
  }
}
