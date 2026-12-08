package lotus.agent.setup;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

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
   * The folder in {@code settings} kept for the project {@code root} alone: {@code projects/<key>},
   * the key the first 12 bytes of the SHA-256 of its absolute path, in hex.
   */
  public static Path folder(Path settings, Path root) {
    try {
      var hash =
          MessageDigest.getInstance("SHA-256")
              .digest(
                  root.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
      return settings.resolve("projects").resolve(HexFormat.of().formatHex(hash, 0, 12));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("no SHA-256", e);
    }
  }
}
