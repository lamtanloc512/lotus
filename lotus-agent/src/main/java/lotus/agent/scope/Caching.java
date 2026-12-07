package lotus.agent.scope;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/**
 * How the requests of a model are cached (value). Every provider caches the start of a prompt it
 * saw lately, and reads it back at a fraction of the price; what differs is what the request must
 * say for that to happen:
 *
 * <ul>
 *   <li>{@link Kind#MARKS}: the provider caches only up to {@code cache_control} marks, which the
 *       request carries on the system prompt and on its newest message (Anthropic, OpenRouter, and
 *       a gateway serving a Claude model);
 *   <li>{@link Kind#KEYED}: the provider caches by itself and routes requests that carry the same
 *       {@code prompt_cache_key} to the same cache (OpenAI's own API);
 *   <li>{@link Kind#AUTOMATIC}: the provider caches a repeated start by itself and takes nothing
 *       for it (DeepSeek, Groq, a local server, and the backends that run the agent themselves).
 * </ul>
 *
 * In every case the start of the prompt stays the same from one step to the next, which is what any
 * cache reads.
 *
 * @param kind what the requests say
 * @param why the sentence the context view shows for it
 */
public record Caching(Kind kind, String why) {

  /** What the requests say for the provider to cache them. */
  public enum Kind {
    MARKS,
    KEYED,
    AUTOMATIC
  }

  /** OpenAI's own host, which takes a cache key. */
  static final String OPENAI = "api.openai.com";

  /** OpenRouter's host, which passes the marks on to the providers that read them. */
  static final String OPENROUTER = "openrouter.ai";

  public Caching {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(why, "why");
  }

  /** How the requests {@code s} describes are cached. */
  public static Caching of(AgentSettings s) {
    return switch (s.provider()) {
      case ANTHROPIC ->
          new Caching(
              Kind.MARKS,
              "The tools, the system prompt and the conversation up to the"
                  + " newest message are marked for Anthropic's prompt cache.");
      case CODEX ->
          new Caching(Kind.AUTOMATIC, "Codex keeps its thread on OpenAI's side, which caches it.");
      case CLAUDE_CODE ->
          new Caching(Kind.AUTOMATIC, "Claude Code marks its own requests for the prompt cache.");
      case OPENCODE ->
          new Caching(Kind.AUTOMATIC, "OpenCode marks its own requests for the prompt cache.");
      case OPENAI -> compatible(AgentSettings.host(s.provider(), s.baseUrl()), s.model());
    };
  }

  private static Caching compatible(String host, String model) {
    var id = model.toLowerCase(Locale.ROOT);
    if (host.equals(OPENROUTER) || id.contains("claude") || id.contains("anthropic")) {
      return new Caching(
          Kind.MARKS,
          "The system prompt and the newest message are marked for the prompt cache,"
              + " which "
              + host
              + " passes on to the model's provider.");
    }
    if (host.equals(OPENAI)) {
      return new Caching(
          Kind.KEYED,
          "OpenAI caches a prompt's start by itself; each request carries this"
              + " folder's cache key, so its requests reach the same cache.");
    }
    return new Caching(
        Kind.AUTOMATIC, host + " caches a repeated prompt start by itself, if it caches at all.");
  }

  /**
   * The cache key of the requests made for {@code root}: one per folder, since the system prompt
   * and the tools are the folder's. Its first 16 hex digits of a SHA-256, so the folder's name does
   * not leave the machine.
   */
  public static String key(Path root) {
    try {
      var digest =
          MessageDigest.getInstance("SHA-256")
              .digest(
                  root.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
      return "lotus-" + HexFormat.of().formatHex(digest, 0, 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
