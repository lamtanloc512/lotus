package lotus.studio.infrastructure.setup;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lotus.agent.McpStatus;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.setup.ClaudeFiles;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.domain.setup.TerminalLogin;
import lotus.studio.infrastructure.lsp.SearchPath;

/**
 * Claude Code's MCP sign-ins (ADR 0104), through a short-lived Claude Code of its own: how its
 * servers stand in a folder, a sign-in whose page the browser opens while Claude Code keeps the
 * tokens, and stopping one. The {@code claude} program is found once, on this process's search path
 * and where it installs itself; without one, every call says how to install it.
 *
 * <p>Engine (OOP shell): blocks; one sign-in per server at a time; close it when the window does.
 */
final class ClaudeSignIns implements AutoCloseable {

  /** How long a sign-in waits for the browser to come back. */
  static final Duration PATIENCE = Duration.ofMinutes(5);

  private static final Object LOCK = new Object();

  private ClaudeCode claude;

  private ClaudeCode claude() throws IOException {
    synchronized (LOCK) {
      if (claude == null) {
        var path = SearchPath.immediate();
        var program =
            ClaudeCode.find(path)
                .orElseThrow(
                    () -> new IOException("Claude Code is not installed: " + ClaudeCode.INSTALL));
        claude = new ClaudeCode(program, path);
      }
      return claude;
    }
  }

  /**
   * How Claude Code's MCP servers stand in {@code root}, as a Claude Code of its own says; empty
   * when it said nothing about that folder.
   */
  Optional<List<McpStatus>> check(Path root) throws IOException {
    return Optional.of(claude().checkMcp(root));
  }

  /**
   * Signs in to {@code server} in {@code root}, the page Claude Code gives opened in the browser;
   * how the server stands at the end, or empty when it was stopped.
   */
  Optional<McpStatus> signIn(Path root, String server, ClaudeCode.Reach reach) throws IOException {
    return claude().signIn(root, server, reach, Browser::open, PATIENCE);
  }

  /**
   * The shell line that runs {@code claude mcp login} for {@code server} in {@code root}, or why
   * none: whether Claude Code's own settings name the server is read from {@code ~/.claude.json},
   * the project's {@code .mcp.json} and the plugins Claude Code turns on.
   */
  Result<String> loginLine(Path root, String server) {
    var home = Path.of(System.getProperty("user.home"));
    var claudeDir = home.resolve(".claude");
    var plugins =
        ClaudeFiles.plugins(
            readOrEmpty(claudeDir.resolve("plugins/installed_plugins.json")),
            readOrEmpty(claudeDir.resolve("settings.json")));
    boolean listed =
        ClaudeFiles.lists(
            server,
            readOrEmpty(home.resolve(".claude.json")),
            root.toAbsolutePath().normalize(),
            readOrEmpty(root.resolve(".mcp.json")),
            plugins);
    var program = ClaudeCode.find(SearchPath.immediate()).map(Path::toString);
    return TerminalLogin.line(program, server, listed, Platform.current());
  }

  private static String readOrEmpty(Path file) {
    try {
      return Files.isRegularFile(file) ? Files.readString(file) : "";
    } catch (IOException | UncheckedIOException e) {
      return "";
    }
  }

  /** Stops the sign-in to {@code server} in {@code root}, when one runs. */
  void cancel(Path root, String server) {
    var running = claude;
    if (running != null) {
      running.cancelSignIn(root, server);
    }
  }

  @Override
  public void close() {
    var running = claude;
    claude = null;
    if (running != null) {
      running.close();
    }
  }

  /** The system's browser, opened on a sign-in page. */
  static final class Browser {

    private Browser() {}

    /** Opens {@code url} in the browser this system uses; never throws. */
    static void open(String url) {
      var builder =
          switch (Platform.current()) {
            case MAC -> new ProcessBuilder("open", url);
            case WINDOWS -> new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
            case LINUX -> new ProcessBuilder("xdg-open", url);
          };
      try {
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.start();
      } catch (IOException e) {
        System.err.println("lotus-studio: could not open " + url + ": " + e.getMessage());
      }
    }
  }
}
