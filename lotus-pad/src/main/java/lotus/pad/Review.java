package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.Border;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Cursor;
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
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.diff.Diffs;
import lotus.pad.diff.Ribbons;
import lotus.pad.diff.Unfold;
import lotus.pad.text.Memo;

/**
 * Reviewing a session's work (task 4.11): every file the agent changed in one dialog, hunk by hunk,
 * with comments on lines that go back to the agent as one request, then a commit of the session's
 * files and a pull request for the branch.
 *
 * <p>Values and pure functions (the notes, the request they make, the paths a commit takes); git
 * and the model are asked in commands. Queued notes live in the session’s chat view state and
 * survive closing the dialog.
 */
final class Review {

  private Review() {}

  /** How many diff lines the dialog draws at most, over all files. */
  static final int MAX_LINES = 4000;

  /** How much of the diff the model sees when asked for a commit message. */
  static final int PROMPT_DIFF = 12_000;

  /** Branches a pull request is not made from: the ones pull requests go into. */
  static final Set<String> MAIN_BRANCHES = Set.of("main", "master");

  /**
   * An immutable comment on a file, hunk or line of the agent’s change.
   *
   * @param path the file, relative to the session's folder
   * @param line the line's number in the corresponding side of the diff, or zero for a file
   * @param removed whether the line is one the agent removed
   * @param quote the diff text shown at the target
   * @param text the comment
   * @param range the unified diff header for a hunk, empty for other targets
   */
  record Note(String path, int line, boolean removed, String quote, String text, String range) {
    Note(String path, int line, boolean removed, String quote, String text) {
      this(path, line, removed, quote, text, "");
    }

    Note {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(quote, "quote");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(range, "range");
      if (path.isBlank()) {
        throw new IllegalArgumentException("a note needs a file");
      }
      if (line < 0) {
        throw new IllegalArgumentException("negative line: " + line);
      }
    }

    Note text(String t) {
      return new Note(path, line, removed, quote, t, range);
    }

    /** Whether this note names the same target as {@code o}. */
    boolean sameLine(Note o) {
      return path.equals(o.path) && line == o.line && removed == o.removed && range.equals(o.range);
    }

    /**
     * The order of notes: by file, then line, a removed line before the line that took its place.
     */
    static final Comparator<Note> ORDER =
        Comparator.comparing(Note::path)
            .thenComparingInt(Note::line)
            .thenComparing(n -> !n.removed())
            .thenComparing(Note::range);

    static Note file(String path) {
      return new Note(path, 0, false, "", "");
    }

    static Note line(String path, Diff.Line line) {
      boolean removed = line.kind() == Diff.Kind.REMOVED;
      return new Note(path, removed ? line.oldLine() : line.newLine(), removed, line.text(), "");
    }

    boolean file() {
      return line == 0 && range.isEmpty();
    }

    boolean includes(Diff.Hunk hunk) {
      return !range.isEmpty()
          ? range.equals(range(hunk))
          : hunk.lines().stream()
              .anyMatch(l ->
                  removed == (l.kind() == Diff.Kind.REMOVED)
                      && line == (removed ? l.oldLine() : l.newLine()));
    }

    static Note hunk(String path, Diff.Hunk hunk) {
      var excerpt = new StringBuilder();
      for (var line : hunk.lines()) {
        excerpt
            .append(
                switch (line.kind()) {
                  case ADDED -> '+';
                  case REMOVED -> '-';
                  case SAME -> ' ';
                })
            .append(line.text())
            .append('\n');
        if (excerpt.length() > 2400) {
          excerpt.setLength(2400);
          excerpt.append("\n…");
          break;
        }
      }
      return new Note(
          path, hunk.newStart(), false, excerpt.toString().stripTrailing(), "", range(hunk));
    }

    private static String range(Diff.Hunk hunk) {
      long oldCount = hunk.lines().stream().filter(l -> l.oldLine() > 0).count();
      long newCount = hunk.lines().stream().filter(l -> l.newLine() > 0).count();
      return "@@ -"
          + hunk.oldStart()
          + ","
          + oldCount
          + " +"
          + hunk.newStart()
          + ","
          + newCount
          + " @@";
    }
  }

  /**
   * The review dialog of session {@code session}.
   *
   * @param notes the queued comments in {@link Note#ORDER}, one per target at most
   * @param focus the target opened from a preview, if any
   * @param writing the comment being written, if any
   * @param message the commit message
   * @param working what runs now ("Committing…"), during which the buttons wait
   * @param said how the last commit, push or suggestion went, shown in the dialog (a toast would
   *     cover its buttons)
   * @param split whether the old and new code are shown side by side
   * @param git the side of the repository's changes shown in place of the session's, when opened
   *     from the Git page; comments on it go to the session as well
   * @param unfolded per path, the lines of its diff unfolded around the hunks ({@link
   *     Unfold#reveal})
   */
  record Open(
      String session,
      List<Note> notes,
      Optional<Note> writing,
      String message,
      Optional<String> working,
      Optional<Said> said,
      Optional<Note> focus,
      boolean split,
      Optional<GitSide> git,
      Map<String, List<Unfold.Span>> unfolded)
      implements Harness.Dialog {
    Open {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(git, "git");
      unfolded = Map.copyOf(unfolded);
      notes = notes.stream().sorted(Note.ORDER).toList();
      Objects.requireNonNull(writing, "writing");
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(working, "working");
      Objects.requireNonNull(said, "said");
    }

    static Open of(String session, List<Note> notes) {
      return new Open(
          session,
          notes,
          Optional.empty(),
          "",
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          false,
          Optional.empty(),
          Map.of());
    }

    /** Showing only {@code target}'s file, hunk or line, with no comment opened on it. */
    Open focus(Optional<Note> target) {
      return new Open(
          session, notes, Optional.empty(), message, working, said, target, split, git, unfolded);
    }

    /** Showing {@code side} of the repository's changes instead of the session's. */
    Open git(Optional<GitSide> side) {
      return new Open(
          session, notes, writing, message, working, said, focus, split, side, unfolded);
    }

    Open at(Optional<Note> target) {
      return new Open(session, notes, target, message, working, said, target, split, git, unfolded);
    }

    Open notes(List<Note> n) {
      return new Open(session, n, writing, message, working, said, focus, split, git, unfolded);
    }

    Open writing(Optional<Note> w) {
      return new Open(session, notes, w, message, working, said, focus, split, git, unfolded);
    }

    Open message(String text) {
      return new Open(session, notes, writing, text, working, said, focus, split, git, unfolded);
    }

    Open working(Optional<String> w) {
      return new Open(session, notes, writing, message, w, said, focus, split, git, unfolded);
    }

    /** With {@code more} of {@code path}'s lines unfolded. */
    Open unfold(String path, Unfold.Span more) {
      var next = new HashMap<>(unfolded);
      next.put(path, Unfold.reveal(unfolded.getOrDefault(path, List.of()), more));
      return new Open(session, notes, writing, message, working, said, focus, split, git, next);
    }

    Open split(boolean show) {
      return new Open(session, notes, writing, message, working, said, focus, show, git, unfolded);
    }

    /** Done working, saying how it went. */
    Open said(boolean failed, String text) {
      return new Open(
          session,
          notes,
          writing,
          message,
          Optional.empty(),
          Optional.of(new Said(failed, text)),
          focus,
          split,
          git,
          unfolded);
    }
  }

