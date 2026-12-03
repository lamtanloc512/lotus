package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.git.Git;
import lotus.git.Permalink;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * Reviewing a session's work (task 4.11): every file the agent changed in one dialog, hunk by hunk, with comments on
 * lines that go back to the agent as one request, then a commit of the session's files and a pull request for the
 * branch.
 *
 * <p>Values and pure functions (the notes, the request they make, the paths a commit takes); git and the model are
 * asked in commands. The notes live in the open dialog: closing it without sending them drops them.
 */
final class Review {

    private Review() {
    }

    /** How many diff lines the dialog draws at most, over all files. */
    static final int MAX_LINES = 4000;

    /** How much of the diff the model sees when asked for a commit message. */
    static final int PROMPT_DIFF = 12_000;

    /** Branches a pull request is not made from: the ones pull requests go into. */
    static final Set<String> MAIN_BRANCHES = Set.of("main", "master");

    /**
     * A comment on one line of the agent's change.
     *
     * @param path    the file, relative to the session's folder
     * @param line    the line's number: in the new text, or in the old one for a removed line
     * @param removed whether the line is one the agent removed
     * @param quote   the line's text, as the diff shows it
     * @param text    the comment
     */
    record Note(String path, int line, boolean removed, String quote, String text) {
        Note {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(quote, "quote");
            Objects.requireNonNull(text, "text");
            if (path.isBlank()) {
                throw new IllegalArgumentException("a note needs a file");
            }
            if (line < 1) {
                throw new IllegalArgumentException("lines count from 1: " + line);
            }
        }

        Note text(String t) {
            return new Note(path, line, removed, quote, t);
        }

        /** Whether this note is on the same line as {@code o}. */
        boolean sameLine(Note o) {
            return path.equals(o.path) && line == o.line && removed == o.removed;
        }

        /** The order of notes: by file, then line, a removed line before the line that took its place. */
        static final Comparator<Note> ORDER = Comparator.comparing(Note::path).thenComparingInt(Note::line)
                .thenComparing(n -> !n.removed());
    }

    /**
     * The review dialog of session {@code session}.
     *
     * @param notes   the comments written so far, in {@link Note#ORDER}, one per line at most
     * @param writing the comment being written, if any
     * @param message the commit message
     * @param working what runs now ("Committing…"), during which the buttons wait
     * @param said    how the last commit, push or suggestion went, shown in the dialog (a toast would cover its
     *                buttons)
     */
    record Open(String session, List<Note> notes, Optional<Note> writing, String message, Optional<String> working,
                Optional<Said> said) implements Harness.Dialog {
        Open {
            Objects.requireNonNull(session, "session");
            notes = notes.stream().sorted(Note.ORDER).toList();
            Objects.requireNonNull(writing, "writing");
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(working, "working");
            Objects.requireNonNull(said, "said");
        }

        static Open of(String session) {
            return new Open(session, List.of(), Optional.empty(), "", Optional.empty(), Optional.empty());
        }

        Open notes(List<Note> n) {
            return new Open(session, n, writing, message, working, said);
        }

        Open writing(Optional<Note> w) {
            return new Open(session, notes, w, message, working, said);
        }

        Open message(String text) {
            return new Open(session, notes, writing, text, working, said);
        }

        Open working(Optional<String> w) {
            return new Open(session, notes, writing, message, w, said);
        }

        /** Done working, saying how it went. */
        Open said(boolean failed, String text) {
            return new Open(session, notes, writing, message, Optional.empty(), Optional.of(new Said(failed, text)));
        }

        /** The notes with the one being written, when it says something: what Send sends. */
        List<Note> all() {
            return writing.filter(w -> !w.text().isBlank()).map(w -> saved(notes, w)).orElse(notes);
        }
    }

    /** How something went: a failure or not, in a sentence. */
    record Said(boolean failed, String text) {
        Said {
            Objects.requireNonNull(text, "text");
        }
    }

    /** Messages of the review dialog. */
    sealed interface Msg extends Pad.Msg permits Show, Comment, Write, SaveNote, CancelNote, RemoveNote, Send,
            Message, Suggest, Suggested, Commit, Committed, PullRequest, Pushed {
    }

    /** Open the dialog for the current session. */
    record Show() implements Msg {
    }

