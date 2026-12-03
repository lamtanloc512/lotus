package lotus.pad;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.api.Cmd;
import lotus.api.Ghost;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.kit.Kit;
import lotus.kit.Theme;

/**
 * Git blame and the diff against HEAD for the file in the editor (task 4.5). The caret's line shows who last changed
 * it and when, faintly after its text, as Zed and GitLens show it ({@link Ghost}); Show Commit for Line opens that
 * commit's change to the file, and Compare with HEAD the buffer against the file's text in HEAD.
 *
 * <p>The blame of a file is asked for once its text rests ({@link #REST}) and again when HEAD moves; it is the
 * buffer's blame ({@link GitPort#blame} reads the text from its input), so unsaved lines are "not committed yet"
 * and the lines never drift from the text. State ({@link Entry}, in {@link Changes.State#blame}) and update are pure;
 * git runs in commands. Off when Settings turns off "Blame the caret's line".
 */
final class Blame {

    private Blame() {
    }

    /** How long the text must rest before its blame is asked for. */
    static final Duration REST = Duration.ofMillis(500);

    /** The longest subject the line shows. */
    static final int SUBJECT = 60;

    /** What is known of one file's blame, and for which text and HEAD. */
    sealed interface Entry permits Asking, Known, Failed {
        lotus.api.Rope text();

        String head();

        /** Whether this is about {@code text} at {@code head}. */
        default boolean about(lotus.api.Rope text, String head) {
            return text().equals(text) && head().equals(head);
        }
    }

    /** Asked for (or about to be, once the text rests). */
    record Asking(lotus.api.Rope text, String head) implements Entry {
        Asking {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(head, "head");
        }
    }

    /** The commit of each line of {@code text}. */
    record Known(lotus.api.Rope text, String head, List<Git.Commit> lines) implements Entry {
        Known {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(head, "head");
            lines = List.copyOf(lines);
        }
    }

    /** Git could not say: shown as nothing, asked again when the text or HEAD changes. */
    record Failed(lotus.api.Rope text, String head) implements Entry {
        Failed {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(head, "head");
        }
    }

    /** Messages of blame and the diff against HEAD. */
    sealed interface Msg extends Pad.Msg permits Due, Blamed, ShowLineCommit, CompareWithHead {
    }

    /** {@code file}'s text rested on {@code text}: ask, if nothing changed since. */
    record Due(Path file, lotus.api.Rope text) implements Msg {
    }

    /** Git's blame of {@code text}, asked at {@code head}. */
    record Blamed(Path file, lotus.api.Rope text, String head, Result<List<Git.Commit>> lines) implements Msg {
    }

    /** Open the commit that last changed the caret's line. */
    record ShowLineCommit() implements Msg {
    }

    /** Open the buffer's diff against the file in HEAD. */
    record CompareWithHead() implements Msg {
    }

    // ---- pure -----------------------------------------------------------------------------------------

    /**
     * What the line shows for {@code c}: "Author, 2026-11-30 · subject", the subject cut at {@link #SUBJECT}; a line
     * not committed yet says so. Pure; never holds a line break.
     */
    static String label(Git.Commit c) {
        if (c.uncommitted()) {
            return "You, not committed yet";
        }
        var subject = c.summary().length() > SUBJECT ? c.summary().substring(0, SUBJECT - 1) + "…" : c.summary();
        return c.author() + ", " + FileGit.date(c.time()) + (subject.isEmpty() ? "" : " · " + subject);
    }

    /** The line (from 0) that index {@code at} of {@code text} is on. Pure. */
    static int lineOf(CharSequence text, int at) {
        int line = 0;
        int end = Math.min(Math.max(at, 0), text.length());
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /** The index of the end of the line {@code at} is on: its line break, or the text's end. Pure. */
    static int endOfLine(CharSequence text, int at) {
        int nl = Chars.indexOf(text, '\n', Math.min(Math.max(at, 0), text.length()));
        return nl < 0 ? text.length() : nl;
    }

    // ---- update -----------------------------------------------------------------------------------------

    /** Where the open file is in git: the repository's top and its path there, when it can be blamed. */
    private record Place(Path file, Path top, String path, String head) {
    }

    private static Optional<Place> place(Pad.Model m, Pad.Doc d) {
        var changes = m.projects().changes();
        var repo = changes.repo();
        var file = d.path();
        if (repo.isEmpty() || file.isEmpty() || d.text().length() > Changes.MAX_CHARS) {
            return Optional.empty();
        }
        var known = changes.files().get(file.get());
        if (!(known instanceof Changes.Based || known instanceof Changes.New)) {
            return Optional.empty(); // not asked yet, outside the repository, binary or too large
        }
        return repo.get().relative(file.get()).map(p -> new Place(file.get(), repo.get().top(), p, repo.get().head()));
    }

    /**
     * After each message: when the shown file's blame is not about its text and HEAD, it is asked for once the
     * text rests. Nothing when blame is off, without git, or for a file git does not have.
     */
    static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
        var m = next.state();
        if (env.git() == GitPort.NONE || !m.prefs().blame()) {
            return next;
        }
        var d = m.doc();
        var at = d.flatMap(x -> place(m, x));
        if (at.isEmpty()) {
            return next;
        }
        var text = d.get().text();
        var entry = m.projects().changes().blame().get(at.get().file());
        if (entry != null && entry.about(text, at.get().head())) {
            return next;
        }
        var blame = new HashMap<>(m.projects().changes().blame());
        blame.put(at.get().file(), new Asking(text, at.get().head()));
        return Next.of(with(m, blame), next.cmd().combine(Cmd.after(REST, new Due(at.get().file(), text))));
    }

