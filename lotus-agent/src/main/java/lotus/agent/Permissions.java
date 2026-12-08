package lotus.agent;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What the agent may do without asking, by tool and by path: the user's rules, kept in one list
 * with the allowed commands ({@link Commands}). A rule is one of
 *
 * <ul>
 *   <li>a command pattern ({@code mvn test}, {@code git *}): {@code execute} and {@code
 *       start_background} run it unasked
 *   <li>{@code edit:<glob>}: {@code write_file}, {@code edit_file} and {@code multi_edit} change
 *       files whose path (relative to the folder) matches, such as {@code edit:src/**} or {@code
 *       edit:README.md}
 *   <li>{@code fetch:<glob>}: {@code web_fetch} reads pages of hosts that match, such as {@code
 *       fetch:docs.oracle.com} or {@code fetch:*.python.org}
 *   <li>{@code tool:<glob>}: any other tool whose name matches, such as an MCP server's {@code
 *       tool:github_*}
 * </ul>
 *
 * In a glob, {@code *} matches within one path segment (or host label), {@code **} across them,
 * {@code ?} one character. Pure.
 *
 * <p>Laws ({@code PermissionsLawsTest}): the rule made for a call ({@link #ruleFor}) allows that
 * call; a rule of one kind never allows a call of another kind; a path that leaves the folder is
 * never allowed by a rule.
 */
public final class Permissions {

  private Permissions() {}

  /** The tools that change files. */
  public static final List<String> EDITS =
      List.of("write_file", "edit_file", "multi_edit", "notebook_edit");

  /**
   * The tool that runs a command outside the sandbox (ADR 0103): no rule allows it and none is
   * offered for it, so the user is asked each time.
   */
  public static final String OUTSIDE_SANDBOX = "execute_outside_sandbox";

  /**
   * A tool call as the rules see it.
   *
   * @param tool the tool's name
   * @param command the command of an {@code execute} call, else {@code ""}
   * @param path the file a call changes, relative to the folder, else {@code ""}
   * @param url the address a {@code web_fetch} call reads, else {@code ""}
   */
  public record Call(String tool, String command, String path, String url) {
    public Call {
      Objects.requireNonNull(tool, "tool");
      Objects.requireNonNull(command, "command");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(url, "url");
    }

    /** The call {@code tool} with its JSON {@code input}, read as the tools read it. */
    public static Call of(String tool, String input) {
      var o = Json.object(input);
      return new Call(
          tool,
          o.flatMap(x -> x.text("command")).orElse(""),
          o.flatMap(x -> x.text("path")).orElse(""),
          o.flatMap(x -> x.text("url")).orElse(""));
    }
  }

  /** Whether {@code call} may run without asking under {@code rules}. */
  public static boolean allowed(List<String> rules, Call call) {
    Objects.requireNonNull(rules, "rules");
    Objects.requireNonNull(call, "call");
    if (call.tool().equals(OUTSIDE_SANDBOX)) {
      return false;
    }
    if (call.tool().equals("execute") || call.tool().equals("start_background")) {
      return Commands.allowed(
          rules.stream()
              .filter(
                  r -> !r.startsWith("edit:") && !r.startsWith("fetch:") && !r.startsWith("tool:"))
              .toList(),
          call.command());
    }
    if (EDITS.contains(call.tool())) {
      var path = normal(call.path());
      return path.isPresent()
          && rules.stream()
              .filter(r -> r.startsWith("edit:"))
              .anyMatch(r ->
                  glob(r.substring("edit:".length()).strip(), '/').matcher(path.get()).matches());
    }
    if (call.tool().equals("web_fetch")) {
      var host = host(call.url());
      return host.isPresent()
          && rules.stream()
              .filter(r -> r.startsWith("fetch:"))
              .anyMatch(r ->
                  glob(r.substring("fetch:".length()).strip().toLowerCase(Locale.ROOT), '.')
                      .matcher(host.get())
                      .matches());
    }
    return rules.stream()
        .filter(r -> r.startsWith("tool:")) // any other tool, such as an MCP server's
        .anyMatch(
            r -> glob(r.substring("tool:".length()).strip(), '\0').matcher(call.tool()).matches());
  }

  /**
   * The rule "always allow" adds for {@code call}: the command itself, the file, or the host; none
   * for a call no rule covers (or that names nothing to allow).
   */
  public static Optional<String> ruleFor(Call call) {
    if (call.tool().equals(OUTSIDE_SANDBOX)) {
      return Optional.empty();
    }
    if (call.tool().equals("execute") || call.tool().equals("start_background")) {
      var c = call.command().strip().replaceAll("\\s+", " ");
      return c.isEmpty() || c.contains("`") || c.contains("$(") ? Optional.empty() : Optional.of(c);
    }
    if (EDITS.contains(call.tool())) {
      return normal(call.path()).map(p -> "edit:" + p.replace("*", "?"));
    }
    if (call.tool().equals("web_fetch")) {
      return host(call.url()).map(h -> "fetch:" + h);
    }
    return call.tool().isBlank()
        ? Optional.empty()
        : Optional.of("tool:" + call.tool().replace("*", "?"));
  }

  /**
   * {@code path} relative to the folder, with {@code /} and no {@code .}; empty if it leaves the
   * folder.
   */
  static Optional<String> normal(String path) {
    var p = path.replace('\\', '/').strip();
    if (p.isEmpty() || p.startsWith("/") || p.matches("^[A-Za-z]:.*")) {
      return Optional.empty();
    }
    var out = new ArrayList<String>();
    for (var part : p.split("/")) {
      if (part.isEmpty() || part.equals(".")) {
        continue;
      }
      if (part.equals("..")) {
        if (out.isEmpty()) {
          return Optional.empty();
        }
        out.removeLast();
      } else {
        out.add(part);
      }
    }
    return out.isEmpty() ? Optional.empty() : Optional.of(String.join("/", out));
  }

  private static Optional<String> host(String url) {
    try {
      var h = URI.create(url.strip()).getHost();
      return h == null || h.isEmpty() ? Optional.empty() : Optional.of(h.toLowerCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * {@code glob} as a pattern: {@code **} anything, {@code *} anything but {@code separator},
   * {@code ?} one.
   */
  public static Pattern glob(String glob, char separator) {
    var out = new StringBuilder();
    var sep = Pattern.quote(String.valueOf(separator));
    for (int i = 0; i < glob.length(); i++) {
      char c = glob.charAt(i);
      if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
        out.append(".*");
        i++;
      } else if (c == '*') {
        out.append("[^").append(sep).append("]*");
      } else if (c == '?') {
        out.append("[^").append(sep).append("]");
      } else {
        out.append(Pattern.quote(String.valueOf(c)));
      }
    }
    return Pattern.compile(out.toString());
  }
}
