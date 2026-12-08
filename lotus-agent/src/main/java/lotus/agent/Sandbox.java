package lotus.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
 * inside a writable folder stays hidden; every read-only path is denied after the writable folders
 * are allowed, and no writable folder's own entry may be removed or renamed, so it cannot be
 * swapped for a link; with the network off the sandbox says so, and with it on it says nothing of
 * it; {@link Kind#NONE} leaves the command as it is. {@link #allowed} never keeps a folder that is
 * a secret, lies inside one or holds one, whatever it is given; so the caches and the user's
 * folders never open a secret. {@link #settled} never keeps a folder whose real path is elsewhere.
 * {@link #guarded} names every file Lotuspad runs commands from, and its repository's config and
 * hooks.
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
   * A path inside a writable folder that the command may read but not write, make, remove or
   * rename: a folder, or a single file.
   *
   * @param path where it is
   * @param folder whether it is a folder
   */
  public record ReadOnly(Path path, boolean folder) {
    public ReadOnly {
      Objects.requireNonNull(path, "path");
    }
  }

  /**
   * What a sandboxed command may do.
   *
   * @param writable the folders it may write in; their own entries it may not remove or rename
   * @param readOnly what it may not write inside them
   * @param hidden what it may not read
   * @param network whether it may reach the network
   */
  public record Policy(
      List<Path> writable, List<ReadOnly> readOnly, List<Hidden> hidden, boolean network) {
    public Policy {
      writable = List.copyOf(writable);
      readOnly = List.copyOf(readOnly);
      hidden = List.copyOf(hidden);
    }

    /** A policy with nothing read-only. */
    public Policy(List<Path> writable, List<Hidden> hidden, boolean network) {
      this(writable, List.of(), hidden, network);
    }
  }

  /**
   * The repository a project is in, as git names it.
   *
   * @param common the folder its worktrees share ({@code --git-common-dir})
   * @param dir this worktree's own ({@code --absolute-git-dir}), {@code common} for the main one
   * @param hooks where its hooks are ({@code --git-path hooks}, which follows {@code
   *     core.hooksPath})
   */
  public record Repo(Path common, Path dir, Path hooks) {
    public Repo {
      Objects.requireNonNull(common, "common");
      Objects.requireNonNull(dir, "dir");
      Objects.requireNonNull(hooks, "hooks");
    }
  }

  /**
   * What a command may not write in project {@code root} though the project is writable: the
   * project's {@code .lotuspad} folder, each of {@code runFrom} (files relative to the project that
   * Lotuspad or Claude Code run commands from: hooks, servers, helpers), and for {@code repo} its
   * config, its hooks, and the files that point a worktree at its repository; with no repository,
   * the project's {@code .git}, so none can be made. Git and Lotuspad run what these name outside
   * the sandbox; objects, refs, the index and the logs stay writable, so commits work.
   */
  public static List<ReadOnly> guarded(Path root, List<String> runFrom, Optional<Repo> repo) {
    var out = new ArrayList<ReadOnly>();
    var lotuspad = root.resolve(".lotuspad");
    out.add(new ReadOnly(lotuspad, true));
    for (var f : runFrom) {
      var p = root.resolve(f).normalize();
      if (!p.startsWith(lotuspad)) {
        out.add(new ReadOnly(p, false));
      }
    }
    var dotGit = root.resolve(".git");
    if (repo.isEmpty()) {
      out.add(new ReadOnly(dotGit, true));
      return dedupe(out);
    }
    var r = repo.get();
    out.add(new ReadOnly(r.common().resolve("config"), false));
    out.add(new ReadOnly(r.common().resolve("config.worktree"), false));
    out.add(new ReadOnly(r.common().resolve("hooks"), true));
    out.add(new ReadOnly(r.hooks(), true));
    if (!r.dir().equals(r.common())) {
      for (var f : List.of("config.worktree", "commondir", "gitdir")) {
        out.add(new ReadOnly(r.dir().resolve(f), false));
      }
    }
    if (!dotGit.equals(r.common())) {
      out.add(new ReadOnly(dotGit, false));
    }
    return dedupe(out);
  }

  private static List<ReadOnly> dedupe(List<ReadOnly> list) {
    return list.stream().distinct().toList();
  }

  /**
   * {@code wanted}, a folder a command is to write in, when it may be: when its real path, {@code
   * real}, is {@code wanted} itself and a folder, so neither it nor a folder above it is a link
   * that a command could have pointed elsewhere; or, under Seatbelt, when it does not exist yet
   * ({@code real} empty), since Seatbelt checks each write's real path then.
   */
  public static Optional<Path> settled(
      Path wanted, Optional<Path> real, boolean folder, Kind kind) {
    var w = wanted.normalize();
    if (real.isEmpty()) {
      return kind == Kind.SEATBELT ? Optional.of(w) : Optional.empty();
    }
    return real.get().equals(w) && folder ? Optional.of(w) : Optional.empty();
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
   * writable folders and {@code /dev}, then the read-only paths denied to write, then the writable
   * folders' own entries denied to be removed or renamed, then the hidden paths denied to read and
   * write, then, with the network off, every connection to an IP address; a later rule wins.
   */
  public static String seatbelt(Policy policy) {
    var out = new StringBuilder("(version 1)\n(allow default)\n(deny file-write*)\n");
    out.append("(allow file-write* (subpath \"/dev\")");
    for (var w : policy.writable()) {
      out.append(" (subpath ").append(quote(w.toString())).append(')');
    }
    out.append(")\n");
    if (!policy.readOnly().isEmpty()) {
      out.append("(deny file-write*");
      for (var r : policy.readOnly()) {
        out.append(r.folder() ? " (subpath " : " (literal ")
            .append(quote(r.path().toString()))
            .append(')');
      }
      out.append(")\n");
    }
    if (!policy.writable().isEmpty()) {
      out.append("(deny file-write-unlink");
      for (var w : policy.writable()) {
        out.append(" (literal ").append(quote(w.toString())).append(')');
      }
      out.append(")\n");
    }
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
   * /dev} and {@code /proc}, each writable folder bound writable (a mount point, so it cannot be
   * removed or renamed), each read-only path bound read-only over it (the shell gives only those
   * that exist), each hidden folder an empty {@code tmpfs} and each hidden file {@code /dev/null},
   * a network of its own when it is off, and the command ended with Lotuspad.
   */
  public static List<String> bubblewrap(Policy policy) {
    var out = new ArrayList<String>();
    out.add("bwrap");
    out.addAll(List.of("--ro-bind", "/", "/", "--dev", "/dev"));
    out.addAll(List.of("--unshare-pid", "--proc", "/proc", "--die-with-parent"));
    for (var w : policy.writable()) {
      out.addAll(List.of("--bind", w.toString(), w.toString()));
    }
    for (var r : policy.readOnly()) {
      out.addAll(List.of("--ro-bind", r.path().toString(), r.path().toString()));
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
