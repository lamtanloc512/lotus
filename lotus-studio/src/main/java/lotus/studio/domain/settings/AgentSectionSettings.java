package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.list;
import static lotus.studio.domain.settings.SettingsCatalog.number;
import static lotus.studio.domain.settings.SettingsCatalog.text;
import static lotus.studio.domain.settings.SettingsCatalog.toggle;

import java.util.List;

/**
 * The Agent page's settings kept in {@link Options}: how a new session starts, what the agent reads
 * and may do without asking, how far a request goes, when the conversation is summed up, and the
 * sandbox its commands run in. None of them a project may set: a folder must not loosen what the
 * agent may do on the user's machine. Pure data.
 */
final class AgentSectionSettings {

  private AgentSectionSettings() {}

  /** The key of the mode a new session starts in. */
  static final String DEFAULT_MODE = "agent.default_mode";

  static List<Setting> all() {
    var a = Setting.Section.AGENT;
    return List.of(
        choice(
            DEFAULT_MODE,
            a,
            "Sessions",
            "New sessions start in",
            "What the agent may do without asking.",
            "ask",
            "ask",
            "Ask",
            "accept_edits",
            "Edits",
            "plan",
            "Plan",
            "auto",
            "Auto"),
        toggle(
            "agent.read_rules",
            a,
            "Sessions",
            "Read instructions",
            "Give the agent your own AGENTS.md, then the folder's AGENTS.md (or its CLAUDE.md when"
                + " there is none).",
            true),
        number(
            "agent.max_steps",
            a,
            "Sessions",
            "Steps per request",
            "The most tool calls and replies one request may take.",
            100,
            1,
            1_000,
            10),
        toggle(
            "agent.plan_reminder",
            a,
            "Sessions",
            "Remind of the plan",
            "When the agent answers with steps of its plan not done, it is asked once to review"
                + " them.",
            true),
        list(
            "agent.allowed_commands",
            a,
            "Permissions",
            "Allowed without asking",
            "Commands: exact, or a beginning followed by *; chained commands (&&, ;, |) run only"
                + " if every part is listed. Files: edit:src/** or edit:README.md. Sites:"
                + " fetch:docs.python.org or fetch:*.mozilla.org.",
            "",
            "mvn test, git *, edit:src/**"),
        number(
            "agent.compact_strong",
            a,
            "Context",
            "Sum up strong models at",
            "Percent of the window a strong model's conversation may fill (Opus, GPT-5, a Pro"
                + " model and the like) before it is summed up: such a model reads a long context"
                + " well, but each step of it costs most.",
            40,
            10,
            95,
            5),
        number(
            "agent.compact_other",
            a,
            "Context",
            "Sum up other models at",
            "Percent of the window any other model's conversation may fill before it is summed"
                + " up.",
            80,
            10,
            95,
            5),
        toggle(
            "agent.sandbox",
            a,
            "Safety",
            "Sandbox commands",
            "The agent's commands can write only in the project, the temporary folders and the"
                + " build caches, and cannot read your keys, in every mode. Running one outside"
                + " always asks you first (Seatbelt on macOS, bubblewrap on Linux).",
            true),
        toggle(
            "agent.sandbox_network",
            a,
            "Safety",
            "Network in the sandbox",
            "Sandboxed commands may reach the network: downloads, package installs, git push.",
            true),
        text(
            "agent.sandbox_writable_folders",
            a,
            "Safety",
            "Writable folders",
            "More folders sandboxed commands may write in, besides the project and the caches,"
                + " with commas between. A folder that holds your keys (~, ~/.ssh, ~/.aws) is left"
                + " out.",
            "",
            "~/.local/bin, /opt/work"));
  }
}
