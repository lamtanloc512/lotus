package lotus.pad;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lotus.agent.Session;

/**
 * A transcript as the conversation reads it: prose with, between the prose, the steps the agent took folded into
 * one line each ("Ran 4 commands, read README.md"). Pure functions on values; nothing here draws.
 *
 * <p>{@link #parts} cuts a session's items into {@link Part}s, a partition (nothing lost, nothing reordered). A
 * run of tool calls, with the thinking between them, is one {@link Group}; consecutive sub-agents are one
 * {@link Agents}; every other item (a request, a reply, a notice, the plan, a summary, and a call a sub-agent
 * made, which has a card of its own) is a wall that ends the run and stands alone as a {@link One}. What
 * does not show (a checkpoint, the {@code todo_write} call) joins the run that is open, so it moves nothing.
 *
 * <p>Laws ({@code StepsLawsTest}): the parts, flattened, are the items; a group holds no request, reply, notice,
 * plan or summary; adding an item changes only the newest part, which keeps its key (the call id of the group's
 * first tool), so streaming never re-keys or reopens what is above it.
 */
final class Steps {

    private Steps() {
    }

    /** A piece of the transcript, as a view draws it. */
    sealed interface Part {
        /** The index in the session's items of the part's first item. */
        int first();

        /** The part's items, in order. */
        List<Session.Item> items();

        /** The index in the session's items of the part's last item. */
        default int last() {
            return first() + items().size() - 1;
        }
    }

    /** An item that stands alone. */
    record One(int first, Session.Item item) implements Part {
        public One {
            Objects.requireNonNull(item, "item");
        }

        @Override
        public List<Session.Item> items() {
            return List.of(item);
        }
    }

    /** A run of tool calls and the thinking between them; it begins with a call. */
    record Group(int first, List<Session.Item> items) implements Part {
        public Group {
            items = List.copyOf(items);
            if (!(items.getFirst() instanceof Session.Tool t) || role(t) != Role.CALL) {
                throw new IllegalArgumentException("a group begins with a tool call");
            }
        }

        /** The call id of the first tool: what the group is called, whatever is added after it. */
        String key() {
            return ((Session.Tool) items.getFirst()).call();
        }

        /** The calls that show, in order. */
        List<Session.Tool> tools() {
            return items.stream().filter(i -> i instanceof Session.Tool t && role(t) == Role.CALL)
                    .map(i -> (Session.Tool) i).toList();
        }
    }

    /** Sub-agents started one after another, drawn as one card. */
    record Agents(int first, List<Session.Item> items) implements Part {
        public Agents {
            items = List.copyOf(items);
            if (!(items.getFirst() instanceof Session.SubAgent)) {
                throw new IllegalArgumentException("a run of sub-agents begins with one");
            }
        }

        /** The sub-agents, in order. */
        List<Session.SubAgent> agents() {
            return items.stream().filter(i -> i instanceof Session.SubAgent).map(i -> (Session.SubAgent) i).toList();
        }
    }

    /** What an item does to the run that is open. */
    enum Role {
        /** A tool call that shows: it starts or joins a group. */
        CALL,
        /** A sub-agent: it starts or joins a run of sub-agents. */
        AGENT,
        /** The model's thinking: it joins a group, and stands alone otherwise. */
        THOUGHT,
        /** Kept but never drawn: it joins any run, and stands alone otherwise. */
        SILENT,
        /** Ends the run and stands alone. */
        WALL
    }

    /** What {@code item} does to the run that is open. */
    static Role role(Session.Item item) {
        return switch (item) {
            case Session.Tool t when t.name().equals("todo_write") -> Role.SILENT;
            case Session.Tool t when t.name().contains("\u203a") -> Role.WALL; // a sub-agent's call keeps its card
            case Session.Tool _ -> Role.CALL;
            case Session.SubAgent _ -> Role.AGENT;
            case Session.Thought _ -> Role.THOUGHT;
            case Session.Checkpoint _ -> Role.SILENT;
            case Session.User _, Session.Steer _, Session.Reply _, Session.Notice _, Session.Plan _, Session.Summary _ -> Role.WALL;
        };
    }

