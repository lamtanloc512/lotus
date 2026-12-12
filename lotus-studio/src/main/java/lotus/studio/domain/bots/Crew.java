package lotus.studio.domain.bots;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.studio.domain.agent.Model;

/**
 * The bots as the window has them (ADR 0076): the list and each session's overrides ({@link
 * Bots.State}), whether the list was read from disk yet, the bot the dialog edits, if it is open,
 * and the worktree each session a worktree bot runs works in. Value type with pure rules.
 *
 * <p>Laws ({@code CrewLawsTest}): saving a new bot adds one bot whose id no other bot has; saving
 * an edited bot keeps the list's length and order and changes that bot alone; deleting takes out
 * that bot alone; a draft with a blank name saves nothing; the dialog is closed after a save or a
 * delete; a session a bot runs runs on that bot as the session that started it has it, and in the
 * worktree made for it, while any other runs on the settings in the window's folder.
 *
 * @param state the bots, each session's overrides and the sessions bots run
 * @param read whether the list was read from disk; nothing is written before it is
 * @param editing the bot the dialog edits, if it is open
 * @param trees the folder each session a worktree bot runs works in, by its id
 */
public record Crew(
    Bots.State state, boolean read, Optional<Draft> editing, Map<String, Path> trees) {

  /** Before the list is read. */
  public static final Crew NONE = new Crew(Bots.State.EMPTY, false, Optional.empty(), Map.of());

  public Crew {
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(editing, "editing");
    trees = Map.copyOf(trees);
  }

  /**
   * A bot in the dialog.
   *
   * @param bot what the fields say now; a new bot's id is chosen from its name when it is saved
   * @param isNew whether it is not in the list yet
   * @param proposal the agent's call that proposed it, while one waits on the user
   */
  public record Draft(Bots.Bot bot, boolean isNew, Optional<Proposal> proposal) {
    public Draft {
      Objects.requireNonNull(bot, "bot");
      Objects.requireNonNull(proposal, "proposal");
    }

    /** A bot the user opened, which no agent proposed. */
    public Draft(Bots.Bot bot, boolean isNew) {
      this(bot, isNew, Optional.empty());
    }
  }

  /**
   * What an agent proposed and waits on the user for.
   *
   * @param call the waiting call, answered once the user saves, deletes or shuts the dialog
   * @param by the title of the session whose agent proposed it, kept as a saved bot's origin
   * @param delete whether it proposed to delete the bot rather than to save it
   */
  public record Proposal(long call, String by, boolean delete) {
    public Proposal {
      Objects.requireNonNull(by, "by");
    }
  }

  /** This crew with the list {@code bots} read from disk. */
  public Crew loaded(List<Bots.Bot> bots) {
    return new Crew(state.bots(bots), true, editing, trees);
  }

  public Crew state(Bots.State s) {
    return new Crew(s, read, editing, trees);
  }

  public Crew editing(Optional<Draft> d) {
    return new Crew(state, read, d, trees);
  }

  /** Session {@code child} working in {@code folder}. */
  public Crew tree(String child, Path folder) {
    var map = new HashMap<>(trees);
    map.put(child, folder);
    return new Crew(state, read, editing, map);
  }

  /** The worktrees as the workspace kept them, in place of what those sessions had. */
  public Crew trees(Map<String, Path> kept) {
    var map = new HashMap<>(trees);
    map.putAll(kept);
    return new Crew(state, read, editing, map);
  }

  /**
   * The model session {@code session} runs on: the bot that runs it, as the session that started it
   * has that bot; empty when no bot runs it, or its bot is gone, so it runs on the settings.
   */
  public Optional<Model> runsOn(String session) {
    var spawned = state.spawned().get(session);
    if (spawned == null) {
      return Optional.empty();
    }
    return state
        .bot(spawned.bot())
        .map(b -> state.override(spawned.parent(), b.id()).applied(b))
        .map(b -> new Model(b.provider(), b.model(), b.address(), b.effort()));
  }

  /** The folder session {@code session} works in: its worktree, else {@code folder}. */
  public Path root(String session, Path folder) {
    return trees.getOrDefault(session, folder);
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
   * has no name. A new bot's id is made from its name, unlike any other's; a bot an agent proposed
   * keeps the title of the session that proposed it as its origin.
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
                  d.proposal().map(Proposal::by).orElse(b.origin()));
          return new Crew(state.put(kept), read, Optional.empty(), trees);
        });
  }

  /** Bot {@code id} taken out and the dialog shut. */
  public Crew deleted(String id) {
    return new Crew(state.without(id), read, Optional.empty(), trees);
  }
}
