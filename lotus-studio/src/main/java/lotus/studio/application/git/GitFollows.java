package lotus.studio.application.git;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.Blamed;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.search.ProjectSearchMessage;

/**
 * Git follows the rest of the window after every message: another folder drops what was known and
 * reads its status at once; a change on disk or a save asks for it again once things stay quiet;
 * open files ask for their base and their marks follow each edit ({@link GitRules#follow}); the
 * shown file's blame is asked for once its text rests; the repository's git folders are followed
 * ({@link WatchGit}); the caret's pause is followed for the blame's delay; the fetch that runs by
 * itself is started, stopped or kept as the settings and the repository say; and the Search page
 * and the Git page never show together.
 *
 * <p>Law: a message that changes no folder, no tab and nothing on disk leaves the answer as it was.
 * A keystroke costs a look at each tab and, for the file typed in, its edit's own lines.
 */
@Singleton
public final class GitFollows implements Reaction {

  @Override
  public int priority() {
    return 500;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var out = folder(before, msg, next);
    out = files(before, out);
    out = blame(out);
    out = paused(out);
    out = fetching(out);
    out = watch(before, out);
    if (msg instanceof ProjectSearchMessage.Show && out.state().git().page().shown()) {
      var s = out.state();
      out = Next.of(s.git(s.git().page(s.git().page().shown(false))), out.cmd());
    }
    return out;
  }

  private static Next<Studio, Message> folder(
      Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    if (!before.folder().root().equals(s.folder().root())) {
      var reset =
          s.git(
              GitState.NONE
                  .page(
                      s.git()
                          .page()
                          .log(Optional.empty())
                          .expanded(Optional.empty())
                          .menu(Optional.empty()))
                  .fetch(s.git().fetch()));
      return StatusReads.also(Next.of(reset, next.cmd()), true);
    }
    boolean outside =
        msg instanceof FilesMessage.Changed
            || msg instanceof EditorMessage.Written(var f, var written, var close)
                && written.isOk();
    return outside ? StatusReads.also(next, false) : next;
  }

  private static Next<Studio, Message> files(Studio before, Next<Studio, Message> next) {
    var s = next.state();
    var followed = GitRules.follow(s.git(), before.editors().tabs(), s.editors().tabs());
    if (followed.state() == s.git() && followed.ask().isEmpty() && followed.settle().isEmpty()) {
      return next;
    }
    Cmd<Message> cmd = next.cmd();
    for (var d : followed.ask()) {
      cmd = cmd.combine(ChangesHandler.ask(d));
    }
    for (var d : followed.settle()) {
      cmd = cmd.combine(Cmd.after(GitRules.SETTLE, new ChangesMessage.Settled(d.file(), d.text())));
    }
    return Next.of(s.git(followed.state()), cmd);
  }

  private static Next<Studio, Message> blame(Next<Studio, Message> next) {
    var s = next.state();
    var g = s.git();
    var shown = s.editors().current();
    if (!(shown.orElse(null) instanceof Tab.Doc d) || !s.inUse().viewing().blame()) {
      return next;
    }
    var at = BlameRules.place(g, d);
    if (at.isEmpty()) {
      return next;
    }
    var entry = g.blame().get(d.file());
    if (entry != null && entry.about(d.text(), at.get().head())) {
      return next;
    }
    var blame = new HashMap<>(g.blame());
    blame.keySet().retainAll(open(s));
    blame.put(d.file(), new Blamed.Asking(d.text(), at.get().head()));
    return Next.of(
        s.git(g.blame(blame)),
        next.cmd()
            .combine(Cmd.after(GitRules.REST, new ChangesMessage.BlameDue(d.file(), d.text()))));
  }

  /**
   * {@code next} with the caret's pause followed when the blame waits ({@code
   * git.inline_blame.delay_ms}): a caret on another line starts the wait again.
   */
  private static Next<Studio, Message> paused(Next<Studio, Message> next) {
    var s = next.state();
    int delay = s.inUse().options().integer("git.inline_blame.delay_ms");
    if (!s.inUse().viewing().blame()
        || !(s.editors().current().orElse(null) instanceof Tab.Doc d)) {
      return next;
    }
    return BlameRules.pausing(s.git(), d, delay)
        .map(g ->
            Next.of(
                s.git(g),
                next.cmd()
                    .combine(
                        Cmd.after(
                            Duration.ofMillis(delay),
                            (Message)
                                new ChangesMessage.Rested(
                                    d.file(), g.pause().orElseThrow().line())))))
        .orElse(next);
  }

  /**
   * {@code next} with the fetch timer following the settings and the repository ({@code
   * git.auto_fetch.enabled}, {@code git.auto_fetch.interval_secs}): started, stopped, or kept.
   */
  private static Next<Studio, Message> fetching(Next<Studio, Message> next) {
    var s = next.state();
    var o = s.inUse().options();
    var key =
        GitRules.fetchKey(
            s.git().repo(),
            o.bool("git.auto_fetch.enabled") && !o.bool("git.disable_git"),
            o.integer("git.auto_fetch.interval_secs"));
    var now = s.git().fetch();
    var timer = GitRules.fetching(now, key);
    if (timer == now) {
      return next;
    }
    var shown = s.git(s.git().fetch(timer));
    return Next.of(
        shown, timer.running() ? next.cmd().combine(ChangesHandler.tick(shown)) : next.cmd());
  }

  private static Set<Path> open(Studio s) {
    var out = new HashSet<Path>();
    for (var t : s.editors().tabs()) {
      out.add(t.file());
    }
    return out;
  }

  private static Next<Studio, Message> watch(Studio before, Next<Studio, Message> next) {
    var now = next.state().git().watch();
    if (now.equals(before.git().watch())) {
      return next;
    }
    return Next.of(
        next.state(),
        next.cmd()
            .combine(Requests.ask(new WatchGit(new HashSet<>(now)), ChangesMessage.Watched::new)));
  }
}
