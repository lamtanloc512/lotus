package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;

/**
 * The sessions with the coding agent: the transcripts, the one shown, what is typed in each, and
 * the model the next request runs on. Value type; every change is pure.
 *
 * <p>Laws ({@code AgentLawsTest}): at least one session, so there is always something to type in;
 * the shown session is always one of them; a draft belongs to a session and survives selecting
 * another; selecting one toasts none; closing the last one changes nothing.
 *
 * @param sessions the sessions, oldest first
 * @param current the one shown, an index into {@link #sessions}
 * @param drafts what is typed in each session, by its id, without the empty ones
 * @param mode the mode the next request runs in
 * @param model the model the next request runs on, as the settings name it
 * @param effort how hard that model is asked to think
 * @param ready whether a model was found to run at all
 * @param made how many sessions were ever made, which names the next one
 * @param beside whether the Editor view shows the sessions in its right-hand panel
 * @param cards what the user picked so far on each question the agent asks, by the asking call
 */
public record Agent(
    List<Session> sessions,
    int current,
    Map<String, String> drafts,
    Session.Mode mode,
    String model,
    AgentSettings.Effort effort,
    boolean ready,
    int made,
    boolean beside,
    Map<String, QuestionCard> cards) {

  public Agent {
    Objects.requireNonNull(sessions, "sessions");
    Objects.requireNonNull(drafts, "drafts");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(effort, "effort");
    Objects.requireNonNull(cards, "cards");
    if (sessions.isEmpty()) {
      throw new IllegalArgumentException("the agent keeps at least one session");
    }
    sessions = List.copyOf(sessions);
    drafts = Map.copyOf(drafts);
    cards = Map.copyOf(cards);
    current = Math.clamp(current, 0, sessions.size() - 1);
  }

  /** One session, {@code model} chosen, nothing typed yet. */
  public static Agent starting(String model, Session.Mode mode) {
    return new Agent(
        List.of(Session.start("s1", mode)),
        0,
        Map.of(),
        mode,
        model,
        AgentSettings.Effort.MEDIUM,
        false,
        2,
        false,
        Map.of());
  }

  /** The session shown. */
  public Session session() {
    return sessions.get(current);
  }

  /** What is typed in the session shown. */
  public String draft() {
    return drafts.getOrDefault(session().id(), "");
  }

  /** What is typed in session {@code id}. */
  public String draft(String id) {
    return drafts.getOrDefault(id, "");
  }

  /** The session with {@code id}, or empty when no session has it. */
  public Optional<Session> find(String id) {
    int i = indexOf(id);
    return i < 0 ? Optional.empty() : Optional.of(sessions.get(i));
  }

  /** Whether any session is working, so the agent is busy. */
  public boolean busy() {
    return sessions.stream().anyMatch(Session::busy);
  }

  /** With a new session after the others, shown. */
  public Agent start() {
    var id = "s" + made;
    var list = new ArrayList<>(sessions);
    list.add(Session.start(id, mode));
    return new Agent(
        list, list.size() - 1, drafts, mode, model, effort, ready, made + 1, beside, cards);
  }

  /** Showing session {@code id}; as is when no session has it. */
  public Agent select(String id) {
    for (int i = 0; i < sessions.size(); i++) {
      if (sessions.get(i).id().equals(id)) {
        return i == current ? this : withCurrent(i);
      }
    }
    return this;
  }

  /** Without session {@code id}; the last session is never closed. */
  public Agent close(String id) {
    int index = indexOf(id);
    if (index < 0 || sessions.size() == 1) {
      return this;
    }
    var list = new ArrayList<>(sessions);
    list.remove(index);
    var map = new HashMap<>(drafts);
    map.remove(id);
    int now = index < current ? current - 1 : Math.min(current, list.size() - 1);
    return new Agent(list, now, map, mode, model, effort, ready, made, beside, cards);
  }

  /** {@code text} typed in the session shown. */
  public Agent typed(String text) {
    return typed(session().id(), text);
  }

  /** {@code text} typed in session {@code id}; the other sessions' drafts are kept. */
  public Agent typed(String id, String text) {
    if (text.equals(draft(id))) {
      return this;
    }
    var map = new HashMap<>(drafts);
    if (text.isEmpty()) {
      map.remove(id);
    } else {
      map.put(id, text);
    }
    return new Agent(sessions, current, map, mode, model, effort, ready, made, beside, cards);
  }

  /** The next request runs in {@code m}, and the session shown says so too. */
  public Agent mode(Session.Mode m) {
    if (m == mode) {
      return this;
    }
    return new Agent(
        replace(session().mode(m)), current, drafts, m, model, effort, ready, made, beside, cards);
  }

  /** The next request runs on {@code m}, thinking at {@code e}. */
  public Agent model(String m, AgentSettings.Effort e) {
    if (m.equals(model) && e == effort) {
      return this;
    }
    return new Agent(sessions, current, drafts, mode, m, e, ready, made, beside, cards);
  }

  /** {@code s} in place of the session with its id; as is when no session has it. */
  public Agent with(Session s) {
    var list = replace(s);
    return list == sessions
        ? this
        : new Agent(list, current, drafts, mode, model, effort, ready, made, beside, cards);
  }

  /** Whether a model is ready to run a request at all. */
  public Agent ready(boolean r) {
    return r == ready
        ? this
        : new Agent(sessions, current, drafts, mode, model, effort, r, made, beside, cards);
  }

  /** Whether the Editor view shows the sessions beside the code. */
  public Agent beside(boolean shown) {
    return shown == beside
        ? this
        : new Agent(sessions, current, drafts, mode, model, effort, ready, made, shown, cards);
  }

  /** What the user picked so far on the question call {@code call}. */
  public QuestionCard card(String call) {
    return cards.getOrDefault(call, QuestionCard.NONE);
  }

  /** {@code card} as what the user picked on the question call {@code call}. */
  public Agent card(String call, QuestionCard card) {
    if (card.equals(card(call))) {
      return this;
    }
    var map = new HashMap<>(cards);
    if (card.equals(QuestionCard.NONE)) {
      map.remove(call);
    } else {
      map.put(call, card);
    }
    return new Agent(sessions, current, drafts, mode, model, effort, ready, made, beside, map);
  }

  private Agent withCurrent(int i) {
    return new Agent(sessions, i, drafts, mode, model, effort, ready, made, beside, cards);
  }

  /** Where session {@code id} is, or -1 when no session has it. */
  private int indexOf(String id) {
    for (int i = 0; i < sessions.size(); i++) {
      if (sessions.get(i).id().equals(id)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * The sessions with {@code s} in place of the one with its id, or themselves when none has it.
   */
  private List<Session> replace(Session s) {
    for (int i = 0; i < sessions.size(); i++) {
      if (sessions.get(i).id().equals(s.id())) {
        if (sessions.get(i).equals(s)) {
          return sessions;
        }
        var list = new ArrayList<>(sessions);
        list.set(i, s);
        return list;
      }
    }
    return sessions;
  }
}
