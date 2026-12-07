package lotus.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The questions an agent asks the user to choose answers to, as Claude Code's {@code AskUserQuestion} tool gives
 * them, and the answers the user picks. Value type, pure: reading never throws.
 *
 * <pre>{@code
 * input    {"questions":[{"question":"Which?","header":"Pick","options":[{"label":"A","description":"..."}],
 *            "multiSelect":false}]}
 * answered the input as it came, plus "answers":{"Which?":"A"}   (several labels joined by ", ")
 * }</pre>
 *
 * Laws ({@code QuestionsLawsTest}): {@code parse(render(q))} is {@code q}; {@link #answered} keeps the questions as
 * they came and carries an answer for every question, each {@link #answer} of its pick; toggling an option of a
 * multiple choice twice gives the pick back; a single choice holds at most one option; input that is not a list of
 * questions reads as none.
 *
 * @param questions what is asked, at least one, each question's text its own
 */
public record Questions(List<Question> questions) {

    /** Claude Code's name for the tool that asks. */
    public static final String TOOL = "AskUserQuestion";

    /** What the agent is told when the user dismisses its questions, and what the dismissed call gives back. */
    public static final String SKIPPED = "The user dismissed the questions without answering. Go on without their"
            + " answers, or ask in your reply.";

    private static final ObjectMapper JSON = new ObjectMapper();

    public Questions {
        questions = List.copyOf(questions);
    }

    /** One answer to choose: its short label and what choosing it means. */
    public record Option(String label, String description) {
        public Option {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * One question.
     *
     * @param header  its short tag
     * @param text    the question
     * @param options the answers offered; the index past the last is the user's own words ({@link #other})
     * @param multi   whether several options may be chosen
     */
    public record Question(String header, String text, List<Option> options, boolean multi) {
        public Question {
            Objects.requireNonNull(header, "header");
            Objects.requireNonNull(text, "text");
            options = List.copyOf(options);
        }

        /** The index that stands for the user's own words. */
        public int other() {
            return options.size();
        }
    }

    /**
     * What the user chose for one question.
     *
     * @param chosen the indices of the options chosen, {@link Question#other} for the user's own words
     * @param other  the user's own words
     */
    public record Pick(Set<Integer> chosen, String other) {

        /** Nothing chosen. */
        public static final Pick NONE = new Pick(Set.of(), "");

        public Pick {
            chosen = Set.copyOf(chosen);
            Objects.requireNonNull(other, "other");
        }

        /** Option {@code i} chosen: alone in a single choice, flipped in a multiple one. */
        public Pick toggle(int i, boolean multi) {
            if (!multi) {
                return new Pick(Set.of(i), other);
            }
            var set = new HashSet<>(chosen);
            if (!set.remove(i)) {
                set.add(i);
            }
            return new Pick(set, other);
        }

        /** The user's own words for {@code q} are {@code text}, chosen while they say something. */
        public Pick typed(String text, Question q) {
            var set = new HashSet<>(chosen);
            if (text.isBlank()) {
                set.remove(q.other());
            } else {
                if (!q.multi()) {
                    set.clear();
                }
                set.add(q.other());
            }
            return new Pick(set, text);
        }
    }

    /** The questions in {@code input}, a tool call's input; empty when it is not a list of questions. */
    public static Optional<Questions> parse(String input) {
        JsonNode root;
        try {
            root = JSON.readTree(input);
        } catch (JsonProcessingException | RuntimeException e) {
            return Optional.empty();
        }
        if (root == null || !root.path("questions").isArray() || root.path("questions").isEmpty()) {
            return Optional.empty();
        }
        var out = new ArrayList<Question>();
        var texts = new HashSet<String>();
        for (var q : root.path("questions")) {
            var text = q.path("question");
            if (!text.isTextual() || text.asText().isBlank() || !texts.add(text.asText())
                    || !(q.path("options").isArray() || q.path("options").isMissingNode())) {
                return Optional.empty();
            }
            var options = new ArrayList<Option>();
            for (var o : q.path("options")) {
                var label = o.path("label");
                if (!label.isTextual() || label.asText().isBlank()) {
                    return Optional.empty();
                }
                options.add(new Option(label.asText(), o.path("description").asText("")));
            }
            out.add(new Question(q.path("header").asText(""), text.asText(), options,
                    q.path("multiSelect").asBoolean(false)));
        }
        return Optional.of(new Questions(out));
    }

    /** The questions as a tool call's input; {@link #parse} reads it back. */
    public String render() {
        return tree().toString();
    }

    private ObjectNode tree() {
        var root = JSON.createObjectNode();
        var list = root.putArray("questions");
        for (var q : questions) {
            var o = list.addObject().put("question", q.text()).put("header", q.header());
            var options = o.putArray("options");
            q.options().forEach(x -> options.addObject().put("label", x.label()).put("description", x.description()));
            o.put("multiSelect", q.multi());
        }
        return root;
    }

    /**
     * What {@code p} answers to {@code q}: the chosen labels in the options' order, then the user's own words when
     * chosen and not blank, joined by {@code ", "}; empty when nothing is.
     */
    public static String answer(Question q, Pick p) {
        var parts = new ArrayList<String>();
        for (int i : new TreeSet<>(p.chosen())) {
            if (i >= 0 && i < q.options().size()) {
                parts.add(q.options().get(i).label());
            } else if (i == q.other() && !p.other().isBlank()) {
                parts.add(p.other().strip());
            }
        }
        return String.join(", ", parts);
    }

    /** Whether {@code picks} answer every question. */
    public boolean complete(List<Pick> picks) {
        for (int i = 0; i < questions.size(); i++) {
            if (answer(questions.get(i), pick(picks, i)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** The pick for question {@code i}, {@link Pick#NONE} when there is none. */
    public static Pick pick(List<Pick> picks, int i) {
        return i < picks.size() ? picks.get(i) : Pick.NONE;
    }

    /**
     * {@code input} (the call's input as it came) with {@code "answers"}: each question's text to its
     * {@link #answer}. Input that is not an object is replaced by {@link #render}.
     */
    public String answered(String input, List<Pick> picks) {
        ObjectNode root;
        try {
            var n = JSON.readTree(input);
            root = n != null && n.isObject() ? (ObjectNode) n : tree();
        } catch (JsonProcessingException | RuntimeException e) {
            root = tree();
        }
        var answers = root.putObject("answers");
        for (int i = 0; i < questions.size(); i++) {
            answers.put(questions.get(i).text(), answer(questions.get(i), pick(picks, i)));
        }
        return root.toString();
    }

    /**
     * {@code input}, the call's input as asked, with the answers {@code given} carries for its questions: what to run
     * the call with once the user answered. Empty when {@code input} holds no questions or {@code given} leaves one of
     * them unanswered; answers to questions not asked are dropped, and nothing else of {@code given} is read.
     */
    public static Optional<String> answering(String input, String given) {
        var asked = parse(input);
        if (asked.isEmpty()) {
            return Optional.empty();
        }
        var answers = answers(given);
        ObjectNode root;
        try {
            root = (ObjectNode) JSON.readTree(input);
        } catch (JsonProcessingException | RuntimeException e) {
            return Optional.empty();
        }
        var out = root.putObject("answers");
        for (var q : asked.get().questions()) {
            var answer = answers.getOrDefault(q.text(), "");
            if (answer.isBlank()) {
                return Optional.empty();
            }
            out.put(q.text(), answer);
        }
        return Optional.of(root.toString());
    }

    /** The answers {@code input} carries ({@link #answered}), by question; empty when it carries none. */
    public static Map<String, String> answers(String input) {
        try {
            var n = JSON.readTree(input);
            if (n == null || !n.path("answers").isObject()) {
                return Map.of();
            }
            var out = new LinkedHashMap<String, String>();
            n.path("answers").properties().forEach(e -> out.put(e.getKey(), e.getValue().asText("")));
            return out;
        } catch (JsonProcessingException | RuntimeException e) {
            return Map.of();
        }
    }
}
