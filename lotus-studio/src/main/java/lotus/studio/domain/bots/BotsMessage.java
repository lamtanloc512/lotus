package lotus.studio.domain.bots;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.WorktreeSession;

/**
 * What the user does to the bots, and what comes back (ADR 0076): the list read at launch, the
 * dialog opened on a new bot or on one in the list, its fields changed, the bot saved, deleted or
 * the dialog shut, the list kept, a session's own bots changed or brought back with its window, and
 * the calls agents make through the crew's tools. Sealed so the handler's {@code switch} is
 * checked.
 */
public sealed interface BotsMessage extends Message {

  /** The list read from disk, at launch. */
  record Load() implements BotsMessage {}

  /** The list on disk, or why it could not be read. */
  record Read(Result<List<Bots.Bot>> bots) implements BotsMessage {
    public Read {
      Objects.requireNonNull(bots, "bots");
    }
  }

  /** The dialog opened on a new bot, on the model in use. */
  record New() implements BotsMessage {}

  /** The dialog opened on bot {@code id}. */
  record Open(String id) implements BotsMessage {
    public Open {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The dialog's fields changed to say {@code bot}. */
  record Edit(Bots.Bot bot) implements BotsMessage {
    public Edit {
      Objects.requireNonNull(bot, "bot");
    }
  }

  /** The dialog's bot kept in the list. */
  record Save() implements BotsMessage {}

  /** Bot {@code id} taken out of the list. */
  record Delete(String id) implements BotsMessage {
    public Delete {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The dialog shut without keeping anything. */
  record Discard() implements BotsMessage {}

  /** Bot {@code bot} turned off for session {@code session}, or on again. */
  record Toggle(String session, String bot) implements BotsMessage {
    public Toggle {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(bot, "bot");
    }
  }

  /** Bot {@code bot} as session {@code session} has it, now {@code override}. */
  record Change(String session, String bot, Bots.Override override) implements BotsMessage {
    public Change {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(bot, "bot");
      Objects.requireNonNull(override, "override");
    }
  }

  /** Each session's bots as the workspace kept them, in place of what those sessions had. */
  record Overrides(Map<String, Map<String, Bots.Override>> kept) implements BotsMessage {
    public Overrides {
      kept = Map.copyOf(kept);
    }
  }

  /** The list was written, or why it could not be. */
  record Kept(Result<Boolean> kept) implements BotsMessage {
    public Kept {
      Objects.requireNonNull(kept, "kept");
    }
  }

  /**
   * Session {@code session}'s agent made call {@code call} through the crew's tools, numbered
   * {@code id}; it waits until the window answers that number.
   */
  record Asked(long id, String session, CrewCall call) implements BotsMessage {
    public Asked {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(call, "call");
    }
  }

  /**
   * The worktree for session {@code child}, which a worktree bot runs, made or not; call {@code id}
   * waits to hear, and the session is then given {@code prompt}.
   */
  record TreeMade(long id, String child, String prompt, Result<WorktreeSession> made)
      implements BotsMessage {
    public TreeMade {
      Objects.requireNonNull(child, "child");
      Objects.requireNonNull(prompt, "prompt");
      Objects.requireNonNull(made, "made");
    }
  }

  /** An agent's call was answered, or why the answer could not be handed over. */
  record Answered(Result<Boolean> taken) implements BotsMessage {
    public Answered {
      Objects.requireNonNull(taken, "taken");
    }
  }

  /**
   * The sessions bots run and their worktrees, as the workspace kept them, in place of what those
   * sessions had.
   */
  record Spawns(Map<String, Bots.Spawned> spawned, Map<String, Path> trees) implements BotsMessage {
    public Spawns {
      spawned = Map.copyOf(spawned);
      trees = Map.copyOf(trees);
    }
  }
}
