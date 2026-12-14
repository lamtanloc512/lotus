package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.window.Sidebars;

/**
 * The sessions with the coding agent: the transcripts, the one shown, what is typed in each, and
 * the model the next request runs on. Value type; every change is pure.
 *
 * <p>Laws ({@code AgentLawsTest}): at least one session, so there is always something to type in;
 * the shown session is always one of them; a draft belongs to a session and survives selecting
 * another; selecting one toasts none; closing the last one changes nothing; the mode is always the
 * shown session's, so a session loaded or switched to shows its own.
 *
 * @param sessions the sessions, oldest first
 * @param current the one shown, an index into {@link #sessions}
 * @param drafts what is typed in each session, by its id, without the empty ones
 * @param mode the mode the next request runs in: the shown session's
 * @param model the model the next request runs on, as the settings name it
 * @param effort how hard that model is asked to think
 * @param ready whether a model was found to run at all
 * @param made how many sessions were ever made, which names the next one
 * @param beside whether the Editor view shows the sessions in its right-hand panel
 * @param cards what the user picked so far on each question the agent asks, by the asking call
 * @param flipped the parts of the conversation the user turned from the way they show by default,
 *     by key ({@link #turn}, {@link #steps}, {@link #thought}, {@link #call}, {@link #sessions}):
 *     view state, kept here and never in a session
 * @param library what the open folder keeps on disk and when, and the clock as last read: the
 *     sidebar's rows and ages ({@link ProjectSessions})
 * @param view whether the window shows the Agent view, whose sidebar lists the sessions (ADR 0114),
 *     rather than the Editor view
 * @param sidebar the Agent view's sidebar width, within {@link Sidebars#MIN} and {@link
 *     Sidebars#MAX}
 * @param right whether the Agent view shows its right-hand panel, the session's overview; the
 *     Editor view's is {@link #beside}, so each view brings back its own
 * @param renaming the session whose title is being edited and the title typed so far, while the
 *     Rename Session dialog is open
 * @param header what each session shows under the Agent view's header: its tab and the sub-agent
 *     shown in its place ({@link SessionHeader}, ADR 0124)
 * @param inspect what the Trajectory and Statistics tabs keep ({@link Inspect}, ADR 0124)
 * @param waiting the requests written while each session worked, waiting to steer or for the turn's
 *     end ({@link Waiting}, ADR 0034)
 * @param panels the widths of the right-hand panels the user dragged: the Agent view's overview and
 *     the Editor view's conversation beside the editor
 * @param previews the files each session has open beside its chat in the Agent view's right-hand
 *     panel ({@link FilePreviews}, ADR 0140)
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
    Map<String, QuestionCard> cards,
    Set<String> flipped,
    SessionLibrary library,
    boolean view,
    int sidebar,
    boolean right,
    Optional<Renaming> renaming,
    SessionHeader.State header,
    Inspect inspect,
    Waiting waiting,
    Panels panels,
    FilePreviews previews) {

  /** The Agent view's sidebar width until the user drags it (ADR 0114). */
  public static final int SIDEBAR = 280;

  public Agent {
    Objects.requireNonNull(sessions, "sessions");
    Objects.requireNonNull(drafts, "drafts");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(effort, "effort");
    Objects.requireNonNull(cards, "cards");
    Objects.requireNonNull(flipped, "flipped");
    Objects.requireNonNull(library, "library");
    Objects.requireNonNull(renaming, "renaming");
    Objects.requireNonNull(header, "header");
    Objects.requireNonNull(inspect, "inspect");
    Objects.requireNonNull(waiting, "waiting");
    Objects.requireNonNull(panels, "panels");
    Objects.requireNonNull(previews, "previews");
    if (sessions.isEmpty()) {
      throw new IllegalArgumentException("the agent keeps at least one session");
    }
    sessions = List.copyOf(sessions);
    drafts = Map.copyOf(drafts);
    cards = Map.copyOf(cards);
    flipped = Set.copyOf(flipped);
    current = Math.clamp(current, 0, sessions.size() - 1);
    sidebar = Sidebars.clamp(sidebar);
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
        Map.of(),
        Set.of(),
        SessionLibrary.EMPTY,
        false,
        SIDEBAR,
        false,
        Optional.empty(),
        SessionHeader.State.EMPTY,
        Inspect.EMPTY,
        Waiting.EMPTY,
        Panels.OPENING,
        FilePreviews.EMPTY);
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
    return start(mode);
  }

  /** As {@link #start()}, the new session in {@code m}, which the composer then shows. */
  public Agent start(Session.Mode m) {
    var id = "s" + made;
    var list = new ArrayList<>(sessions);
    list.add(Session.start(id, m));
    return new Agent(
        list,
        list.size() - 1,
        drafts,
        m,
        model,
        effort,
        ready,
        made + 1,
        beside,
        cards,
        flipped,
        library,
        view,
        sidebar,
        right,
        renaming,
        header,
        inspect,
        waiting,
        panels,
        previews);
  }

  /**
   * With a new session titled {@code title} in {@code m} after the others, the one shown staying
   * shown: a session an agent started for a bot ({@code spawn_session}), whose id is {@code "s"}
   * and {@link #made} before it.
   */
  public Agent opened(Session.Mode m, String title) {
    var list = new ArrayList<>(sessions);
    list.add(Session.start("s" + made, m).titled(title));
    return new Agent(
        list, current, drafts, mode, model, effort, ready, made + 1, beside, cards, flipped,
        library, view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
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
    return new Agent(
        list,
        now,
        map,
        list.get(now).mode(),
        model,
        effort,
        ready,
        made,
        beside,
        cards,
        flipped,
        library,
        view,
        sidebar,
        right,
        renaming,
        header.forgotten(id),
        inspect,
        waiting.forgotten(id),
        panels,
        previews.forgotten(id));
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
    return new Agent(
        sessions, current, map, mode, model, effort, ready, made, beside, cards, flipped, library,
        view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /** The next request runs in {@code m}, and the session shown says so too. */
  public Agent mode(Session.Mode m) {
    if (m == mode) {
      return this;
    }
    return new Agent(
        replace(session().mode(m)),
        current,
        drafts,
        m,
        model,
        effort,
        ready,
        made,
        beside,
        cards,
        flipped,
        library,
        view,
        sidebar,
        right,
        renaming,
        header,
        inspect,
        waiting,
        panels,
        previews);
  }

  /** The next request runs on {@code m}, thinking at {@code e}. */
  public Agent model(String m, AgentSettings.Effort e) {
    if (m.equals(model) && e == effort) {
      return this;
    }
    return new Agent(
        sessions, current, drafts, mode, m, e, ready, made, beside, cards, flipped, library, view,
        sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /**
   * {@code s} in place of the session with its id; as is when no session has it. In place of the
   * shown session, its mode is the next request's.
   */
  public Agent with(Session s) {
    var list = replace(s);
    return list == sessions
        ? this
        : new Agent(
            list,
            current,
            drafts,
            list.get(current).mode(),
            model,
            effort,
            ready,
            made,
            beside,
            cards,
            flipped,
            library,
            view,
            sidebar,
            right,
            renaming,
            header,
            inspect,
            waiting,
            panels,
            previews);
  }

  /** Whether a model is ready to run a request at all. */
  public Agent ready(boolean r) {
    return r == ready
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, r, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /** Whether the Editor view shows the sessions beside the code. */
  public Agent beside(boolean shown) {
    return shown == beside
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, shown, cards, flipped,
            library, view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /** The Agent view shown, or the Editor view. */
  public Agent view(boolean shown) {
    return shown == view
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, shown, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /** Whether the Agent view shows its right-hand panel, the session's overview. */
  public Agent right(boolean shown) {
    return shown == right
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, shown, renaming, header, inspect, waiting, panels, previews);
  }

  /** Whether the view shown has its right-hand panel open: the overview, or the chat beside. */
  public boolean rightShown() {
    return view ? right : beside;
  }

  /**
   * The Rename Session dialog open on session {@code id} with {@code title} typed, or closed when
   * empty; as is when no session has that id.
   */
  public Agent renaming(Optional<Renaming> r) {
    if (r.equals(renaming) || r.filter(x -> indexOf(x.session()) < 0).isPresent()) {
      return this;
    }
    return new Agent(
        sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
        library, view, sidebar, right, r, header, inspect, waiting, panels, previews);
  }

  /**
   * A session's title being edited in the Rename Session dialog.
   *
   * @param session the session's id
   * @param title the title typed so far
   */
  public record Renaming(String session, String title) {
    public Renaming {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(title, "title");
    }
  }

  /** The Agent view's sidebar {@code width} wide, kept within its least and most. */
  public Agent sidebar(int width) {
    int w = Sidebars.clamp(width);
    return w == sidebar
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, w, right, renaming, header, inspect, waiting, panels, previews);
  }

  /** With the right-hand panels {@code p} wide; this agent when they already are. */
  public Agent panels(Panels p) {
    return p.equals(panels)
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, header, inspect, waiting, p, previews);
  }

  /**
   * With {@code l} as what the folder keeps; a session made after it never takes the id of a file
   * it lists.
   */
  public Agent library(SessionLibrary l) {
    if (l.equals(library)) {
      return this;
    }
    var ids = new ArrayList<String>(l.kept().size());
    for (var file : l.kept()) {
      ids.add(file.id());
    }
    return new Agent(
        sessions,
        current,
        drafts,
        mode,
        model,
        effort,
        ready,
        AgentRules.madePast(ids, made),
        beside,
        cards,
        flipped,
        l,
        view,
        sidebar,
        right,
        renaming,
        header,
        inspect,
        waiting,
        panels,
        previews);
  }

  /**
   * Session {@code id}, kept on disk and not open, opened after the others and shown, empty until
   * its file is read; shown at once when it is already open. A session made after it never takes
   * its id.
   */
  public Agent reopened(String id) {
    if (indexOf(id) >= 0) {
      return select(id);
    }
    var list = new ArrayList<>(sessions);
    list.add(Session.start(id, mode));
    return new Agent(
        list,
        list.size() - 1,
        drafts,
        mode,
        model,
        effort,
        ready,
        AgentRules.madePast(List.of(id), made),
        beside,
        cards,
        flipped,
        library,
        view,
        sidebar,
        right,
        renaming,
        header,
        inspect,
        waiting,
        panels,
        previews);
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
    return new Agent(
        sessions, current, drafts, mode, model, effort, ready, made, beside, map, flipped, library,
        view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  private Agent withCurrent(int i) {
    return new Agent(
        sessions,
        i,
        drafts,
        sessions.get(i).mode(),
        model,
        effort,
        ready,
        made,
        beside,
        cards,
        flipped,
        library,
        view,
        sidebar,
        right,
        renaming,
        header,
        inspect,
        waiting,
        panels,
        previews);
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

  /**
   * Whether part {@code key} of the conversation, shown {@code byDefault} when untouched, is open.
   */
  public boolean open(String key, boolean byDefault) {
    return byDefault != flipped.contains(key);
  }

  /** Part {@code key} of the conversation turned the other way. Twice is as before. */
  public Agent flip(String key) {
    var set = new HashSet<>(flipped);
    if (!set.remove(key)) {
      set.add(key);
    }
    return new Agent(
        sessions, current, drafts, mode, model, effort, ready, made, beside, cards, set, library,
        view, sidebar, right, renaming, header, inspect, waiting, panels, previews);
  }

  /**
   * The key of the turn whose request is item {@code index} of session {@code session}: closed, the
   * turn's process (its thinking and tool calls) folds away and leaves its answers.
   */
  public static String turn(String session, int index) {
    return session + ":turn:" + index;
  }

  /**
   * The key of the group of steps that begins with call {@code call} of session {@code session}.
   */
  public static String steps(String session, String call) {
    return session + ":steps:" + call;
  }

  /** The key of the thinking at item {@code index} of session {@code session}. */
  public static String thought(String session, int index) {
    return session + ":thought:" + index;
  }

  /** The key of call {@code call}'s detail, its input and output, in session {@code session}. */
  public static String call(String session, String call) {
    return session + ":card:" + call;
  }

  /**
   * The key of project {@code project}'s list of sessions in the Agent view's sidebar: turned, it
   * shows more of them ({@link ProjectSessions#MORE}).
   */
  public static String sessions(Path project) {
    return "sessions:" + project;
  }

  /** With {@code h} as what each session shows under the header. */
  public Agent header(SessionHeader.State h) {
    return h.equals(header)
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, h, inspect, waiting, panels, previews);
  }

  /** With {@code i} as what the Trajectory and Statistics tabs keep. */
  public Agent inspect(Inspect i) {
    return i.equals(inspect)
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, header, i, waiting, panels, previews);
  }

  /** With {@code w} as what waits in each session. */
  public Agent waiting(Waiting w) {
    return w.equals(waiting)
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, header, inspect, w, panels, previews);
  }

  /** With {@code p} as the files each session has open beside its chat. */
  public Agent previews(FilePreviews p) {
    return p.equals(previews)
        ? this
        : new Agent(
            sessions, current, drafts, mode, model, effort, ready, made, beside, cards, flipped,
            library, view, sidebar, right, renaming, header, inspect, waiting, panels, p);
  }

  /** What the session shown has open beside its chat. */
  public FilePreview preview() {
    return previews.of(session().id());
  }
}
