package lotus.agent;

import java.util.ArrayList;
import java.util.Objects;

/**
 * The conversation so far, as text for a model that no longer remembers it: after Lotuspad restarted and the
 * session was reopened, or after a rewind. The next request goes out with it in front, so any backend (AgentScope
 * or Codex) picks the conversation up again. Pure.
 *
 * <p>Laws ({@code ReplayLawsTest}): with nothing said before, the message is the request itself; otherwise it
 * ends with the request, and the replayed part is never longer than the limit (the oldest lines go first).
 */
public final class Replay {

    private Replay() {
    }

    /** How many characters of earlier conversation a replay holds at most. */
    public static final int LIMIT = 40_000;

    /** What a replay starts with. */
    public static final String HEAD = """
            This conversation started earlier and your memory of it was lost (Lotuspad restarted, or the user \
            went back to an earlier point). Here is what was said and done so far, oldest first. Files may have \
            changed since: read them again before relying on this.
            """;
    static final String CUT = "[earlier lines left out]";
    static final String NEXT = "The user's new request:";

    /** The message to send for {@code request} in {@code earlier}, which the model does not remember. */
    public static String message(Session earlier, String request) {
        return message(earlier, request, LIMIT);
    }

    /** {@link #message(Session, String)} with at most {@code limit} characters of earlier conversation. */
    public static String message(Session earlier, String request, int limit) {
        Objects.requireNonNull(earlier, "earlier");
        Objects.requireNonNull(request, "request");
        var conversation = conversation(earlier, limit);
        return conversation.isEmpty() ? request : HEAD + "\n" + conversation + "\n\n" + NEXT + "\n" + request;
    }

    /**
     * The conversation of {@code s} from its last summary on, between {@code <conversation>} tags, its newest
     * lines that fit in {@code limit} characters; {@code ""} when nothing was said.
     */
    static String conversation(Session s, int limit) {
        var lines = new ArrayList<String>();
        for (var item : sinceSummary(s)) {
            switch (item) {
                case Session.Summary(var text) -> lines.add("Summary of the conversation before: " + text.strip());
                case Session.User(var text) -> lines.add("User: " + text.strip());
                case Session.Steer(var _, var text, var delivered) -> {
                    if (delivered) {
                        lines.add("User, while the agent worked: " + text.strip());
                    }
                }
                case Session.Reply(var b, var text) -> {
                    if (!text.isBlank()) {
                        lines.add("Agent: " + text.strip());
                    }
                }
                case Session.Tool t -> lines.add("Tool " + t.name() + (t.path().isEmpty() ? "" : " " + t.path()) + ": "
                        + t.state().name().toLowerCase(java.util.Locale.ROOT));
                case Session.Notice(var text, var error) -> lines.add((error ? "Error: " : "Note: ") + text.strip());
                case Session.Plan(var todos) -> lines.add("Plan:\n" + Todo.render(todos).strip());
                case Session.SubAgent a -> {
                    var answer = a.session().items().reversed().stream()
                            .filter(x -> x instanceof Session.Reply r && !r.text().isBlank())
                            .map(x -> ((Session.Reply) x).text().strip()).findFirst();
                    lines.add("Subagent " + a.label() + " (" + a.state().name().toLowerCase(java.util.Locale.ROOT) + "): "
                            + a.task().strip() + answer.map(x -> "\nIts answer: " + x).orElse(""));
                }
                case Session.Thought _, Session.Checkpoint _ -> {
                    // reasoning and checkpoints are not part of what was said
                }
            }
        }
        if (lines.isEmpty()) {
            return "";
        }
        // the newest lines that fit
        var kept = new ArrayList<String>();
        int size = 0;
        for (int i = lines.size() - 1; i >= 0; i--) {
            var line = lines.get(i);
            if (size + line.length() + 1 > limit) {
                if (kept.isEmpty() && limit > CUT.length() + 2) { // one long line: its end
                    kept.add(line.substring(line.length() - (limit - CUT.length() - 2)));
                }
                kept.add(CUT);
                break;
            }
            kept.add(line);
            size += line.length() + 1;
        }
        java.util.Collections.reverse(kept);
        return "<conversation>\n" + String.join("\n", kept) + "\n</conversation>";
    }

    /** The items from the last summary on: what came before it is in the summary. */
    static java.util.List<Session.Item> sinceSummary(Session s) {
        var items = s.items();
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i) instanceof Session.Summary) {
                return items.subList(i, items.size());
            }
        }
        return items;
    }

    /** The longest conversation a summary is asked of, in characters. */
    public static final int SUMMARY_LIMIT = 120_000;

    /**
     * What the model is asked to compact {@code s} with: the conversation (from its last summary on) and how to
     * sum it up.
     */
    public static String summaryRequest(Session s) {
        var conversation = conversation(s, SUMMARY_LIMIT);
        return """
                Sum up the conversation below so that you can carry on the work from your summary alone: the                 user's goals and wishes, decisions taken and why, files read and changed and what changed,                 commands run and their results, what is done, what is left, and open questions. Keep names, paths                 and numbers exact. Write plain text, under 800 words. Do not call tools.

                """ + conversation;
    }

    /** The replayed conversation's characters in {@code message}, for the law; 0 for a plain request. */
    static int replayed(String message) {
        int a = message.indexOf("<conversation>\n");
        int b = message.lastIndexOf("\n</conversation>");
        return a < 0 || b < 0 ? 0 : b - a - "<conversation>\n".length();
    }
}
