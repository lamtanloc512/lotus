package lotus.agent;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * One conversation with the coding agent, as data: what was said and done ({@link #items}), the
 * files it changed (each with its text before the session first touched it and its text now),
 * whether it is running or waiting for the user, and how much it may do alone. Value type; {@link
 * #apply} folds the agent's events into it, purely.
 *
 * <p>Laws ({@code SessionLawsTest}): text arrives in any chunking with the same result; a file
 * changed twice shows one change from the first text to the last, and none when it is back where it
 * started; a call the user is asked about is waiting until answered.
 *
 * <p>Steering ({@code SteeringLawsTest}): a request sent into a running turn ({@link #steer}) is in
 * exactly one place (read in the transcript, waiting last in it, taken back by a refusal, or given
 * back when the turn ends), so it is never lost and never read twice, and steers keep the order
 * they were sent in.
 *
 * <p>Times (ADR 0125, {@code SessionTimesLawsTest}): {@link #times} holds one {@link Stamp} per
 * item, at the same index. A stamp comes only from the time given with the event ({@link
 * #apply(Session, AgentEvent, long)}), read by the shell where the event was received, never from a
 * clock here; an item added by an event begins at that time, a tool call ends at its result's, and
 * an event given no time ({@code 0}) stamps nothing. A stamp never changes while its item stays the
 * same instance, so what is kept by an item's identity (a saved block, a derived view) sees every
 * new time.
 *
 * @param id stable id, also the agent library's session id
 * @param title what the list shows: a name set by the user or the start of the first request
 * @param items the transcript, oldest first
 * @param phase idle, running, or paused for approval
 * @param reply the paused reply to answer, when {@code phase} is {@link Phase#ASKING} ({@code ""}
 *     if not)
 * @param changes files changed in this session, by path, in the order first changed
 * @param mode what the agent may do without asking
 * @param usage how much of the model's context the last call used, and the tokens written so far
 * @param backend the conversation as the backend that runs it knows it ({@link Backend#NONE} when
 *     none does)
 * @param times when each item began and ended, at the item's index ({@link Stamp#NONE} where not
 *     recorded); a shorter list is filled with {@link Stamp#NONE}, a longer one cut to the items
 */
public record Session(
    String id,
    String title,
    List<Item> items,
    Phase phase,
    String reply,
    Map<String, FileChange> changes,
    Mode mode,
    Usage usage,
    Backend backend,
    List<Stamp> times) {

  private static final String UNTITLED = "New session";

  /**
   * A conversation as the backend that runs it knows it: the backend's name and the id it gave the
   * conversation. A backend that keeps conversations between launches (Claude Code, Codex) carries
   * this session on from the id instead of being told the whole conversation again ({@link
   * Replay}); one that does not keeps none.
   *
   * @param name the backend's name, as {@code ClaudeCode.NAME} and {@code Codex.NAME} say it
   * @param id the conversation's id at the backend, or {@code ""} when no backend knows this
   *     conversation
   */
  public record Backend(String name, String id) {

    /** No backend knows this conversation. */
    public static final Backend NONE = new Backend("", "");

    public Backend {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(id, "id");
    }

    /** Whether a backend knows this conversation, so it can be carried on from the id. */
    public boolean known() {
      return !name.isEmpty() && !id.isEmpty();
    }
  }

  /**
   * When an item began and, for a tool call or a sub-agent, ended: milliseconds since 1970 as the
   * shell read them where the event was received, {@code 0} where not recorded (a session saved
   * before format 9, an event given no time).
   */
  public record Stamp(long began, long ended) {

    /** Nothing recorded. */
    public static final Stamp NONE = new Stamp(0, 0);

    public Stamp {
      began = Math.max(0, began);
      ended = Math.max(0, ended);
    }

    /** Began at {@code at}; {@link #NONE} when {@code at} is not a time. */
    public static Stamp at(long at) {
      return at > 0 ? new Stamp(at, 0) : NONE;
    }

    /** This stamp ended at {@code at}; itself when {@code at} is not a time. */
    public Stamp ending(long at) {
      return at > 0 ? new Stamp(began, at) : this;
    }

    /** When it began, if recorded. */
    public Optional<Long> start() {
      return began > 0 ? Optional.of(began) : Optional.empty();
    }

    /** When it ended, if recorded. */
    public Optional<Long> end() {
      return ended > 0 ? Optional.of(ended) : Optional.empty();
    }
  }

  /**
   * This session with no time recorded for any item: as read from a file older than format 9, and
   * in tests and benchmarks that do not read times.
   */
  public Session(
      String id,
      String title,
      List<Item> items,
      Phase phase,
      String reply,
      Map<String, FileChange> changes,
      Mode mode,
      Usage usage,
      Backend backend) {
    this(id, title, items, phase, reply, changes, mode, usage, backend, List.of());
  }

  /**
   * This session with no backend named: for a session that has not run yet, and in tests and
   * benchmarks that do not read it back. A copy of a session keeps its backend, so give {@link
   * #backend()} rather than this.
   */
  public Session(
      String id,
      String title,
      List<Item> items,
      Phase phase,
      String reply,
      Map<String, FileChange> changes,
      Mode mode,
      Usage usage) {
    this(id, title, items, phase, reply, changes, mode, usage, Backend.NONE);
  }

  /**
   * Token counts, and what they cost where the backend says.
   *
   * @param context the tokens in the model's window after its last call, as its backend counts
   *     them: the conversation so far, with the system prompt and the tools ({@code 0}: none
   *     counted yet)
   * @param cached the part of {@code context} the provider served from its cache
   * @param output the tokens the model wrote in this session
   * @param window the size of the model's window as the backend last reported it ({@code 0}: never
   *     reported)
   * @param spent what the session cost in US dollars, as its backends reported it ({@code 0}: none
   *     said)
   */
  public record Usage(int context, int cached, int output, int window, double spent) {
    /** Nothing used yet. */
    public static final Usage NONE = new Usage(0, 0, 0, 0);

    public Usage {
      context = Math.max(0, context);
      cached = Math.clamp(cached, 0, context);
      output = Math.max(0, output);
      window = Math.max(0, window);
      spent = Double.isFinite(spent) ? Math.max(0, spent) : 0;
    }

    /** Usage that cost nothing a backend reported. */
    public Usage(int context, int cached, int output, int window) {
      this(context, cached, output, window, 0);
    }

    /**
     * This usage after {@code call}: its count replaces the last one unless it measured none, what
     * it wrote adds to {@code output}, and a window it reports replaces the one known.
     */
    public Usage after(AgentEvent.Usage call) {
      boolean counted = call.context() > 0;
      return new Usage(
          counted ? call.context() : context,
          counted ? call.cached() : cached,
          (int) Math.min(Integer.MAX_VALUE, (long) output + call.output()),
          call.window() > 0 ? call.window() : window,
          spent);
    }

    /**
     * This usage once the model forgets its conversation (a summary taken in or taken out): no
     * context is counted until the next call says how much; what was written, the window and what
     * was spent stay.
     */
    public Usage forgotten() {
      return new Usage(0, 0, output, window, spent);
    }

    /** This usage with {@code dollars} more spent ({@link AgentEvent.Spent}). */
    public Usage spending(double dollars) {
      return new Usage(context, cached, output, window, spent + dollars);
    }
  }

  public Session {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(title, "title");
    items = Seq.copyOf(items);
    Objects.requireNonNull(phase, "phase");
    Objects.requireNonNull(reply, "reply");
    changes = Frozen.of(changes);
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(usage, "usage");
    Objects.requireNonNull(backend, "backend");
    times = fit(Seq.copyOf(times), items.size());
  }

  /** {@code times} cut or filled with {@link Stamp#NONE} to {@code n}. */
  private static Seq<Stamp> fit(Seq<Stamp> times, int n) {
    if (times.size() > n) {
      return times.dropLast(times.size() - n);
    }
    var out = times;
    while (out.size() < n) {
      out = out.plus(Stamp.NONE);
    }
    return out;
  }

  /** When item {@code index} began and ended. */
  public Stamp stamp(int index) {
    return times.get(index);
  }

  /** Where the session is. */
  public enum Phase {
    /** Waiting for the user's next request. */
    IDLE,
    /** The agent is working. */
    RUNNING,
    /** The agent waits for the user to allow or deny tool calls. */
    ASKING
  }

  /** What the agent may do on its own. */
  public enum Mode {
    /** Read and search freely; ask before editing files or running commands. */
    ASK,
    /** Edit files in the folder freely; ask before running commands. */
    ACCEPT_EDITS,
    /** Read only: plan, change nothing. */
    PLAN,
    /** Everything, without asking. */
    AUTO
  }

  /** A line of the transcript. */
  public sealed interface Item {}

  /** What the user asked. */
  public record User(String text) implements Item {}

  /**
   * A request the user sent into the running turn ({@link #steer}). While {@code delivered} is
   * false the model has not read it yet: it stays last in the transcript, after whatever the turn
   * does meanwhile, until the backend says the model has it ({@link AgentEvent.Steered}) and it
   * stays where it then stands. It belongs to the turn it was sent into, so it starts no turn of
   * its own (a plan, checkpoints and the turn's end look past it).
   *
   * @param id the name the backend confirms it by
   * @param text what the user wrote
   * @param delivered whether the model has read it
   */
  public record Steer(String id, String text, boolean delivered) implements Item {
    public Steer {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * Steers that left the transcript without reaching the model, in the order they were sent, and
   * the session without them: the caller sends them later (the queue) or gives them back to the
   * user (the composer).
   */
  public record Unsent(Session session, List<String> requests) {
    public Unsent {
      Objects.requireNonNull(session, "session");
      requests = List.copyOf(requests);
    }
  }

  /** The agent's answer text, as streamed so far. */
  public record Reply(String block, String text) implements Item {}

  /** The model's reasoning, as streamed so far. */
  public record Thought(String block, String text) implements Item {}

  /**
   * A tool call: what it was, its state, and its output once done.
   *
   * @param path the file it concerns, relative to the folder, or {@code ""}
   * @param output what it printed, kept to {@link OutputCap#LIMIT} characters (head and tail)
   *     however much it was
   */
  public record Tool(
      String call, String name, String input, String path, ToolState state, String output)
      implements Item {

    public Tool {
      output = OutputCap.of(output);
    }

    Tool with(ToolState s, String out) {
      return new Tool(call, name, input, path, s, out);
    }
  }

  /** Where a tool call is. */
  public enum ToolState {
    /** Waiting to run or running. */
    RUNNING,
    /** Waiting for the user's yes or no. */
    ASKING,
    /** Done. */
    DONE,
    /** Ran and failed. */
    FAILED,
    /** Not allowed. */
    DENIED
  }

  /** A line from the harness itself: an error, the run was stopped. */
  public record Notice(String text, boolean error) implements Item {}

  /**
   * The agent's plan for the request it follows, as last set: shown as a card, updated in place.
   */
  public record Plan(List<Todo> todos) implements Item {
    public Plan {
      todos = List.copyOf(todos);
    }
  }

  /**
   * The conversation before this point, summed up by the model when the session was compacted: the
   * model remembers only this and what follows ({@link Replay} starts here).
   */
  public record Summary(String text) implements Item {
    public Summary {
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * A checkpoint, not shown: {@code path}'s text before the request it follows first changed it
   * ({@code ""} when the file did not exist). One per file per request, so a request's edits can be
   * undone ({@link #rewind}).
   */
  public record Checkpoint(String path, String before) implements Item {
    public Checkpoint {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(before, "before");
    }
  }

  /**
   * One call to the model, not shown in the conversation: what its backend reported of it ({@link
   * AgentEvent.Call}), in the step it belongs to, where its report arrived. A call reported in
   * pieces is one item, its pieces merged.
   */
  public record Call(AgentEvent.Call call) implements Item {
    public Call {
      Objects.requireNonNull(call, "call");
    }
  }

  /** Where a sub-agent is. */
  public enum AgentState {
    /** Working, or waiting for the user's answer. */
    RUNNING,
    /**
     * Paused on a question it asked the agent that started it, until that agent answers and it goes
     * on with its whole conversation; its time does not run meanwhile.
     */
    WAITING,
    /**
     * Working on its own after the turn that started it ended (Claude Code's {@code
     * run_in_background}); the end of a later turn leaves it working, a stop stops it, and its own
     * end comes when its backend says so.
     */
    BACKGROUND,
    /** Finished its task. */
    DONE,
    /** Ended in an error. */
    FAILED,
    /** Stopped before it finished. */
    STOPPED
  }

  /**
   * A sub-agent the agent started, where it started it: what it is and was asked, where it is, how
   * many seconds it has worked ({@link #tick}), and its own conversation, a session folded by the
   * same {@link #apply} from the events {@link AgentEvent.Within} carries.
   */
  public record SubAgent(
      String id,
      String name,
      String role,
      String task,
      String model,
      AgentState state,
      int seconds,
      Session session)
      implements Item {
    public SubAgent {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(role, "role");
      Objects.requireNonNull(task, "task");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(state, "state");
      seconds = Math.max(0, seconds);
      Objects.requireNonNull(session, "session");
    }

    SubAgent session(Session s) {
      return new SubAgent(id, name, role, task, model, state, seconds, s);
    }

    /** Whether this sub-agent is {@code agent} or has it among its own, at any depth. */
    public boolean holds(String agent) {
      return id.equals(agent) || session.agent(agent).isPresent();
    }

    /** What people call it: its name, else its role, else "Subagent". */
    public String label() {
      return !name.isBlank() ? name : !role.isBlank() ? role : "Subagent";
    }
  }

  /** A new, empty session. */
  public static Session start(String id, Mode mode) {
    return new Session(
        id, UNTITLED, List.of(), Phase.IDLE, "", Map.of(), mode, Usage.NONE, Backend.NONE);
  }

  /** A copy with the supplied display title, or this session if the title is blank or identical. */
  public Session titled(String name) {
    var clean = name.strip();
    return clean.isEmpty() || clean.equals(title)
        ? this
        : new Session(id, clean, items, phase, reply, changes, mode, usage, backend, times);
  }

  /** This session with the user's {@code request} added and the agent running. */
  public Session ask(String request) {
    var list = new ArrayList<>(items);
    list.add(new User(request));
    var name =
        UNTITLED.equals(title) && items.stream().noneMatch(i -> i instanceof User)
            ? titleOf(request)
            : title;
    return new Session(id, name, list, Phase.RUNNING, "", changes, mode, usage, backend, times);
  }

  /**
   * This session with {@code request} sent into its running turn, waiting for the model to read it
   * at its next step; the new steer is the last of {@link #waiting}.
   *
   * @throws IllegalStateException if the session is idle: an idle session takes a request ({@link
   *     #ask})
   */
  public Session steer(String request) {
    if (!busy()) {
      throw new IllegalStateException("no turn to steer in session " + id);
    }
    var list = new ArrayList<>(items);
    list.add(new Steer("steer-" + items.size(), request, false));
    return new Session(id, title, list, phase, reply, changes, mode, usage, backend, times);
  }

  /**
   * The steers the model has not read yet, in the order sent: always the last items of the
   * transcript.
   */
  public List<Steer> waiting() {
    int at = items.size();
    while (at > 0 && items.get(at - 1) instanceof Steer st && !st.delivered()) {
      at--;
    }
    return items.subList(at, items.size()).stream().map(i -> (Steer) i).toList();
  }

  /**
   * Steer {@code steer} and the steers sent after it taken back, unread (the backend would not take
   * it into the turn, so none after it may go first); nothing when it is not waiting.
   */
  public Unsent withdraw(String steer) {
    var tail = waiting();
    int from = -1;
    for (int i = 0; i < tail.size() && from < 0; i++) {
      from = tail.get(i).id().equals(steer) ? i : -1;
    }
    if (from < 0) {
      return new Unsent(this, List.of());
    }
    int keep = items.size() - tail.size() + from;
    return new Unsent(
        new Session(id, title, items.subList(0, keep), phase, reply, changes, mode, usage, backend, times),
        tail.subList(from, tail.size()).stream().map(Steer::text).toList());
  }

  /**
   * {@code s} after its turn ended with {@code end} ({@link #apply}), and the steers the model
   * never read: they leave the transcript, in the order sent, for the caller to send next or give
   * back.
   */
  public static Unsent end(Session s, AgentEvent.Finished end) {
    return end(s, end, 0);
  }

  /**
   * {@code s} after its turn ended with {@code end} received at {@code at} (milliseconds since
   * 1970, {@code 0} when not read), and the steers the model never read ({@link #end(Session,
   * AgentEvent.Finished)}).
   */
  public static Unsent end(Session s, AgentEvent.Finished end, long at) {
    var tail = s.waiting();
    var base =
        tail.isEmpty()
            ? s
            : new Session(
                s.id,
                s.title,
                Seq.copyOf(s.items).dropLast(tail.size()),
                s.phase,
                s.reply,
                s.changes,
                s.mode,
                s.usage,
                s.backend,
                s.times);
    return new Unsent(step(base, end, at), tail.stream().map(Steer::text).toList());
  }

  /**
   * This session with its newest request sent at {@code at} (milliseconds since 1970, read by the
   * shell when the run began): the request's stamp, when it has none yet. Itself when {@code at} is
   * not a time or the request is stamped already.
   */
  public Session sent(long at) {
    if (at <= 0) {
      return this;
    }
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof User u) {
        if (times.get(i).began() > 0) {
          return this;
        }
        return new Session(
            id,
            title,
            Seq.copyOf(items).with(i, new User(u.text())),
            phase,
            reply,
            changes,
            mode,
            usage,
            backend,
            Seq.copyOf(times).with(i, Stamp.at(at)));
      }
    }
    return this;
  }

  /** This session in {@code m}. */
  public Session mode(Mode m) {
    return new Session(id, title, items, phase, reply, changes, m, usage, backend, times);
  }

  /**
   * The user answered the approval: the asked calls run again (or are marked denied by their
   * results), in this session and in the sub-agents that asked.
   */
  public Session answered() {
    var list = new ArrayList<Item>(items.size());
    for (var item : items) {
      list.add(
          switch (item) {
            case Tool t when t.state() == ToolState.ASKING -> t.with(ToolState.RUNNING, t.output());
            case SubAgent a when a.session().phase() == Phase.ASKING ->
                a.session(a.session().answered());
            default -> item;
          });
    }
    return new Session(id, title, list, Phase.RUNNING, "", changes, mode, usage, backend, times);
  }

  /**
   * This session working, as on a turn its agent started by itself: busy, with no reply to answer.
   */
  public Session working() {
    return new Session(id, title, items, Phase.RUNNING, "", changes, mode, usage, backend, times);
  }

  /**
   * This session once the process that ran it is gone (read back from disk): a sub-agent it left
   * working in the background ended with that process, so it is stopped, with no notice in the
   * conversation.
   */
  public Session restarted() {
    if (items.stream()
        .noneMatch(i -> i instanceof SubAgent a && a.state() == AgentState.BACKGROUND)) {
      return this;
    }
    var list = new ArrayList<Item>(items.size());
    for (var item : items) {
      list.add(
          item instanceof SubAgent a && a.state() == AgentState.BACKGROUND
              ? update(a, AgentEvent.SubAgent.state(a.id(), AgentState.STOPPED), 0)
              : item);
    }
    return new Session(id, title, list, phase, reply, changes, mode, usage, backend, times);
  }

  /** A second later: every sub-agent that is working, at any depth, has worked one second more. */
  public Session tick() {
    if (items.stream().noneMatch(i -> i instanceof SubAgent)) {
      return this;
    }
    var list = new ArrayList<Item>(items.size());
    for (var item : items) {
      list.add(
          item instanceof SubAgent a
              ? new SubAgent(
                  a.id(),
                  a.name(),
                  a.role(),
                  a.task(),
                  a.model(),
                  a.state(),
                  a.state() == AgentState.RUNNING || a.state() == AgentState.BACKGROUND
                      ? a.seconds() + 1
                      : a.seconds(),
                  a.session().tick())
              : item);
    }
    return new Session(id, title, list, phase, reply, changes, mode, usage, backend, times);
  }

  /** Sub-agent {@code agent} of this session, at any depth. */
  public Optional<SubAgent> agent(String agent) {
    for (var item : items) {
      if (item instanceof SubAgent a) {
        if (a.id().equals(agent)) {
          return Optional.of(a);
        }
        var inner = a.session().agent(agent);
        if (inner.isPresent()) {
          return inner;
        }
      }
    }
    return Optional.empty();
  }

  /** The sub-agents this session started itself, in the order started. */
  public List<SubAgent> agents() {
    return items.stream().filter(i -> i instanceof SubAgent).map(i -> (SubAgent) i).toList();
  }

  /** This session while the model sums it up: busy, so nothing is sent meanwhile. */
  public Session compacting() {
    return new Session(id, title, items, Phase.RUNNING, "", changes, mode, usage, backend, times);
  }

  /**
   * This session compacted into {@code summary}: idle, with the summary after what came before (the
   * transcript stays for the user), and no context in use until the next call says how much.
   */
  public Session compacted(String summary) {
    var done = summedUp(summary, items.size());
    return new Session(id, title, done.items, Phase.IDLE, "", changes, mode, done.usage, backend, done.times);
  }

  /**
   * This session with {@code summary} standing for its first {@code upTo} items: the summary goes
   * after them (they stay for the user), what came later follows it, and no context is counted
   * until the next call says how much. The phase is kept, so a summary made in the background is
   * taken in without stopping anything.
   */
  public Session summedUp(String summary, int upTo) {
    int at = Math.clamp(upTo, 0, items.size());
    var list = new ArrayList<>(items);
    list.add(at, new Summary(summary));
    var stamps = new ArrayList<>(times);
    stamps.add(at, Stamp.NONE);
    return new Session(
        id, title, list, phase, reply, changes, mode, usage.forgotten(), backend, stamps);
  }

  /**
   * This session with the summary at {@code at} taken out, or as it is when no summary stands
   * there: what came before and after it stays, and no context is counted until the next call says
   * how much.
   */
  public Session withoutSummary(int at) {
    if (at < 0 || at >= items.size() || !(items.get(at) instanceof Summary)) {
      return this;
    }
    var list = new ArrayList<>(items);
    list.remove(at);
    var stamps = new ArrayList<>(times);
    stamps.remove(at);
    return new Session(
        id, title, list, phase, reply, changes, mode, usage.forgotten(), backend, stamps);
  }

  /**
   * This session as it was when it held only its first {@code n} items: what a summary made now is
   * of.
   */
  public Session first(int n) {
    return new Session(
        id,
        title,
        items.subList(0, Math.clamp(n, 0, items.size())),
        phase,
        reply,
        changes,
        mode,
        usage,
        backend,
        times);
  }

  /** The calls waiting for the user's answer, its own and its sub-agents'. */
  public List<Tool> asking() {
    var out = new ArrayList<Tool>();
    for (var item : items) {
      switch (item) {
        case Tool t when t.state() == ToolState.ASKING -> out.add(t);
        case SubAgent a -> out.addAll(a.session().asking());
        default -> {}
      }
    }
    return List.copyOf(out);
  }

  /** What a session that was working when its app closed says, once it is read back. */
  public static final String INTERRUPTED =
      "Lotuspad closed while the agent was working. The run did not finish.";

  /**
   * This session as it is once the app that ran it is gone: a session that was working or waiting
   * for an answer ends with an error notice, its open calls marked failed, and is idle; an idle one
   * is returned as it is.
   */
  public Session interrupted() {
    return phase == Phase.IDLE ? this : apply(this, new AgentEvent.Finished(INTERRUPTED, false));
  }

  /** Whether the agent is working or waiting for an answer. */
  public boolean busy() {
    return phase != Phase.IDLE;
  }

  private static String titleOf(String request) {
    var line = request.strip().lines().findFirst().orElse("").strip();
    return line.isEmpty() ? UNTITLED : line.length() > 60 ? line.substring(0, 59) + "…" : line;
  }

  /**
   * {@code s} after {@code event}, with no time given: nothing is stamped ({@link #apply(Session,
   * AgentEvent, long)} with {@code 0}).
   */
  public static Session apply(Session s, AgentEvent event) {
    return apply(s, event, 0);
  }

  /**
   * {@code s} after {@code event}, received at {@code at} (milliseconds since 1970, as the shell
   * read its clock when the event arrived; {@code 0}: not read). Pure: the time comes only from
   * {@code at}. Steers still waiting stay last whatever the turn adds; the end of the turn drops
   * them ({@link #end} says which), and {@link AgentEvent.Steered} marks them read, in order, each
   * stamped with the time it was read when it has none.
   */
  public static Session apply(Session s, AgentEvent event, long at) {
    Objects.requireNonNull(s, "s");
    Objects.requireNonNull(event, "event");
    var tail = s.waiting();
    switch (event) {
      case AgentEvent.Finished f -> {
        return end(s, f, at).session();
      }
      case AgentEvent.Steered(var steer) -> {
        int upTo = -1;
        for (int i = 0; i < tail.size(); i++) {
          upTo = tail.get(i).id().equals(steer) ? i : upTo;
        }
        if (upTo < 0) {
          return s;
        }
        var list = Seq.copyOf(s.items);
        var times = Seq.copyOf(s.times);
        int from = list.size() - tail.size();
        for (int i = 0; i <= upTo; i++) {
          var st = tail.get(i);
          list = list.with(from + i, new Steer(st.id(), st.text(), true));
          if (times.get(from + i).began() == 0 && at > 0) {
            times = times.with(from + i, Stamp.at(at));
          }
        }
        return new Session(
            s.id, s.title, list, s.phase, s.reply, s.changes, s.mode, s.usage, s.backend, times);
      }
      default -> {}
    }
    if (tail.isEmpty()) {
      return step(s, event, at);
    }
    int kept = s.items.size() - tail.size();
    var base =
        new Session(
            s.id,
            s.title,
            Seq.copyOf(s.items).dropLast(tail.size()),
            s.phase,
            s.reply,
            s.changes,
            s.mode,
            s.usage,
            s.backend,
            s.times);
    var next = step(base, event, at);
    var list = Seq.copyOf(next.items);
    var times = Seq.copyOf(next.times);
    for (int i = 0; i < tail.size(); i++) {
      list = list.plus(tail.get(i));
      times = times.plus(s.times.get(kept + i));
    }
    return new Session(
        next.id,
        next.title,
        list,
        next.phase,
        next.reply,
        next.changes,
        next.mode,
        next.usage,
        next.backend,
        times);
  }

  /** {@code s}, which has no steer waiting, after {@code event} received at {@code at}. */
  private static Session step(Session s, AgentEvent event, long at) {
    if (event instanceof AgentEvent.Status
        || event instanceof AgentEvent.Steered
        || event instanceof AgentEvent.Limits) {
      return s; // what the backend is doing now is shown while it lasts, never kept
    }
    var items = Seq.copyOf(s.items());
    var times = Seq.copyOf(s.times());
    var now = Stamp.at(at);
    var phase = s.phase();
    var reply = s.reply();
    Map<String, FileChange> changes = s.changes();
    var usage = s.usage();
    var backend = s.backend();
    switch (event) {
      case AgentEvent.Text(var block, var delta) -> {
        int last = items.size() - 1;
        if (last >= 0 && items.get(last) instanceof Reply r && r.block().equals(block)) {
          items = items.with(last, new Reply(block, r.text() + delta));
        } else if (!delta.isEmpty()) {
          items = items.plus(new Reply(block, delta));
          times = times.plus(now);
        }
      }
      case AgentEvent.Thinking(var block, var delta) -> {
        int last = items.size() - 1;
        if (last >= 0 && items.get(last) instanceof Thought r && r.block().equals(block)) {
          items = items.with(last, new Thought(block, r.text() + delta));
        } else if (!delta.isEmpty()) {
          items = items.plus(new Thought(block, delta));
          times = times.plus(now);
        }
      }
      case AgentEvent.ToolCall(var call, var name, var input, var path) -> {
        int found = lastIndex(items, i -> i instanceof Tool t && t.call().equals(call));
        var tool = new Tool(call, name, input, path, ToolState.RUNNING, "");
        if (found >= 0) {
          items = items.with(found, tool);
        } else {
          items = items.plus(tool);
          times = times.plus(now);
        }
      }
      case AgentEvent.ToolResult(var call, var output, var outcome) -> {
        int found = lastIndex(items, i -> i instanceof Tool t && t.call().equals(call));
        var state =
            switch (outcome) {
              case DONE -> ToolState.DONE;
              case FAILED -> ToolState.FAILED;
              case DENIED -> ToolState.DENIED;
            };
        int agent = lastIndex(items, i -> i instanceof SubAgent a && a.id().equals(call));
        if (found >= 0) {
          items = items.with(found, ((Tool) items.get(found)).with(state, output));
          times = times.with(found, times.get(found).ending(at));
        } else if (agent
            >= 0) { // the call that ran a sub-agent (Claude Code's Task) gave its answer
          var sub = (SubAgent) items.get(agent);
          var ended =
              update(
                  sub,
                  new AgentEvent.SubAgent(
                      call,
                      "",
                      "",
                      "",
                      "",
                      switch (outcome) {
                        case DONE -> AgentState.DONE;
                        case FAILED -> AgentState.FAILED;
                        case DENIED -> AgentState.STOPPED;
                      },
                      outcome == AgentEvent.Outcome.FAILED ? output : ""),
                  at);
          items =
              items.with(
                  agent, outcome == AgentEvent.Outcome.DONE ? reported(ended, output, at) : ended);
          times = times.with(agent, times.get(agent).ending(at));
        }
      }
      case AgentEvent.Approval(var id, var calls) -> {
        for (int i = 0; i < items.size(); i++) {
          switch (items.get(i)) {
            case Tool t when calls.contains(t.call()) ->
                items = items.with(i, t.with(ToolState.ASKING, t.output()));
            case SubAgent a when a.session().calls(calls) ->
                items = items.with(i, a.session(apply(a.session(), event, at)));
            default -> {}
          }
        }
        phase = Phase.ASKING;
        reply = id;
      }
      case AgentEvent.SubAgent e -> {
        int found = holder(items, e.id());
        if (found < 0) {
          items = items.plus(update(fresh(e.id(), s.mode()), e, at));
          times = times.plus(ends(e.state()) ? now.ending(at) : now);
        } else {
          var a = (SubAgent) items.get(found);
          var next = a.id().equals(e.id()) ? update(a, e, at) : a.session(apply(a.session(), e, at));
          items = items.with(found, next);
          if (a.id().equals(e.id()) && ends(e.state()) && !ends(a.state())) {
            times = times.with(found, times.get(found).ending(at));
          }
        }
      }
      case AgentEvent.Within(var agent, var inner) -> {
        int found = holder(items, agent);
        if (found < 0) { // heard of only now: it joins where the agent is
          items = items.plus(fresh(agent, s.mode()));
          times = times.plus(now);
          found = items.size() - 1;
        }
        var a = (SubAgent) items.get(found);
        var next =
            !a.id().equals(agent)
                ? a.session(apply(a.session(), event, at))
                : inner instanceof AgentEvent.Text(var block, var text) && block.equals(REPORT)
                    ? reported(a, text, at)
                    : enter(a, inner, at);
        items = items.with(found, next);
        if (a.id().equals(agent) && ends(next.state()) && !ends(a.state())) {
          times = times.with(found, times.get(found).ending(at));
        }
        // what the sub-agent changed is this session's change too, and what it asks pauses this
        // session
        if (inner instanceof AgentEvent.Approval(var id, var _)) {
          phase = Phase.ASKING;
          reply = id;
        }
        var after =
            new Session(
                s.id(),
                s.title(),
                items,
                phase,
                reply,
                changes,
                s.mode(),
                usage,
                s.backend,
                times);
        return inner instanceof AgentEvent.FileChanged ? apply(after, inner, at) : after;
      }
      case AgentEvent.Usage call -> usage = usage.after(call);
      case AgentEvent.Call call -> {
        int found = call.id().isEmpty() ? -1 : call(items, call.id());
        if (found >= 0) {
          items = items.with(found, new Call(((Call) items.get(found)).call().merge(call)));
        } else {
          items = items.plus(new Call(call));
          times = times.plus(now);
        }
      }
      case AgentEvent.Backend(var name, var known) -> backend = new Backend(name, known);
      case AgentEvent.Note(var text) -> {
        items = items.plus(new Notice(text, false));
        times = times.plus(now);
      }
      case AgentEvent.Todos(var todos) -> {
        int found = -1; // this request's plan, if it has one already
        for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof User); i--) {
          if (items.get(i) instanceof Plan) {
            found = i;
            break;
          }
        }
        if (found >= 0) {
          items = items.with(found, new Plan(todos));
        } else {
          items = items.plus(new Plan(todos));
          times = times.plus(now);
        }
      }
      case AgentEvent.FileChanged(var path, var before, var after) -> {
        boolean kept = false;
        for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof User); i--) {
          kept |= items.get(i) instanceof Checkpoint c && c.path().equals(path);
        }
        if (!kept) {
          items = items.plus(new Checkpoint(path, before));
          times = times.plus(now);
        }
        var edited = new LinkedHashMap<>(changes);
        var first = edited.containsKey(path) ? edited.get(path).before() : before;
        if (first.equals(after)) {
          edited.remove(path); // back where it started: nothing to review
        } else {
          var seen = edited.containsKey(path) ? edited.get(path).accepted() : first;
          edited.put(path, new FileChange(path, first, after, seen));
        }
        changes = edited;
      }
      case AgentEvent.Status _, AgentEvent.Steered _, AgentEvent.Limits _, AgentEvent.Model _ -> {}
      case AgentEvent.Spent(var dollars) -> usage = usage.spending(dollars);
      case AgentEvent.Finished(var error, var stopped) -> {
        for (int i = 0; i < items.size(); i++) {
          if (items.get(i) instanceof Tool t
              && (t.state() == ToolState.RUNNING || t.state() == ToolState.ASKING)) {
            items =
                items.with(
                    i,
                    t.with(
                        stopped ? ToolState.DENIED : ToolState.FAILED,
                        stopped ? "Stopped" : t.output()));
            times = times.with(i, times.get(i).ending(at));
          } else if (items.get(i) instanceof SubAgent a
              && (a.state() == AgentState.RUNNING
                  || a.state() == AgentState.WAITING
                  || stopped && a.state() == AgentState.BACKGROUND)) {
            items =
                items.with(
                    i,
                    update(
                        a,
                        AgentEvent.SubAgent.state(
                            a.id(),
                            stopped
                                ? AgentState.STOPPED
                                : error.isEmpty() ? AgentState.DONE : AgentState.FAILED),
                        at));
            times = times.with(i, times.get(i).ending(at));
          }
        }
        if (stopped) {
          items = items.plus(new Notice("Stopped", false));
          times = times.plus(now);
        } else if (!error.isEmpty()) {
          items = items.plus(new Notice(error, true));
          times = times.plus(now);
        }
        phase = Phase.IDLE;
        reply = "";
      }
    }
    return new Session(
        s.id(), s.title(), items, phase, reply, changes, s.mode(), usage, backend, times);
  }

  /** Whether a sub-agent in {@code state} has ended. */
  private static boolean ends(AgentState state) {
    return state == AgentState.DONE || state == AgentState.FAILED || state == AgentState.STOPPED;
  }

  /** The index of call {@code id} among {@code items} of the turn that is open, or -1. */
  private static int call(List<Item> items, String id) {
    for (int i = items.size() - 1; i >= 0; i--) {
      var item = items.get(i);
      if (item instanceof Call c && c.call().id().equals(id)) {
        return i;
      }
      if (item instanceof User) {
        return -1;
      }
    }
    return -1;
  }

  /**
   * A file to put back when a session is rewound.
   *
   * @param path relative to the folder
   * @param agent the text the agent last left it with ({@code ""}: it deleted it, or never made it)
   * @param before the text before the request rewound to ({@code ""}: it did not exist then)
   */
  public record Restore(String path, String agent, String before) {
    public Restore {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(agent, "agent");
      Objects.requireNonNull(before, "before");
    }
  }

  /**
   * What rewinding to a request does.
   *
   * @param session the session as it was before the request: its transcript up to it, idle, and its
   *     changes as they were then
   * @param request the request's text, to edit and send again
   * @param files the files the request and those after it changed, to put back, in the order first
   *     changed
   */
  public record Rewind(Session session, String request, List<Restore> files) {
    public Rewind {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(request, "request");
      files = List.copyOf(files);
    }
  }

  /**
   * Rewinding this session to before its request at {@code index} (an index into {@link #items} of
   * a {@link User}): the transcript from that request on goes, and each file changed from then on
   * goes back to its text before it. Pure: what is on disk now is the caller's to compare ({@link
   * Merge}).
   *
   * @throws IllegalArgumentException if {@code index} is not a request
   */
  public Rewind rewind(int index) {
    if (index < 0 || index >= items.size() || !(items.get(index) instanceof User request)) {
      throw new IllegalArgumentException("not a request: " + index);
    }
    var firstEver =
        new LinkedHashMap<String, String>(); // each file's text before the session touched it
    var target = new LinkedHashMap<String, String>(); // each file's text before the request
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i) instanceof Checkpoint c) {
        firstEver.putIfAbsent(c.path(), c.before());
        if (i > index) {
          target.putIfAbsent(c.path(), c.before());
        }
      }
    }
    var files = new ArrayList<Restore>();
    var kept = new LinkedHashMap<>(changes);
    for (var e : target.entrySet()) {
      var path = e.getKey();
      var last = changes.containsKey(path) ? changes.get(path).after() : firstEver.get(path);
      files.add(new Restore(path, last, e.getValue()));
      boolean before = false; // changed before the request too
      for (int i = 0; i < index; i++) {
        before |= items.get(i) instanceof Checkpoint c && c.path().equals(path);
      }
      if (!before || firstEver.get(path).equals(e.getValue())) {
        kept.remove(path);
      } else {
        kept.put(path, new FileChange(path, firstEver.get(path), e.getValue()));
        // what was reviewed of later edits is gone with them: review again from the file's first
        // text
      }
    }
    var earlier = items.subList(0, index);
    var name =
        earlier.stream().noneMatch(i -> i instanceof User) && title.equals(titleOf(request.text()))
            ? UNTITLED
            : title;
    var back = new Session(id, name, earlier, Phase.IDLE, "", kept, mode, usage, Backend.NONE, times);
    return new Rewind(back, request.text(), files);
  }

  /**
   * This session with the user's review of {@code change}'s file ({@link FileChange#accept}, {@link
   * FileChange#reject}); a file rejected back to its first text is no longer changed.
   */
  public Session review(FileChange change) {
    var map = new LinkedHashMap<>(changes);
    if (change.before().equals(change.after())) {
      map.remove(change.path());
    } else {
      map.put(change.path(), change);
    }
    return new Session(id, title, items, phase, reply, map, mode, usage, backend, times);
  }

  /**
   * This session with no backend knowing it ({@link Backend#NONE}): after a rewind, a summary taken
   * in, or a memory the user dropped, the next request tells the backend the conversation again
   * ({@link Replay}).
   */
  public Session forgotten() {
    return backend.known()
        ? new Session(id, title, items, phase, reply, changes, mode, usage, Backend.NONE, times)
        : this;
  }

  /**
   * This session as backend {@code name} runs it: its backend kept when it is {@code name}'s, else
   * {@code name} with no conversation yet, which the backend's {@link AgentEvent.Backend} fills in.
   * A {@code name} of {@code ""} (a backend that does not say) changes nothing.
   */
  public Session runBy(String name) {
    Objects.requireNonNull(name, "name");
    return name.isEmpty() || backend.name().equals(name)
        ? this
        : new Session(
            id, title, items, phase, reply, changes, mode, usage, new Backend(name, ""), times);
  }

  /**
   * Whether another backend than {@code name} ran this session last, so {@code name} never heard
   * its conversation ({@link #runBy}): the next request tells it the conversation again ({@link
   * Replay}).
   */
  public boolean ranElsewhere(String name) {
    Objects.requireNonNull(name, "name");
    return !name.isEmpty() && !backend.name().isEmpty() && !backend.name().equals(name);
  }

  /** A sub-agent heard of for the first time: working, with nothing known of it yet. */
  private static SubAgent fresh(String id, Mode mode) {
    return new SubAgent(id, "", "", "", "", AgentState.RUNNING, 0, start(id, mode).working());
  }

  /**
   * {@code a} after {@code e}: fields it names replace the known ones, and its own session follows
   * the state; a sub-agent that finished or failed and is then closed stays finished or failed.
   */
  private static SubAgent update(SubAgent a, AgentEvent.SubAgent e, long at) {
    var child = a.session();
    if (e.state() == AgentState.STOPPED
        && (a.state() == AgentState.DONE || a.state() == AgentState.FAILED)) {
      e =
          new AgentEvent.SubAgent(
              e.id(), e.name(), e.role(), e.task(), e.model(), a.state(), ""); // closed once done
    }
    if (e.state() == AgentState.RUNNING
        || e.state() == AgentState.WAITING
        || e.state() == AgentState.BACKGROUND) {
      child = child.busy() ? child : child.working();
    } else if (child.busy()) {
      child =
          apply(
              child,
              new AgentEvent.Finished(
                  e.state() != AgentState.FAILED
                      ? ""
                      : e.error().isBlank() ? "The subagent failed" : e.error(),
                  e.state() == AgentState.STOPPED),
              at);
    }
    return new SubAgent(
        a.id(),
        or(e.name(), a.name()),
        or(e.role(), a.role()),
        or(e.task(), a.task()),
        or(e.model(), a.model()),
        e.state(),
        a.seconds(),
        child);
  }

  private static String or(String given, String known) {
    return given.isEmpty() ? known : given;
  }

  /**
   * {@code a} whose call has ended, its result {@code report} being its final words: a sub-agent
   * that said nothing of its own in the conversation (Claude Code's Task reports only through its
   * call) answers with them, so its card shows the report and {@link Replay} carries it. One that
   * said something keeps its own words.
   */
  private static SubAgent reported(SubAgent a, String report, long at) {
    var child = a.session();
    if (report.isBlank()
        || child.items().stream().anyMatch(i -> i instanceof Reply r && !r.text().isBlank())) {
      return a;
    }
    return a.session(apply(child, new AgentEvent.Text(REPORT, report), at));
  }

  /** The block a sub-agent's report is kept under, from its call's result or its task's end. */
  public static final String REPORT = "report";

  /** {@code a} after an event of its own: its conversation goes on, and its end ends it. */
  private static SubAgent enter(SubAgent a, AgentEvent inner, long at) {
    var child = apply(a.session(), inner, at);
    if (inner instanceof AgentEvent.Finished(var error, var stopped)) {
      return new SubAgent(
          a.id(),
          a.name(),
          a.role(),
          a.task(),
          a.model(),
          stopped ? AgentState.STOPPED : error.isEmpty() ? AgentState.DONE : AgentState.FAILED,
          a.seconds(),
          child);
    }
    return a.session(child);
  }

  /** The index of the sub-agent in {@code items} that is {@code agent} or holds it, or -1. */
  private static int holder(List<Item> items, String agent) {
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i) instanceof SubAgent a && a.holds(agent)) {
        return i;
      }
    }
    return -1;
  }

  /** Whether one of {@code calls} is in this session or one of its sub-agents'. */
  private boolean calls(List<String> calls) {
    for (var item : items) {
      if (item instanceof Tool t && calls.contains(t.call())
          || item instanceof SubAgent a && a.session().calls(calls)) {
        return true;
      }
    }
    return false;
  }

  /**
   * The changed files of a session, read only, kept as they are by every session made from it: a
   * step that changes no file copies none of them.
   */
  private static final class Frozen extends AbstractMap<String, FileChange> {
    private final Map<String, FileChange> map;

    private Frozen(Map<String, FileChange> map) {
      this.map = Collections.unmodifiableMap(map);
    }

    static Map<String, FileChange> of(Map<String, FileChange> changes) {
      return changes instanceof Frozen frozen ? frozen : new Frozen(new LinkedHashMap<>(changes));
    }

    @Override
    public Set<Entry<String, FileChange>> entrySet() {
      return map.entrySet();
    }

    @Override
    public FileChange get(Object key) {
      return map.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
      return map.containsKey(key);
    }

    @Override
    public int size() {
      return map.size();
    }
  }

  private static int lastIndex(List<Item> items, Predicate<Item> test) {
    for (int i = items.size() - 1; i >= 0; i--) {
      if (test.test(items.get(i))) {
        return i;
      }
    }
    return -1;
  }
}
