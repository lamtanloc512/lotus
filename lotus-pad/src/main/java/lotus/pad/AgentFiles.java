package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lotus.agent.Session;
import lotus.agent.scope.FolderSnapshot;

/**
 * Which files a session made or changed, as the conversation and the editor need to find them: pure functions of a
 * {@link Session}. A model writes a path as it likes ({@code ./a.txt}, {@code a//b.txt}, an absolute one) and the
 * session keys its changes by the path relative to the folder, so a path is matched here before it is looked up.
 */
final class AgentFiles {

    private AgentFiles() {
    }

    /**
     * The key of {@code session}'s change that {@code path}, as the model wrote it, names: the path as it is, then
     * cleaned of {@code ./} and {@code ..}, then, for an absolute path, the longest change whose key ends it.
     */
    static Optional<String> changed(Session session, String path) {
        var changes = session.changes();
        var text = path.strip().replace('\\', '/');
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (changes.containsKey(text)) {
            return Optional.of(text);
        }
        var clean = clean(text);
        if (changes.containsKey(clean)) {
            return Optional.of(clean);
        }
        if (!text.startsWith("/") && !text.matches("^[a-zA-Z]:/.*")) {
            return Optional.empty();
        }
        return changes.keySet().stream().filter(k -> clean.endsWith("/" + k))
                .max(java.util.Comparator.comparingInt(String::length));
    }

    private static String clean(String text) {
        try {
            return Path.of(text).normalize().toString().replace('\\', '/');
        } catch (java.nio.file.InvalidPathException e) {
            return text;
        }
    }

    /**
     * The files with a text change that items {@code first} to {@code last} of {@code session} touched (a tool or a
     * command, it makes no difference), in the order they were first touched, those the session still has a change for.
     */
    static List<String> made(Session session, int first, int last) {
        var out = new LinkedHashSet<String>();
        for (int i = Math.max(0, first); i <= last && i < session.items().size(); i++) {
            if (session.items().get(i) instanceof Session.Checkpoint c && session.changes().containsKey(c.path())) {
                out.add(c.path());
            }
        }
        return List.copyOf(out);
    }

    /** The files the commands among items {@code first} to {@code last} made that have no text change to show. */
    static List<String> others(Session session, int first, int last) {
        var out = new LinkedHashSet<String>();
        for (int i = Math.max(0, first); i <= last && i < session.items().size(); i++) {
            if (session.items().get(i) instanceof Session.Tool tool && tool.name().equals("execute")) {
                for (var name : named(tool)) {
                    if (!session.changes().containsKey(name)) {
                        out.add(name);
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /** The files a command's output names. */
    static List<String> named(Session.Tool tool) {
        return NAMED.get(tool.output(), output -> {
            searched++;
            return FolderSnapshot.Changes.named(output);
        });
    }

    /** How many outputs were searched for the note rather than remembered. For tests. */
    static volatile int searched;

    /**
     * The names read lately, by output: the transcript asks each command's output on every frame, and reading one
     * searches it from its end for the note.
     */
    private static final Memo<String, List<String>> NAMED = new Memo<>(8192, 32_000_000, String::length);

    /**
     * The folders of {@code root} that listing again shows what the files at {@code paths} (relative to it) changed:
     * {@code root} and every folder between it and each file. Paths that leave {@code root} add nothing.
     */
    static Set<Path> folders(Path root, Collection<String> paths) {
        var out = new TreeSet<Path>();
        out.add(root);
        for (var p : paths) {
            var file = root.resolve(p).normalize();
            if (!file.startsWith(root)) {
                continue;
            }
            for (var dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
                out.add(dir);
            }
        }
        return out;
    }

    /** The paths of {@code after}'s changes that are not as they were in {@code before}. */
    static List<String> differing(Session before, Session after) {
        var out = new ArrayList<String>();
        for (var e : after.changes().entrySet()) {
            if (!e.getValue().equals(before.changes().get(e.getKey()))) {
                out.add(e.getKey());
            }
        }
        for (var k : before.changes().keySet()) {
            if (!after.changes().containsKey(k)) {
                out.add(k);
            }
        }
        return out;
    }

    /**
     * {@code next}, after {@code event} reached session {@code id}, with the folders it changed listed again: what a
     * finished tool changed, or all of what a finished turn did. The folder watcher does this too; this does not
     * wait for it.
     */
    static lotus.api.Next<Pad.Model, Pad.Msg> refresh(lotus.api.Next<Pad.Model, Pad.Msg> next, Pad.Model before,
                                                      String id, lotus.agent.AgentEvent event, Pad.Env env) {
        var now = next.state().harness().byId(id);
        if (now.isEmpty()) {
            return next;
        }
        var root = next.state().harness().layout().root(id, next.state().root());
        List<String> paths;
        switch (event) {
            case lotus.agent.AgentEvent.Finished _ -> paths = List.copyOf(now.get().changes().keySet());
            case lotus.agent.AgentEvent.ToolResult r -> {
                paths = differing(before.harness().byId(id).orElse(now.get()), now.get());
                boolean command = now.get().items().stream()
                        .anyMatch(i -> i instanceof Session.Tool t && t.call().equals(r.call()) && t.name().equals("execute"));
                if (paths.isEmpty() && !command) {
                    return next;
                }
            }
            case lotus.agent.AgentEvent.Within w -> { // a sub-agent's tool or file: what it made is the session's
                var inner = w.event();
                while (inner instanceof lotus.agent.AgentEvent.Within deeper) {
                    inner = deeper.event();
                }
                if (!(inner instanceof lotus.agent.AgentEvent.ToolResult || inner instanceof lotus.agent.AgentEvent.FileChanged)) {
                    return next;
                }
                paths = differing(before.harness().byId(id).orElse(now.get()), now.get());
                if (paths.isEmpty()) {
                    return next;
                }
            }
            default -> {
                return next;
            }
        }
        var listed = Pad.update(next.state(), new Pad.Changed(folders(root, paths)), env);
        return lotus.api.Next.of(listed.state(), lotus.api.Cmd.batch(next.cmd(), listed.cmd()));
    }
}
