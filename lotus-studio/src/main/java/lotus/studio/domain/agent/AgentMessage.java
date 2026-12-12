package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Questions;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What the user does to the sessions with the agent. Sealed so the handler's {@code switch} is
 * checked.
 */
public sealed interface AgentMessage extends Message {

  /**
   * Part {@code key} of the conversation turned from the way it shows to the other ({@link
   * Agent#flip}): a turn's process folded or unfolded, a group of steps, thinking or a call's
   * detail opened or closed.
   */
  record Flip(String key) implements AgentMessage {
    public Flip {
      Objects.requireNonNull(key, "key");
    }
  }

  /**
   * Session {@code session} taken back to before its request at item {@code index}: the files the
   * agent changed since go back ({@link Session#rewind}), the conversation from that request on
   * goes, and the request is put back in the composer.
   */
  record Revert(String session, int index) implements AgentMessage {
    public Revert {
      Objects.requireNonNull(session, "session");
    }
  }

  /**
   * The files of the revert of session {@code session} to before item {@code index} put back, or
   * why not: what was restored, merged with the user's later edits, and kept as it was.
   */
  record Reverted(String session, int index, Result<Restored> outcome) implements AgentMessage {
    public Reverted {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** A new session, shown. */
  record NewSession() implements AgentMessage {}

  /** The session {@code id} shown. */
  record Select(String id) implements AgentMessage {
    public Select {
      Objects.requireNonNull(id, "id");
    }
  }

  /** {@code text} typed in the session shown. */
  record Draft(String text) implements AgentMessage {
    public Draft {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The Rename Session dialog opened on session {@code id}, its title typed in. */
  record Rename(String id) implements AgentMessage {
    public Rename {
      Objects.requireNonNull(id, "id");
    }
  }

  /** {@code title} typed in the open Rename Session dialog. */
  record RenameTitle(String title) implements AgentMessage {
    public RenameTitle {
      Objects.requireNonNull(title, "title");
    }
  }

  /** The title typed in the Rename Session dialog kept, unless blank, and the dialog closed. */
  record SaveTitle() implements AgentMessage {}

  /** The Rename Session dialog closed, the title as it was. */
  record CancelRename() implements AgentMessage {}

  /** The session shown closed; the last one is never closed. */
  record Close(String id) implements AgentMessage {
    public Close {
      Objects.requireNonNull(id, "id");
    }
  }

  /**
   * Session {@code id}'s tab closed, its file kept: it leaves the open sessions for History and the
   * sidebar's kept ones. One at work, or the last one, stays.
   */
  record PutAway(String id) implements AgentMessage {
    public PutAway {
      Objects.requireNonNull(id, "id");
    }
  }

  /**
   * The shown session's conversation summed up (Compact Conversation): the model makes the summary
   * in the background, and it goes in once the session is idle.
   */
  record Compact() implements AgentMessage {}

  /** The summary asked of session {@code session}'s model came back, or why not. */
  record Summed(String session, Result<String> summary) implements AgentMessage {
    public Summed {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(summary, "summary");
    }
  }

  /** Session {@code session}'s summary went in and the engine forgot the rest, or why not. */
  record Compacted(String session, Result<Boolean> forgotten) implements AgentMessage {
    public Compacted {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(forgotten, "forgotten");
    }
  }

  /**
   * A new session in a worktree of its own: a folder beside the checkout on a new branch, opened
   * with a fresh session in it.
   */
  record NewWorktreeSession() implements AgentMessage {}

  /** The worktree for a new session was made beside checkout {@code repo}, or could not be. */
  record WorktreeMade(Path repo, Result<WorktreeSession> made) implements AgentMessage {
    public WorktreeMade {
      Objects.requireNonNull(repo, "repo");
      Objects.requireNonNull(made, "made");
    }
  }

  /** What a request of the shown session carries, shown in a dialog over the window. */
  record ShowContext() implements AgentMessage {}

  /** What session {@code session}'s backend loads came back, or why it could not be read. */
  record ContextRead(String session, Result<Context> context) implements AgentMessage {
    public ContextRead {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(context, "context");
    }
  }

  /** The dialog of what a request carries shut. */
  record CloseContext() implements AgentMessage {}

  /**
   * The Editor view's agent panel showing the session's overview ({@code overview}) or its chat.
   */
  record ShowBeside(boolean overview) implements AgentMessage {}

  /** The next request running in {@code mode}. */
  record ModePicked(Session.Mode mode) implements AgentMessage {
    public ModePicked {
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** The next request running on {@code model}, thinking at {@code effort}. */
  record ModelPicked(String model, AgentSettings.Effort effort) implements AgentMessage {
    public ModelPicked {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(effort, "effort");
    }
  }

  /** The sessions beside the code in the Editor view, or not. */
  record Show(boolean beside) implements AgentMessage {}

  /**
   * The request typed in the session shown sent to the agent (Enter): while it works, it waits
   * above the composer until the agent waits on a call, then goes into the running turn, read at
   * its next step (ADR 0034); else it starts a turn.
   */
  record Send() implements AgentMessage {}

  /**
   * The request typed in the session shown queued (⌘↩): while the agent works it waits for the turn
   * to end; else it is sent at once.
   */
  record Queue() implements AgentMessage {}

  /**
   * {@code text} told to session {@code session}, shown or not, as typed and sent there: into its
   * running turn while it works, else as its next request (an agent's {@code message_session}, or
   * the first request of a session it started).
   */
  record Tell(String session, String text) implements AgentMessage {
    public Tell {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * Session {@code session}'s backend took steer {@code steer} into its running turn, or ({@code
   * taken} false) would not: then that steer and the ones sent after it wait for the turn to end,
   * in the queue.
   */
  record SteerAnswered(String session, String steer, boolean taken) implements AgentMessage {
    public SteerAnswered {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(steer, "steer");
    }
  }

  /**
   * Request {@code index} waiting in session {@code session} taken back, counted over those waiting
   * to steer, then those waiting for the turn's end; it goes into the composer when that is empty.
   */
  record Unqueue(String session, int index) implements AgentMessage {
    public Unqueue {
      Objects.requireNonNull(session, "session");
    }
  }

  /**
   * Request {@code index} waiting in the shown session {@code session}, counted as {@link Unqueue}
   * counts, edited: it leaves the line and goes into the composer before what is written there.
   */
  record EditQueued(String session, int index) implements AgentMessage {
    public EditQueued {
      Objects.requireNonNull(session, "session");
    }
  }

  /** The session shown stopped, keeping what it said so far. */
  record Stop() implements AgentMessage {}

  /**
   * The calls the session shown waits for allowed ({@code true}) or denied ({@code false}), all of
   * them, and the turn going on.
   */
  record Allow(boolean allowed) implements AgentMessage {}

  /**
   * Whether a request can run at all, as the engine last said: the settings named a model and its
   * key is here. Sent when a run is asked, so the composer learns it changed without asking again.
   */
  record Readiness(boolean ready) implements AgentMessage {}

  /**
   * The agent's question {@code call} answered with {@code picks}: the input the call runs with.
   */
  record AnswerQuestion(String call, List<Questions.Pick> picks) implements AgentMessage {
    public AnswerQuestion {
      Objects.requireNonNull(call, "call");
      picks = List.copyOf(picks);
    }
  }

  /** {@code step} taken on the card of question call {@code call}. */
  record Asking(String call, QuestionCard.Step step) implements AgentMessage {
    public Asking {
      Objects.requireNonNull(call, "call");
      Objects.requireNonNull(step, "step");
    }
  }

  /**
   * The questions the session shown asks sent with what the user picked on their cards, once every
   * one has an answer ({@code submit}), or dismissed, which denies every call waiting.
   */
  record Answer(boolean submit) implements AgentMessage {}

  /** The file shown in the editor mentioned in the draft, as {@code @path}. */
  record MentionOpenFile() implements AgentMessage {}

  /** The problems of the file shown added to the draft, under its mention. */
  record MentionProblems() implements AgentMessage {}

  /** The lines the selection in the file shown touches mentioned in the draft. */
  record MentionLines() implements AgentMessage {}

  /**
   * Every call the session shown waits for allowed, and a rule for each added to the commands
   * allowed without asking, so the same call runs without asking from now on.
   */
  record AllowAlways() implements AgentMessage {}

  /** The command the session shown runs moved to the background, where it goes on running. */
  record Background() implements AgentMessage {}

  /** Whether a command of session {@code session} went to the background. */
  record Backgrounded(String session, Result<Boolean> moved) implements AgentMessage {
    public Backgrounded {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(moved, "moved");
    }
  }

  /** The code block {@code code} copied, as the editor copies a selection. */
  record CopyCode(String code) implements AgentMessage {
    public CopyCode {
      Objects.requireNonNull(code, "code");
    }
  }

  /** Whether the copy {@link CopyCode} asked for was made. */
  record Copied(Result<Boolean> outcome) implements AgentMessage {
    public Copied {
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** A run of session {@code session} that started, or the error that kept it from starting. */
  record Started(String session, Result<Void> outcome) implements AgentMessage {
    public Started {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /**
   * What the agent reported while running session {@code session}, received at {@code at}:
   * milliseconds since 1970 as the shell read its clock when the event came ({@code 0}: not read).
   * The session's items take their times from it (ADR 0125).
   */
  record Event(String session, AgentEvent event, long at) implements AgentMessage {
    public Event {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(event, "event");
    }

    /** {@code event} of {@code session} with no time read. */
    public Event(String session, AgentEvent event) {
      this(session, event, 0);
    }
  }

  /**
   * Session {@code session}'s newest request went to its backend at {@code at} (milliseconds since
   * 1970, read as the run began): the request's time (ADR 0125).
   */
  record Sent(String session, long at) implements AgentMessage {
    public Sent {
      Objects.requireNonNull(session, "session");
    }
  }

  /**
   * The folder that just opened kept the sessions {@code ids}, in order, with the one shown and
   * what was typed in them: each is read back from its own file.
   */
  record Restore(Optional<Path> root, List<String> ids, int shown, Map<String, String> drafts)
      implements AgentMessage {
    public Restore {
      Objects.requireNonNull(root, "root");
      ids = List.copyOf(ids);
      drafts = Map.copyOf(drafts);
    }
  }

  /**
   * The sessions kept for {@code root}, listed, or why they cannot be; {@code ids} are the ones the
   * folder was left with, empty when it named none and the newest are the ones that come back.
   */
  record Listed(Optional<Path> root, List<String> ids, Result<List<SessionFile>> files)
      implements AgentMessage {
    public Listed {
      Objects.requireNonNull(root, "root");
      ids = List.copyOf(ids);
      Objects.requireNonNull(files, "files");
    }
  }

  /** Session {@code id}'s file read back, or why it cannot be. */
  record Loaded(Optional<Path> root, String id, Result<SavedSession> saved)
      implements AgentMessage {
    public Loaded {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(saved, "saved");
    }
  }

  /**
   * Session {@code id}'s transcript written, at the time it says (milliseconds since 1970), or why
   * not.
   */
  record Saved(String id, Result<Long> written) implements AgentMessage {
    public Saved {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(written, "written");
    }
  }

  /**
   * Session {@code id} of the Agent view's sidebar pressed while it is kept on disk and not open:
   * it opens, shown, and its file is read; one already open is shown.
   */
  record Reopen(String id) implements AgentMessage {
    public Reopen {
      Objects.requireNonNull(id, "id");
    }
  }

  /** A minute passed: the clock is read again, so the sidebar's ages move on. */
  record Tick() implements AgentMessage {}

  /**
   * The clock read {@code now} (milliseconds since 1970), or why it could not be; {@code ticking}
   * when a {@link Tick} asked, so the next is set then.
   */
  record Clock(Result<Long> now, boolean ticking) implements AgentMessage {
    public Clock {
      Objects.requireNonNull(now, "now");
    }
  }

  /** Closed session {@code id}'s file forgotten, or why not. */
  record Forgotten(String id, Result<Boolean> done) implements AgentMessage {
    public Forgotten {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(done, "done");
    }
  }
}
