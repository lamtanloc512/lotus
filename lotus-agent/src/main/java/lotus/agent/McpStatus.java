package lotus.agent;

import java.util.List;
import java.util.Objects;

/**
 * How a backend says one of its MCP servers stands (ADR 0104): connected, still connecting, waiting
 * for the user to sign in, failed or switched off. Only what the backend reported. Value.
 *
 * @param server the server's name as the backend names it ({@code linear}, {@code
 *     plugin:figma:figma})
 * @param state how it stands
 * @param error why it failed, as the backend said it; {@code ""} when it did not
 */
public record McpStatus(String server, State state, String error) {

  public McpStatus {
    Objects.requireNonNull(server, "server");
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(error, "error");
  }

  /** How a server stands. */
  public enum State {
    /** Its tools are there. */
    CONNECTED("connected"),
    /** It is still being reached. */
    PENDING("pending"),
    /** It wants the user to sign in, in a browser, before it gives its tools. */
    NEEDS_AUTH("needs-auth"),
    /** It could not be reached. */
    FAILED("failed"),
    /** It is switched off. */
    DISABLED("disabled"),
    /** A state this Lotuspad does not know. */
    OTHER("");

    private final String wire;

    State(String wire) {
      this.wire = wire;
    }

    /** The word the backend uses; {@code ""} for {@link #OTHER}. */
    public String wire() {
      return wire;
    }

    /** The state {@code word} names; {@link #OTHER} for a word this Lotuspad does not know. */
    public static State of(String word) {
      for (var s : values()) {
        if (s != OTHER && s.wire.equals(word)) {
          return s;
        }
      }
      return OTHER;
    }
  }

  /**
   * {@code servers} with {@code now} in place of the entry for its server, the rest and the order
   * kept; {@code servers} as it is when none names it.
   */
  public static List<McpStatus> stands(List<McpStatus> servers, McpStatus now) {
    return servers.stream().map(s -> s.server().equals(now.server()) ? now : s).toList();
  }

  /** Whether the server waits for the user to sign in. */
  public boolean needsSignIn() {
    return state == State.NEEDS_AUTH;
  }
}
