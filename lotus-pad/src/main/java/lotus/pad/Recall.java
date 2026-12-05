package lotus.pad;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;

/**
 * Going back through the requests sent in a session with the arrow keys, as a shell goes through its history: Up on
 * an empty composer brings the newest request back, Up again the one before it, Down the next one, and Down past the
 * newest an empty composer again. The draft itself says where it is: a draft that is one of the requests sits at that
 * request, so nothing else is kept, and typing in it leaves the history. Pure.
 *
 * <p>Laws ({@code RecallLawsTest}): the keys act only on an empty draft or on a request of the history; Up then Down
 * gives back where it started, except at the oldest request, where Up stays; Down from the newest empties the draft.
 */
final class Recall {

    private Recall() {
    }

    /** The requests of {@code s} that Up goes through, oldest first: each text once, at its latest place. */
    static List<String> history(Session s) {
        var out = new LinkedHashSet<String>();
        for (var item : s.items()) {
            if (item instanceof Session.User(var text) && !text.isBlank()) {
                out.remove(text);
                out.add(text);
            }
        }
        return List.copyOf(out);
    }

    /** Whether the arrow keys go through {@code history} from {@code draft}: it is empty, or one of them. */
    static boolean browsing(List<String> history, String draft) {
        return !history.isEmpty() && (draft.isEmpty() || history.contains(draft));
    }

    /** What Up makes of {@code draft}: the request before it, the newest from an empty draft; empty when it does not act. */
    static Optional<String> older(List<String> history, String draft) {
        if (!browsing(history, draft)) {
            return Optional.empty();
        }
        int at = draft.isEmpty() ? history.size() : history.indexOf(draft);
        return Optional.of(history.get(Math.max(0, at - 1)));
    }

    /** What Down makes of {@code draft}: the request after it, or an empty draft after the newest; empty when it does not act. */
    static Optional<String> newer(List<String> history, String draft) {
        if (draft.isEmpty() || !browsing(history, draft)) {
            return Optional.empty();
        }
        int at = history.indexOf(draft);
        return Optional.of(at + 1 < history.size() ? history.get(at + 1) : "");
    }
}