    /** Start a comment on a line (or edit the one there). */
    record Comment(String path, int line, boolean removed, String quote) implements Msg {
    }

    /** The comment being written changed. */
    record Write(String text) implements Msg {
    }

    /** Keep the comment being written. */
    record SaveNote() implements Msg {
    }

    /** Drop the comment being written. */
    record CancelNote() implements Msg {
    }

    /** Drop the {@code index}th note. */
    record RemoveNote(int index) implements Msg {
    }

    /** Send the notes to the agent as one request. */
    record Send() implements Msg {
    }

    /** The commit message changed. */
    record Message(String text) implements Msg {
    }

    /** Ask the model for a commit message. */
    record Suggest() implements Msg {
    }

    /** The model's commit message for session {@code session}, or why there is none. */
    record Suggested(String session, Result<String> answer) implements Msg {
    }

    /** Commit the session's files. */
    record Commit() implements Msg {
    }

    /** The commit of session {@code session}'s files: its id, or why it failed. */
    record Committed(String session, Result<String> outcome) implements Msg {
    }

    /** Push the branch and open its pull request page. */
    record PullRequest() implements Msg {
    }

    /** The push: the branch and the pull request page, or why it failed. */
    record Pushed(Result<Pushing> outcome) implements Msg {
    }

    /** A pushed branch and its pull request page, when the remote's site is known. */
    record Pushing(String branch, Optional<String> page) {
    }

    // ---- pure -------------------------------------------------------------------------------------------

    /** {@code notes} with {@code note} in the place of any note on its line, in order. Pure. */
    static List<Note> saved(List<Note> notes, Note note) {
        var out = new ArrayList<Note>();
        for (var n : notes) {
            if (!n.sameLine(note)) {
                out.add(n);
            }
        }
        out.add(note);
        out.sort(Note.ORDER);
        return List.copyOf(out);
    }

    /**
     * The request the notes make: each note's file and line, the line quoted and the comment, in {@link Note#ORDER}.
     * Pure; the law is that every note's place and comment are in it, in that order.
     */
    static String request(List<Note> notes) {
        var sorted = notes.stream().sorted(Note.ORDER).toList();
        var out = new StringBuilder(sorted.size() == 1 ? "A review comment on your changes; please address it:\n"
                : "Review comments on your changes; please address each:\n");
        for (var n : sorted) {
            out.append('\n').append(place(n)).append('\n');
            out.append("> ").append(n.quote().strip()).append('\n');
            out.append(n.text().strip()).append('\n');
        }
        return out.toString();
    }

    /** Where a note is, as the request writes it: {@code path:line}, and whether the line was removed. Pure. */
    static String place(Note n) {
        return n.path() + ":" + n.line() + (n.removed() ? " (a line you removed)" : "");
    }

    /**
     * The paths a commit of the session takes, relative to the repository's top {@code top}: those of {@code changed}
     * (relative to the session's folder {@code folder}) that git lists in {@code status}, a file inside an
     * untracked folder included. Pure; the law is that each is both the session's and git's.
     */
    static List<String> paths(Path folder, Path top, Collection<String> changed, Git.Status status) {
        var listed = status.entries().stream().map(Git.Entry::path).toList(); // an untracked folder ends in "/"
        var out = new ArrayList<String>();
        for (var p : changed) {
            var file = folder.resolve(p).normalize();
            if (!file.startsWith(top)) {
                continue;
            }
            var rel = top.relativize(file).toString().replace('\\', '/');
            boolean seen = listed.stream().anyMatch(l -> l.equals(rel) || l.endsWith("/") && rel.startsWith(l));
            if (seen && !out.contains(rel)) {
                out.add(rel);
            }
        }
        out.sort(Comparator.naturalOrder());
        return List.copyOf(out);
    }

