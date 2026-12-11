package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import lotus.agent.Permissions;
import lotus.agent.Questions;
import lotus.agent.Session;

/**
 * Always Allow: the rules that allow the calls a session waits for, and the list of commands
 * allowed without asking with them added. Pure.
 *
 * <p>Laws ({@code AllowingLawsTest}): the list keeps every entry it had, in its order, and gains
 * each rule once, read back as it was added; adding the same rules again changes nothing.
 */
public final class Allowing {

  private Allowing() {}

  /**
   * The rule each of {@code asking} is allowed by from now on, in order, once each: the command,
   * the file or the site; none for the agent's questions, for a call no rule may cover and for a
   * rule the list could not hold, one with a comma or a line break.
   */
  public static List<String> rules(List<Session.Tool> asking) {
    var out = new LinkedHashSet<String>();
    for (var t : asking) {
      if (!t.name().equals(Questions.TOOL)) {
        Permissions.ruleFor(Permissions.Call.of(t.name(), t.input()))
            .filter(r -> !r.contains(",") && !r.contains("\n"))
            .ifPresent(out::add);
      }
    }
    return List.copyOf(out);
  }

  /**
   * The setting's text {@code list} with {@code rules} added after its entries, those it has
   * already left out; entries split at commas and line breaks, written back joined by {@code ", "}.
   */
  public static String with(String list, List<String> rules) {
    var entries = new ArrayList<>(Working.list(list));
    for (var r : rules) {
      if (!entries.contains(r)) {
        entries.add(r);
      }
    }
    return String.join(", ", entries);
  }
}
