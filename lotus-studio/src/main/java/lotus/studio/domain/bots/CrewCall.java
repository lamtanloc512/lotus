package lotus.studio.domain.bots;

import java.util.Map;
import java.util.Objects;

/**
 * What an agent asks of the window through the crew's tools ({@link lotus.agent.Crew}, ADR 0076):
 * the bots it may use, a session started with one, where a session it started is, more told to one,
 * and a bot proposed to the user or proposed for deletion. Sealed so the handler's {@code switch}
 * is checked. Value types.
 */
public sealed interface CrewCall {

  /** The bots the caller may start a session with, and what a bot can run on. */
  record ListBots() implements CrewCall {}

  /** A session run by bot {@code bot}, titled {@code title}, given {@code prompt}. */
  record Spawn(String bot, String title, String prompt) implements CrewCall {
    public Spawn {
      Objects.requireNonNull(bot, "bot");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(prompt, "prompt");
    }
  }

  /** Where session {@code child} is; every session the caller started when blank. */
  record Status(String child) implements CrewCall {
    public Status {
      Objects.requireNonNull(child, "child");
    }
  }

  /** {@code text} told to session {@code child}: into its running turn, or as its next request. */
  record Tell(String child, String text) implements CrewCall {
    public Tell {
      Objects.requireNonNull(child, "child");
      Objects.requireNonNull(text, "text");
    }
  }

  /** A bot proposed to the user, its fields by {@link lotus.agent.Crew#BOT_FIELDS} name. */
  record SaveBot(Map<String, String> fields) implements CrewCall {
    public SaveBot {
      fields = Map.copyOf(fields);
    }
  }

  /** Bot {@code id} proposed to the user for deletion. */
  record DeleteBot(String id) implements CrewCall {
    public DeleteBot {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Whether the call waits on the user, who may take long to answer. */
  default boolean waitsOnUser() {
    return this instanceof SaveBot || this instanceof DeleteBot;
  }
}
