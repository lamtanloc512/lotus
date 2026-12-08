package lotus.pad;

import static lotus.pad.SettingsCatalog.choice;
import static lotus.pad.SettingsCatalog.list;
import static lotus.pad.SettingsCatalog.number;
import static lotus.pad.SettingsCatalog.toggle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.kit.Spinners;

/**
 * The settings of the Version Control, AI and Agent pages kept in {@link Options}, as {@link
 * SettingsCatalog} lists them, and the readings of them the views and updates share. Pure data.
 */
final class GitAiSettings {

  private GitAiSettings() {}

  static final String DISABLE_GIT = "git.disable_git";
  static final String GIT_STATUS = "git.enable_status";
  static final String GIT_GUTTER = "git.git_gutter";
  static final String STAGE_RESTORE = "git.show_stage_restore_buttons";
  static final String BLAME_SUMMARY = "git.inline_blame.show_commit_summary";
  static final String BLAME_DATE = "git.inline_blame.date_style";
  static final String BLAME_DELAY = "git.inline_blame.delay_ms";
  static final String BLAME_PADDING = "git.inline_blame.padding";
  static final String BLAME_COLUMN = "git.inline_blame.min_column";
  static final String AUTO_FETCH = "git.auto_fetch.enabled";
  static final String FETCH_EVERY = "git.auto_fetch.interval_secs";
  static final String PREDICT_GLOBS = "edit_predictions.disabled_globs";
  static final String PREDICT_SCOPES = "edit_predictions_disabled_in";
  static final String EXPAND_EDITS = "agent.expand_edit_card";
  static final String EXPAND_COMMANDS = "agent.expand_terminal_card";
  static final String THINKING = "agent.thinking_display";
  static final String TURN_STATS = "agent.show_turn_stats";
  static final String MODIFIER_SENDS = "agent.use_modifier_to_send";
  static final String MIN_LINES = "agent.message_editor_min_lines";
  static final String AUTO_COMPACT = "agent.auto_compact.enabled";
  static final String PLAN_REMINDER = "agent.plan_reminder";
  static final String GENERATIVE_UI = "agent.generative_ui";
  static final String SANDBOX = "agent.sandbox";
  static final String SANDBOX_NETWORK = "agent.sandbox_network";
  static final String SANDBOX_FOLDERS = "agent.sandbox_writable_folders";
  static final String NOTIFY = "agent.notify_when_agent_waiting";
  static final String SPINNER = "agent.spinner";

  /** The waiting icon until the user picks another: the orbit. */
  static final String SPINNER_DEFAULT = "orbit";

  /** The setting's value for a different icon each turn. */
  static final String RANDOM = "random";

  /** The setting's value for the turning ring shown before the waiting icons. */
  static final String RING = "ring";

  /** The files edit prediction leaves alone by default: secrets. */
  static final String SECRETS =
      "**/.env*, **/*.pem, **/*.key, **/*.cert, **/*.crt, **/.dev.vars, **/secrets.yml";

  /** How a thinking block shows until the user opens or closes it. */
  enum Thinking {
    /** Open while it is the newest thing a working agent did, then closed. */
    AUTO,
    /** Always open. */
    EXPANDED,
    /** Always closed. */
    COLLAPSED
  }

  /** How the blame's date is written. */
  enum DateStyle {
    RELATIVE,
    ABSOLUTE
  }

