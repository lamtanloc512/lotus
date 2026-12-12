package lotus.studio.domain.bots;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What the user does to the bots, and what comes back (ADR 0076): the list read at launch, the
 * dialog opened on a new bot or on one in the list, its fields changed, the bot saved, deleted or
 * the dialog shut, the list kept, and a session's own bots changed or brought back with its window.
 * Sealed so the handler's {@code switch} is checked.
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
}
