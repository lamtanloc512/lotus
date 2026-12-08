package lotus.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The OS sandbox the agent's commands run in (ADR 0103): reads anywhere but the user's secret
 * folders and files, writes only in the project, its repository's {@code .git}, the temporary
 * folders, the usual build and package caches ({@link #caches}) and the folders the user adds, and
 * the network on or off. Seatbelt ({@code sandbox-exec} with a profile) on macOS, bubblewrap
 * ({@code bwrap}) on Linux; none elsewhere. Pure: the paths are given as they are on disk (real,
 * existing); finding them and the tool is the shell's.
 *
 * <p>Laws ({@code SandboxLawsTest}): the command runs as given, after the sandbox's own arguments;
 * every writable folder is named writable and every hidden one hidden, hidden last so a secret
 * inside a writable folder stays hidden; with the network off the sandbox says so, and with it on
 * it says nothing of it; {@link Kind#NONE} leaves the command as it is. {@link #allowed} never
 * keeps a folder that is a secret, lies inside one or holds one, whatever it is given; so the
 * caches and the user's folders never open a secret.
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
   * What the user chose for the sandbox.
   *
   * @param on whether commands run in it
   * @param network whether they may reach the network there
   * @param folders the folders they may write in besides the defaults, as the user wrote them
   *     ({@code ~/} for the home folder)
   */
  public record Options(boolean on, boolean network, List<String> folders) {
    /** On, the network on, no folders added. */
    public static final Options DEFAULT = new Options(true, true, List.of());

    public Options {
      folders = folders.stream().map(String::strip).filter(f -> !f.isEmpty()).distinct().toList();
    }

    /** These options, the sandbox on or off. */
    public Options on(boolean on) {
      return new Options(on, network, folders);
    }

    /** These options, the network on or off. */
    public Options network(boolean network) {
      return new Options(on, network, folders);
    }

    /** These options with {@code folders} added to the defaults instead. */
    public Options folders(List<String> folders) {
      return new Options(on, network, folders);
    }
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

  /**
   * The build and package caches under {@code home} that commands write by default on a machine
   * with {@code kind}: Maven, Gradle, sbt and Ivy, npm, pnpm, Yarn and Bun, Cargo's registry, its
   * git checkouts and its lock and index files, Go's modules, the XDG cache (pip, uv, Go's build
   * cache on Linux), and on macOS {@code ~/Library/Caches} and pnpm's store; none for {@link
   * Kind#NONE}. Toolchains such as {@code ~/.rustup} are only read.
   */
  public static List<Path> caches(Path home, Kind kind) {
    if (kind == Kind.NONE) {
      return List.of();
    }
    var names =
        new ArrayList<>(
            List.of(
                ".m2",
                ".gradle",
                ".sbt",
                ".ivy2/cache",
                ".npm",
                ".pnpm-store",
                ".local/share/pnpm",
                ".yarn",
                ".bun/install/cache",
                ".cargo/registry",
                ".cargo/git",
                ".cargo/.package-cache",
                ".cargo/.package-cache-mutate",
                ".cargo/.global-cache",
                "go/pkg",
                ".cache"));
    if (kind == Kind.SEATBELT) {
      names.addAll(List.of("Library/Caches", "Library/pnpm"));
    }
    return names.stream().map(home::resolve).toList();
  }

  /**
   * The folders {@code written} names, as the user wrote them: {@code ~} and {@code ~/…} under
   * {@code home}, absolute paths as they are, normalized; a relative path names nothing.
   */
  public static List<Path> folders(List<String> written, Path home) {
    var out = new ArrayList<Path>();
    for (var w : written) {
      var text = w.strip();
      Path p;
      if (text.equals("~")) {
        p = home;
      } else if (text.startsWith("~/")) {
        p = home.resolve(text.substring(2));
      } else {
        try {
          p = Path.of(text);
        } catch (RuntimeException e) {
          continue;
        }
      }
      if (p.isAbsolute()) {
        out.add(p.normalize());
      }
    }
    return out;
  }

  /**
   * The folders of {@code wanted} a command may write in: those that are not one of {@code
   * secrets}, do not lie inside one and do not hold one; in order, each once.
   */
  public static List<Path> allowed(List<Path> wanted, List<Hidden> secrets) {
    return wanted.stream()
        .map(Path::normalize)
        .distinct()
        .filter(w ->
            secrets.stream()
                .map(h -> h.path().normalize())
                .noneMatch(s -> w.startsWith(s) || s.startsWith(w)))
        .toList();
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
