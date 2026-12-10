package lotus.studio.domain.lsp;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What happens to the servers Lotus Studio fetches and keeps itself, and to the Language servers
 * page. Value types.
 */
public sealed interface ServersMessage extends Message {

  /** Look at what is installed and found (the page opening, an install ending). */
  record Scan() implements ServersMessage {}

  /** What the look found, or why not. */
  record Scanned(Result<ServerInventory> inventory) implements ServersMessage {}

  /** The newest version the publisher has for {@code language}, or why it could not be asked. */
  record LatestFound(String language, Result<String> version) implements ServersMessage {}

  /** Fetch {@code language}'s server and install it, or update it. */
  record Install(String language) implements ServersMessage {}

  /**
   * The fetch of {@code language}'s server, named {@code server}, got further: fired by the fetch
   * as it goes.
   */
  record Advanced(String language, String server, Managed.Progress progress)
      implements ServersMessage {
    public Advanced {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(progress, "progress");
    }
  }

  /** What a fetch made: the server's name and the version installed. Value type. */
  record Made(String server, String version) {
    public Made {
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(version, "version");
    }
  }

  /** The fetch of {@code language} ended: what it made, or why it failed. */
  record Installed(String language, Result<Made> made) implements ServersMessage {}

  /** Remove {@code language}'s managed server. */
  record Remove(String language) implements ServersMessage {}

  /** The removal ended. */
  record Removed(String language, Result<Boolean> result) implements ServersMessage {}

  /** Use {@code source}'s server for {@code language}. */
  record Choose(String language, ServerConfig.Source source) implements ServersMessage {}

  /** The choice was written to {@code servers.json}, or not. */
  record Chose(String language, Result<Boolean> result) implements ServersMessage {}

  /** Fetch built-in servers when a file needs one, or not. */
  record SetAuto(boolean on) implements ServersMessage {}

  /** The setting was written, or not. */
  record AutoSet(Result<Boolean> result) implements ServersMessage {}

  /**
   * Install {@code language}'s missing server with {@code line}, run by the user's shell in a
   * terminal tab.
   */
  record InstallByHand(String language, String line) implements ServersMessage {}
}
