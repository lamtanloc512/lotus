package lotus.studio.domain.agent;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lotus.agent.CompactAt;
import lotus.agent.Sandbox;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.studio.domain.settings.Settings;

/**
 * How the agent works, beside its model, as the Agent page of the settings says: the mode a new
 * session starts in, and the options its engine runs with (steps, instructions, commands allowed
 * without asking, when to sum up, the sandbox). Value type; reading is pure.
 *
 * <p>Laws ({@code WorkingLawsTest}): the settings' defaults read as {@link AgentOptions#DEFAULT}
 * but generative UI, which the window does not draw, and a new session in {@link Session.Mode#ASK};
 * a mode the settings do not name reads as Ask; the steps are never below one; a list's entries are
 * never blank.
 *
 * @param mode the mode a new session starts in
 * @param options what the engine runs with
 */
public record Working(Session.Mode mode, AgentOptions options) {

  /** The key of the mode a new session starts in. */
  public static final String MODE = "agent.default_mode";

  public Working {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(options, "options");
  }

  /** What {@code s} says. */
  public static Working of(Settings s) {
    var o = s.options();
    var options =
        new AgentOptions(
            Math.max(1, o.integer("agent.max_steps")),
            list(o.text("agent.allowed_commands")),
            o.bool("agent.read_rules"),
            new CompactAt(o.integer("agent.compact_strong"), o.integer("agent.compact_other")),
            o.bool("agent.plan_reminder"),
            false,
            new Sandbox.Options(
                o.bool("agent.sandbox"),
                o.bool("agent.sandbox_network"),
                list(o.text("agent.sandbox_writable_folders"))));
    return new Working(mode(o.text(MODE)), options);
  }

  /** The entries of a list setting: split at commas and line breaks, each stripped, none blank. */
  static List<String> list(String text) {
    return Arrays.stream(text.split("[,\n]")).map(String::strip).filter(e -> !e.isEmpty()).toList();
  }

  /** The mode {@code name} means, or Ask when it means none. */
  public static Session.Mode mode(String name) {
    var wanted = name.strip().toUpperCase(Locale.ROOT);
    for (var m : Session.Mode.values()) {
      if (m.name().equals(wanted)) {
        return m;
      }
    }
    return Session.Mode.ASK;
  }
}