    /** {@code items} cut into parts, oldest first. */
    static List<Part> parts(List<Session.Item> items) {
        var parts = new ArrayList<Part>();
        var run = new ArrayList<Session.Item>();
        Role open = Role.WALL; // CALL while a group is open, AGENT while a run of sub-agents is, else WALL
        int from = 0;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            var role = role(item);
            boolean joins = switch (role) {
                case CALL -> open == Role.CALL;
                case AGENT -> open == Role.AGENT;
                case THOUGHT -> open == Role.CALL;
                case SILENT -> open != Role.WALL;
                case WALL -> false;
            };
            if (joins) {
                run.add(item);
                continue;
            }
            close(parts, run, open, from);
            run.clear();
            from = i;
            open = role == Role.CALL || role == Role.AGENT ? role : Role.WALL;
            if (open == Role.WALL) {
                parts.add(new One(i, item));
            } else {
                run.add(item);
            }
        }
        close(parts, run, open, from);
        return List.copyOf(parts);
    }

    private static void close(List<Part> parts, List<Session.Item> run, Role open, int from) {
        if (!run.isEmpty()) {
            parts.add(open == Role.CALL ? new Group(from, run) : new Agents(from, run));
        }
    }

    /** Whether an untouched group shows its rows: when a call in it waits for an answer or failed. */
    static boolean openByDefault(Group group) {
        return group.tools().stream().anyMatch(t -> t.state() == Session.ToolState.ASKING
                || t.state() == Session.ToolState.FAILED);
    }

    /** Whether an untouched row of an open group shows its detail: when its call failed. */
    static boolean rowOpenByDefault(Session.Tool tool) {
        return tool.state() == Session.ToolState.FAILED;
    }

    // ---- the summary line --------------------------------------------------------------------------

    /**
     * A group's line: what its calls did, counted by kind in the order the kinds first appear, with how many failed
     * and how many were not allowed, which the view shows apart.
     *
     * @param text   {@code Ran 4 commands, read README.md}; empty when there are no calls
     * @param failed the calls that ran and failed
     * @param denied the calls that were not allowed
     */
    record Summary(String text, int failed, int denied) {
    }

    /** The kind of a call, as the summary groups it: a name for what it did. */
    static String kind(Session.Tool tool) {
        return switch (tool.name()) {
            case "execute" -> "command";
            case "read_file" -> "read";
            case "list_files" -> "list";
            case "glob_files", "grep_files" -> "search";
            case "edit_file", "multi_edit" -> "edit";
            case "write_file" -> "write";
            case "web_fetch" -> "fetch";
            default -> "use " + tool.name();
        };
    }

    /** {@code tools} in one line. Pure. */
    static Summary summary(List<Session.Tool> tools) {
        var byKind = new LinkedHashMap<String, List<Session.Tool>>();
        int failed = 0;
        int denied = 0;
        for (var tool : tools) {
            byKind.computeIfAbsent(kind(tool), _ -> new ArrayList<>()).add(tool);
            switch (tool.state()) {
                case FAILED -> failed++;
                case DENIED -> denied++;
                default -> {
                }
            }
        }
        var phrases = new ArrayList<String>();
        byKind.forEach((kind, calls) -> phrases.add(phrase(kind, calls)));
        var text = String.join(", ", phrases);
        if (!text.isEmpty()) {
            text = text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
        }
        return new Summary(text, failed, denied);
    }

    private static String phrase(String kind, List<Session.Tool> calls) {
        int n = calls.size();
        return switch (kind) {
            case "command" -> n == 1 ? "ran a command" : "ran " + n + " commands";
            case "read" -> {
                var files = distinct(calls, t -> name(t.path()));
                yield files.size() == 1 ? "read " + files.getFirst() : "read " + files.size() + " files";
            }
            case "list" -> {
                var folders = distinct(calls, t -> t.path().isEmpty() ? "the folder" : name(t.path()));
                yield folders.size() == 1 ? "listed " + folders.getFirst() : "listed " + folders.size() + " folders";
            }
            case "search" -> {
                var patterns = distinct(calls, t -> HarnessView.arg(t.input(), "pattern"));
                yield patterns.size() == 1 && !patterns.getFirst().isBlank()
                        ? "searched for " + cut(patterns.getFirst())
                        : "searched " + patterns.size() + (patterns.size() == 1 ? " pattern" : " patterns");
            }
            case "edit" -> "edited " + names(distinct(calls, t -> name(t.path())));
            case "write" -> "wrote " + names(distinct(calls, t -> name(t.path())));
            case "fetch" -> "fetched " + names(distinct(calls, t -> {
                var url = HarnessView.arg(t.input(), "url");
                return url.isBlank() ? "a page" : HarnessView.host(url);
            }));
            default -> "used " + calls.getFirst().name() + (n == 1 ? "" : " " + n + " times");
        };
    }

    /** One name, two joined by "and", more as the first and a count: {@code Pad.java and 2 more}. */
    static String names(List<String> names) {
        return switch (names.size()) {
            case 0 -> "nothing";
            case 1 -> names.getFirst();
            case 2 -> names.get(0) + " and " + names.get(1);
            default -> names.getFirst() + " and " + (names.size() - 1) + " more";
        };
    }

    private static List<String> distinct(List<Session.Tool> calls, java.util.function.Function<Session.Tool, String> by) {
        var seen = new LinkedHashSet<String>();
        for (var call : calls) {
            seen.add(by.apply(call));
        }
        return List.copyOf(seen);
    }

    private static String name(String path) {
        if (path.isBlank()) {
            return "a file";
        }
        int slash = path.lastIndexOf('/');
        return slash < 0 || slash == path.length() - 1 ? path : path.substring(slash + 1);
    }

    private static String cut(String text) {
        var line = text.strip().lines().findFirst().orElse("");
        return line.length() > 40 ? line.substring(0, 39) + "…" : line;
    }
}
