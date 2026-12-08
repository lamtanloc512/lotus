package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.git.Permalink;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.text.SelectedLines;

/**
 * What git says about the file in the editor, asked for from its right-click menu: a link to its
 * lines on the repository's web host (Copy Permalink to Line) and the commits that changed it (View
 * File History), each commit a click from the diff it made to the file. State and update are pure;
 * git runs in commands through {@link GitPort}; the list is Code's list bar ({@link Code.Commits}),
 * the diff Harness's dialog.
 */
final class FileGit {

  private FileGit() {}

  /** Messages of this part. */
  sealed interface Msg extends Pad.Msg
      permits CopyPermalink, Linked, ShowHistory, Historied, OpenCommit, CommitRead {}

  /** Copy a link to the caret's line, or to the selected lines, at the commit HEAD is on. */
  record CopyPermalink() implements Msg {}

  /**
   * Where {@code file} is in git, as the commands read it.
   *
   * @param root the working tree's top folder, as the git port knows it
   * @param path the file's path in it, with {@code /}
   */
  record Located(Path root, String path) {}

  /** What reading git for a permalink found. */
  sealed interface Found permits NoRepository, NoRemote, NoCommit, Ready {}

  /** The file is in no repository. */
  record NoRepository() implements Found {}

  /** The repository has no remote. */
  record NoRemote() implements Found {}

  /** The repository has no commit yet. */
  record NoCommit() implements Found {}

  /**
   * Everything a link is made from.
   *
   * @param remote the address of the repository's remote
   * @param commit the commit HEAD is on
   * @param path the file's path in the repository
   * @param changed whether the file differs from HEAD: the link shows the committed lines, not the
   *     edited ones
   */
  record Ready(String remote, String commit, String path, boolean changed) implements Found {}

  /**
   * Git answered for the lines {@code first} to {@code last} of document {@code doc}, asked when
   * its text was {@code text} and its selection {@code from} to {@code to}; the answer is dropped
   * when any has changed since.
   */
  record Linked(int doc, Rope text, int from, int to, int first, int last, Result<Found> found)
      implements Msg {}

  /** List the commits that changed the shown file. */
  record ShowHistory() implements Msg {}

  /** The commits of {@code file}, or why there are none to show. */
  record Historied(Path file, Result<Optional<Code.Commits>> commits) implements Msg {}

  /** Show the diff {@code commit} made to the file of {@code history}. */
  record OpenCommit(Code.Commits history, Git.Commit commit) implements Msg {}

  /** The file as it was before and after the commit. */
  record CommitRead(Code.Commits history, Git.Commit commit, Result<FileChange> change)
      implements Msg {}

  // ---- what the model knows, for menus and commands ---------------------------------------------

  /**
   * Whether the shown file is in the repository the last status read found: history can be asked.
   */
  static boolean inRepository(Pad.Model m) {
    var repo = m.projects().changes().repo();
    return repo.isPresent()
        && m.doc().flatMap(Pad.Doc::path).flatMap(repo.get()::relative).isPresent();
  }

  /** Whether it is, and the repository has a remote: a permalink can be asked. */
  static boolean hasRemote(Pad.Model m) {
    return inRepository(m) && m.projects().changes().repo().orElseThrow().origin().isPresent();
  }

  // ---- the lines a link is for ----------------------------------------------------------------

  /** The lines the document's caret or selection touches, from 1, both included. */
  private static int[] lines(Pad.Doc d) {
    var l = SelectedLines.of(d.text(), d.caret().start(), d.caret().end());
    return new int[] {l.first() + 1, l.last() + 1};
  }

  // ---- reading git (in commands) ---------------------------------------------------------------

  /** {@code file} in its repository, or nothing outside one. Reads git: run it in a command. */
  static Optional<Located> locate(GitPort git, Path file) throws IOException {
    var root = git.root(file.toAbsolutePath().getParent());
    if (root.isEmpty()) {
      return Optional.empty();
    }
    var real = root.get().toRealPath();
    var path = file.toRealPath();
    if (!path.startsWith(real)) {
      return Optional.empty();
    }
    return Optional.of(
        new Located(root.get(), real.relativize(path).toString().replace('\\', '/')));
  }

  /** What a permalink for {@code file} is made from. Reads git: run it in a command. */
  static Found read(GitPort git, Path file) throws IOException {
    var at = locate(git, file);
    if (at.isEmpty()) {
      return new NoRepository();
    }
    var origin = Git.origin(git.remotes(at.get().root()));
    if (origin.isEmpty()) {
      return new NoRemote();
    }
    var status = git.status(at.get().root());
    if (status.head().oid().isEmpty()) {
      return new NoCommit();
    }
    boolean changed =
        status.entries().stream()
            .anyMatch(e ->
                !(e instanceof Git.Ignored)
                    && (e.path().equals(at.get().path())
                        || e instanceof Git.Renamed r && r.from().equals(at.get().path())));
    return new Ready(origin.get().url(), status.head().oid(), at.get().path(), changed);
  }