    private static Pad.Model with(Pad.Model m, java.util.Map<Path, Entry> blame) {
        return m.projects(m.projects().changes(m.projects().changes().blame(blame)));
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var entries = m.projects().changes().blame();
        return switch (msg) {
            case Due(var file, var text) -> {
                var d = m.doc().filter(x -> x.path().equals(Optional.of(file)) && x.text().equals(text));
                var at = d.flatMap(x -> place(m, x));
                var entry = entries.get(file);
                if (at.isEmpty() || !(entry instanceof Asking a) || !a.about(text, at.get().head())) {
                    yield Next.of(m); // typed on since, or another file: its own rest asks
                }
                var git = env.git();
                var top = at.get().top();
                var path = at.get().path();
                var head = at.get().head();
                yield Next.of(m, Cmd.perform(() -> git.blame(top, path, text.toString()), r -> new Blamed(file, text, head, r)));
            }
            case Blamed(var file, var text, var head, var lines) -> {
                var entry = entries.get(file);
                if (!(entry instanceof Asking a) || !a.about(text, head)) {
                    yield Next.of(m);
                }
                var blame = new HashMap<>(entries);
                blame.put(file, lines.fold(l -> (Entry) new Known(text, head, l), e -> new Failed(text, head)));
                yield Next.of(with(m, blame));
            }
            case ShowLineCommit() -> {
                var d = m.doc();
                var at = d.flatMap(x -> place(m, x));
                if (at.isEmpty()) {
                    yield Toasts.show(m, Kit.Tone.INFO, "Not in a git repository", "There is no commit to show.");
                }
                var commit = lineCommit(m, d.get());
                if (commit.isEmpty()) {
                    yield Toasts.show(m, Kit.Tone.INFO, "Reading the blame",
                            "Git is still being asked who changed this line; try again in a moment.");
                }
                if (commit.get().uncommitted()) {
                    yield Toasts.show(m, Kit.Tone.INFO, "Not committed yet", "This line is changed in the editor or"
                            + " on disk and is in no commit.");
                }
                var history = new Code.Commits(at.get().top(), at.get().file(), at.get().path(), List.of(commit.get()));
                yield FileGit.update(m, new FileGit.OpenCommit(history, commit.get()), env);
            }
            case CompareWithHead() -> {
                var d = m.doc();
                var file = d.flatMap(Pad.Doc::path);
                var repo = m.projects().changes().repo();
                var path = file.flatMap(f -> repo.flatMap(r -> r.relative(f)));
                if (path.isEmpty()) {
                    yield Toasts.show(m, Kit.Tone.INFO, "Not in a git repository", "There is no HEAD to compare with.");
                }
                yield switch (m.projects().changes().files().get(file.get())) {
                    case Changes.Based b -> Next.of(m.harness(m.harness().dialog(Optional.of(new Harness.HeadView(
                            new FileChange(path.get(), b.base().toString(), d.get().text().toString()), repo.get().head())))));
                    case Changes.New _ -> Toasts.show(m, Kit.Tone.INFO, "Not in HEAD",
                            "HEAD has no such file: all of it is new.");
                    case null, default -> Toasts.show(m, Kit.Tone.INFO, "Nothing to compare",
                            "Git has no text of this file to compare with (binary, too large, or still being read).");
                };
            }
        };
    }

    /** The commit of the caret's line in {@code d}, once the blame of its text is known. */
    static Optional<Git.Commit> lineCommit(Pad.Model m, Pad.Doc d) {
        var entry = d.path().map(m.projects().changes().blame()::get).orElse(null);
        if (!(entry instanceof Known k) || !k.text().equals(d.text())) {
            return Optional.empty();
        }
        int line = lineOf(d.text(), d.caret().index());
        return line < k.lines().size() ? Optional.of(k.lines().get(line)) : Optional.empty();
    }

    /** Whether the caret's line has a commit to show. */
    static boolean hasLineCommit(Pad.Model m) {
        return m.doc().flatMap(d -> lineCommit(m, d)).filter(c -> !c.uncommitted()).isPresent();
    }

    // ---- view -------------------------------------------------------------------------------------------

    /**
     * {@code editor} with the caret line's blame after its text, when blame is on and known for this text, nothing
     * is selected and nothing else is shown there (a predicted rest of the line comes first).
     */
    static Node.Editor<Pad.Msg> decorate(Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
        if (!m.prefs().blame() || editor.assist().ghost().isPresent() || d.caret().selected() != 0) {
            return editor;
        }
        return lineCommit(m, d).map(c -> editor.ghost(Optional.of(new Ghost(endOfLine(d.text(), d.caret().index()),
                "      " + label(c), t.mutedForeground().withAlpha(0.75))))).orElse(editor);
    }
}