    /** What the model is asked for a commit message: the diff of the session's files, cut at {@link #PROMPT_DIFF}. */
    static String suggestion(String title, Collection<FileChange> changes) {
        var diff = new StringBuilder();
        for (var c : changes.stream().sorted(Comparator.comparing(FileChange::path)).toList()) {
            diff.append("--- a/").append(c.path()).append("\n+++ b/").append(c.path()).append('\n');
            for (var h : Diff.hunks(Diff.lines(c.before(), c.after()), 3)) {
                diff.append("@@ -").append(h.oldStart()).append(" +").append(h.newStart()).append(" @@\n");
                for (var l : h.lines()) {
                    diff.append(switch (l.kind()) {
                        case ADDED -> '+';
                        case REMOVED -> '-';
                        case SAME -> ' ';
                    }).append(l.text()).append('\n');
                }
            }
            if (diff.length() > PROMPT_DIFF) {
                break;
            }
        }
        var cut = diff.length() > PROMPT_DIFF ? diff.substring(0, PROMPT_DIFF) + "\n… (cut)" : diff.toString();
        return """
                Write a git commit message for these changes, made for the request "%s". Answer with the message \
                only: a summary line under 72 characters in the imperative, then, if it helps, a blank line and a \
                few lines on why. No code fences, no quotes.

                %s""".formatted(title, cut);
    }