  static List<Setting> all() {
    var v = Settings.Section.GIT;
    var ai = Settings.Section.MODEL;
    var a = Settings.Section.AGENT;
    return List.of(
        toggle(
            BLAME_SUMMARY,
            v,
            "Inline blame",
            "Commit message",
            "The blame ends with the subject of the" + " commit.",
            true),
        choice(
            BLAME_DATE,
            v,
            "Inline blame",
            "Date",
            "When the line was last changed.",
            "absolute",
            "absolute",
            "Date (2026-11-30)",
            "relative",
            "Time ago (3 days ago)"),
        number(
            BLAME_DELAY,
            v,
            "Inline blame",
            "Delay",
            "Milliseconds the caret rests on a line before its" + " blame shows.",
            0,
            0,
            5_000,
            100),
        number(
            BLAME_PADDING,
            v,
            "Inline blame",
            "Space before",
            "Columns between the line's text and its" + " blame.",
            6,
            1,
            40,
            1),
        number(
            BLAME_COLUMN,
            v,
            "Inline blame",
            "Least column",
            "The blame starts at this column at the" + " earliest, so short lines line theirs up.",
            0,
            0,
            240,
            10),
        toggle(
            DISABLE_GIT,
            v,
            "Git",
            "Turn git off",
            "No diff bars, tints, blame or changes on the Git" + " page, even in a repository.",
            false),
        toggle(
            GIT_STATUS,
            v,
            "Git",
            "Tint changed files",
            "Names in the folder panel take the colour of"
                + " their state in git: added, changed, deleted, ignored.",
            true),
        choice(
            GIT_GUTTER,
            v,
            "Git",
            "Diff bars",
            "Bars in the editor's gutter where lines differ from"
                + " HEAD; a press shows the change.",
            "tracked_files",
            "tracked_files",
            "Show",
            "hide",
            "Hide"),
        toggle(
            STAGE_RESTORE,
            v,
            "Git",
            "Stage and Restore buttons",
            "An open change in the editor has" + " buttons to stage it or put HEAD's lines back.",
            true),
        toggle(
            AUTO_FETCH,
            v,
            "Fetch",
            "Fetch by itself",
            "Ask the remotes what they have every so often,"
                + " so the Git page knows what to pull.",
            false),
        number(FETCH_EVERY, v, "Fetch", "Every", "Seconds between fetches.", 60, 15, 3_600, 15),
        list(
            PREDICT_GLOBS,
            ai,
            "Edit predictions",
            "Not in these files",
            "Files whose text is never sent to" + " predict a line, as globs.",
            SECRETS,
            "**/.env*, **/*.pem"),
        list(
            PREDICT_SCOPES,
            ai,
            "Edit predictions",
            "Not inside",
            "Where on a line no prediction is asked:" + " comment, string.",
            "",
            "comment, string"),
        toggle(
            SANDBOX,
            a,
            "Safety",
            "Sandbox commands",
            "Lotuspad's own agent runs commands where they can write only in the project, the"
                + " temporary folders and the build caches (~/.m2, ~/.gradle, ~/.npm, ~/.cargo's"
                + " registry, ~/go/pkg, ~/.cache and the like), and cannot read your keys, in"
                + " every mode. Running one"
                + " outside always asks you first (Seatbelt on macOS, bubblewrap on Linux).",
            true),
        toggle(
            SANDBOX_NETWORK,
            a,
            "Safety",
            "Network in the sandbox",
            "Sandboxed commands may reach the network: downloads, package installs, git push.",
            true),
        list(
            SANDBOX_FOLDERS,
            a,
            "Safety",
            "Writable folders",
            "More folders sandboxed commands may write in, besides the project and the caches."
                + " A folder that holds your keys (~, ~/.ssh, ~/.aws) is left out.",
            "",
            "~/.local/bin, /opt/work"),
        toggle(
            AUTO_COMPACT,
            a,
            "Sessions",
            "Offer a summary when full",
            "When the context reaches its"
                + " share, sum the conversation up in the background to go on from.",
            true),
        toggle(
            PLAN_REMINDER,
            a,
            "Sessions",
            "Remind of the plan",
            "When the agent answers with steps of"
                + " its plan not done, it is asked once to review them.",
            true),
        choice(
            NOTIFY,
            a,
            "Sessions",
            "Tell me when a session waits",
            "A notification when a session you"
                + " are not looking at finishes or needs an answer.",
            "always",
            "always",
            "Always",
            "never",
            "Never"),
        toggle(
            EXPAND_EDITS,
            a,
            "Conversation",
            "Show edits open",
            "A finished edit shows its change without" + " a press.",
            false),
        toggle(
            EXPAND_COMMANDS,
            a,
            "Conversation",
            "Show commands open",
            "A finished command shows what it" + " printed without a press.",
            false),
        choice(
            THINKING,
            a,
            "Conversation",
            "Thinking",
            "How the model's thinking shows until you open or" + " close it.",
            "auto",
            "auto",
            "Open while new",
            "expanded",
            "Open",
            "collapsed",
            "Closed"),
        choice(
            SPINNER,
            a,
            "Conversation",
            "Waiting icon",
            "What moves beside the line that says what the" + " agent does.",
            SPINNER_DEFAULT,
            spinners()),
        toggle(
            TURN_STATS,
            a,
            "Conversation",
            "Time each turn",
            "Under the newest answer, how long its turn" + " took.",
            false),
        toggle(
            GENERATIVE_UI,
            a,
            "Conversation",
            "Generative UI",
            "Tell the agent it may answer with tables,"
                + " charts and forms drawn in the chat (about 450 tokens with every request).",
            true),
        toggle(
            MODIFIER_SENDS,
            a,
            "Composer",
            "Send with \u2318\u21a9",
            "Return breaks the line and"
                + " \u2318\u21a9 sends; \u2318\u21e7\u21a9 queues while the agent works.",
            false),
        number(
            MIN_LINES,
            a,
            "Composer",
            "Least lines",
            "The height of the empty message box, in lines.",
            1,
            1,
            10,
            1));
  }

  /**
   * The waiting icon's choices: each kind, the ring, and a different one each turn, as value and
   * label pairs.
   */
  private static String[] spinners() {
    var out = new ArrayList<String>();
    for (var kind : Spinners.Kind.values()) {
      out.add(kind.name().toLowerCase(Locale.ROOT));
      out.add(kind.label());
    }
    out.addAll(List.of(RING, "Ring", RANDOM, "A different one each turn"));
    return out.toArray(String[]::new);
  }

  /**
   * The waiting icon {@code setting} names for the turn {@code s} is in: its kind, a kind chosen by
   * the session and the turn for {@link #RANDOM} (the same all through one turn), or none for
   * {@link #RING} or a name it does not know, which shows the ring. Reads back only to the turn's
   * request. Pure.
   */
  static Optional<Spinners.Kind> spinner(String setting, Session s) {
    if (!RANDOM.equals(setting)) {
      return Spinners.Kind.named(setting);
    }
    var items = s.items();
    int asked = items.size() - 1;
    while (asked >= 0 && !(items.get(asked) instanceof Session.User)) {
      asked--;
    }
    return Optional.of(Spinners.Kind.pick(31L * s.id().hashCode() + asked));
  }

  /** {@code p}'s agent options with what the agent settings of {@link Options} say. */
  static AgentOptions agent(Prefs p) {
    return p.agent()
        .planReminder(p.options().bool(PLAN_REMINDER))
        .generativeUi(p.options().bool(GENERATIVE_UI))
        .sandbox(p.options().bool(SANDBOX))
        .sandboxNetwork(p.options().bool(SANDBOX_NETWORK))
        .sandboxFolders(List.of(p.options().text(SANDBOX_FOLDERS).split(",")));
  }
}
