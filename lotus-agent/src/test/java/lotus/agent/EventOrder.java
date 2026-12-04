package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The order every backend's events keep within one request, as the session model relies on it: what
 * {@link #violations} finds wrong, empty for a well-ordered run. A run is what {@code run} and the {@code answer}s
 * after it reported, in order. Events inside {@link AgentEvent.Within} belong to a sub-agent's own conversation: their
 * order is the sub-agent's, and a sub-agent's end is a {@link AgentEvent.SubAgent} state, not a {@code Finished}; only
 * its questions to the user are checked, as they pause the whole run.
 *
 * <ul>
 * <li>the run ends with exactly one {@link AgentEvent.Finished}, its last event, unless it is still paused: then its
 * last event is an {@link AgentEvent.Approval} and there is no {@code Finished};</li>
 * <li>nothing comes after {@code Finished};</li>
 * <li>each {@link AgentEvent.ToolCall} id is called once and gets exactly one {@link AgentEvent.ToolResult} before
 * {@code Finished}; no result comes without its call before it;</li>
 * <li>an {@code Approval} names only calls made and not yet answered; they stay open until the answer's results.</li>
 * <li>a sub-agent's {@code Approval} (inside {@code Within}) names only calls that sub-agent made and has no result
 * for; a run paused on it ends with it, as one paused on its own.</li>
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
        var subCalls = new java.util.HashMap<String, Set<String>>();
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
                case AgentEvent.Within w -> {
                    var inner = innermost(w);
                    var open2 = subCalls.computeIfAbsent(inner.getKey(), k -> new LinkedHashSet<>());
                    switch (inner.getValue()) {
                        case AgentEvent.ToolCall c -> open2.add(c.call());
                        case AgentEvent.ToolResult r -> open2.remove(r.call());
                        case AgentEvent.Approval a -> {
                            for (var call : a.calls()) {
                                if (!open2.contains(call)) {
                                    out.add(i + ": sub-agent " + inner.getKey() + " asks about " + call
                                            + ", not an open call of its own");
                                }
                            }
                        }
                        default -> {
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
        boolean paused = !run.isEmpty() && (run.getLast() instanceof AgentEvent.Approval
                || run.getLast() instanceof AgentEvent.Within w && innermost(w).getValue() instanceof AgentEvent.Approval);
        if (finished < 0 && !paused) {
            out.add("the run ended with no Finished");
        }
        return out;
    }

    /** The sub-agent a {@code Within} reaches at its depth, and its event there. */
    private static java.util.Map.Entry<String, AgentEvent> innermost(AgentEvent.Within w) {
        var agent = w.agent();
        AgentEvent e = w.event();
        while (e instanceof AgentEvent.Within(var a, var inner)) {
            agent = a;
            e = inner;
        }
        return java.util.Map.entry(agent, e);
    }
}
