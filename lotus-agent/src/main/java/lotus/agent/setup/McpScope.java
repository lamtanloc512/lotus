package lotus.agent.setup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import lotus.agent.References;

/**
 * Where an MCP server Lotuspad adds is written, and who sees it. A value.
 *
 * <ul>
 *   <li>{@link #USER}: {@code ~/.lotuspad/mcp.json}, every project;
 *   <li>{@link #PROJECT}: {@code <root>/.mcp.json}, shared through git, so it holds references and
 *       never a secret's value;
 *   <li>{@link #LOCAL}: this project for this user only, in {@code
 *       ~/.lotuspad/projects/<key>/mcp.json}, outside the project so git never sees it ({@link
 *       #folder}).
 * </ul>
 *
 * <p>Its secrets are named in its {@link #namespace}, so a server of one scope never reads a secret
 * of another scope's server of the same name.
 */
public enum McpScope {
  /** Every project, for this user. */
  USER("User", "~/.lotuspad/mcp.json · all projects"),
  /** This project, for everyone who clones it. */
  PROJECT("Project", ".mcp.json · shared through git"),
  /** This project, for this user only. */
  LOCAL("Local", "this project, only you");

  private final String title;
  private final String about;

  McpScope(String title, String about) {
    this.title = title;
    this.about = about;
  }

  /** Its name, as a picker shows it. */
  public String title() {
    return title;
  }

  /** Where it lives and who sees it, in a few words. */
  public String about() {
    return about;
  }

  /** Whether its file may hold a secret's value, rather than a reference to it. */
  public boolean holdsValues() {
    return this != PROJECT;
  }

  /** Its file, for the settings folder {@code settings} and the project {@code root}. */
  public Path file(Path settings, Path root) {
    return switch (this) {
      case USER -> settings.resolve("mcp.json");
      case PROJECT -> root.toAbsolutePath().normalize().resolve(".mcp.json");
      case LOCAL -> folder(settings, root).resolve("mcp.json");
    };
  }

  /**
   * Where the secrets of this scope's servers are named for the project {@code root} ({@link
   * References.Namespace}): {@code user}, {@code project@<key>} or {@code local@<key>}, the key
   * {@link #key}'s. Reads the disk as {@link #key} does.
   */
  public References.Namespace namespace(Path root) {
    return switch (this) {
      case USER -> References.Namespace.USER;
      case PROJECT -> References.Namespace.project(key(root));
      case LOCAL -> References.Namespace.local(key(root));
    };
  }

  /**
   * The folder in {@code settings} kept for the project {@code root} alone: {@code projects/<key>}
   * ({@link #key}). A folder made before keys followed links and worktrees, under the hash of the
   * path as given, is kept while the new one does not exist.
   */
  public static Path folder(Path settings, Path root) {
    var projects = settings.resolve("projects");
    var now = projects.resolve(key(root));
    if (!Files.isDirectory(now)) {
      var before = projects.resolve(hash(root.toAbsolutePath().normalize().toString()));
      if (Files.isDirectory(before)) {
        return before;
      }
    }
    return now;
  }

  /**
   * The key of the project {@code root}: the first 12 bytes of the SHA-256 of {@link #canonical}'s
   * path, in hex, so a link to the project and a worktree of it have the same key. Reads the disk.
   */
  public static String key(Path root) {
    return hash(canonical(root).toString());
  }

  /**
   * The project {@code root} is part of, as one path: its real path with links followed, and for a
   * linked git worktree (a {@code .git} file naming a folder under the main repository's {@code
   * .git/worktrees}) the main worktree's. A path that cannot be followed is taken as written.
   */
  public static Path canonical(Path root) {
    var real = real(root);
    var dotGit = real.resolve(".git");
    if (!Files.isRegularFile(dotGit)) {
      return real;
    }
    try {
      var line = Files.readString(dotGit).strip();
      if (!line.startsWith("gitdir:")) {
        return real;
      }
      var gitDir = real.resolve(line.substring("gitdir:".length()).strip()).normalize();
      var common = gitDir.resolve("commondir");
      if (!Files.isRegularFile(common)) {
        return real;
      }
      var shared = gitDir.resolve(Files.readString(common).strip()).normalize();
      var main = shared.getParent();
      return shared.getFileName() != null
              && shared.getFileName().toString().equals(".git")
              && main != null
          ? real(main)
          : real;
    } catch (IOException | RuntimeException e) {
      return real;
    }
  }

  private static Path real(Path p) {
    try {
      return p.toRealPath();
    } catch (IOException | RuntimeException e) {
      return p.toAbsolutePath().normalize();
    }
  }

  private static String hash(String text) {
    try {
      var digest =
          MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest, 0, 12);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("no SHA-256", e);
    }
  }
}
