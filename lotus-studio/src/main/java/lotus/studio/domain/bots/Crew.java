package lotus.studio.domain.bots;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.studio.domain.agent.Model;

/**
 * The bots as the window has them (ADR 0076): the list and each session's overrides ({@link
 * Bots.State}), whether the list was read from disk yet, and the bot the dialog edits, if it is
 * open. Value type with pure rules.
 *
 * <p>Laws ({@code CrewLawsTest}): saving a new bot adds one bot whose id no other bot has; saving
 * an edited bot keeps the list's length and order and changes that bot alone; deleting takes out
 * that bot alone; a draft with a blank name saves nothing; the dialog is closed after a save or a
 * delete.
 *
 * @param state the bots, each session's overrides and the sessions bots run
 * @param read whether the list was read from disk; nothing is written before it is
 * @param editing the bot the dialog edits, if it is open
 */
public record Crew(Bots.State state, boolean read, Optional<Draft> editing) {

  /** Before the list is read. */
  public static final Crew NONE = new Crew(Bots.State.EMPTY, false, Optional.empty());

  public Crew {
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(editing, "editing");
  }

  /**
   * A bot in the dialog.
   *
   * @param bot what the fields say now; a new bot's id is chosen from its name when it is saved
   * @param isNew whether it is not in the list yet
   */
  public record Draft(Bots.Bot bot, boolean isNew) {
    public Draft {
      Objects.requireNonNull(bot, "bot");
    }
  }

  /** This crew with the list {@code bots} read from disk. */
  public Crew loaded(List<Bots.Bot> bots) {
    return new Crew(state.bots(bots), true, editing);
  }

  public Crew state(Bots.State s) {
    return new Crew(s, read, editing);
  }

  public Crew editing(Optional<Draft> d) {
    return new Crew(state, read, d);
  }

  /** The dialog open on a new bot that runs on {@code model}, in Edits mode. */
  public Crew fresh(Model model) {
    var bot =
        new Bots.Bot(
            Bots.id("bot", state.bots()),
            "New bot",
            "",
            "",
            model.provider(),
            model.baseUrl(),
            model.model(),
            model.effort(),
            Session.Mode.ACCEPT_EDITS,
            false);
    return editing(Optional.of(new Draft(bot, true)));
  }

  /** The dialog open on bot {@code id}; this crew when there is no such bot. */
  public Crew edit(String id) {
    return state.bot(id).map(b -> editing(Optional.of(new Draft(b, false)))).orElse(this);
  }

  /** The dialog's bot changed to {@code bot}; this crew when the dialog is shut. */
  public Crew changed(Bots.Bot bot) {
    return editing.map(d -> editing(Optional.of(new Draft(bot, d.isNew())))).orElse(this);
  }

  /**
   * The dialog's bot kept in the list and the dialog shut; empty when the dialog is shut or the bot
   * has no name. A new bot's id is made from its name, unlike any other's.
   */
  public Optional<Crew> saved() {
    return editing
        .filter(d -> !d.bot().name().isBlank())
        .map(d -> {
          var b = d.bot();
          var id = d.isNew() ? Bots.id(b.name(), state.bots()) : b.id();
          var kept =
              new Bots.Bot(
                  id,
                  b.name().strip(),
                  b.role().strip(),
                  b.instructions().strip(),
                  b.provider(),
                  b.address(),
                  b.model().strip(),
                  b.effort(),
                  b.mode(),
                  b.worktree(),
                  b.origin());
          return new Crew(state.put(kept), read, Optional.empty());
        });
  }

  /** Bot {@code id} taken out and the dialog shut. */
  public Crew deleted(String id) {
    return new Crew(state.without(id), read, Optional.empty());
  }
}
