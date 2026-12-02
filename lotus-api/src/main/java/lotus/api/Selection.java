package lotus.api;

import java.util.Objects;

/**
 * A request from the program for an editor to select {@code range} and scroll it into view, as find and
 * "go to line" do. The editor applies it once per {@code token}: pass a new token (a counter) to ask again,
 * the same one to leave the user's own selection alone. Value type.
 *
 * @param range what to select
 * @param token tells requests apart
 */
public record Selection(TextRange range, Object token) {
    public Selection {
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(token, "token");
    }
}
