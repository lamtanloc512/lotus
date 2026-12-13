package lotus.studio.domain.agent;

import java.time.Duration;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What the user does to the Agent view's header and its tabs (ADR 0124): the tab and the sub-agent
 * a session shows, the ways between sessions without tabs, the "…" menu's copy, and the Trajectory
 * and Statistics tabs' own controls. Sealed so the handler's {@code switch} is checked.
 */
public sealed interface HeaderMessage extends Message {

  /** Session {@code session} shows tab {@code tab}. */
  record ShowTab(String session, SessionHeader.Tab tab) implements HeaderMessage {
    public ShowTab {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(tab, "tab");
    }
  }

  /** Session {@code session} shows its sub-agent {@code agent} in its place, in Chat. */
  record ShowAgent(String session, String agent) implements HeaderMessage {
    public ShowAgent {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(agent, "agent");
    }
  }

  /** Session {@code session} shows its own conversation again. */
  record ShowRoot(String session) implements HeaderMessage {
    public ShowRoot {
      Objects.requireNonNull(session, "session");
    }
  }

  /** The session {@code by} rows on in the sidebar's order (⌃Tab 1, ⌃⇧Tab -1), round the end. */
  record Cycle(int by) implements HeaderMessage {}

  /** The session in row {@code index} of the sidebar's order (⌘1 is 0). */
  record OpenShown(int index) implements HeaderMessage {}

  /** Session {@code id}'s id copied, from the "…" menu. */
  record CopyId(String id) implements HeaderMessage {
    public CopyId {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Whether the copy {@link CopyId} asked for of {@code id} was made. */
  record Copied(String id, Result<Boolean> outcome) implements HeaderMessage {
    public Copied {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** Trajectory: the search field now holds {@code query}. */
  record Search(String query) implements HeaderMessage {
    public Search {
      Objects.requireNonNull(query, "query");
    }
  }

  /** Trajectory: show or hide the rows of {@code kind}. */
  record Toggle(Trajectory.Kind kind) implements HeaderMessage {
    public Toggle {
      Objects.requireNonNull(kind, "kind");
    }
  }

  /**
   * Trajectory: scroll to the row keyed {@code key}, showing every row if a chip or the search
   * hides it.
   */
  record Reveal(String key) implements HeaderMessage {
    public Reveal {
      Objects.requireNonNull(key, "key");
    }
  }

  /** How long a row asks to be revealed: a frame or two. */
  Duration REVEALING = Duration.ofMillis(250);

  /**
   * Trajectory: the row asked for by press {@code token} has been scrolled to: it asks no more, so
   * the list goes back to placing only the rows near the view.
   */
  record Revealed(int token) implements HeaderMessage {}

  /**
   * Trajectory: show item {@code item} of session {@code session} in the conversation: the Chat
   * tab, at that step. Kept as {@link Inspect#opened}.
   */
  record Open(String session, int item) implements HeaderMessage {
    public Open {
      Objects.requireNonNull(session, "session");
    }
  }

  /** Statistics: show or hide the steps of turn {@code turn} (a {@link Statistics.Turn#key}). */
  record Fold(String session, String turn) implements HeaderMessage {
    public Fold {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(turn, "turn");
    }
  }

  /** Statistics: show every turn's steps, or none ({@code open} false). */
  record ExpandAll(String session, boolean open) implements HeaderMessage {
    public ExpandAll {
      Objects.requireNonNull(session, "session");
    }
  }

  /**
   * Show the detail of the Trajectory row {@code key} of {@code session} beside the rows; pressing
   * the row shown again hides it (ADR 0133).
   */
  record Pick(String session, String key) implements HeaderMessage {
    public Pick {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(key, "key");
    }
  }

  /** The detail shows {@code pane}. */
  record Pane(Detail.Pane pane) implements HeaderMessage {
    public Pane {
      Objects.requireNonNull(pane, "pane");
    }
  }

  /** The detail beside the rows is closed. */
  record Unpick() implements HeaderMessage {}

  /** An option of the Statistics table (ADR 0134). */
  enum Option {
    /** A Total row ends the table. */
    TOTALS,
    /** Each context shows what it grew by since the row before. */
    DELTA,
    /** A context is summed over the steps up to it, else the latest call's. */
    CUMULATIVE
  }

  /** The Statistics table's {@code option} is set to {@code on}. */
  record Table(Option option, boolean on) implements HeaderMessage {
    public Table {
      Objects.requireNonNull(option, "option");
    }
  }
}
