package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Questions;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.AgentRules;
import lotus.studio.domain.agent.Allowing;
import lotus.studio.domain.agent.Carried;
import lotus.studio.domain.agent.Compaction;
import lotus.studio.domain.agent.Mentions;
import lotus.studio.domain.agent.QuestionCard;
import lotus.studio.domain.agent.Restored;
import lotus.studio.domain.agent.SessionFile;
import lotus.studio.domain.agent.SessionLibrary;
import lotus.studio.domain.agent.Steering;
import lotus.studio.domain.agent.Working;
import lotus.studio.domain.agent.WorktreeSession;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.text.SelectedLines;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * The sessions with the agent: a new one, selecting one, typing in one, closing one, the mode the
 * next request runs with, sending that request, stopping the run and folding what the agent reports
 * back into the transcript. What runs is another feature's: this asks {@link RunAgent} and {@link
 * StopAgent}.
 *
 * <p>A folder that opens brings its sessions back: each is asked for by its id ({@link
 * LoadSession}), once the folder's own files say which are there ({@link ListSessions}), so a
 * session nothing was asked in comes back as the tab it was. A transcript is written when what
 * happened to it is a step — the user's request, a tool's call or result, the end of the run — and
 * never while text streams in ({@link #streams}), so a long reply is not written word by word.
 * Closing a session forgets its file, and with it what the engine remembered.
 */
@Singleton
public final class AgentHandler implements Handler<AgentMessage> {

  /** What is said when a request is sent with no model chosen. */
  public static final String NO_MODEL = "Set up a model or a key in Settings › AI to start.";

  /** What is said when a request is sent with no folder open. */
  public static final String NO_FOLDER = "Open a folder first: the agent works in one.";

  @Override
  public Class<AgentMessage> owns() {
    return AgentMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        RunAgent.class,
        StopAgent.class,
        AnswerAgent.class,
        CopyText.class,
        ListSessions.class,
        LoadSession.class,
        SaveSession.class,
        DeleteSession.class,
        RewindSession.class,
        ReadClock.class,
        SteerAgent.class,
        BackgroundCommand.class,
        SumUp.class,
        ForgetMemory.class,
        ReadContext.class,
        MakeWorktree.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, AgentMessage msg) {
    var a = s.agent();
    return switch (msg) {
      case AgentMessage.NewSession() -> Next.of(s.agent(a.start(Working.of(s.settings()).mode())));
      case AgentMessage.Select(var id) -> Next.of(s.agent(a.select(id)));
      case AgentMessage.Draft(var text) -> Next.of(s.agent(a.typed(text)));
      case AgentMessage.Close(var id) -> close(s, id);
      case AgentMessage.PutAway(var id) ->
          Next.of(
              s.agent(AgentRules.putAway(a, id, s.folder().root().map(Path::toString).orElse(""))));
      case AgentMessage.Compact() -> compact(s);
      case AgentMessage.Summed(var id, var summary) -> summed(s, id, summary);
      case AgentMessage.Compacted(var id, var forgotten) ->
          Next.of(s.notice(forgotten.fold(x -> COMPACTED, why -> NOT_FORGOTTEN + why)));
      case AgentMessage.NewWorktreeSession() -> newWorktreeSession(s);
      case AgentMessage.WorktreeMade(var repo, var made) -> worktreeMade(s, made);
      case AgentMessage.ShowContext() -> showContext(s);
      case AgentMessage.ContextRead(var id, var context) -> Next.of(contextRead(s, id, context));
      case AgentMessage.CloseContext() ->
          Next.of(s.agent(a.inspect(a.inspect().carried(Optional.empty()))));
      case AgentMessage.ShowBeside(var overview) ->
          Next.of(s.agent(a.panels(a.panels().overview(overview))));
      case AgentMessage.Rename(var id) ->
          Next.of(
              s.agent(a.renaming(a.find(id).map(found -> new Agent.Renaming(id, found.title())))));
      case AgentMessage.RenameTitle(var title) ->
          Next.of(
              s.agent(a.renaming(a.renaming().map(r -> new Agent.Renaming(r.session(), title)))));
      case AgentMessage.SaveTitle() -> saveTitle(s);
      case AgentMessage.CancelRename() -> Next.of(s.agent(a.renaming(Optional.empty())));
      case AgentMessage.ModePicked(var mode) -> Next.of(s.agent(a.mode(mode)));
      case AgentMessage.ModelPicked(var model, var effort) ->
          Next.of(s.agent(a.model(model, effort)));
      case AgentMessage.Show(var beside) -> Next.of(s.agent(a.beside(beside)));
      case AgentMessage.Flip(var key) -> Next.of(s.agent(a.flip(key)));
      case AgentMessage.Revert(var id, var index) -> revert(s, id, index);
      case AgentMessage.Reverted(var id, var index, var outcome) -> reverted(s, id, index, outcome);
      case AgentMessage.Send() -> send(s);
      case AgentMessage.Queue() -> queue(s);
      case AgentMessage.Tell(var id, var text) -> tell(s, id, text);
      case AgentMessage.SteerAnswered(var id, var steer, var taken) ->
          steerAnswered(s, id, steer, taken);
      case AgentMessage.Unqueue(var id, var index) -> unqueue(s, id, index);
      case AgentMessage.EditQueued(var id, var index) -> editQueued(s, id, index);
      case AgentMessage.Stop() -> stop(s);
      case AgentMessage.Allow(var allowed) -> allow(s, allowed);
      case AgentMessage.AnswerQuestion(var call, var picks) -> answerQuestion(s, call, picks);
      case AgentMessage.Asking(var call, var step) -> asking(s, call, step);
      case AgentMessage.Answer(var submit) -> answer(s, submit);
      case AgentMessage.MentionOpenFile() -> Next.of(mentionOpenFile(s));
      case AgentMessage.MentionProblems() -> Next.of(mentionProblems(s));
      case AgentMessage.MentionLines() -> Next.of(mentionLines(s));
      case AgentMessage.AllowAlways() -> allowAlways(s);
      case AgentMessage.Background() -> background(s);
      case AgentMessage.Backgrounded(var id, var moved) ->
          Next.of(
              moved.fold(
                  done -> done ? s : s.notice(NO_COMMAND),
                  error -> s.notice("Could not move the command to the background: " + error)));
      case AgentMessage.CopyCode(var code) ->
          Next.of(s, Requests.ask(new CopyText(code), AgentMessage.Copied::new));
      case AgentMessage.Copied(var outcome) ->
          Next.of(outcome.fold(copied -> s, error -> s.notice(error)));
      case AgentMessage.Readiness(var ready) -> Next.of(s.agent(a.ready(ready)));
      case AgentMessage.Started(var id, var outcome) -> started(s, id, outcome);
      case AgentMessage.Event(var id, var event, var at) -> event(s, id, event, at);
      case AgentMessage.Sent(var id, var at) ->
          Next.of(a.find(id).map(found -> s.agent(a.with(found.sent(at)))).orElse(s));
      case AgentMessage.Restore(var root, var ids, var shown, var drafts) ->
          restore(s, root, ids, shown, drafts);
      case AgentMessage.Listed(var root, var ids, var files) -> listed(s, root, ids, files);
      case AgentMessage.Loaded(var root, var id, var saved) -> loaded(s, root, id, saved);
      case AgentMessage.Saved(var id, var written) ->
          Next.of(
              written.fold(
                  at -> s.agent(a.library(a.library().written(id, at))),
                  error -> s.notice("Could not keep the session: " + error)));
      case AgentMessage.Forgotten(var id, var done) ->
          Next.of(
              done.fold(
                  ok -> s.agent(a.library(a.library().forgotten(id))),
                  error -> s.notice("Could not forget the session: " + error)));
      case AgentMessage.Reopen(var id) -> reopen(s, id);
      case AgentMessage.Tick() ->
          Next.of(s, Requests.ask(new ReadClock(), r -> new AgentMessage.Clock(r, true)));
      case AgentMessage.Clock(var now, var ticking) -> clock(s, now, ticking);
    };
  }

  /**
   * The title typed in the Rename Session dialog given to its session, which is written, and the
   * dialog closed; a blank title changes nothing and leaves the dialog open, and the same title
   * only closes it.
   */
  private static Next<Studio, Message> saveTitle(Studio s) {
    var a = s.agent();
    var editing = a.renaming();
    if (editing.isEmpty() || editing.get().title().isBlank()) {
      return Next.of(s);
    }
    var closed = a.renaming(Optional.empty());
    var r = editing.get();
    var session = a.find(r.session());
    var title = r.title().strip();
    if (session.isEmpty() || session.get().title().equals(title)) {
      return Next.of(s.agent(closed));
    }
    var renamed = session.get().titled(title);
    return Next.of(s.agent(closed.with(renamed)), keep(s.folder().root(), renamed));
  }

  /** How often the clock is read for the ages the Agent view's sidebar shows. */
  public static final Duration MINUTE = Duration.ofMinutes(1);

  /**
   * The clock read: the sidebar's ages count from it. When a {@link AgentMessage.Tick} asked, or at
   * the first reading, the next tick is set a {@link #MINUTE} on, so one tick runs at a time.
   */
  private static Next<Studio, Message> clock(Studio s, Result<Long> now, boolean ticking) {
    var a = s.agent();
    var read = now.fold(t -> a.library().now(t), why -> a.library());
    var state = read == a.library() ? s : s.agent(a.library(read));
    return ticking ? Next.of(state, Cmd.after(MINUTE, new AgentMessage.Tick())) : Next.of(state);
  }

  /**
   * Session {@code id} of the sidebar pressed: one open is shown; one kept on disk opens after the
   * others, shown, and its file is read into it. Nothing opens with no folder open.
   */
  private static Next<Studio, Message> reopen(Studio s, String id) {
    var a = s.agent();
    if (a.find(id).isPresent()) {
      return Next.of(s.agent(a.select(id)));
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s);
    }
    return Next.of(
        s.agent(a.reopened(id)),
        Requests.ask(new LoadSession(root, id), r -> new AgentMessage.Loaded(root, id, r)));
  }

  /**
   * The request typed in the session shown sent: it is added to the transcript, the engine is asked
   * to run it, and the conversation it joins is written. While the session works it waits above the
   * composer to steer, and goes into the running turn once the agent waits on a call ({@link
   * #release}). Nothing is sent with no folder open; the draft is only taken out when the request
   * is. A model that is not ready yet is the engine's to report, so the request is always tried and
   * its answer is what the user reads.
   */
  private static Next<Studio, Message> send(Studio s) {
    var a = s.agent();
    var text = a.draft().strip();
    if (text.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var session = a.session();
    var id = session.id();
    if (session.busy()) {
      var steers = new ArrayList<>(a.waiting().steers(id));
      steers.add(text);
      return release(Next.of(s.agent(a.typed("").waiting(a.waiting().steers(id, steers)))), id);
    }
    return run(s.agent(a.typed("")), id, text);
  }

  /**
   * {@code text} told to session {@code id} as if typed and sent there: while it works it waits to
   * steer, else it runs as the next request. Nothing happens with no folder open, no such session,
   * or nothing to tell.
   */
  private static Next<Studio, Message> tell(Studio s, String id, String text) {
    var a = s.agent();
    var session = a.find(id);
    var told = text.strip();
    if (told.isEmpty() || session.isEmpty() || s.folder().root().isEmpty()) {
      return Next.of(s);
    }
    if (session.get().busy()) {
      var steers = new ArrayList<>(a.waiting().steers(id));
      steers.add(told);
      return release(Next.of(s.agent(a.waiting(a.waiting().steers(id, steers)))), id);
    }
    return run(s, id, told);
  }

  /**
   * {@code text} sent in idle session {@code id}: it is added to the transcript, the engine is
   * asked to run it in the session's mode, and the conversation it joins is written.
   */
  private static Next<Studio, Message> run(Studio s, String id, String text) {
    var a = s.agent();
    var root = s.folder().root();
    var session = a.find(id);
    if (root.isEmpty() || session.isEmpty() || session.get().busy()) {
      return Next.of(s);
    }
    var before = session.get();
    var sent = before.ask(text);
    return Next.of(
        s.agent(a.with(sent)),
        Requests.ask(
                new RunAgent(
                    s.crew().root(id, root.get()),
                    before,
                    text,
                    before.mode(),
                    s.crew().runsOn(id)),
                r -> new AgentMessage.Started(id, r))
            .combine(keep(root, sent)));
  }

  /**
   * The request typed in the session shown queued (⌘↩): while the session works it waits for the
   * turn's end, after what waits already; idle, it is sent as Enter sends it.
   */
  private static Next<Studio, Message> queue(Studio s) {
    var a = s.agent();
    var text = a.draft().strip();
    var session = a.session();
    if (text.isEmpty() || !session.busy()) {
      return send(s);
    }
    var id = session.id();
    return Next.of(s.agent(a.typed("").waiting(a.waiting().queued(id, List.of(text), false))));
  }

  /**
   * Session {@code id}'s backend answered about steer {@code steer}: taken, the next steer waiting
   * in the transcript is handed over, or else the next request waiting to steer; refused, that
   * steer and those sent after it leave the transcript and wait for the turn's end, ahead of the
   * requests still waiting to steer. An answer about a turn that ended meanwhile changes nothing:
   * its steers were settled then.
   */
  private static Next<Studio, Message> steerAnswered(
      Studio s, String id, String steer, boolean taken) {
    var a = s.agent();
    var session = a.find(id);
    if (session.isEmpty() || !a.waiting().sending(id).equals(Optional.of(steer))) {
      return Next.of(s);
    }
    var waiting = a.waiting().sending(id, Optional.empty());
    if (!taken) {
      var back = session.get().withdraw(steer);
      var later = waiting.queued(id, back.requests(), false).queued(id, waiting.steers(id), false);
      return Next.of(s.agent(a.with(back.session()).waiting(later.steers(id, List.of()))));
    }
    var after =
        session.get().waiting().stream().dropWhile(x -> !x.id().equals(steer)).skip(1).findFirst();
    var next = s.agent(a.waiting(waiting));
    return after.map(x -> handOver(next, id, x)).orElseGet(() -> release(Next.of(next), id));
  }

  /**
   * Request {@code index} waiting in session {@code id} taken back: it goes into the composer when
   * the session is shown and nothing is written there.
   */
  private static Next<Studio, Message> unqueue(Studio s, String id, int index) {
    var a = s.agent();
    var taken = a.waiting().unqueued(id, index);
    if (taken.isEmpty()) {
      return Next.of(s);
    }
    var rest = a.waiting(taken.get().rest());
    return Next.of(
        s.agent(
            a.draft().isBlank() && a.session().id().equals(id)
                ? rest.typed(id, taken.get().text())
                : rest));
  }

  /**
   * Request {@code index} waiting in the shown session {@code id} edited: it leaves the line and
   * goes into the composer, before what is written there.
   */
  private static Next<Studio, Message> editQueued(Studio s, String id, int index) {
    var a = s.agent();
    if (!a.session().id().equals(id)) {
      return Next.of(s);
    }
    return Next.of(
        a.waiting()
            .unqueued(id, index)
            .map(x ->
                s.agent(
                    a.waiting(x.rest()).typed(id, Steering.given(List.of(x.text()), a.draft(id)))))
            .orElse(s));
  }

  /**
   * {@code next} and, when session {@code id}'s agent waits on a call (a command, or a sub-agent it
   * handed work to) and no steer is being handed over, the first request waiting to steer handed
   * into its turn, so the model reads it when the call is done.
   */
  private static Next<Studio, Message> release(Next<Studio, Message> next, String id) {
    var s = next.state();
    var a = s.agent();
    var waiting = a.waiting().steers(id);
    var session = a.find(id);
    if (waiting.isEmpty()
        || session.isEmpty()
        || session.get().phase() != Session.Phase.RUNNING
        || a.waiting().sending(id).isPresent()
        || !Steering.waitsOnCall(session.get())) {
      return next;
    }
    var rest = new ArrayList<>(waiting);
    var steered = session.get().steer(rest.removeFirst());
    var handed =
        handOver(
            s.agent(a.with(steered).waiting(a.waiting().steers(id, rest))),
            id,
            steered.waiting().getLast());
    return Next.of(handed.state(), next.cmd().combine(handed.cmd()));
  }

  /** {@code s} asking session {@code id}'s backend to take {@code steer} into its running turn. */
  private static Next<Studio, Message> handOver(Studio s, String id, Session.Steer steer) {
    var a = s.agent();
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s);
    }
    return Next.of(
        s.agent(a.waiting(a.waiting().sending(id, Optional.of(steer.id())))),
        Requests.ask(
            new SteerAgent(s.crew().root(id, root.get()), id, steer.id(), steer.text()),
            r ->
                new AgentMessage.SteerAnswered(
                    id, steer.id(), r.fold(taken -> taken, e -> false))));
  }

  /**
   * {@code next} and, when session {@code id} is idle with requests waiting for its turn's end, the
   * first of them sent: a request queued while the agent worked goes out when its turn ends.
   */
  private static Next<Studio, Message> drain(Next<Studio, Message> next, String id) {
    var s = next.state();
    var a = s.agent();
    var waiting = a.waiting().queue(id);
    if (waiting.isEmpty() || a.find(id).map(Session::busy).orElse(true)) {
      return next;
    }
    var rest = new ArrayList<>(waiting);
    var request = rest.removeFirst();
    var sent = run(s.agent(a.waiting(a.waiting().queue(id, rest))), id, request);
    return Next.of(sent.state(), next.cmd().combine(sent.cmd()));
  }

  /**
   * The session shown stopped: the engine is asked to stop it and reports that it ended, which is
   * the event that puts it back to resting. Nothing is asked while it rests.
   */
  private static Next<Studio, Message> stop(Studio s) {
    var session = s.agent().session();
    if (!session.busy()) {
      return Next.of(s);
    }
    return Next.of(
        s,
        Requests.ask(new StopAgent(session.id()), r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * Every call the session shown waits for allowed or denied at once, and the turn going on. With
   * no call waiting nothing is asked.
   */
  private static Next<Studio, Message> allow(Studio s, boolean allowed) {
    var a = s.agent();
    var session = a.session();
    var asking = session.asking();
    if (asking.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var answers = new LinkedHashMap<String, Boolean>();
    for (var call : asking) {
      answers.put(call.call(), allowed);
    }
    var going = session.answered();
    return Next.of(
        s.agent(a.with(going)),
        Requests.ask(
            new AnswerAgent(
                s.crew().root(session.id(), root.get()), session.id(), answers, a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * The agent's question answered: the call runs with the input the answers make ({@link
   * Questions#answered}), the transcript is told what it now runs with, and the turn goes on.
   */
  private static Next<Studio, Message> answerQuestion(
      Studio s, String call, List<Questions.Pick> picks) {
    var a = s.agent();
    var session = a.session();
    Optional<Session.Tool> asked =
        session.asking().stream().filter(t -> t.call().equals(call)).findFirst();
    if (asked.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var tool = asked.get();
    var answered =
        Questions.parse(tool.input()).map(q -> q.answered(tool.input(), picks)).orElse("");
    if (answered.isEmpty()) {
      return Next.of(s);
    }
    var going =
        Session.apply(
            session.answered(), new AgentEvent.ToolCall(call, Questions.TOOL, answered, ""));
    return Next.of(
        s.agent(a.with(going)),
        Requests.ask(
            new AnswerAgent(
                s.crew().root(session.id(), root.get()),
                session.id(),
                Map.of(call, true),
                Map.of(call, answered),
                a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * Every call the session shown waits for allowed, as {@link #allow} does, and a rule for each
   * added to the commands allowed without asking ({@link Allowing}), kept in the settings.
   */
  private static Next<Studio, Message> allowAlways(Studio s) {
    var asking = s.agent().session().asking();
    if (asking.isEmpty()) {
      return Next.of(s);
    }
    var allowed = allow(s, true);
    var rules = Allowing.rules(asking);
    if (rules.isEmpty()) {
      return allowed;
    }
    var list = s.settings().options().text(ALLOWED);
    return Next.of(
        allowed.state(),
        allowed
            .cmd()
            .combine(Requests.send(new SettingsMessage.Set(ALLOWED, Allowing.with(list, rules)))));
  }

  /** The setting that lists the commands allowed without asking. */
  static final String ALLOWED = "agent.allowed_commands";

  /** What is said when Compact Conversation finds nothing asked since the last summary. */
  public static final String NOTHING_TO_SUM = "Nothing was asked since the last summary.";

  /** What is said when a summary of the session is already being made. */
  public static final String SUMMING = "The conversation is being summed up.";

  /** What is said once a summary went in. */
  public static final String COMPACTED =
      "Summed up: from here on the model reads the summary and what follows it.";

  /** What is said when a summary went in but the engine could not forget the rest. */
  static final String NOT_FORGOTTEN = "Summed up, but the agent still remembers the rest: ";

  /** What is said when the model could not sum the conversation up. */
  static final String NOT_SUMMED = "Could not sum up the conversation: ";

  /** What is said when New Session in a Worktree is asked outside a git repository. */
  public static final String NOT_A_REPOSITORY =
      "A session in a worktree needs the folder to be in a git repository.";

  /**
   * A worktree asked for beside the open folder's checkout, for a new session; outside a git
   * repository it is said instead.
   */
  private static Next<Studio, Message> newWorktreeSession(Studio s) {
    if (s.folder().root().isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    return s.git()
        .top()
        .map(top ->
            Next.<Studio, Message>of(
                s, Requests.ask(new MakeWorktree(top), r -> new AgentMessage.WorktreeMade(top, r))))
        .orElseGet(() -> Next.of(s.notice(NOT_A_REPOSITORY)));
  }

  /**
   * The worktree made: its folder opens, which starts a fresh session there, and the sessions are
   * shown beside the code; one that could not be made is said.
   */
  private static Next<Studio, Message> worktreeMade(Studio s, Result<WorktreeSession> made) {
    return made.fold(
        w -> {
          var told =
              Notify.show(
                  s.agent(s.agent().beside(true)),
                  Kit.Tone.SUCCESS,
                  "New worktree",
                  "This session works in "
                      + w.folder()
                      + " on the branch "
                      + w.branch()
                      + ". Merge it when you are done.");
          return Next.of(
              told.state(),
              Cmd.batch(told.cmd(), Requests.send(new FilesMessage.Open(w.folder()))));
        },
        why -> Notify.show(s, Kit.Tone.ERROR, "Could not start a session in a worktree", why));
  }

  /**
   * The dialog of what a request of the shown session carries opened, and its backend asked what it
   * loads.
   */
  private static Next<Studio, Message> showContext(Studio s) {
    var a = s.agent();
    var id = a.session().id();
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    return Next.of(
        s.agent(a.inspect(a.inspect().carried(Optional.of(Carried.reading(id))))),
        Requests.ask(
            new ReadContext(s.crew().root(id, root.get()), id),
            r -> new AgentMessage.ContextRead(id, r)));
  }

  /**
   * What session {@code id}'s backend loads, shown when the dialog is still open on that session; a
   * dialog shut or opened on another session meanwhile is left as it is.
   */
  private static Studio contextRead(Studio s, String id, Result<Context> read) {
    var a = s.agent();
    var open = a.inspect().carried().filter(c -> c.session().equals(id));
    if (open.isEmpty()) {
      return s;
    }
    var shown =
        read.fold(
            c -> new Carried(id, Optional.of(c), ""),
            why -> new Carried(id, Optional.empty(), why));
    return s.agent(a.inspect(a.inspect().carried(Optional.of(shown))));
  }

  /**
   * The shown session's conversation summed up (Compact Conversation): the model is asked in the
   * background while the session goes on. Nothing is asked with no folder open, while a summary is
   * being made, or when nothing was asked since the last summary.
   */
  private static Next<Studio, Message> compact(Studio s) {
    var a = s.agent();
    var session = a.session();
    var id = session.id();
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    if (a.waiting().summing(id).isPresent()) {
      return Next.of(s.notice(SUMMING));
    }
    var asked = Compaction.start(session);
    if (asked.isEmpty()) {
      return Next.of(s.notice(NOTHING_TO_SUM));
    }
    return Next.of(
        s.agent(a.waiting(a.waiting().summing(id, asked))).notice(SUMMING),
        Requests.ask(
            new SumUp(root.get(), id, asked.get().request(session)),
            r -> new AgentMessage.Summed(id, r)));
  }

  /**
   * The summary asked of session {@code id} came back: it waits for the session to be idle, then
   * goes in ({@link #settle}); one whose conversation changed meanwhile is dropped, and a failure
   * is said.
   */
  private static Next<Studio, Message> summed(Studio s, String id, Result<String> summary) {
    var a = s.agent();
    var asked = a.waiting().summing(id);
    var session = a.find(id);
    if (asked.isEmpty() || asked.get().summary().isPresent() || session.isEmpty()) {
      return Next.of(s);
    }
    var cleared = s.agent(a.waiting(a.waiting().summing(id, Optional.empty())));
    if (summary instanceof Result.Err<String>(var why)) {
      return Next.of(cleared.notice(NOT_SUMMED + why));
    }
    var made = asked.get().made(summary.fold(x -> x, why -> ""));
    if (!made.fits(session.get())) {
      return Next.of(cleared);
    }
    return settle(Next.of(s.agent(a.waiting(a.waiting().summing(id, Optional.of(made))))), id);
  }

  /**
   * {@code next} with session {@code id}'s summary taken in when it is due ({@link
   * Compaction#due}): it goes into the transcript, the transcript is written, and the engine
   * forgets the conversation, so the next request carries the summary and what followed it; a
   * summary whose conversation is gone is dropped.
   */
  private static Next<Studio, Message> settle(Next<Studio, Message> next, String id) {
    var s = next.state();
    var a = s.agent();
    var c = a.waiting().summing(id);
    var session = a.find(id);
    var root = s.folder().root();
    if (c.isEmpty() || c.get().summary().isEmpty() || session.isEmpty()) {
      return next;
    }
    if (!c.get().fits(session.get()) || root.isEmpty()) {
      return Next.of(s.agent(a.waiting(a.waiting().summing(id, Optional.empty()))), next.cmd());
    }
    if (!c.get().due(session.get())) {
      return next;
    }
    var taken = c.get().take(session.get());
    var after = a.with(taken);
    after = after.waiting(after.waiting().summing(id, Optional.empty()));
    return Next.of(
        s.agent(after),
        Cmd.batch(
            next.cmd(),
            keep(root, taken),
            Requests.ask(
                new ForgetMemory(root.get(), id), r -> new AgentMessage.Compacted(id, r))));
  }

  /** What the user is told when no command runs to move to the background. */
  public static final String NO_COMMAND = "No command is running to move to the background.";

  /**
   * The command the session shown runs moved to the background; nothing is asked while it rests.
   */
  private static Next<Studio, Message> background(Studio s) {
    var session = s.agent().session();
    if (!session.busy()) {
      return Next.of(s.notice(NO_COMMAND));
    }
    var id = session.id();
    return Next.of(
        s, Requests.ask(new BackgroundCommand(id), r -> new AgentMessage.Backgrounded(id, r)));
  }

  /**
   * The lines the selection in the file shown touches mentioned in the draft, as {@code
   * @path:from-to}; as is when no saved file is shown. The agent reads the file on disk, so unsaved
   * edits are said.
   */
  private static Studio mentionLines(Studio s) {
    var a = s.agent();
    var shown = s.editors().current().filter(t -> !t.untitled());
    if (shown.isEmpty() || !(shown.get() instanceof Tab.Doc d)) {
      return s;
    }
    var lines = SelectedLines.of(d.text(), d.caret().start(), d.caret().end());
    var next =
        s.agent(
            a.typed(
                Mentions.lines(
                    a.draft(), relative(s, d.file()), lines.first() + 1, lines.last() + 1)));
    return d.dirty() ? next.notice(UNSAVED_LINES) : next;
  }

  /** What the user is told when the lines mentioned have edits the file on disk lacks. */
  public static final String UNSAVED_LINES =
      "Unsaved changes: save the file so the agent reads these lines.";

  /** The file shown mentioned in the draft; as is when no saved file is shown. */
  private static Studio mentionOpenFile(Studio s) {
    var a = s.agent();
    return shownFile(s)
        .map(f -> s.agent(a.typed(Mentions.file(a.draft(), relative(s, f)))))
        .orElse(s);
  }

  /** The problems of the file shown added to the draft; with none, the user is told so. */
  private static Studio mentionProblems(Studio s) {
    var a = s.agent();
    var file = shownFile(s);
    var found = file.map(f -> s.lsp().problems().getOrDefault(f, List.of())).orElse(List.of());
    if (found.isEmpty()) {
      return s.notice(NO_PROBLEMS);
    }
    return s.agent(a.typed(Mentions.problems(a.draft(), relative(s, file.get()), found)));
  }

  /** What the user is told when the file shown has no problems to mention. */
  public static final String NO_PROBLEMS = "The language server reports no problems for this file.";

  private static Optional<Path> shownFile(Studio s) {
    return s.editors().current().filter(t -> !t.untitled()).map(Tab::file);
  }

  private static String relative(Studio s, Path file) {
    return s.folder().root().map(r -> Mentions.relative(r, file)).orElse(file.toString());
  }

  /** {@code step} taken on the card of the question call {@code call}, when it still asks. */
  private static Next<Studio, Message> asking(Studio s, String call, QuestionCard.Step step) {
    var a = s.agent();
    return QuestionCard.asked(a.session()).stream()
        .filter(x -> x.call().equals(call))
        .findFirst()
        .map(x ->
            Next.<Studio, Message>of(
                s.agent(a.card(call, QuestionCard.step(a.card(call), x.questions(), step)))))
        .orElse(Next.of(s));
  }

  /**
   * The session shown's questions answered with what its cards hold, once every question has an
   * answer; or dismissed, every call waiting denied. Either way the cards are cleared and the turn
   * goes on.
   */
  private static Next<Studio, Message> answer(Studio s, boolean submit) {
    var a = s.agent();
    var session = a.session();
    var asked = QuestionCard.asked(session);
    if (session.asking().isEmpty() || submit && !QuestionCard.complete(asked, a.cards())) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var answers = new LinkedHashMap<String, Boolean>();
    session.asking().forEach(t -> answers.put(t.call(), submit));
    var inputs = submit ? QuestionCard.inputs(asked, a.cards()) : Map.<String, String>of();
    var going = session.answered();
    for (var e : inputs.entrySet()) {
      going =
          Session.apply(
              going, new AgentEvent.ToolCall(e.getKey(), Questions.TOOL, e.getValue(), ""));
    }
    var cleared = a;
    for (var x : asked) {
      cleared = cleared.card(x.call(), QuestionCard.NONE);
    }
    return Next.of(
        s.agent(cleared.with(going)),
        Requests.ask(
            new AnswerAgent(
                s.crew().root(session.id(), root.get()), session.id(), answers, inputs, a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * A run that could not start is said, and its session put back to resting; what waited to steer
   * it waits for the next turn ({@link Steering#ended}).
   */
  private static Next<Studio, Message> started(Studio s, String id, Result<Void> outcome) {
    var a = s.agent();
    return outcome.fold(
        ok -> Next.of(s),
        error ->
            Next.of(
                s.notice(error)
                    .agent(
                        a.find(id)
                            .filter(Session::busy)
                            .map(session ->
                                Steering.ended(
                                    a,
                                    session,
                                    new AgentEvent.Finished(Session.INTERRUPTED, false)))
                            .orElse(a))));
  }

  /**
   * What the agent reported, received at {@code at}, folded into its session's transcript, and the
   * transcript written when what came ends a step rather than adding to a streamed reply. A turn
   * that ends settles the requests that waited on it ({@link Steering#ended}) and, when it finished
   * well, sends the first of those waiting for its end; a call that starts hands in what waits to
   * steer ({@link #release}).
   */
  private static Next<Studio, Message> event(Studio s, String id, AgentEvent event, long at) {
    var a = s.agent();
    var session = a.find(id);
    if (session.isEmpty()) {
      return Next.of(s);
    }
    var after =
        event instanceof AgentEvent.Finished f
            ? Steering.ended(a, session.get(), f, at)
            : a.with(Session.apply(session.get(), event, at));
    var changed = after.find(id).orElseThrow();
    var state = s.agent(after);
    Next<Studio, Message> next =
        streams(event) ? Next.of(state) : Next.of(state, keep(s.folder().root(), changed));
    if (event instanceof AgentEvent.Finished) {
      next = settle(next, id);
    }
    if (event instanceof AgentEvent.Finished(var error, var stopped)
        && error.isEmpty()
        && !stopped) {
      next = drain(next, id);
    }
    return release(next, id);
  }

  /**
   * Whether {@code event} only adds to what is being streamed, so the transcript it lands in is not
   * worth writing yet: more of a reply's or of the model's reasoning's text, a sub-agent's too.
   */
  private static boolean streams(AgentEvent event) {
    return switch (event) {
      case AgentEvent.Text(var block, var delta) -> true;
      case AgentEvent.Thinking(var block, var delta) -> true;
      case AgentEvent.Within(var agent, var inner) -> streams(inner);
      case AgentEvent.ToolCall(var call, var name, var input, var path) -> false;
      case AgentEvent.ToolResult(var call, var output, var outcome) -> false;
      case AgentEvent.Approval(var reply, var calls) -> false;
      case AgentEvent.FileChanged(var path, var before, var after) -> false;
      case AgentEvent.Usage(var context, var cached, var output, var window) -> false;
      case AgentEvent.Limits(var backend, var limits) -> false;
      case AgentEvent.Spent(var dollars) -> false;
      case AgentEvent.Call call -> false;
      case AgentEvent.Note(var text) -> false;
      case AgentEvent.Model(var model) -> false;
      case AgentEvent.Status(var text) -> false;
      case AgentEvent.Steered(var id) -> false;
      case AgentEvent.Todos(var todos) -> false;
      case AgentEvent.SubAgent(
              var id,
              var name,
              var role,
              var task,
              var model,
              var state,
              var error) ->
          false;
      case AgentEvent.Backend(var name, var id) -> false;
      case AgentEvent.Finished(var error, var stopped) -> false;
    };
  }

  /**
   * Session {@code id} closed: its file is forgotten, so the next launch does not bring it back.
   */
  private static Next<Studio, Message> close(Studio s, String id) {
    var a = s.agent();
    var closed = a.close(id);
    if (closed == a) {
      return Next.of(s);
    }
    var root = s.folder().root();
    return root.isEmpty()
        ? Next.of(s.agent(closed))
        : Next.of(
            s.agent(closed),
            Requests.ask(new DeleteSession(root, id), r -> new AgentMessage.Forgotten(id, r)));
  }

  /**
   * The folder that opened brings its sessions back: the ids it was left with become the panel's
   * sessions at once, each as an empty one until its file is read. With none named, the folder's
   * own files are listed and those come back.
   */
  private static Next<Studio, Message> restore(
      Studio s, Optional<Path> root, List<String> ids, int shown, Map<String, String> drafts) {
    if (root.isEmpty() || !root.equals(s.folder().root())) {
      return Next.of(s);
    }
    var a = s.agent();
    a = a.library(SessionLibrary.EMPTY.now(a.library().now()));
    var restored =
        ids.isEmpty()
            ? AgentRules.restored(a, List.of(Session.start("s1", a.mode())), 0, Map.of())
            : AgentRules.restored(a, AgentRules.empty(ids, a.mode()), shown, drafts);
    return Next.of(
        s.agent(restored),
        Requests.ask(new ListSessions(root), r -> new AgentMessage.Listed(root, ids, r)));
  }

  /**
   * The folder's kept sessions listed: the ones it names are read, each by its own file; with none
   * named, the newest are the ones that come back. A file that cannot be read is said, and its
   * session comes back empty.
   */
  private static Next<Studio, Message> listed(
      Studio s, Optional<Path> root, List<String> ids, Result<List<SessionFile>> files) {
    if (root.isEmpty() || !root.equals(s.folder().root())) {
      return Next.of(s);
    }
    return files.fold(
        list -> {
          var readable = new HashSet<String>();
          int damaged = 0;
          for (var file : list) {
            if (file.summary().isOk()) {
              readable.add(file.id());
            } else {
              damaged++;
            }
          }
          var listedState = s.agent(s.agent().library(s.agent().library().listed(list)));
          var state = ids.isEmpty() ? restoreFromDisk(listedState, list, readable) : listedState;
          var a = state.agent();
          boolean first = a.library().now() == 0;
          Cmd<Message> cmd = Requests.ask(new ReadClock(), r -> new AgentMessage.Clock(r, first));
          for (var session : a.sessions()) {
            if (readable.contains(session.id())) {
              var id = session.id();
              cmd =
                  cmd.combine(
                      Requests.ask(
                          new LoadSession(root, id), r -> new AgentMessage.Loaded(root, id, r)));
            }
          }
          if (damaged > 0) {
            state =
                state.notice(
                    damaged == 1
                        ? "1 session kept for this folder cannot be read"
                        : damaged + " sessions kept for this folder cannot be read");
          }
          return Next.of(state, cmd);
        },
        why -> Next.of(s.notice("Could not read the folder's sessions: " + why)));
  }

  /**
   * {@code s} with the sessions the folder kept but did not name, oldest first, the newest shown:
   * the panel comes back as it was last left on it.
   */
  private static Studio restoreFromDisk(Studio s, List<SessionFile> files, Set<String> readable) {
    var ids = new ArrayList<String>();
    for (var file : SessionFile.newestFirst(files)) {
      if (readable.contains(file.id())) {
        ids.add(file.id());
      }
    }
    if (ids.isEmpty()) {
      return s;
    }
    Collections.reverse(ids);
    var a = s.agent();
    return s.agent(
        AgentRules.restored(a, AgentRules.empty(ids, a.mode()), ids.size() - 1, Map.of()));
  }

  /** One session read back: it takes the place its tab already holds. */
  private static Next<Studio, Message> loaded(
      Studio s, Optional<Path> root, String id, Result<SavedSession> saved) {
    if (root.isEmpty() || !root.equals(s.folder().root())) {
      return Next.of(s);
    }
    return saved.fold(
        read -> {
          var a = s.agent().with(read.session());
          return Next.of(
              s.agent(
                  a.library(
                      a.library().readBack(read.session().id(), read.session().items().size()))));
        },
        why -> Next.of(s.notice("Could not read a kept session: " + why)));
  }

  /**
   * The transcript of {@code session} written, once what happened to it is a step; nothing while no
   * folder is open, which keeps nothing.
   */
  private static Cmd<Message> keep(Optional<Path> root, Session session) {
    return root.map(folder ->
            Requests.ask(
                new SaveSession(root, session.id(), session),
                r -> new AgentMessage.Saved(session.id(), r)))
        .orElseGet(Cmd::none);
  }

  /**
   * Session {@code id}'s request at {@code index}, while the session is idle and has a folder to
   * work in: the files the agent changed since are put back ({@link RewindSession}); nothing else
   * changes until they are.
   */
  private static Next<Studio, Message> revert(Studio s, String id, int index) {
    var root = s.folder().root();
    var session = revertible(s, id, index);
    if (session.isEmpty() || root.isEmpty()) {
      return Next.of(s);
    }
    var files = session.get().rewind(index).files();
    return Next.of(
        s,
        Requests.ask(
            new RewindSession(root.get(), id, files),
            r -> new AgentMessage.Reverted(id, index, r)));
  }

  /**
   * Session {@code id} rewound to before its request at {@code index} once its files are back: the
   * conversation from the request on goes, the request is back in the composer, and the session is
   * written; a file kept as the user left it is said in a notice.
   */
  private static Next<Studio, Message> reverted(
      Studio s, String id, int index, Result<Restored> outcome) {
    var session = revertible(s, id, index);
    if (session.isEmpty()) {
      return Next.of(s);
    }
    return outcome.fold(
        restored -> {
          var rewind = session.get().rewind(index);
          var state = s.agent(s.agent().with(rewind.session()).typed(id, rewind.request()));
          if (!restored.conflicts().isEmpty()) {
            state =
                state.notice(
                    "Reverted, but your later changes to "
                        + String.join(", ", restored.conflicts())
                        + " meet the agent's, so they were left as they are.");
          }
          return Next.of(state, keep(s.folder().root(), rewind.session()));
        },
        why -> Next.of(s.notice("Could not revert: " + why)));
  }

  /** Session {@code id} when it is idle and item {@code index} of it is a request. */
  private static Optional<Session> revertible(Studio s, String id, int index) {
    return s.agent()
        .find(id)
        .filter(x ->
            !x.busy()
                && index >= 0
                && index < x.items().size()
                && x.items().get(index) instanceof Session.User);
  }
}