    /** The model's answer as a commit message: without a code fence or quotes around it, stripped. Pure. */
    static String message(String answer) {
        var t = answer.replace("\r", "").strip();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            t = nl < 0 ? "" : t.substring(nl + 1);
            int end = t.lastIndexOf("```");
            t = end < 0 ? t : t.substring(0, end);
            t = t.strip();
        }
        if (t.length() > 1 && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("'") && t.endsWith("'"))) {
            t = t.substring(1, t.length() - 1).strip();
        }
        return t;
    }

    /** Why a pull request cannot be made from branch {@code branch} ({@code ""} when detached), if it cannot. Pure. */
    static Optional<String> noPullRequest(String branch) {
        if (branch.isEmpty()) {
            return Optional.of("The work is not on a branch. Make one in the Git panel first.");
        }
        if (MAIN_BRANCHES.contains(branch.toLowerCase(Locale.ROOT))) {
            return Optional.of("A pull request needs a branch of its own, and this is " + branch
                    + ". Make one in the Git panel first.");
        }
        return Optional.empty();
    }

    // ---- update -----------------------------------------------------------------------------------------

    private static Optional<Open> open(Pad.Model m) {
        return m.harness().dialog().filter(d -> d instanceof Open).map(d -> (Open) d);
    }

    private static Pad.Model with(Pad.Model m, Open d) {
        return m.harness(m.harness().dialog(Optional.of(d)));
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var h = m.harness();
        if (msg instanceof Show) {
            var s = h.session();
            if (s.changes().isEmpty()) {
                return Toasts.show(m, Kit.Tone.INFO, "Nothing to review",
                        "The agent has not changed any files in this session.");
            }
            return Next.of(with(m, Open.of(s.id())));
        }
        var shown = open(m);
        if (shown.isEmpty()) {
            return switch (msg) { // a dialog closed meanwhile: results still say how they went
                case Committed(var id, var outcome) -> committed(m, id, outcome, env);
                case Pushed(var outcome) -> pushed(m, outcome);
                default -> Next.of(m);
            };
        }
        var d = shown.get();
        var session = h.byId(d.session());
        var root = h.layout().root(d.session(), m.root());
        return switch (msg) {
            case Show _ -> Next.of(m);
            case Comment(var path, var line, var removed, var quote) -> {
                var at = new Note(path, line, removed, quote, "");
                var text = d.notes().stream().filter(n -> n.sameLine(at)).findFirst().map(Note::text).orElse("");
                yield Next.of(with(m, d.writing(Optional.of(at.text(text)))));
            }
            case Write(var text) -> Next.of(with(m, d.writing(d.writing().map(w -> w.text(text)))));
            case SaveNote() -> {
                var w = d.writing();
                if (w.isEmpty()) {
                    yield Next.of(m);
                }
                var kept = w.get().text().isBlank()
                        ? d.notes().stream().filter(n -> !n.sameLine(w.get())).toList() // an emptied comment goes
                        : saved(d.notes(), w.get());
                yield Next.of(with(m, d.notes(kept).writing(Optional.empty())));
            }
            case CancelNote() -> Next.of(with(m, d.writing(Optional.empty())));
            case RemoveNote(var index) -> {
                if (index < 0 || index >= d.notes().size()) {
                    yield Next.of(m);
                }
                var kept = new ArrayList<>(d.notes());
                kept.remove(index);
                yield Next.of(with(m, d.notes(kept)));
            }
            case Send() -> {
                var notes = d.all();
                if (notes.isEmpty() || session.isEmpty()) {
                    yield Next.of(m);
                }
                if (!h.session().id().equals(d.session())) {
                    yield Next.of(with(m, d.said(true, "Another session is open: go back to this one to send it"
                            + " your comments.")));
                }
                var draft = h.draft();
                var closed = m.harness(h.dialog(Optional.empty()));
                var sent = Harness.submit(closed, request(notes), env);
                if (!sent.state().harness().dialog().isEmpty() || sent.state().harness().draft().equals(draft)) {
                    yield sent;
                }
                // the request went out (or waits for the turn): the user's own draft stays in the composer
                yield Next.of(sent.state().harness(sent.state().harness().draft(draft)), sent.cmd());
            }
            case Message(var text) -> Next.of(with(m, d.message(text)));
            case Suggest() -> {
                if (d.working().isPresent() || session.isEmpty()) {
                    yield Next.of(m);
                }
                var prompt = suggestion(session.get().title(), session.get().changes().values());
                var port = env.agent();
                var id = d.session();
                yield Next.of(with(m, d.working(Optional.of("Writing a message…"))),
                        Cmd.perform(() -> port.summarize(root, prompt), r -> new Suggested(id, r)));
            }
            case Suggested(var id, var answer) -> {
                if (!id.equals(d.session())) {
                    yield Next.of(m);
                }
                yield Next.of(with(m, answer.fold(a -> {
                    var text = message(a);
                    return text.isEmpty() ? d.said(true, "The model wrote no message.") : d.working(Optional.empty())
                            .message(text);
                }, e -> d.said(true, "Could not write a message: " + e))));
            }
            case Commit() -> {
                if (d.working().isPresent() || d.message().isBlank() || session.isEmpty()) {
                    yield Next.of(m);
                }
                if (session.get().busy()) {
                    yield Next.of(with(m, d.said(true, "The agent is still working: commit once its turn ends, so"
                            + " the commit has all of its changes.")));
                }
                var git = env.git();
                var changed = List.copyOf(session.get().changes().keySet());
                var text = d.message().strip();
                var id = d.session();
                yield Next.of(with(m, d.working(Optional.of("Committing…"))), Cmd.perform(() -> {
                    var folder = root.toRealPath();
                    var top = git.root(folder).orElseThrow(() -> new IOException("The session's folder is not in a"
                            + " git repository."));
                    var paths = paths(folder, top, changed, git.status(top));
                    if (paths.isEmpty()) {
                        throw new IOException("Git sees no changes in the files the agent changed.");
                    }
                    git.stage(top, paths);
                    return git.commit(top, text, false);
                }, r -> new Committed(id, r)));
            }
            case Committed(var id, var outcome) when id.equals(d.session()) -> {
                if (outcome instanceof Result.Err<String>(var e)) {
                    yield Next.of(with(m, d.said(true, "Could not commit: " + e)));
                }
                var oid = ((Result.Ok<String>) outcome).value();
                var next = with(m, d.message("").said(false, "Committed " + FileGit.shortId(oid)
                        + ". Create a pull request to share it."));
                yield accepted(next, id, env);
            }
            case Committed(var id, var outcome) -> committed(m, id, outcome, env);
            case PullRequest() -> {
                if (d.working().isPresent()) {
                    yield Next.of(m);
                }
                var git = env.git();
                var shell = env.shell();
                yield Next.of(with(m, d.working(Optional.of("Pushing…"))), Cmd.perform(() -> {
                    var folder = root.toRealPath();
                    var top = git.root(folder).orElseThrow(() -> new IOException("The session's folder is not in a"
                            + " git repository."));
                    var branch = git.status(top).head().branch();
                    var why = noPullRequest(branch);
                    if (why.isPresent()) {
                        throw new IOException(why.get());
                    }
                    var remotes = git.remotes(top);
                    var remote = remotes.stream().filter(r -> r.name().equals("origin")).findFirst()
                            .or(() -> remotes.stream().findFirst())
                            .orElseThrow(() -> new IOException("The repository has no remote to push to."));
                    git.push(top, remote.name(), branch);
                    var page = Permalink.pullRequest(remote.url(), branch);
                    if (page.isPresent()) {
                        shell.browse(page.get());
                    }
                    return new Pushing(branch, page);
                }, Pushed::new));
            }
            case Pushed(var outcome) -> Next.of(with(m, outcome.fold(p -> d.said(false, "Pushed " + p.branch() + "; "
                    + (p.page().isPresent() ? "its pull request page is open in the browser."
                    : "open a pull request on the remote's site, whose address Lotuspad does not know.")),
                    e -> d.said(true, "Could not push: " + e))));
        };
    }

    /** A commit that ended with the dialog closed: a toast says how it went. */
    private static Next<Pad.Model, Pad.Msg> committed(Pad.Model m, String id, Result<String> outcome, Pad.Env env) {
        if (outcome instanceof Result.Err<String>(var e)) {
            return Toasts.show(m, Kit.Tone.ERROR, "Could not commit", e);
        }
        var oid = ((Result.Ok<String>) outcome).value();
        var next = accepted(m, id, env);
        var shown = Toasts.show(next.state(), Kit.Tone.SUCCESS, "Committed " + FileGit.shortId(oid),
                "The session's changes are committed.");
        return Next.of(shown.state(), next.cmd().combine(shown.cmd()));
    }

    /** After a commit: the session's changes count as reviewed, and the git status is read again. */
    private static Next<Pad.Model, Pad.Msg> accepted(Pad.Model m, String id, Pad.Env env) {
        var h = m.harness();
        var next = m;
        var s = h.byId(id);
        if (s.isPresent()) {
            var session = s.get();
            for (var c : session.changes().values()) {
                if (!c.reviewed()) {
                    session = session.review(c.accept(-1));
                }
            }
            next = m.harness(h.put(session));
        }
        var kept = s.isPresent() ? Harness.keep(Next.of(next), id, env) : Next.<Pad.Model, Pad.Msg>of(next);
        var read = GitPanel.reread(kept.state(), env);
        return Next.of(read.state(), kept.cmd().combine(read.cmd()));
    }

    private static Next<Pad.Model, Pad.Msg> pushed(Pad.Model m, Result<Pushing> outcome) {
        return outcome.fold(p -> p.page()
                        .map(page -> Toasts.show(m, Kit.Tone.SUCCESS, "Pushed " + p.branch(),
                                "The pull request page is open in the browser.",
                                Optional.of(new Toasts.Action("Open Again", new Code.OpenLink(page)))))
                        .orElseGet(() -> Toasts.show(m, Kit.Tone.SUCCESS, "Pushed " + p.branch(),
                                "Open a pull request on the remote's site: its address is not one Lotuspad knows.")),
                e -> Toasts.show(m, Kit.Tone.ERROR, "Could not push", e));
    }

    // ---- view -------------------------------------------------------------------------------------------

    /** The dialog: each file the agent changed with its hunks and the notes on its lines, then send and commit. */
    static Node<Pad.Msg> dialog(Pad.Model m, Open d, Kit<Pad.Msg> k, Theme theme) {
        var ui = k.ui();
        var t = k.theme();
        var s = m.harness().byId(d.session());
        var changes = s.map(x -> x.changes().values().stream().filter(c -> !c.reviewed())
                .sorted(Comparator.comparing(FileChange::path)).toList()).orElse(List.of());
        boolean busy = s.map(lotus.agent.Session::busy).orElse(true);
        int added = 0;
        int removed = 0;
        for (var c : changes) {
            var n = Diffs.counts(c);
            added += n[0];
            removed += n[1];
        }
        var title = ui.column(k.text("Review changes", Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                k.text(s.map(lotus.agent.Session::title).orElse("") + (changes.isEmpty() ? ""
                        : " · Click a line to comment on it"), Type.XS).color(t.mutedForeground()).maxLines(1)).grow(1);
        var counts = changes.isEmpty() ? ui.row() : ui.row(
                k.text(changes.size() + (changes.size() == 1 ? " file" : " files"), Type.SM).color(t.mutedForeground()),
                k.text("+" + added, Type.SM).color(t.success()), k.text("−" + removed, Type.SM).color(t.destructive()))
                .gap(t.space(1.5f)).align(Align.CENTER);
        var header = ui.row(k.icon(Icons.GIT_PULL_REQUEST, 16).color(t.foreground()), title, counts,
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER).height(t.space(12)).padding(Insets.symmetric(0, t.space(4)));
        Node<Pad.Msg> body;
        if (changes.isEmpty()) {
            body = ui.column(k.muted(s.isEmpty() ? "The session is closed."
                            : "Everything the agent changed is reviewed. Commit it, or push it for a pull request."))
                    .padding(Insets.all(t.space(6))).grow(1);
        } else {
            body = ui.column(files(d, changes, busy, k)).gap(t.space(4)).padding(Insets.all(t.space(4))).grow(1)
                    .scrollY().key("review-" + d.session());
        }
        var panel = ui.column(header, k.separator(), body, k.separator(), footer(d, s.isPresent() && !busy, k))
                .width(1040).height(700).radius(t.radiusLg()).border(1, t.border()).background(t.background())
                .shadow(k.shadowLg()).clip().onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
                .onPress(new Harness.CloseDialog());
        return k.modal(scrim, panel);
    }

    /** Each file: a header with its counts and buttons, then its hunks with their lines and notes. */
    private static List<Node.Keyed<Pad.Msg>> files(Open d, List<FileChange> changes, boolean busy, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var out = new ArrayList<Node.Keyed<Pad.Msg>>();
        int budget = MAX_LINES;
        for (var c : changes) {
            var n = Diffs.counts(c);
            var name = c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
            var buttons = busy ? ui.row() : ui.row(
                    k.button("Reject", new Harness.RejectHunk(d.session(), c.path(), -1), Kit.Variant.GHOST,
                            Kit.Size.XS),
                    k.button("Accept", new Harness.AcceptHunk(d.session(), c.path(), -1), Kit.Variant.GHOST,
                            Kit.Size.XS)).gap(t.space(1));
            var head = ui.row(PadView.fileGlyph(k, name, PadView.GLYPH),
                            k.text(c.path(), Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()).maxLines(1)
                                    .grow(1),
                            k.text("+" + n[0], Type.XS).color(t.success()), k.text("−" + n[1], Type.XS)
                                    .color(t.destructive()),
                            buttons, k.button("Open", new Harness.OpenInEditor(c.path()), Kit.Variant.GHOST,
                                    Kit.Size.XS))
                    .gap(t.space(1.5f)).align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)))
                    .background(t.muted().withAlpha(0.5));
            var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
            rows.add(head.key("head"));
            int index = 0;
            int i = 0;
            for (var hunk : Diffs.hunks(c)) {
                int at = index++;
                var range = k.text("@@ −" + hunk.oldStart() + " +" + hunk.newStart() + " @@", Type.XS)
                        .fontFamily(t.fonts().mono()).color(t.info());
                var hunkHead = busy ? ui.row(range) : ui.row(range, ui.spacer(),
                        k.button("Reject", new Harness.RejectHunk(d.session(), c.path(), at), Kit.Variant.GHOST,
                                Kit.Size.XS),
                        k.button("Accept", new Harness.AcceptHunk(d.session(), c.path(), at), Kit.Variant.GHOST,
                                Kit.Size.XS)).gap(t.space(1)).align(Align.CENTER);
                rows.add(hunkHead.padding(Insets.symmetric(t.space(1), t.space(3))).background(t.info().withAlpha(0.08))
                        .key("h" + i++));
                for (var line : hunk.lines()) {
                    if (budget-- <= 0) {
                        rows.add(k.muted("… more lines: open the file to see them").key("more"));
                        break;
                    }
                    boolean gone = line.kind() == Diff.Kind.REMOVED;
                    int number = gone ? line.oldLine() : line.newLine();
                    var row = ui.row(HarnessView.diffLine(line, k).grow(1));
                    if (number > 0) {
                        row = row.onPress(new Comment(c.path(), number, gone, line.text()))
                                .hover(Style.empty().background(k.hover())).transition(Kit.COLORS);
                    }
                    rows.add(row.key("l" + i++));
                    if (number > 0) {
                        var here = new Note(c.path(), number, gone, line.text(), "");
                        for (int j = 0; j < d.notes().size(); j++) {
                            var note = d.notes().get(j);
                            boolean editing = d.writing().filter(w -> w.sameLine(note)).isPresent();
                            if (note.sameLine(here) && !editing) {
                                rows.add(note(note, j, k).key("n" + i++));
                            }
                        }
                        if (d.writing().filter(w -> w.sameLine(here)).isPresent()) {
                            rows.add(writing(d.writing().get(), k).key("w" + i++));
                        }
                    }
                }
                if (budget <= 0) {
                    break;
                }
            }
            out.add(ui.column(rows).radius(t.radiusMd()).border(1, t.border()).clip().key(c.path()));
            if (budget <= 0) {
                break;
            }
        }
        return out;
    }

    /** A saved note under its line: what it says, a press to edit it and a button to drop it. */
    private static Node<Pad.Msg> note(Note n, int index, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var card = ui.row(k.icon(Icons.MESSAGE_SQUARE, 14).color(t.info()),
                        k.text(n.text(), Type.SM).color(t.foreground()).grow(1),
                        k.iconButton(Icons.X, new RemoveNote(index), Kit.Size.XS))
                .gap(t.space(2)).align(Align.START).padding(Insets.symmetric(t.space(2), t.space(3)))
                .radius(t.radiusMd()).border(1, t.border()).background(t.card())
                .hover(Style.empty().background(k.hover())).transition(Kit.COLORS)
                .onPress(new Comment(n.path(), n.line(), n.removed(), n.quote()));
        return ui.row(card.grow(1)).padding(Insets.of(t.space(1), t.space(3), t.space(2), t.space(12)));
    }

    /** The note being written: a field, Cancel and Comment. */
    private static Node<Pad.Msg> writing(Note n, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var field = k.input(n.text(), "Comment on line " + n.line() + " for the agent", Write::new, true, Kit.Size.SM)
                .onKey("enter", new SaveNote()).onKey("escape", new CancelNote()).grow(1);
        var box = ui.row(field, k.button("Cancel", new CancelNote(), Kit.Variant.GHOST, Kit.Size.SM),
                        k.button("Comment", new SaveNote(), n.text().isBlank() ? Kit.Variant.SECONDARY
                                : Kit.Variant.PRIMARY, Kit.Size.SM))
                .gap(t.space(1.5f)).align(Align.CENTER).padding(Insets.all(t.space(2))).radius(t.radiusMd())
                .border(1, t.ring()).background(t.card());
        return ui.row(box.grow(1)).padding(Insets.of(t.space(1), t.space(3), t.space(2), t.space(12)));
    }

    /** The bottom bar: the notes and Send, then the commit message, Suggest, Commit and Create Pull Request. */
    private static Node<Pad.Msg> footer(Open d, boolean ready, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        int notes = d.all().size();
        var counted = notes == 0 ? "No comments yet" : notes == 1 ? "1 comment" : notes + " comments";
        var send = ui.row(k.icon(Icons.MESSAGE_SQUARE, 14).color(t.mutedForeground()),
                        k.text(counted, Type.SM).color(t.mutedForeground()).grow(1),
                        k.button(notes == 1 ? "Send Comment to Agent" : "Send Comments to Agent", new Send(),
                                notes > 0 ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY, Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER);
        var working = d.working();
        boolean canCommit = ready && working.isEmpty() && !d.message().isBlank();
        var commit = ui.row(
                        k.input(d.message(), "Commit message", Message::new, false, Kit.Size.SM)
                                .onKey("mod-enter", new Commit()).grow(1),
                        k.button(working.filter(w -> w.startsWith("Writing")).orElse("Suggest"), new Suggest(),
                                Kit.Variant.GHOST, Kit.Size.SM),
                        k.button(working.filter(w -> w.startsWith("Committing")).orElse("Commit"), new Commit(),
                                canCommit ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY, Kit.Size.SM),
                        k.button(working.filter(w -> w.startsWith("Pushing")).orElse("Create Pull Request"),
                                new PullRequest(), Kit.Variant.SECONDARY, Kit.Size.SM))
                .gap(t.space(1.5f)).align(Align.CENTER);
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        rows.add(send.key("send"));
        d.said().ifPresent(said -> rows.add(ui.row(k.icon(said.failed() ? Icons.WARNING : Icons.CHECK, 14)
                        .color(said.failed() ? t.destructive() : t.success()),
                k.text(said.text(), Type.SM).color(said.failed() ? t.destructive() : t.foreground()).grow(1))
                .gap(t.space(2)).align(Align.CENTER).key("said")));
        rows.add(commit.key("commit"));
        return ui.column(rows).gap(t.space(2)).padding(Insets.symmetric(t.space(3), t.space(4)));
    }
}
