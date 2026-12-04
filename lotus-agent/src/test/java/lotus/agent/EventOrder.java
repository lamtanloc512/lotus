package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The order every backend's events keep within one request, as the session model relies on it: what
 * {@link #violations} finds wrong, empty for a well-ordered run. A run is what {@code run} and the {@code answer}s
 * after it reported, in order. Events inside {@link AgentEvent.Within} belong to a sub-agent's own conversation and
 * are not checked here: their order is the sub-agent's, and a sub-agent's end is a {@link AgentEvent.SubAgent} state,
 * not a {@code Finished}.
 *
 * <ul>
 * <li>the run ends with exactly one {@link AgentEvent.Finished}, its last event, unless it is still paused: then its
 * last event is an {@link AgentEvent.Approval} and there is no {@code Finished};</li>
 * <li>nothing comes after {@code Finished};</li>
 * <li>each {@link AgentEvent.ToolCall} id is called once and gets exactly one {@link AgentEvent.ToolResult} before
 * {@code Finished}; no result comes without its call before it;</li>
 * <li>an {@code Approval} names only calls made and not yet answered; they stay open until the answer's results.</li>
 * </ul>
 */
public final class EventOrder {

    private EventOrder() {
    }

    /** What is out of order in {@code run}, one line each; empty when it keeps every law. */
    public static List<String> violations(List<AgentEvent> run) {
        var out = new ArrayList<String>();
        Set<String> called = new LinkedHashSet<>();
        Set<String> open = new LinkedHashSet<>();
        int finished = -1;
        for (int i = 0; i < run.size(); i++) {
            var e = run.get(i);
            if (finished >= 0) {
                out.add(i + ": " + e + " after Finished");
            }
            switch (e) {
                case AgentEvent.ToolCall c -> {
                    if (!called.add(c.call())) {
                        out.add(i + ": call " + c.call() + " made twice");
                    }
                    open.add(c.call());
                }
                case AgentEvent.ToolResult r -> {
                    if (!open.remove(r.call())) {
                        out.add(i + ": result for " + r.call() + (called.contains(r.call()) ? " twice" : " never called"));
                    }
                }
                case AgentEvent.Approval a -> {
                    for (var call : a.calls()) {
                        if (!open.contains(call)) {
                            out.add(i + ": approval asks about " + call + ", not an open call");
                        }
                    }
                }
                case AgentEvent.Finished _ -> {
                    if (finished >= 0) {
                        out.add(i + ": second Finished");
                    } else {
                        finished = i;
                        for (var call : open) {
                            out.add(i + ": Finished with call " + call + " never answered");
                        }
                    }
                }
                default -> {
                }
            }
        }
        boolean paused = !run.isEmpty() && run.getLast() instanceof AgentEvent.Approval;
        if (finished < 0 && !paused) {
            out.add("the run ended with no Finished");
        }
        return out;
    }
}
