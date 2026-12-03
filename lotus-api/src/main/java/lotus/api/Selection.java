package lotus.api;

import java.util.Objects;
import java.util.Optional;

/**
 * A request from the program for an editor to select {@code range} and scroll it into view, as find and
 * "go to line" do. The editor applies it once per {@code token}: pass a new token (a counter) to ask again,
 * the same one to leave the user's own selection alone. With a {@code view} it puts the editor as it was left
 * instead: the folds closed, the line at the top, the selection where it was and not centred. Value type.
 *
 * @param range     what to select
 * @param token     tells requests apart
 * @param backwards the caret is at the range's start and the anchor at its end
 * @param view      the folds and scroll to restore, when this puts an editor back as it was
 */
public record Selection(TextRange range, Object token, boolean backwards, Optional<Viewport> view) {
    public Selection {
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(view, "view");
    }

    /** Select {@code range} and scroll it into view. */
    public Selection(TextRange range, Object token) {
        this(range, token, false, Optional.empty());
    }
}
