package lotus.studio.domain.menus;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.scope.AgentSettings;
import lotus.api.Anchor;
import lotus.studio.domain.agent.SessionHeader;

/**
 * A right-click menu open over the window: where it opened and what it is about. Value type.
 *
 * @param at where it opened
 * @param target what it is about
 */
public record ContextMenu(Anchor at, Target target) {

  public ContextMenu {
    Objects.requireNonNull(at, "at");
    Objects.requireNonNull(target, "target");
  }

  /** What a menu is about. Value types. */
  public sealed interface Target {}

  /** The shown editor's text: go to, edit, clipboard, the file and git. */
  public record Text() implements Target {}

  /** The tab of {@code file}: closing it and its neighbours, its path, where it lives. */
  public record OnTab(Path file) implements Target {
    public OnTab {
      Objects.requireNonNull(file, "file");
    }
  }

  /** The title bar's Editor Layout menu: splitting the focused pane, or a preset layout. */
  public record Layout() implements Target {}

  /** The composer's + menu: what the agent is told about, and a new session. */
  public record Plus() implements Target {}

  /** The composer's context ring: how full the model's window is, and a fresh session. */
  public record Usage() implements Target {}

  /** The modes the next request may run in, from the composer's mode chip. */
  public record ModePick() implements Target {}

  /** The Agent view header's + menu: an MCP server to add, or the Skills & MCP page. */
  public record AddToAgent() implements Target {}

  /** One of the Agent view header's popovers (ADR 0124): the switcher, Environment or "…". */
  public record Header(SessionHeader.Pop pop) implements Target {
    public Header {
      Objects.requireNonNull(pop, "pop");
    }
  }

  /**
   * A session's row in the Agent view's sidebar: session {@code id} under {@code project}, open in
   * this run when {@code live}, else kept on disk only.
   */
  public record SidebarRow(Path project, String id, boolean live) implements Target {
    public SidebarRow {
      Objects.requireNonNull(project, "project");
      Objects.requireNonNull(id, "id");
    }
  }

  /** The Agent view sidebar's filter menu: All, Running, Needs me, Pinned. */
  public record SidebarFilter() implements Target {}

  /**
   * History, beside the session tabs: the open sessions, then those the folder keeps by day, then
   * New Session.
   */
  public record History() implements Target {}

  /** The Agent view sidebar's Bots place: the bots, then New Bot. */
  public record SidebarBots() implements Target {}

  /**
   * The choices of bot {@code bot}'s model or effort for session {@code session} alone, from the
   * overview's Bots section (ADR 0076).
   */
  public record BotHere(String session, String bot, BotChoice.Field field) implements Target {
    public BotHere {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(bot, "bot");
      Objects.requireNonNull(field, "field");
    }
  }

  /** The choices of one of the bot dialog's selects (ADR 0076). */
  public record BotChoice(Field field) implements Target {

    /** Which select. */
    public enum Field {
      PROVIDER,
      MODEL,
      EFFORT,
      MODE
    }

    public BotChoice {
      Objects.requireNonNull(field, "field");
    }
  }

  /**
   * The models the chosen provider offers (or suggests while it lists none), from the Models row of
   * Settings › AI; picking one names it in the Model setting.
   */
  public record ModelChoice() implements Target {}

  /**
   * The models the composer's model chip offers: those {@code provider} listed once asked, empty
   * while it is being asked (the suggested ones and the one in use shown meanwhile); picking one
   * names it in the Model setting.
   */
  public record ComposerModel(AgentSettings.Provider provider, Optional<List<String>> listed)
      implements Target {
    public ComposerModel {
      Objects.requireNonNull(provider, "provider");
      listed = listed.map(List::copyOf);
    }
  }

  /** The indents {@code file} may take, from the status bar's indent: spaces 2, 4, 8 or tabs. */
  public record IndentPick(Path file) implements Target {
    public IndentPick {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Terminal {@code id}'s tab, in the panel or the editor area. */
  public record TerminalTab(int id) implements Target {}

  /** The efforts the composer's effort chip offers, those the provider takes. */
  public record ComposerEffort() implements Target {}

  /**
   * What the open folder needs before it builds and the JDKs to build with, from the status bar's
   * or the folder panel's mark (ADR 0132).
   */
  public record Readiness() implements Target {}

  /** The choices of the setting kept under {@code key}, from its row on the Settings page. */
  public record SettingChoice(String key) implements Target {
    public SettingChoice {
      Objects.requireNonNull(key, "key");
    }
  }
}