  /**
   * One side of a repository's changes, as the Git page lists them: what is staged against the last
   * commit, or what is not against the index (untracked files from nothing).
   *
   * @param top the repository's top folder, which the paths are relative to
   * @param staged whether it is the staged side
   * @param files each changed file with its text on both sides, by path
   */
  record GitSide(Path top, boolean staged, List<FileChange> files) {
    GitSide {
      Objects.requireNonNull(top, "top");
      files = files.stream().sorted(Comparator.comparing(FileChange::path)).toList();
    }
  }

  /** How something went: a failure or not, in a sentence. */
  record Said(boolean failed, String text) {
    Said {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Messages of the review dialog. */
  sealed interface Msg extends Pad.Msg
      permits Show,
          Comment,
          Write,
          SaveNote,
          CancelNote,
          RemoveNote,
          Send,
          Message,
          Suggest,
          Suggested,
          Commit,
          Committed,
          PullRequest,
          Pushed,
          OpenAt,
          SetSplit,
          GitRead,
          ShowAll,
          Expand {}

  /** Open the review at the supplied file, hunk or line. */
  record OpenAt(String session, Note target) implements Msg {}

  /**
   * One side of the repository's changes was read for the Git page's {@code path}: the dialog opens
   * on them, at that file, for the current session's comments.
   */
  record GitRead(String path, Result<GitSide> side) implements Msg {}

  /** Show every file of the dialog again, after it opened at one. */
  record ShowAll() implements Msg {}

  /** Open the dialog for the current session. */
  record Show() implements Msg {}

  /**
   * Unfold the lines {@code [from, to)} of {@code path}'s diff, folded away between or around its
   * hunks.
   */
  record Expand(String path, int from, int to) implements Msg {}

  /** Switch the open dialog's diff layout. */
  record SetSplit(boolean split) implements Msg {}

  /** Start a comment on a line (or edit the one there). */
  record Comment(Note target) implements Msg {}

  /** The comment being written changed. */
  record Write(String text) implements Msg {}

  /** Keep the comment being written. */
  record SaveNote() implements Msg {}

  /** Drop the comment being written. */
  record CancelNote() implements Msg {}

  /** Drop the {@code index}th note. */
  record RemoveNote(int index) implements Msg {}

  /** Send the notes to the agent as one request. */
  record Send() implements Msg {}

  /** The commit message changed. */
  record Message(String text) implements Msg {}

  /** Ask the model for a commit message. */
  record Suggest() implements Msg {}

  /** The model's commit message for session {@code session}, or why there is none. */
  record Suggested(String session, Result<String> answer) implements Msg {}

  /** Commit the session's files. */
  record Commit() implements Msg {}

  /** The commit of session {@code session}'s files: its id, or why it failed. */
  record Committed(String session, Result<String> outcome) implements Msg {}

  /** Push the branch and open its pull request page. */
  record PullRequest() implements Msg {}

  /** The push: the branch and the pull request page, or why it failed. */
  record Pushed(Result<Pushing> outcome) implements Msg {}

  /** A pushed branch and its pull request page, when the remote's site is known. */
  record Pushing(String branch, Optional<String> page) {}

  // ---- pure
  // -------------------------------------------------------------------------------------------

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
   * The request the notes make: each note's file and line, the line quoted and the comment, in
   * {@link Note#ORDER}. Pure; the law is that every note's place and comment are in it, in that
   * order.
   */
  static String request(List<Note> notes) {
    var sorted = notes.stream().sorted(Note.ORDER).toList();
    var out =
        new StringBuilder(
            sorted.size() == 1
                ? "A review comment on your changes; please address it:\n"
                : "Review comments on your changes; please address each:\n");
    for (var n : sorted) {
      out.append('\n').append(place(n)).append('\n');
      if (!n.file()) {
        out.append("> ").append(n.quote().strip().replace("\n", "\n> ")).append('\n');
      }
      out.append(n.text().strip()).append('\n');
    }
    return out.toString();
  }

  /**
   * Where a note is, as the request writes it: {@code path:line}, and whether the line was removed.
   * Pure.
   */
  static String place(Note n) {
    if (!n.range().isEmpty()) {
      return n.path() + " " + n.range();
    }
    return n.file()
        ? n.path()
        : n.path() + ":" + n.line() + (n.removed() ? " (a line you removed)" : "");
  }

  /**
   * The paths a commit of the session takes, relative to the repository's top {@code top}: those of
   * {@code changed} (relative to the session's folder {@code folder}) that git lists in {@code
   * status}, a file inside an untracked folder included. Pure; the law is that each is both the
   * session's and git's.
   */
  static List<String> paths(Path folder, Path top, Collection<String> changed, Git.Status status) {
    var listed =
        status.entries().stream().map(Git.Entry::path).toList(); // an untracked folder ends in "/"
    var out = new ArrayList<String>();
    for (var p : changed) {
      var file = folder.resolve(p).normalize();
      if (!file.startsWith(top)) {
        continue;
      }
      var rel = top.relativize(file).toString().replace('\\', '/');
      boolean seen =
          listed.stream().anyMatch(l -> l.equals(rel) || l.endsWith("/") && rel.startsWith(l));
      if (seen && !out.contains(rel)) {
        out.add(rel);
      }
    }
    out.sort(Comparator.naturalOrder());
    return List.copyOf(out);
  }

  /**
   * What the model is asked for a commit message: the diff of the session's files, cut at {@link
   * #PROMPT_DIFF}.
   */
  static String suggestion(String title, Collection<FileChange> changes) {
    var diff = new StringBuilder();
    for (var c : changes.stream().sorted(Comparator.comparing(FileChange::path)).toList()) {
      diff.append("--- a/").append(c.path()).append("\n+++ b/").append(c.path()).append('\n');
      for (var h : Diff.hunks(Diff.lines(c.before(), c.after()), 3)) {
        diff.append("@@ -").append(h.oldStart()).append(" +").append(h.newStart()).append(" @@\n");
        for (var l : h.lines()) {
          diff.append(
                  switch (l.kind()) {
                    case ADDED -> '+';
                    case REMOVED -> '-';
                    case SAME -> ' ';
                  })
              .append(l.text())
              .append('\n');
        }
      }
      if (diff.length() > PROMPT_DIFF) {
        break;
      }
    }
    var cut =
        diff.length() > PROMPT_DIFF
            ? diff.substring(0, PROMPT_DIFF) + "\n… (cut)"
            : diff.toString();
    return """
    Write a git commit message for these changes, made for the request "%s". Answer with the message \
    only: a summary line under 72 characters in the imperative, then, if it helps, a blank line and a \
    few lines on why. No code fences, no quotes.

    %s\
    """
        .formatted(title, cut);
  }

  /**
   * The model's answer as a commit message: without a code fence or quotes around it, stripped.
   * Pure.
   */
  static String message(String answer) {
    var t = answer.replace("\r", "").strip();
    if (t.startsWith("```")) {
      int nl = t.indexOf('\n');
      t = nl < 0 ? "" : t.substring(nl + 1);
      int end = t.lastIndexOf("```");
      t = end < 0 ? t : t.substring(0, end);
      t = t.strip();
    }
    if (t.length() > 1
        && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("'") && t.endsWith("'"))) {
      t = t.substring(1, t.length() - 1).strip();
    }
    return t;
  }

  /**
   * Why a pull request cannot be made from branch {@code branch} ({@code ""} when detached), if it
   * cannot. Pure.
   */
  static Optional<String> noPullRequest(String branch) {
    if (branch.isEmpty()) {
      return Optional.of("The work is not on a branch. Make one in the Git panel first.");
    }
    if (MAIN_BRANCHES.contains(branch.toLowerCase(Locale.ROOT))) {
      return Optional.of(
          "A pull request needs a branch of its own, and this is "
              + branch
              + ". Make one in the Git panel first.");
    }
    return Optional.empty();
  }

  // ---- update
  // -----------------------------------------------------------------------------------------

  private static Optional<Open> open(Pad.Model m) {
    return m.harness().dialog().filter(d -> d instanceof Open).map(d -> (Open) d);
  }

  private static Pad.Model with(Pad.Model m, Open d) {
    var h = m.harness();
    return m.harness(
        h.layout(h.layout().chat(h.layout().chat().review(d.session(), d.notes())))
            .dialog(Optional.of(d)));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var h = m.harness();
    if (msg instanceof OpenAt(var id, var target) && h.session().id().equals(id)) {
      var d =
          open(m)
              .filter(shown -> shown.session().equals(id))
              .orElseGet(() -> Open.of(id, h.layout().chat().review(id)));
      return Next.of(with(m, d.at(Optional.of(edit(d, target)))));
    }
    if (msg instanceof Show) {
      var session = h.session();
      var notes = h.layout().chat().review(session.id());
      if (session.changes().isEmpty() && notes.isEmpty()) {
        return Toasts.show(
            m,
            Kit.Tone.INFO,
            "Nothing to review",
            "The agent has not changed any files in this session.");
      }
      return Next.of(
          with(
              m,
              open(m)
                  .filter(d -> d.session().equals(session.id()))
                  .map(d -> d.at(Optional.empty()).git(Optional.empty()))
                  .orElseGet(() -> Open.of(session.id(), notes))));
    }
    if (msg instanceof GitRead(var path, var side)) {
      return side.fold(
          g -> {
            if (g.files().isEmpty()) {
              return Toasts.show(
                  m, Kit.Tone.INFO, "Nothing to review", "Git lists no changes on this side.");
            }
            var id = h.session().id();
            var at =
                g.files().stream().anyMatch(c -> c.path().equals(path))
                    ? Optional.of(Note.file(path))
                    : Optional.<Note>empty();
            var base =
                open(m)
                    .filter(d -> d.session().equals(id))
                    .orElseGet(() -> Open.of(id, h.layout().chat().review(id)));
            return Next.of(with(m, base.focus(at).git(Optional.of(g))));
          },
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the changes", e));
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
      case Show _, OpenAt _, GitRead _ -> Next.of(m);
      case ShowAll() -> Next.of(with(m, d.at(Optional.empty())));
      case SetSplit(var split) -> Next.of(m.harness(h.dialog(Optional.of(d.split(split)))));
      case Expand(var path, var from, var to) ->
          from < 0 || to < from
              ? Next.of(m)
              : Next.of(
                  m.harness(h.dialog(Optional.of(d.unfold(path, new Unfold.Span(from, to))))));
      case Comment(var target) -> Next.of(with(m, d.writing(Optional.of(edit(d, target)))));
      case Write(var text) -> Next.of(with(m, d.writing(d.writing().map(w -> w.text(text)))));
      case SaveNote() -> {
        var w = d.writing();
        if (w.isEmpty()) {
          yield Next.of(m);
        }
        var kept =
            w.get().text().isBlank()
                ? d.notes().stream()
                    .filter(n -> !n.sameLine(w.get()))
                    .toList() // an emptied comment goes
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
        var notes = d.notes();
        if (notes.isEmpty() || session.isEmpty()) {
          yield Next.of(m);
        }
        if (!h.session().id().equals(d.session())) {
          yield Next.of(
              with(
                  m,
                  d.said(
                      true,
                      "Another session is open: go back to this one to send it"
                          + " your comments.")));
        }
        if (!h.ready() && !h.session().busy()) {
          yield Connect.ask(m, msg);
        }
        var cleared = with(m, d.notes(List.of()));
        if (d.writing().filter(w -> !w.text().isBlank()).isEmpty()) {
          cleared = cleared.harness(cleared.harness().dialog(Optional.empty()));
        }
        var sent = Harness.submit(cleared, request(notes), env);
        yield Next.of(sent.state().harness(sent.state().harness().draft(h.draft())), sent.cmd());
      }
      case Message(var text) -> Next.of(with(m, d.message(text)));
      case Suggest() -> {
        if (d.working().isPresent() || session.isEmpty()) {
          yield Next.of(m);
        }
        if (!h.ready()) {
          yield Connect.ask(m, msg);
        }
        var prompt = suggestion(session.get().title(), session.get().changes().values());
        var port = env.agent();
        var id = d.session();
        yield Next.of(
            with(m, d.working(Optional.of("Writing a message…"))),
            Cmd.perform(() -> port.summarize(root, prompt), r -> new Suggested(id, r)));
      }
      case Suggested(var id, var answer) -> {
        if (!id.equals(d.session())) {
          yield Next.of(m);
        }
        yield Next.of(
            with(
                m,
                answer.fold(
                    a -> {
                      var text = message(a);
                      return text.isEmpty()
                          ? d.said(true, "The model wrote no message.")
                          : d.working(Optional.empty()).message(text);
                    },
                    e -> d.said(true, "Could not write a message: " + e))));
      }
      case Commit() -> {
        if (d.working().isPresent() || d.message().isBlank() || session.isEmpty()) {
          yield Next.of(m);
        }
        if (session.get().busy()) {
          yield Next.of(
              with(
                  m,
                  d.said(
                      true,
                      "The agent is still working: commit once its turn ends, so"
                          + " the commit has all of its changes.")));
        }
        var git = env.git();
        var changed = List.copyOf(session.get().changes().keySet());
        var text = d.message().strip();
        var id = d.session();
        yield Next.of(
            with(m, d.working(Optional.of("Committing…"))),
            Cmd.perform(
                () -> {
                  var folder = root.toRealPath();
                  var top =
                      git.root(folder)
                          .orElseThrow(() ->
                              new IOException(
                                  "The session's folder is not in a" + " git repository."));
                  var paths = paths(folder, top, changed, git.status(top));
                  if (paths.isEmpty()) {
                    throw new IOException("Git sees no changes in the files the agent changed.");
                  }
                  git.stage(top, paths);
                  return git.commit(top, text, false);
                },
                r -> new Committed(id, r)));
      }
      case Committed(var id, var outcome) when id.equals(d.session()) -> {
        if (outcome instanceof Result.Err<String>(var e)) {
          yield Next.of(with(m, d.said(true, "Could not commit: " + e)));
        }
        var oid = ((Result.Ok<String>) outcome).value();
        var next =
            with(
                m,
                d.message("")
                    .said(
                        false,
                        "Committed "
                            + FileGit.shortId(oid)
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
        yield Next.of(
            with(m, d.working(Optional.of("Pushing…"))),
            Cmd.perform(
                () -> {
                  var folder = root.toRealPath();
                  var top =
                      git.root(folder)
                          .orElseThrow(() ->
                              new IOException(
                                  "The session's folder is not in a" + " git repository."));
                  var branch = git.status(top).head().branch();
                  var why = noPullRequest(branch);
                  if (why.isPresent()) {
                    throw new IOException(why.get());
                  }
                  var remotes = git.remotes(top);
                  var remote =
                      remotes.stream()
                          .filter(r -> r.name().equals("origin"))
                          .findFirst()
                          .or(() -> remotes.stream().findFirst())
                          .orElseThrow(
                              () -> new IOException("The repository has no remote to push to."));
                  git.push(top, remote.name(), branch);
                  var page = Permalink.pullRequest(remote.url(), branch);
                  if (page.isPresent()) {
                    shell.browse(page.get());
                  }
                  return new Pushing(branch, page);
                },
                Pushed::new));
      }
      case Pushed(var outcome) ->
          Next.of(
              with(
                  m,
                  outcome.fold(
                      p ->
                          d.said(
                              false,
                              "Pushed "
                                  + p.branch()
                                  + "; "
                                  + (p.page().isPresent()
                                      ? "its pull request page is open in the browser."
                                      : "open a pull request on the remote's site, whose address"
                                          + " Lotuspad does not know.")),
                      e -> d.said(true, "Could not push: " + e))));
    };
  }

  /** A commit that ended with the dialog closed: a toast says how it went. */
  private static Next<Pad.Model, Pad.Msg> committed(
      Pad.Model m, String id, Result<String> outcome, Pad.Env env) {
    if (outcome instanceof Result.Err<String>(var e)) {
      return Toasts.show(m, Kit.Tone.ERROR, "Could not commit", e);
    }
    var oid = ((Result.Ok<String>) outcome).value();
    var next = accepted(m, id, env);
    var shown =
        Toasts.show(
            next.state(),
            Kit.Tone.SUCCESS,
            "Committed " + FileGit.shortId(oid),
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
    var kept =
        s.isPresent() ? Harness.keep(Next.of(next), id, env) : Next.<Pad.Model, Pad.Msg>of(next);
    var read = GitPanel.reread(kept.state(), env);
    return Next.of(read.state(), kept.cmd().combine(read.cmd()));
  }

  private static Next<Pad.Model, Pad.Msg> pushed(Pad.Model m, Result<Pushing> outcome) {
    return outcome.fold(
        p ->
            p.page()
                .map(page ->
                    Toasts.show(
                        m,
                        Kit.Tone.SUCCESS,
                        "Pushed " + p.branch(),
                        "The pull request page is open in the browser.",
                        Optional.of(new Toasts.Action("Open Again", new Code.OpenLink(page)))))
                .orElseGet(() ->
                    Toasts.show(
                        m,
                        Kit.Tone.SUCCESS,
                        "Pushed " + p.branch(),
                        "Open a pull request on the remote's site: its address is not one Lotuspad"
                            + " knows.")),
        e -> Toasts.show(m, Kit.Tone.ERROR, "Could not push", e));
  }

  private static Note edit(Open d, Note target) {
    return d.notes().stream().filter(n -> n.sameLine(target)).findFirst().orElse(target);
  }

  // ---- view
  // -------------------------------------------------------------------------------------------

  /**
   * The dialog: each file the agent changed with its hunks and the notes on its lines, then send
   * and commit.
   */
  static Node<Pad.Msg> dialog(Pad.Model m, Open d, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var s = m.harness().byId(d.session());
    var changes =
        d.git()
            .map(GitSide::files)
            .orElseGet(() ->
                s.map(x ->
                        x.changes().values().stream()
                            .filter(c -> !c.reviewed())
                            .sorted(Comparator.comparing(FileChange::path))
                            .toList())
                    .orElse(List.of()));
    boolean busy = s.map(Session::busy).orElse(true);
    int added = 0;
    int removed = 0;
    for (var c : changes) {
      var n = Diffs.counts(c);
      added += n[0];
      removed += n[1];
    }
    var subtitle =
        d.git()
            .map(g ->
                (g.staged() ? "Staged changes in " : "Changes in ")
                    + (g.top().getFileName() == null
                        ? g.top().toString()
                        : g.top().getFileName().toString()))
            .orElseGet(() -> s.map(Session::title).orElse(""));
    var title =
        ui.column(
                k.text("Review changes", Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground()),
                k.text(
                        subtitle + (changes.isEmpty() ? "" : " · Click a line to comment on it"),
                        Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .grow(1);
    var counts =
        changes.isEmpty()
            ? ui.row()
            : ui.row(
                    k.text(changes.size() + (changes.size() == 1 ? " file" : " files"), Type.SM)
                        .color(t.mutedForeground()),
                    k.text("+" + added, Type.SM).color(t.success()),
                    k.text("−" + removed, Type.SM).color(t.destructive()))
                .gap(t.space(1.5f))
                .align(Align.CENTER);
    Node<Pad.Msg> all =
        d.focus().isPresent()
            ? k.button(
                "All changes",
                d.git().isPresent() ? new ShowAll() : new Show(),
                Kit.Variant.GHOST,
                Kit.Size.SM)
            : ui.row();
    var layout =
        k.segmented(
            k.segment("Unified", !d.split(), new SetSplit(false)),
            k.segment("Split", d.split(), new SetSplit(true)));
    var header =
        ui.row(
                k.icon(Icons.GIT_PULL_REQUEST, 16).color(t.foreground()),
                title.giveUp(1),
                all,
                layout,
                counts,
                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    Node<Pad.Msg> body;
    var visible =
        changes.stream()
            .filter(c -> d.focus().isEmpty() || d.focus().get().path().equals(c.path()))
            .toList();
    if (visible.isEmpty()) {
      body =
          ui.column(
                  d.writing()
                      .<Node<Pad.Msg>>map(n -> writing(n, k))
                      .orElseGet(() ->
                          k.muted(
                              d.git().isPresent()
                                  ? "Git lists no changes on this side."
                                  : s.isEmpty()
                                      ? "The session is closed."
                                      : "Everything the agent changed is reviewed. Commit it, or"
                                          + " push it for a pull request.")))
              .padding(Insets.all(t.space(6)))
              .grow(1)
              .scrollY();
    } else {
      body =
          ui.column(
                  ui.column(
                          files(
                              d,
                              visible,
                              m.colours(t),
                              m.prefs().codeSize(),
                              d.git().isEmpty() && s.isPresent() && !busy,
                              k))
                      .gap(t.space(4))
                      .padding(Insets.all(t.space(4)))
                      .windowed())
              .grow(1)
              .scrollY()
              .key(d.focus().map(Review::place).orElse("review-" + d.session()));
    }
    var panel =
        ui.column(header, k.separator(), body, k.separator(), footer(d, s.isPresent() && !busy, k))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    var centered =
        ui.column(panel.width(d.split() ? 1800 : 1320).grow(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, d.split() ? 0 : t.space(5)));
    return k.modal(scrim, centered, Align.STRETCH);
  }

  /**
   * The width of the split view's gutter, where bands join each run of changes across the two
   * sides.
   */
  static final float GUTTER = 56;

  /**
   * Each file: a header with its counts and buttons, then its hunks with their lines and notes, the
   * lines unfolded around them, and a row for each run still folded away. {@code actions} puts Keep
   * and Revert on each hunk.
   */
  private static List<Node.Keyed<Pad.Msg>> files(
      Open d,
      List<FileChange> changes,
      SyntaxTheme syntax,
      float size,
      boolean actions,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    int budget = MAX_LINES;
    for (var c : changes) {
      var key =
          new FileKey(
              c,
              budget,
              d.session(),
              d.git().isPresent(),
              d.split(),
              d.focus(),
              d.writing().filter(n -> n.path().equals(c.path())),
              d.unfolded().getOrDefault(c.path(), List.of()),
              syntax,
              size,
              actions,
              k.theme());
      var drawn = DRAWN.get(key, x -> file(d, c, x.budget(), syntax, size, actions, k));
      out.add(drawn.node());
      budget = drawn.left();
      if (budget <= 0) {
        break;
      }
    }
    return out;
  }

  /**
   * What one file's drawing reads: its change, the lines left to show, and the parts of the review
   * about it. Two frames with equal keys draw the same file, so the same nodes are handed back and
   * laid out once.
   */
  private record FileKey(
      FileChange change,
      int budget,
      String session,
      boolean git,
      boolean split,
      Optional<Note> focus,
      Optional<Note> writing,
      List<Unfold.Span> unfolded,
      SyntaxTheme syntax,
      float size,
      boolean actions,
      Theme theme) {}

  /** A file drawn, and the lines still left to show after it. */
  private record Drawn(Node.Keyed<Pad.Msg> node, int left) {}

  /** The files drawn lately, bounded in entries and in the characters of their changes. */
  private static final Memo<FileKey, Drawn> DRAWN =
      new Memo<>(
          1024, 16_000_000, key -> key.change().before().length() + key.change().after().length());

  /** File {@code c} drawn with {@code budget} lines left to show. */
  private static Drawn file(
      Open d,
      FileChange c,
      int budget,
      SyntaxTheme syntax,
      float size,
      boolean actions,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var counts = Diffs.counts(c);
    var name =
        c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
    var code = DiffCode.dense(c.path(), syntax, size);
    var head =
        ui.row(
                PadView.fileGlyph(k, name, PadView.GLYPH),
                k.text(c.path(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1),
                k.text("+" + counts[0], Type.XS).color(t.success()),
                k.text("−" + counts[1], Type.XS).color(t.destructive()),
                k.button(
                    "Open",
                    d.git().isPresent()
                        ? new GitPanel.OpenFile(c.path())
                        : new Harness.OpenInEditor(c.path()),
                    Kit.Variant.GHOST,
                    Kit.Size.XS))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.symmetric(0, t.space(3)))
            .background(t.muted().withAlpha(0.5));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    rows.add(head.key("head"));
    var all = Diffs.hunks(c);
    var hunks = new ArrayList<Diff.Hunk>();
    var indices = new ArrayList<Integer>();
    for (int i = 0; i < all.size(); i++) {
      var hunk = all.get(i);
      if (d.focus().filter(n -> !n.file()).map(n -> n.includes(hunk)).orElse(true)) {
        hunks.add(hunk);
        indices.add(i);
      }
    }
    var file = Note.file(c.path());
    if (d.writing().filter(file::sameLine).isPresent() || hunks.isEmpty()) {
      d.writing()
          .filter(n -> n.path().equals(c.path()))
          .ifPresent(n -> rows.add(writing(n, k).key("file-note")));
    }
    if (d.split() && !hunks.isEmpty()) {
      rows.add(
          ui.row(sideTitle("Before", k), ui.row().width(GUTTER), sideTitle("After", k))
              .background(t.muted().withAlpha(0.5))
              .key("sides"));
    }
    var lines = Diffs.lines(c);
    var pieces =
        hunks.isEmpty()
            ? List.<Unfold.Piece>of()
            : Unfold.pieces(
                lines.size(),
                Unfold.spans(lines, hunks),
                d.unfolded().getOrDefault(c.path(), List.of()));
    for (var piece : pieces) {
      switch (piece) {
        case Unfold.Hunk(var i, var span) -> {
          var hunk = hunks.get(i);
          var at = Note.hunk(c.path(), hunk);
          var hunkKey = "hunk-" + at.range();
          var act = actions ? Optional.of(indices.get(i)) : Optional.<Integer>empty();
          var top = new ArrayList<Node.Keyed<Pad.Msg>>();
          top.add(
              k.text(at.range(), Type.XS)
                  .fontFamily(t.fonts().mono())
                  .color(t.info())
                  .key("range"));
          top.add(ui.spacer().key("space"));
          if (!d.split()) {
            act.ifPresent(index -> top.addAll(hunkActions(d, c.path(), index, k)));
          }
          top.add(
              k.button("Comment on hunk", new Comment(at), Kit.Variant.GHOST, Kit.Size.XS)
                  .key("comment"));
          rows.add(
              ui.row(top)
                  .gap(t.space(1))
                  .align(Align.CENTER)
                  .padding(Insets.symmetric(t.space(0.5f), t.space(3)))
                  .background(t.info().withAlpha(0.10))
                  .key(hunkKey));
          d.writing()
              .filter(at::sameLine)
              .ifPresent(n -> rows.add(writing(n, k).key(hunkKey + "-note")));
          var shown = hunk.lines().subList(0, Math.min(hunk.lines().size(), budget));
          if (d.split()) {
            ribbonRows(rows, d, c.path(), hunkKey, code, shown, act, k);
          } else {
            unifiedRows(rows, d, c.path(), hunkKey, code, shown, k);
          }
          budget -= shown.size();
        }
        case Unfold.Shown(var span) -> {
          var shown =
              lines.subList(span.from(), Math.min(span.to(), span.from() + Math.max(0, budget)));
          var key = "unfolded-" + span.from();
          if (d.split()) {
            alignedRows(rows, d, c.path(), key, code, shown, k);
          } else {
            unifiedRows(rows, d, c.path(), key, code, shown, k);
          }
          budget -= shown.size();
        }
        case Unfold.Hidden hidden ->
            rows.add(folded(c.path(), hidden, code.row(), k).key("folded-" + hidden.span().from()));
      }
      if (budget <= 0) {
        rows.add(k.muted("… more lines: open the file to see them").key("more"));
        break;
      }
    }
    return new Drawn(
        ui.column(rows)
            .background(code.page(k))
            .radius(t.radiusMd())
            .border(1, t.border())
            .clip()
            .key(c.path()),
        budget);
  }

  /** Asks before the agent's change in hunk {@code index} of {@code path} is reverted. */
  private static Pad.Msg revertAsk(Open d, String path, int index) {
    return new Alerts.Ask(
        new Alerts.Alert(
            "Revert this hunk?",
            "Its lines in "
                + path
                + " go back to what they were"
                + " before the agent changed them.",
            "Revert",
            new Harness.RejectHunk(d.session(), path, index)));
  }

  /**
   * Keep and Revert for hunk {@code index} of {@code path}: the agent's change stays, or goes from
   * the file.
   */
  private static List<Node.Keyed<Pad.Msg>> hunkActions(
      Open d, String path, int index, Kit<Pad.Msg> k) {
    return List.of(
        k.iconButton(
                Icons.CHECK,
                new Harness.AcceptHunk(d.session(), path, index),
                Kit.Size.XS,
                "Keep this hunk")
            .key("keep"),
        k.iconButton(Icons.UNDO, revertAsk(d, path, index), Kit.Size.XS, "Revert this hunk")
            .key("revert"));
  }

  /**
   * A run of lines folded away: arrows unfold {@link Unfold#STEP} lines up or down, or all of a
   * short run.
   */
  private static Node.Box<Pad.Msg> folded(
      String path, Unfold.Hidden hidden, float row, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var span = hidden.span();
    int n = span.size();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (n <= Unfold.STEP) {
      parts.add(
          k.iconButton(
                  Icons.CHEVRONS_UP_DOWN,
                  new Expand(path, span.from(), span.to()),
                  Kit.Size.XS,
                  "Show " + n + (n == 1 ? " hidden line" : " hidden lines"))
              .key("all"));
    } else {
      if (hidden.below()) {
        var up = span.up();
        parts.add(
            k.iconButton(
                    Icons.ARROW_UP, new Expand(path, up.from(), up.to()), Kit.Size.XS, "Expand up")
                .key("up"));
      }
      if (hidden.above()) {
        var down = span.down();
        parts.add(
            k.iconButton(
                    Icons.ARROW_DOWN,
                    new Expand(path, down.from(), down.to()),
                    Kit.Size.XS,
                    "Expand down")
                .key("down"));
      }
    }
    parts.add(
        k.text(n + (n == 1 ? " line hidden" : " lines hidden"), Type.XS)
            .color(t.mutedForeground())
            .key("count"));
    parts.add(ui.spacer().key("space"));
    if (n > Unfold.STEP) {
      parts.add(
          k.button(
                  "Show all",
                  new Expand(path, span.from(), span.to()),
                  Kit.Variant.GHOST,
                  Kit.Size.XS)
              .key("show-all"));
    }
    return ui.row(parts)
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(Math.max(row, t.space(6)))
        .padding(Insets.symmetric(0, t.space(2)))
        .background(t.info().withAlpha(0.06));
  }

  private static Node.Box<Pad.Msg> sideTitle(String label, Kit<Pad.Msg> k) {
    return k.ui()
        .row(k.text(label, Type.XS).color(k.theme().mutedForeground()))
        .padding(Insets.symmetric(k.theme().space(1), k.theme().space(3)))
        .width(0)
        .grow(1);
  }

  private static void unifiedRows(
      List<Node.Keyed<Pad.Msg>> rows,
      Open d,
      String path,
      String hunkKey,
      DiffCode code,
      List<Diff.Line> lines,
      Kit<Pad.Msg> k) {
    var rendered = code.rows(lines, DiffCode.Layout.UNIFIED, k);
    for (int i = 0; i < lines.size(); i++) {
      var note = Note.line(path, lines.get(i));
      var key = hunkKey + "-line-" + i;
      rows.add(commentCell(rendered.get(i), note, k).key(key));
      d.writing()
          .filter(note::sameLine)
          .ifPresent(n -> rows.add(writing(n, k).key(hunkKey + "-note-" + place(n))));
    }
  }

  /** One aligned row of a hunk. An empty side represents a line present only on the other side. */
  record SplitRow(Optional<Diff.Line> before, Optional<Diff.Line> after) {}

  /**
   * Align context on both sides and pair removals with additions in each run, keeping each side in
   * source order.
   */
  static List<SplitRow> split(List<Diff.Line> lines) {
    var rows = new ArrayList<SplitRow>();
    int i = 0;
    while (i < lines.size()) {
      var line = lines.get(i);
      if (line.kind() == Diff.Kind.SAME) {
        rows.add(new SplitRow(Optional.of(line), Optional.of(line)));
        i++;
        continue;
      }
      var before = new ArrayList<Diff.Line>();
      var after = new ArrayList<Diff.Line>();
      while (i < lines.size() && lines.get(i).kind() != Diff.Kind.SAME) {
        var change = lines.get(i++);
        (change.kind() == Diff.Kind.REMOVED ? before : after).add(change);
      }
      for (int j = 0; j < Math.max(before.size(), after.size()); j++) {
        rows.add(
            new SplitRow(
                j < before.size() ? Optional.of(before.get(j)) : Optional.empty(),
                j < after.size() ? Optional.of(after.get(j)) : Optional.empty()));
      }
    }
    return List.copyOf(rows);
  }

  /** Lines drawn row by row on both sides with an empty gutter between: unfolded context. */
  private static void alignedRows(
      List<Node.Keyed<Pad.Msg>> rows,
      Open d,
      String path,
      String hunkKey,
      DiffCode code,
      List<Diff.Line> lines,
      Kit<Pad.Msg> k) {
    var before = code.rows(lines, DiffCode.Layout.BEFORE, k).iterator();
    var after = code.rows(lines, DiffCode.Layout.AFTER, k).iterator();
    var ui = k.ui();
    int i = 0;
    for (var pair : split(lines)) {
      var left = pair.before().map(line -> Note.line(path, line));
      var right = pair.after().map(line -> Note.line(path, line));
      var oldCell = left.map(n -> commentCell(before.next(), n, k)).orElseGet(ui::row);
      var newCell = right.map(n -> commentCell(after.next(), n, k)).orElseGet(ui::row);
      rows.add(
          ui.row(
                  oldCell.width(0).grow(1).clip(),
                  ui.row().width(GUTTER),
                  newCell.width(0).grow(1).clip())
              .key(hunkKey + "-split-" + i++));
      d.writing()
          .filter(
              n -> left.filter(n::sameLine).isPresent() || right.filter(n::sameLine).isPresent())
          .ifPresent(n -> rows.add(writing(n, k).key(hunkKey + "-note-" + place(n))));
    }
  }

  /**
   * A hunk side by side: each side's lines in a column of its own, joined across the gutter by a
   * band for each run of changes ({@link Ribbons}), with Keep and Revert at the first band when
   * {@code act} names the hunk. A comment being written on one of its lines opens below it: the
   * hunk is drawn in two parts with the comment between, cut under the line, or under the end of
   * its run of changes when it is changed, so no band is cut.
   */
  private static void ribbonRows(
      List<Node.Keyed<Pad.Msg>> rows,
      Open d,
      String path,
      String hunkKey,
      DiffCode code,
      List<Diff.Line> lines,
      Optional<Integer> act,
      Kit<Pad.Msg> k) {
    var before = code.rows(lines, DiffCode.Layout.BEFORE, k);
    var after = code.rows(lines, DiffCode.Layout.AFTER, k);
    var note =
        d.writing().filter(n -> lines.stream().anyMatch(l -> Note.line(path, l).sameLine(n)));
    if (note.isEmpty()) {
      rows.add(sides(d, path, code.row(), lines, before, after, act, k).key(hunkKey + "-sides"));
      return;
    }
    int cut = cut(lines, path, note.get());
    var head = lines.subList(0, cut);
    var tail = lines.subList(cut, lines.size());
    int left = (int) head.stream().filter(l -> l.kind() != Diff.Kind.ADDED).count();
    int right = (int) head.stream().filter(l -> l.kind() != Diff.Kind.REMOVED).count();
    boolean headActs = head.stream().anyMatch(l -> l.kind() != Diff.Kind.SAME);
    rows.add(
        sides(
                d,
                path,
                code.row(),
                head,
                before.subList(0, left),
                after.subList(0, right),
                headActs ? act : Optional.empty(),
                k)
            .key(hunkKey + "-sides"));
    rows.add(writing(note.get(), k).key(hunkKey + "-note-" + place(note.get())));
    if (!tail.isEmpty()) {
      rows.add(
          sides(
                  d,
                  path,
                  code.row(),
                  tail,
                  before.subList(left, before.size()),
                  after.subList(right, after.size()),
                  headActs ? Optional.empty() : act,
                  k)
              .key(hunkKey + "-sides-rest"));
    }
  }

  /**
   * Where a split hunk is cut for a comment on {@code note}'s line: after the line when it is
   * unchanged, else after the run of changes it is in. Pure.
   */
  static int cut(List<Diff.Line> lines, String path, Note note) {
    int i = 0;
    while (i < lines.size() && !Note.line(path, lines.get(i)).sameLine(note)) {
      i++;
    }
    if (i == lines.size()) {
      return lines.size();
    }
    if (lines.get(i).kind() == Diff.Kind.SAME) {
      return i + 1;
    }
    while (i < lines.size() && lines.get(i).kind() != Diff.Kind.SAME) {
      i++;
    }
    return i;
  }

  /**
   * {@code lines} side by side, drawn as {@code before} and {@code after} rows {@code row} pixels
   * tall, with their bands between.
   */
  private static Node.Box<Pad.Msg> sides(
      Open d,
      String path,
      float row,
      List<Diff.Line> lines,
      List<Node.Box<Pad.Msg>> before,
      List<Node.Box<Pad.Msg>> after,
      Optional<Integer> act,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var left = new ArrayList<Node.Keyed<Pad.Msg>>();
    var right = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var line : lines) {
      var note = Note.line(path, line);
      if (line.kind() != Diff.Kind.ADDED) {
        left.add(commentCell(before.get(left.size()), note, k).key(left.size()));
      }
      if (line.kind() != Diff.Kind.REMOVED) {
        right.add(commentCell(after.get(right.size()), note, k).key(right.size()));
      }
    }
    int tall = Ribbons.rows(lines);
    var blocks = Ribbons.blocks(lines);
    var inks = new Ribbons.Inks(t.destructive(), t.success(), t.mutedForeground());
    Node<Pad.Msg> gutter = ui.drawing(Ribbons.drawing(blocks, GUTTER, row, tall, inks));
    if (act.isPresent() && !blocks.isEmpty()) {
      var first = blocks.getFirst();
      float button = t.space(5);
      float y =
          Math.max(
              0,
              Math.min(
                  Math.min(first.left(), first.right()) * row + (row - button) / 2,
                  tall * row - button));
      int index = act.get();
      var revert =
          k.iconButton(
                  Icons.CHEVRONS_RIGHT, revertAsk(d, path, index), Kit.Size.XS, "Revert this hunk")
              .passThrough(false);
      var keep =
          k.iconButton(
                  Icons.CHECK,
                  new Harness.AcceptHunk(d.session(), path, index),
                  Kit.Size.XS,
                  "Keep this hunk")
              .passThrough(false);
      gutter =
          ui.stack(
              gutter,
              ui.column(ui.row().height(y), ui.row(revert, ui.spacer(), keep)).passThrough(true));
    }
    return ui.row(
        gapped(left, Ribbons.gaps(blocks, true, inks), row, k).width(0).grow(1).clip(),
        ui.column(gutter).width(GUTTER),
        gapped(right, Ribbons.gaps(blocks, false, inks), row, k).width(0).grow(1).clip());
  }

  /**
   * A side's rows with a line across them at each gap, where the other side's lines go in; the
   * lines take no room and no pointer.
   */
  private static Node.Box<Pad.Msg> gapped(
      List<Node.Keyed<Pad.Msg>> rows, List<Ribbons.Gap> gaps, float row, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var column = ui.column(rows);
    if (gaps.isEmpty()) {
      return column;
    }
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    float at = 0;
    for (var gap : gaps) {
      float y = Math.max(at, gap.row() * row - 0.5f);
      lines.add(ui.row().height(y - at).key("space-" + lines.size()));
      lines.add(ui.row().height(1).background(gap.ink()).key("gap-" + gap.row()));
      at = y + 1;
    }
    return ui.stack(column, ui.column(lines).passThrough(true));
  }

  private static Node.Box<Pad.Msg> commentCell(
      Node.Box<Pad.Msg> rendered, Note note, Kit<Pad.Msg> k) {
    return k.ui()
        .row(rendered.grow(1))
        .onPress(new Comment(note))
        .style(Style.empty().cursor(Cursor.HAND))
        .hover(Style.empty().background(k.hover()))
        .transition(Kit.COLORS);
  }

  /** The inline editor for a comment at the selected target. */
  private static Node<Pad.Msg> writing(Note n, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        n.file()
            ? "Comment on file"
            : n.range().isEmpty() ? "Comment on line " + n.line() : "Comment on hunk";
    Node<Pad.Msg> field =
        n.range().isEmpty() && !n.file()
            ? k.input(n.text(), label, Write::new, true, Kit.Size.SM)
                .onKey("enter", new SaveNote())
                .onKey("escape", new CancelNote())
                .grow(1)
            : ui.column(
                    k.text(place(n), Type.XS).color(t.mutedForeground()).keepEnd(),
                    ui.editor(n.text(), Write::new)
                        .label("Comment")
                        .lineNumbers(false)
                        .wrap(true)
                        .autofocus(true)
                        .captures(
                            Map.<String, Pad.Msg>of(
                                "mod-enter", new SaveNote(), "escape", new CancelNote()))
                        .style(
                            Style.empty()
                                .fontFamily(t.fonts().sans())
                                .height(t.space(16))
                                .fontSize(t.size(Type.SM))
                                .padding(Insets.all(t.space(1.5f)))
                                .background(t.background())
                                .color(t.foreground())
                                .border(Border.of(1, t.border()))
                                .radius(t.radiusMd())))
                .gap(t.space(1))
                .grow(1);
    var box =
        ui.row(
                field,
                k.button("Cancel", new CancelNote(), Kit.Variant.GHOST, Kit.Size.SM),
                k.button(
                    "Add to Queue",
                    new SaveNote(),
                    n.text().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                    Kit.Size.SM))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusMd())
            .border(1, t.ring())
            .background(t.card());
    return ui.row(box.grow(1)).padding(Insets.symmetric(t.space(1), t.space(3))).revealed();
  }

  /** A bounded list of queued comments, including comments outside the focused diff. */
  private static Node.Box<Pad.Msg> queue(Open d, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < d.notes().size(); i++) {
      var note = d.notes().get(i);
      var open = new OpenAt(d.session(), note);
      var text =
          ui.column(
                  k.text(place(note), Type.XS).color(t.mutedForeground()).keepEnd(),
                  k.text(note.text(), Type.SM).color(t.foreground()).maxLines(1))
              .grow(1)
              .giveUp(1)
              .padding(Insets.symmetric(t.space(1), t.space(2)))
              .onPress(open)
              .hover(Style.empty().background(k.hover()))
              .transition(Kit.COLORS);
      rows.add(
          ui.row(text, k.iconButton(Icons.X, new RemoveNote(i), Kit.Size.XS))
              .align(Align.CENTER)
              .key(List.of(note.path(), note.line(), note.removed(), note.range())));
    }
    return ui.column(rows)
        .maxHeight(t.space(20))
        .scrollY()
        .clip()
        .border(1, t.border())
        .radius(t.radiusMd());
  }

  /**
   * The bottom bar: the notes and Send, then the commit message, Suggest, Commit and Create Pull
   * Request.
   */
  private static Node<Pad.Msg> footer(Open d, boolean ready, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    int notes = d.notes().size();
    var counted =
        notes == 0
            ? "No comments queued"
            : notes + (notes == 1 ? " comment queued" : " comments queued");
    var send =
        ui.row(
                k.icon(Icons.MESSAGE_SQUARE, 14).color(t.mutedForeground()),
                k.text(counted, Type.SM).color(t.mutedForeground()).grow(1),
                k.button(
                    "Send Queue to Agent",
                    new Send(),
                    notes > 0 ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY,
                    Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER);
    var working = d.working();
    boolean canCommit = ready && working.isEmpty() && !d.message().isBlank();
    var commit =
        ui.row(
                k.input(d.message(), "Commit message", Message::new, false, Kit.Size.SM)
                    .onKey("mod-enter", new Commit())
                    .grow(1),
                k.button(
                    working.filter(w -> w.startsWith("Writing")).orElse("Suggest"),
                    new Suggest(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                k.button(
                    working.filter(w -> w.startsWith("Committing")).orElse("Commit"),
                    new Commit(),
                    canCommit ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY,
                    Kit.Size.SM),
                k.button(
                    working.filter(w -> w.startsWith("Pushing")).orElse("Create Pull Request"),
                    new PullRequest(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM))
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (notes > 0) {
      rows.add(queue(d, k).key("queue"));
    }
    rows.add(send.key("send"));
    if (d.git().isPresent()) { // the Git page commits what it lists
      d.said()
          .ifPresent(said ->
              rows.add(
                  k.text(said.text(), Type.SM)
                      .color(said.failed() ? t.destructive() : t.foreground())
                      .key("said")));
      return ui.column(rows).gap(t.space(2)).padding(Insets.symmetric(t.space(3), t.space(4)));
    }
    d.said()
        .ifPresent(said ->
            rows.add(
                ui.row(
                        k.icon(said.failed() ? Icons.WARNING : Icons.CHECK, 14)
                            .color(said.failed() ? t.destructive() : t.success()),
                        k.text(said.text(), Type.SM)
                            .color(said.failed() ? t.destructive() : t.foreground())
                            .grow(1))
                    .gap(t.space(2))
                    .align(Align.CENTER)
                    .key("said")));
    rows.add(commit.key("commit"));
    return ui.column(rows).gap(t.space(2)).padding(Insets.symmetric(t.space(3), t.space(4)));
  }
}