  // ---- update ---------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var git = env.git();
    return switch (msg) {
      case CopyPermalink() -> {
        var d = m.doc().filter(x -> x.path().isPresent());
        if (d.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "Save the file first",
              "A permalink is for a file in a repository.");
        }
        var doc = d.get();
        var file = doc.path().get();
        var at = lines(doc);
        var text = doc.text();
        int from = doc.caret().start();
        int to = doc.caret().end();
        yield Next.of(
            m,
            Cmd.perform(
                () -> read(git, file), r -> new Linked(doc.id(), text, from, to, at[0], at[1], r)));
      }
      case Linked(var doc, var text, var from, var to, var first, var last, var found) -> {
        var d =
            m.doc()
                .filter(x ->
                    x.id() == doc
                        && x.text().equals(text)
                        && x.caret().start() == from
                        && x.caret().end() == to);
        if (d.isEmpty()) {
          yield Next.of(m); // the text or the selection moved on: this answer is for other lines
        }
        yield found.fold(
            f -> linked(m, f, first, last, env),
            e -> Toasts.show(m, Kit.Tone.ERROR, "Could not make a permalink", e));
      }
      case ShowHistory() -> {
        var d = m.doc().filter(x -> x.path().isPresent());
        if (d.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "Save the file first",
              "History is kept for files in a repository.");
        }
        var file = d.get().path().get();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  var at = locate(git, file);
                  return at.isEmpty()
                      ? Optional.<Code.Commits>empty()
                      : Optional.of(
                          new Code.Commits(
                              at.get().root(),
                              file,
                              at.get().path(),
                              git.history(at.get().root(), at.get().path())));
                },
                r -> new Historied(file, r)));
      }
      case Historied(var file, var commits) -> {
        if (m.doc().flatMap(Pad.Doc::path).filter(file::equals).isEmpty()) {
          yield Next.of(m); // another file is shown now
        }
        yield commits.fold(
            found -> {
              if (found.isEmpty()) {
                return Toasts.show(
                    m, Kit.Tone.INFO, "Not in a git repository", file.getFileName().toString());
              }
              if (found.get().commits().isEmpty()) {
                return Toasts.show(
                    m, Kit.Tone.INFO, "No history yet", file.getFileName() + " is in no commit.");
              }
              return Next.<Pad.Model, Pad.Msg>of(
                  m.code(m.code().refs(found.get())).panel(Pad.Panel.REFERENCES));
            },
            e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the history", e));
      }
      case OpenCommit(var history, var commit) ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    var before =
                        git.show(history.root(), new Git.Ref(commit.oid() + "^"), history.path())
                            .orElse("");
                    var after =
                        git.show(history.root(), new Git.Ref(commit.oid()), history.path())
                            .orElse("");
                    return new FileChange(history.path(), before, after);
                  },
                  r -> new CommitRead(history, commit, r)));
      case CommitRead(var history, var commit, var change) ->
          change.fold(
              c ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.harness(
                          m.harness().dialog(Optional.of(new Harness.CommitView(commit, c))))),
              e ->
                  Toasts.show(
                      m, Kit.Tone.ERROR, "Could not read " + commit.oid().substring(0, 7), e));
    };
  }

  /** What to do with what git said about a permalink: copy the link, or say why there is none. */
  private static Next<Pad.Model, Pad.Msg> linked(
      Pad.Model m, Found found, int first, int last, Pad.Env env) {
    return switch (found) {
      case NoRepository _ ->
          Toasts.show(m, Kit.Tone.INFO, "Not in a git repository", "There is no link to make.");
      case NoRemote _ ->
          Toasts.show(m, Kit.Tone.INFO, "No remote", "The repository has no remote to link to.");
      case NoCommit _ ->
          Toasts.show(m, Kit.Tone.INFO, "No commit yet", "A permalink needs a commit to point at.");
      case Ready(var remote, var commit, var path, var changed) -> {
        var link = Permalink.of(remote, commit, path, first, last);
        if (link.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "No permalink for this host",
              "Lotuspad links to GitHub, GitLab and Bitbucket; " + remote + " is none of them.");
        }
        var copied = Menus.update(m, new Menus.Copy(link.get()), env);
        yield changed
            ? Next.of(
                copied
                    .state()
                    .notice(
                        "This file has changes not committed: the link shows its"
                            + " committed lines"),
                copied.cmd())
            : copied;
      }
    };
  }

  // ---- the list bar's rows
  // -----------------------------------------------------------------------

  /** The short form of an object id: what people read. */
  static String shortId(String oid) {
    return oid.substring(0, Math.min(7, oid.length()));
  }

  /** {@code time} as a date in the user's zone: {@code 2023-11-14}. */
  static String date(Instant time) {
    return LocalDate.ofInstant(time, ZoneId.systemDefault()).toString();
  }

  /**
   * A row for each commit: its short id, its subject, who and when; a click shows what it did to
   * the file.
   */
  static List<Node.Keyed<Pad.Msg>> rows(Code.Commits history, Kit<Pad.Msg> k) {
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var c : history.commits()) {
      var subject = c.summary().isEmpty() ? "(no message)" : c.summary();
      out.add(
          k.item(
                  Kit.Size.SM,
                  false,
                  List.of(
                      k.text(shortId(c.oid()), Type.SM)
                          .fontFamily(t.fonts().mono())
                          .color(t.info())
                          .maxLines(1),
                      k.text(subject, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                      k.text(c.author() + " · " + date(c.time()), Type.XS)
                          .color(t.mutedForeground())
                          .maxLines(1)))
              .onPress(new OpenCommit(history, c))
              .key(c.oid()));
    }
    return out;
  }
}
