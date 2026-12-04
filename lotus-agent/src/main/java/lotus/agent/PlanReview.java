package lotus.agent;

import java.util.List;
import java.util.Optional;

/**
 * Whether the agent's plan was kept up to date: the steps a plan leaves open, the reminder the agent gets when it
 * answers with steps still open, and which plan of a session to show and whether it belongs to the request being
 * worked on. Pure functions over values.
 *
 * <p>Laws ({@code PlanReviewLawsTest}): a reminder comes exactly when a step is not done, and it names every open
 * step and no finished one; {@link #latest} is the newest plan, current exactly when no request came after it.
 */
public final class PlanReview {

    private PlanReview() {
    }

    /** The steps of {@code plan} that are not done, in order. */
    public static List<Todo> open(List<Todo> plan) {
        return plan.stream().filter(t -> t.state() != Todo.State.DONE).toList();
    }

    /**
     * What the agent is told when it answers while {@code plan} has steps not done: the open steps, and to send the
     * full plan again with the finished ones marked, or keep them open and say why. Empty when every step is done or
     * there is no plan.
     */
    public static Optional<String> reminder(List<Todo> plan) {
        var open = open(plan);
        if (open.isEmpty()) {
            return Optional.empty();
        }
        var steps = new StringBuilder();
        for (var t : open) {
            steps.append("\n- ").append(t.text());
        }
        return Optional.of("Your plan for this request still has " + open.size()
                + (open.size() == 1 ? " step" : " steps") + " not marked done:" + steps
                + "\nReview each step against what you did. Call todo_write with the full updated plan: mark the"
                + " finished steps [x] and keep unfinished ones open. If a step stays open, say why in one sentence."
                + " Do not repeat your answer.");
    }

    /**
     * A plan as a session shows it: its steps, and whether it was made for the newest request ({@code current}) or
     * for an earlier one.
     *
     * @param todos   the plan's steps
     * @param current whether no request came after it
     */
    public record Latest(List<Todo> todos, boolean current) {
        public Latest {
            todos = List.copyOf(todos);
        }
    }

    /** The newest plan in {@code items}, if any, and whether the newest request made it. */
    public static Optional<Latest> latest(List<Session.Item> items) {
        boolean current = true;
        for (int i = items.size() - 1; i >= 0; i--) {
            switch (items.get(i)) {
                case Session.Plan(var todos) -> {
                    return Optional.of(new Latest(todos, current));
                }
                case Session.User _ -> current = false;
                default -> {
                }
            }
        }
        return Optional.empty();
    }
}
