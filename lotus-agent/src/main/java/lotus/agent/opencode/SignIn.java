package lotus.agent.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Signing in to an OpenCode account in the browser, as {@code opencode serve} runs it (ADR 0083): an attempt gives an
 * address to open and what to enter there, OpenCode's server finishes the sign-in itself, and its status is asked until
 * it ends. The account's credentials stay in OpenCode; what Lotuspad sees of them is their labels. Values and pure
 * readers of the server's answers.
 */
public final class SignIn {

    private SignIn() {
    }

    /** The integration of the OpenCode Console account (OpenCode Zen), and its browser method. */
    public static final String INTEGRATION = "opencode", METHOD = "device";

    /**
     * A sign-in under way.
     *
     * @param id           the attempt's id, which its status and cancel name
     * @param url          the page to open
     * @param instructions what to do there, such as {@code Enter code: ABCD-EFGH}
     */
    public record Attempt(String id, String url, String instructions) {
        public Attempt {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(instructions, "instructions");
        }
    }

    /** Where an attempt is. */
    public enum Status {
        /** Waiting for the user in the browser. */
        PENDING,
        /** Signed in. */
        COMPLETE,
        /** It failed, or was cancelled. */
        FAILED,
        /** Its time ran out. */
        EXPIRED;

        /** Whether the attempt is over. */
        public boolean ended() {
            return this != PENDING;
        }
    }

    /** The attempt in {@code POST …/connect/oauth}'s answer ({@code data}), if it has one. */
    public static Optional<Attempt> attempt(JsonNode answer) {
        var d = answer.path("data");
        var id = d.path("attemptID").asText("");
        var url = d.path("url").asText("");
        if (id.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://"))) {
            return Optional.empty();
        }
        return Optional.of(new Attempt(id, url, d.path("instructions").asText("")));
    }

    /** The status in {@code GET …/connect/oauth/{attempt}}'s answer; one it does not know is a failure. */
    public static Status status(JsonNode answer) {
        return switch (answer.path("data").path("status").asText("")) {
            case "pending" -> Status.PENDING;
            case "complete" -> Status.COMPLETE;
            case "expired" -> Status.EXPIRED;
            default -> Status.FAILED;
        };
    }

    /** The labels of the accounts {@code integration} holds, in {@code GET /api/integration}'s answer. */
    public static List<String> accounts(JsonNode answer, String integration) {
        var out = new java.util.ArrayList<String>();
        for (var i : answer.path("data")) {
            if (integration.equals(i.path("id").asText())) {
                for (var c : i.path("connections")) {
                    var label = c.path("label").asText("");
                    out.add(label.isEmpty() ? c.path("id").asText("account") : label);
                }
            }
        }
        return List.copyOf(out);
    }

    /** What Settings says of the accounts held: {@code Signed in (Personal)}, or {@code Not signed in}. */
    public static String account(List<String> labels) {
        return labels.isEmpty() ? "Not signed in" : "Signed in (" + String.join(", ", labels) + ")";
    }
}
