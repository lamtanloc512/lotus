package lotus.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The OS sandbox the agent's commands run in (ADR 0103): reads anywhere but the user's secret
 * folders and files, writes only in the project, its repository's {@code .git} and the temporary
 * folders, and the network on or off. Seatbelt ({@code sandbox-exec} with a profile) on macOS,
 * bubblewrap ({@code bwrap}) on Linux; none elsewhere. Pure: the paths are given as they are on
 * disk (real, existing); finding them and the tool is the shell's.
 *
 * <p>Laws ({@code SandboxLawsTest}): the command runs as given, after the sandbox's own arguments;
 * every writable folder is named writable and every hidden one hidden, hidden last so a secret
 * inside a writable folder stays hidden; with the network off the sandbox says so, and with it on
 * it says nothing of it; {@link Kind#NONE} leaves the command as it is.
 */
public final class Sandbox {

  private Sandbox() {}

  /** Which sandbox a machine has. */
  public enum Kind {
    /** macOS's Seatbelt, through {@code /usr/bin/sandbox-exec}. */
    SEATBELT,
    /** Linux's bubblewrap, {@code bwrap}. */
    BUBBLEWRAP,
    /** None: Windows, or Linux without a working {@code bwrap}. */
    NONE
  }

  /**
   * A path the command may not read: a folder, or a single file.
   *
   * @param path where it is
   * @param folder whether it is a folder
   */
  public record Hidden(Path path, boolean folder) {
    public Hidden {
      Objects.requireNonNull(path, "path");
    }
  }

  /**
   * What a sandboxed command may do.
   *
   * @param writable the folders it may write in
   * @param hidden what it may not read
   * @param network whether it may reach the network
   */
  public record Policy(List<Path> writable, List<Hidden> hidden, boolean network) {
    public Policy {
      writable = List.copyOf(writable);
      hidden = List.copyOf(hidden);
    }
  }

  /**
   * The user's secrets under {@code home}, and Lotuspad's own in {@code settings}, that a command
   * may not read: SSH, cloud and GnuPG keys, the keyrings, the files git and curl keep passwords
   * in, and Lotuspad's keys and secrets.
   */
  public static List<Hidden> secrets(Path home, Path settings) {
    var out = new ArrayList<Hidden>();
    for (var folder :
        List.of(
            ".ssh",
            ".aws",
            ".gnupg",
            "Library/Keychains",
            ".local/share/keyrings",
            ".password-store",
            ".config/gcloud",
            ".azure")) {
      out.add(new Hidden(home.resolve(folder), true));
    }
    for (var file : List.of(".netrc", ".git-credentials")) {
      out.add(new Hidden(home.resolve(file), false));
    }
    for (var file : List.of("secrets.json", "agent.properties")) {
      out.add(new Hidden(settings.resolve(file), false));
    }
    return out;
  }

  /** {@code command} as {@code kind} runs it under {@code policy}. */
  public static List<String> wrap(Kind kind, Policy policy, List<String> command) {
    var out = new ArrayList<String>();
    switch (kind) {
      case SEATBELT -> {
        out.add("/usr/bin/sandbox-exec");
        out.add("-p");
        out.add(seatbelt(policy));
      }
      case BUBBLEWRAP -> out.addAll(bubblewrap(policy));
      case NONE -> {}
    }
    out.addAll(command);
    return List.copyOf(out);
  }

  /**
   * The Seatbelt profile for {@code policy}: all allowed, then every write denied but in the
   * writable folders and {@code /dev}, then the hidden paths denied to read and write, then, with
   * the network off, every connection to an IP address; a later rule wins.
   */
  public static String seatbelt(Policy policy) {
    var out = new StringBuilder("(version 1)\n(allow default)\n(deny file-write*)\n");
    out.append("(allow file-write* (subpath \"/dev\")");
    for (var w : policy.writable()) {
      out.append(" (subpath ").append(quote(w.toString())).append(')');
    }
    out.append(")\n");
    for (var h : policy.hidden()) {
      out.append("(deny file-read* file-write* (")
          .append(h.folder() ? "subpath " : "literal ")
          .append(quote(h.path().toString()))
          .append("))\n");
    }
    if (!policy.network()) {
      out.append("(deny network-outbound (remote ip))\n(deny network-inbound (local ip))\n");
    }
    return out.toString();
  }

  /**
   * bubblewrap's arguments for {@code policy}, up to the command: the root read-only, fresh {@code
   * /dev} and {@code /proc}, each writable folder bound writable, each hidden folder an empty
   * {@code tmpfs} and each hidden file {@code /dev/null}, a network of its own when it is off, and
   * the command ended with Lotuspad.
   */
  public static List<String> bubblewrap(Policy policy) {
    var out = new ArrayList<String>();
    out.add("bwrap");
    out.addAll(List.of("--ro-bind", "/", "/", "--dev", "/dev"));
    out.addAll(List.of("--unshare-pid", "--proc", "/proc", "--die-with-parent"));
    for (var w : policy.writable()) {
      out.addAll(List.of("--bind", w.toString(), w.toString()));
    }
    for (var h : policy.hidden()) {
      if (h.folder()) {
        out.addAll(List.of("--tmpfs", h.path().toString()));
      } else {
        out.addAll(List.of("--ro-bind", "/dev/null", h.path().toString()));
      }
    }
    if (!policy.network()) {
      out.add("--unshare-net");
    }
    out.add("--");
    return out;
  }

  private static String quote(String s) {
    var out = new StringBuilder("\"");
    for (char c : s.toCharArray()) {
      if (c == '"' || c == '\\') {
        out.append('\\');
      }
      out.append(c);
    }
    return out.append('"').toString();
  }

  private static final Pattern REFUSED =
      Pattern.compile(
          "(?i)operation not permitted|read-only file system|permission denied"
              + "|sandbox-exec|bwrap:|could not resolve host|network is unreachable"
              + "|couldn't connect to server|temporary failure in name resolution"
              + "|nodename nor servname");

  /**
   * Whether a command that printed {@code output} may have failed because the sandbox refused it a
   * write, a read or the network, as the system and common tools put it.
   */
  public static boolean refused(String output) {
    return REFUSED.matcher(output).find();
  }
}
