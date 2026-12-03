package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One conversation with the coding agent, as data: what was said and done ({@link #items}), the files it
 * changed (each with its text before the session first touched it and its text now), whether it is
 * running or waiting for the user, and how much it may do alone. Value type; {@link #apply} folds the
 * agent's events into it, purely.
 *
 * <p>Laws ({@code SessionLawsTest}): text arrives in any chunking with the same result; a file changed
 * twice shows one change from the first text to the last, and none when it is back where it started; a
 * call the user is asked about is waiting until answered.
 *
 * @param id      stable id, also the agent library's session id
 * @param title   what the list shows: the start of the first request
 * @param items   the transcript, oldest first
 * @param phase   idle, running, or paused for approval
 * @param reply   the paused reply to answer, when {@code phase} is {@link Phase#ASKING} ({@code ""} if not)
 * @param changes files changed in this session, by path, in the order first changed
 * @param mode    what the agent may do without asking
 * @param usage   how much of the model's context the last call used, and the tokens written so far
 */
public record Session(String id, String title, List<Item> items, Phase phase, String reply,
                      Map<String, FileChange> changes, Mode mode, Usage usage) {

    /**
     * Token counts.
     *
     * @param context the tokens in the model's window after its last call, as its backend counts them: the
     *                conversation so far, with the system prompt and the tools ({@code 0}: none counted yet)
     * @param cached  the part of {@code context} the provider served from its cache
     * @param output  the tokens the model wrote in this session
     * @param window  the size of the model's window as the backend last reported it ({@code 0}: never reported)
     */
    public record Usage(int context, int cached, int output, int window) {
        /** Nothing used yet. */
        public static final Usage NONE = new Usage(0, 0, 0, 0);

        public Usage {
            context = Math.max(0, context);
            cached = Math.clamp(cached, 0, context);
            output = Math.max(0, output);
            window = Math.max(0, window);
        }

        /**
         * This usage after {@code call}: its count replaces the last one unless it measured none, what it wrote
         * adds to {@code output}, and a window it reports replaces the one known.
         */
        public Usage after(AgentEvent.Usage call) {
            boolean counted = call.context() > 0;
            return new Usage(counted ? call.context() : context, counted ? call.cached() : cached,
                    (int) Math.min(Integer.MAX_VALUE, (long) output + call.output()),
                    call.window() > 0 ? call.window() : window);
        }
    }

    public Session {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        items = List.copyOf(items);
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(reply, "reply");
        changes = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(changes));
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(usage, "usage");
    }

    /** Where the session is. */
    public enum Phase {
        /** Waiting for the user's next request. */
        IDLE,
        /** The agent is working. */
        RUNNING,
        /** The agent waits for the user to allow or deny tool calls. */
        ASKING
    }

    /** What the agent may do on its own. */
    public enum Mode {
        /** Read and search freely; ask before editing files or running commands. */
        ASK,
        /** Edit files in the folder freely; ask before running commands. */
        ACCEPT_EDITS,
        /** Read only: plan, change nothing. */
        PLAN,
        /** Everything, without asking. */
        AUTO
    }

    /** A line of the transcript. */
    public sealed interface Item {
    }

    /** What the user asked. */
    public record User(String text) implements Item {
    }

    /** The agent's answer text, as streamed so far. */
    public record Reply(String block, String text) implements Item {
    }

    /** The model's reasoning, as streamed so far. */
    public record Thought(String block, String text) implements Item {
    }

    /**
     * A tool call: what it was, its state, and its output once done.
     *
     * @param path the file it concerns, relative to the folder, or {@code ""}
     */
    public record Tool(String call, String name, String input, String path, ToolState state, String output)
            implements Item {

        Tool with(ToolState s, String out) {
            return new Tool(call, name, input, path, s, out);
        }
    }

    /** Where a tool call is. */
    public enum ToolState {
        /** Waiting to run or running. */
        RUNNING,
        /** Waiting for the user's yes or no. */
        ASKING,
        /** Done. */
        DONE,
        /** Ran and failed. */
        FAILED,
        /** Not allowed. */
        DENIED
    }

    /** A line from the harness itself: an error, the run was stopped. */
    public record Notice(String text, boolean error) implements Item {
    }

    /** The agent's plan for the request it follows, as last set: shown as a card, updated in place. */
    public record Plan(List<Todo> todos) implements Item {
        public Plan {
            todos = List.copyOf(todos);
        }
    }

    /**
     * The conversation before this point, summed up by the model when the session was compacted: the model
     * remembers only this and what follows ({@link Replay} starts here).
     */
    public record Summary(String text) implements Item {
        public Summary {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * A checkpoint, not shown: {@code path}'s text before the request it follows first changed it ({@code ""}
     * when the file did not exist). One per file per request, so a request's edits can be undone
     * ({@link #rewind}).
     */
    public record Checkpoint(String path, String before) implements Item {
        public Checkpoint {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(before, "before");
        }
    }

    /** A new, empty session. */
    public static Session start(String id, Mode mode) {
        return new Session(id, "New session", List.of(), Phase.IDLE, "", Map.of(), mode, Usage.NONE);
    }

    /** This session with the user's {@code request} added and the agent running. */
    public Session ask(String request) {
        var list = new ArrayList<>(items);
        list.add(new User(request));
        var name = items.stream().anyMatch(i -> i instanceof User) ? title : titleOf(request);
        return new Session(id, name, list, Phase.RUNNING, "", changes, mode, usage);
    }

    /** This session in {@code m}. */
    public Session mode(Mode m) {
        return new Session(id, title, items, phase, reply, changes, m, usage);
    }

    /** The user answered the approval: the asked calls run again (or are marked denied by their results). */
    public Session answered() {
        var list = new ArrayList<Item>(items.size());
        for (var item : items) {
            list.add(item instanceof Tool t && t.state() == ToolState.ASKING ? t.with(ToolState.RUNNING, t.output()) : item);
        }
        return new Session(id, title, list, Phase.RUNNING, "", changes, mode, usage);
    }

    /** This session while the model sums it up: busy, so nothing is sent meanwhile. */
    public Session compacting() {
        return new Session(id, title, items, Phase.RUNNING, "", changes, mode, usage);
    }

    /**
     * This session compacted into {@code summary}: idle, with the summary after what came before (the transcript
     * stays for the user), and no context in use until the next call says how much.
     */
    public Session compacted(String summary) {
        var list = new ArrayList<>(items);
        list.add(new Summary(summary));
        return new Session(id, title, list, Phase.IDLE, "", changes, mode, new Usage(0, 0, usage.output(), usage.window()));
    }

    /** The calls waiting for the user's answer. */
    public List<Tool> asking() {
        return items.stream().filter(i -> i instanceof Tool t && t.state() == ToolState.ASKING).map(i -> (Tool) i)
                .toList();
    }

    /** What a session that was working when its app closed says, once it is read back. */
    public static final String INTERRUPTED = "Lotuspad closed while the agent was working. The run did not finish.";

    /**
     * This session as it is once the app that ran it is gone: a session that was working or waiting for an answer
     * ends with an error notice, its open calls marked failed, and is idle; an idle one is returned as it is.
     */
    public Session interrupted() {
        return phase == Phase.IDLE ? this : apply(this, new AgentEvent.Finished(INTERRUPTED, false));
    }

    /** Whether the agent is working or waiting for an answer. */
    public boolean busy() {
        return phase != Phase.IDLE;
    }

    private static String titleOf(String request) {
        var line = request.strip().lines().findFirst().orElse("").strip();
        return line.isEmpty() ? "New session" : line.length() > 60 ? line.substring(0, 59) + "…" : line;
    }

    /** {@code s} after {@code event}. Pure. */
    public static Session apply(Session s, AgentEvent event) {
        Objects.requireNonNull(s, "s");
        Objects.requireNonNull(event, "event");
        var items = new ArrayList<>(s.items());
        var phase = s.phase();
        var reply = s.reply();
        var changes = new LinkedHashMap<>(s.changes());
        var usage = s.usage();
        switch (event) {
            case AgentEvent.Text(var block, var delta) -> {
                int at = lastIndex(items, i -> i instanceof Reply r && r.block().equals(block));
                if (at >= 0 && at == items.size() - 1) {
                    var r = (Reply) items.get(at);
                    items.set(at, new Reply(block, r.text() + delta));
                } else if (!delta.isEmpty()) {
                    items.add(new Reply(block, delta));
                }
            }
            case AgentEvent.Thinking(var block, var delta) -> {
                int at = lastIndex(items, i -> i instanceof Thought r && r.block().equals(block));
                if (at >= 0 && at == items.size() - 1) {
                    var r = (Thought) items.get(at);
                    items.set(at, new Thought(block, r.text() + delta));
                } else if (!delta.isEmpty()) {
                    items.add(new Thought(block, delta));
                }
            }
            case AgentEvent.ToolCall(var call, var name, var input, var path) -> {
                int at = lastIndex(items, i -> i instanceof Tool t && t.call().equals(call));
                var tool = new Tool(call, name, input, path, ToolState.RUNNING, "");
                if (at >= 0) {
                    items.set(at, tool);
                } else {
                    items.add(tool);
                }
            }
            case AgentEvent.ToolResult(var call, var output, var outcome) -> {
                int at = lastIndex(items, i -> i instanceof Tool t && t.call().equals(call));
                var state = switch (outcome) {
                    case DONE -> ToolState.DONE;
                    case FAILED -> ToolState.FAILED;
                    case DENIED -> ToolState.DENIED;
                };
                if (at >= 0) {
                    items.set(at, ((Tool) items.get(at)).with(state, output));
                }
            }
            case AgentEvent.Approval(var id, var calls) -> {
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i) instanceof Tool t && calls.contains(t.call())) {
                        items.set(i, t.with(ToolState.ASKING, t.output()));
                    }
                }
                phase = Phase.ASKING;
                reply = id;
            }
            case AgentEvent.Usage call -> usage = usage.after(call);
            case AgentEvent.Note(var text) -> items.add(new Notice(text, false));
            case AgentEvent.Todos(var todos) -> {
                int at = -1; // this request's plan, if it has one already
                for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof User); i--) {
                    if (items.get(i) instanceof Plan) {
                        at = i;
                        break;
                    }
                }
                if (at >= 0) {
                    items.set(at, new Plan(todos));
                } else {
                    items.add(new Plan(todos));
                }
            }
            case AgentEvent.FileChanged(var path, var before, var after) -> {
                boolean kept = false;
                for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof User); i--) {
                    kept |= items.get(i) instanceof Checkpoint c && c.path().equals(path);
                }
                if (!kept) {
                    items.add(new Checkpoint(path, before));
                }
                var first = changes.containsKey(path) ? changes.get(path).before() : before;
                if (first.equals(after)) {
                    changes.remove(path); // back where it started: nothing to review
                } else {
                    var seen = changes.containsKey(path) ? changes.get(path).accepted() : first;
                    changes.put(path, new FileChange(path, first, after, seen));
                }
            }
            case AgentEvent.Finished(var error, var stopped) -> {
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i) instanceof Tool t && (t.state() == ToolState.RUNNING || t.state() == ToolState.ASKING)) {
                        items.set(i, t.with(stopped ? ToolState.DENIED : ToolState.FAILED,
                                stopped ? "Stopped" : t.output()));
                    }
                }
                if (stopped) {
                    items.add(new Notice("Stopped", false));
                } else if (!error.isEmpty()) {
                    items.add(new Notice(error, true));
                }
                phase = Phase.IDLE;
                reply = "";
            }
        }
        return new Session(s.id(), s.title(), items, phase, reply, changes, s.mode(), usage);
    }

    /**
     * A file to put back when a session is rewound.
     *
     * @param path   relative to the folder
     * @param agent  the text the agent last left it with ({@code ""}: it deleted it, or never made it)
     * @param before the text before the request rewound to ({@code ""}: it did not exist then)
     */
    public record Restore(String path, String agent, String before) {
        public Restore {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(agent, "agent");
            Objects.requireNonNull(before, "before");
        }
    }

    /**
     * What rewinding to a request does.
     *
     * @param session the session as it was before the request: its transcript up to it, idle, and its changes as
     *                they were then
     * @param request the request's text, to edit and send again
     * @param files   the files the request and those after it changed, to put back, in the order first changed
     */
    public record Rewind(Session session, String request, List<Restore> files) {
        public Rewind {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(request, "request");
            files = List.copyOf(files);
        }
    }

    /**
     * Rewinding this session to before its request at {@code index} (an index into {@link #items} of a
     * {@link User}): the transcript from that request on goes, and each file changed from then on goes back to
     * its text before it. Pure: what is on disk now is the caller's to compare ({@link Merge}).
     *
     * @throws IllegalArgumentException if {@code index} is not a request
     */
    public Rewind rewind(int index) {
        if (index < 0 || index >= items.size() || !(items.get(index) instanceof User request)) {
            throw new IllegalArgumentException("not a request: " + index);
        }
        var firstEver = new LinkedHashMap<String, String>(); // each file's text before the session touched it
        var target = new LinkedHashMap<String, String>(); // each file's text before the request
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof Checkpoint c) {
                firstEver.putIfAbsent(c.path(), c.before());
                if (i > index) {
                    target.putIfAbsent(c.path(), c.before());
                }
            }
        }
        var files = new ArrayList<Restore>();
        var kept = new LinkedHashMap<>(changes);
        for (var e : target.entrySet()) {
            var path = e.getKey();
            var last = changes.containsKey(path) ? changes.get(path).after() : firstEver.get(path);
            files.add(new Restore(path, last, e.getValue()));
            boolean before = false; // changed before the request too
            for (int i = 0; i < index; i++) {
                before |= items.get(i) instanceof Checkpoint c && c.path().equals(path);
            }
            if (!before || firstEver.get(path).equals(e.getValue())) {
                kept.remove(path);
            } else {
                kept.put(path, new FileChange(path, firstEver.get(path), e.getValue()));
                // what was reviewed of later edits is gone with them: review again from the file's first text
            }
        }
        var earlier = items.subList(0, index);
        var name = earlier.stream().anyMatch(i -> i instanceof User) ? title : "New session";
        var back = new Session(id, name, earlier, Phase.IDLE, "", kept, mode, usage);
        return new Rewind(back, request.text(), files);
    }

    /**
     * This session with the user's review of {@code change}'s file ({@link FileChange#accept},
     * {@link FileChange#reject}); a file rejected back to its first text is no longer changed.
     */
    public Session review(FileChange change) {
        var map = new LinkedHashMap<>(changes);
        if (change.before().equals(change.after())) {
            map.remove(change.path());
        } else {
            map.put(change.path(), change);
        }
        return new Session(id, title, items, phase, reply, map, mode, usage);
    }

    private static int lastIndex(List<Item> items, java.util.function.Predicate<Item> test) {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (test.test(items.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
