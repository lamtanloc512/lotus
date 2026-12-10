package lotus.studio.application.git;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Patch;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.Blamed;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.git.LineDiff;
import lotus.studio.domain.git.Repo;

/**
 * What git answers about the open folder and files: the status read once things stay quiet ({@link
 * ReadStatus}, one at a time), each open file's base in HEAD ({@link ReadBase}) and the marks made
 * exact when typing pauses, the blame of the shown file once its text rests ({@link ReadBlame}),
 * Compare with HEAD in the diff dialog, the caret's rest for the blame's delay, and the fetch that
 * runs by itself on its timer, the status read again after it. When git fails, the last status
 * stays and nothing is said.
 */
@Singleton
public final class ChangesHandler implements Handler<ChangesMessage> {

  @Override
  public Class<ChangesMessage> owns() {
    return ChangesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ReadStatus.class,
        ReadBase.class,
        ReadBlame.class,
        ReadGit.Log.class,
        WatchGit.class,
        WriteGit.Fetch.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ChangesMessage msg) {
    var g = s.git();
    return switch (msg) {
      case ChangesMessage.Touched() -> StatusReads.want(s, false);
      case ChangesMessage.StatusDue() ->
          s.folder().root().isEmpty()
              ? Next.of(s.git(g.run(GitState.Run.IDLE)))
              : StatusReads.step(s, GitRules.due(g.run()), s.folder().root().get());
      case ChangesMessage.StatusRead(var folder, var result) ->
          !s.folder().root().equals(Optional.of(folder)) ? Next.of(s) : read(s, folder, result);
      case ChangesMessage.Watched(var folders) -> Next.of(s);
      case ChangesMessage.BaseRead(var file, var text, var answer) -> based(s, file, text, answer);
      case ChangesMessage.Settled(var file, var text) -> settled(s, file, text);
      case ChangesMessage.Compared(var file, var text, var marks) -> {
        var base = g.files().get(file);
        if (!current(s, file, text) || !(base instanceof Base.Based b)) {
          yield Next.of(s);
        }
        var files = new HashMap<>(g.files());
        files.put(file, new Base.Based(b.base(), marks));
        yield Next.of(s.git(g.files(files)));
      }
      case ChangesMessage.BlameDue(var file, var text) -> {
        var d = doc(s, file).filter(x -> x.text().equals(text));
        var at = d.flatMap(x -> BlameRules.place(g, x));
        if (at.isEmpty()
            || !(g.blame().get(file) instanceof Blamed.Asking a)
            || !a.about(text, at.get().head())) {
          yield Next.of(s);
        }
        var head = at.get().head();
        yield Next.of(
            s,
            Requests.ask(
                new ReadBlame(at.get().top(), at.get().path(), text),
                r -> new ChangesMessage.BlameRead(file, text, head, r)));
      }
      case ChangesMessage.BlameRead(var file, var text, var head, var lines) -> {
        if (!(g.blame().get(file) instanceof Blamed.Asking a) || !a.about(text, head)) {
          yield Next.of(s);
        }
        var blame = new HashMap<>(g.blame());
        blame.put(
            file,
            lines.fold(
                l -> (Blamed) new Blamed.Known(text, head, l.lines(), l.at()),
                e -> new Blamed.Failed(text, head)));
        yield Next.of(s.git(g.blame(blame)));
      }
      case ChangesMessage.Rested(var file, var line) ->
          Next.of(s.git(BlameRules.rest(g, file, line)));
      case ChangesMessage.FetchDue(var chain)
          when chain == g.fetch().chain() && g.fetch().running() && g.top().isPresent() ->
          Next.of(
              s,
              Requests.ask(
                  new WriteGit.Fetch(g.top().get()),
                  r -> new ChangesMessage.AutoFetched(chain, r)));
      case ChangesMessage.FetchDue(var chain) -> Next.of(s);
      case ChangesMessage.AutoFetched(var chain, var result)
          when chain == g.fetch().chain() && g.fetch().running() -> {
        var asked = StatusReads.want(s, false);
        yield Next.of(asked.state(), asked.cmd().combine(tick(asked.state())));
      }
      case ChangesMessage.AutoFetched(var chain, var result) -> Next.of(s);
      case ChangesMessage.CompareWithHead() -> compare(s);
      case ChangesMessage.HeadDiffed(var path, var patch) ->
          patch.fold(
              p ->
                  Next.<Studio, Message>of(
                      s.git(g.diff(Optional.of(new DiffView(path, DiffView.Side.HEAD, p))))),
              why -> Next.of(s.notice("Could not compare with HEAD: " + why)));
      case ChangesMessage.CloseDiff() -> Next.of(s.git(g.diff(Optional.empty())));
    };
  }

  /** The next tick of the fetch timer in {@code s}, after {@code git.auto_fetch.interval_secs}. */
  static Cmd<Message> tick(Studio s) {
    return Cmd.after(
        Duration.ofSeconds(
            Math.max(1, s.inUse().options().integer("git.auto_fetch.interval_secs"))),
        new ChangesMessage.FetchDue(s.git().fetch().chain()));
  }

  private static Next<Studio, Message> read(Studio s, Path folder, Result<Optional<Repo>> result) {
    var g = s.git();
    var previous = g.repo();
    var now = result.fold(r -> r, err -> previous);
    var next = StatusReads.step(s.git(g.repo(now)), GitRules.ended(g.run()), folder);
    Cmd<Message> cmd = next.cmd();
    boolean moved =
        previous.isPresent() && now.isPresent() && !previous.get().head().equals(now.get().head());
    boolean found = previous.isEmpty() && now.isPresent();
    for (var t : s.editors().tabs()) {
      if (t instanceof Tab.Doc d
          && (moved || found && g.files().get(d.file()) instanceof Base.Skipped)) {
        cmd = cmd.combine(ask(d));
      }
    }
    var top = now.map(Repo::top);
    if (moved && g.page().log().isPresent() && top.isPresent()) {
      cmd = cmd.combine(Requests.ask(new ReadGit.Log(top.get()), GitPageMessage.LogRead::new));
    }
    return Next.of(next.state(), cmd);
  }

  /** Asks for {@code d}'s base and marks. */
  static Cmd<Message> ask(Tab.Doc d) {
    var file = d.file();
    var text = d.text();
    return Requests.ask(new ReadBase(file, text), r -> new ChangesMessage.BaseRead(file, text, r));
  }

  private static Next<Studio, Message> based(
      Studio s, Path file, Rope text, Result<Base.Answer> answer) {
    var g = s.git();
    var d = doc(s, file);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    var now = d.get().text();
    Base found = answer.fold(a -> GitRules.based(a, text, now), err -> new Base.Skipped());
    var files = new HashMap<>(g.files());
    files.put(file, found);
    boolean late = found instanceof Base.Based && !now.equals(text);
    return Next.of(
        s.git(g.files(files)),
        late ? Cmd.after(GitRules.SETTLE, new ChangesMessage.Settled(file, now)) : Cmd.none());
  }

  private static Next<Studio, Message> settled(Studio s, Path file, Rope text) {
    if (!current(s, file, text) || !(s.git().files().get(file) instanceof Base.Based b)) {
      return Next.of(s);
    }
    var base = b.base();
    return Next.of(
        s,
        Cmd.perform(
            () -> GitRules.marks(base.toString(), text),
            r -> new ChangesMessage.Compared(file, text, r.fold(m -> m, e -> b.marks()))));
  }

  private static Next<Studio, Message> compare(Studio s) {
    var g = s.git();
    var d = s.editors().current().filter(t -> t instanceof Tab.Doc).map(t -> (Tab.Doc) t);
    var path = d.flatMap(x -> g.repo().flatMap(r -> r.relative(x.file())));
    if (path.isEmpty()) {
      return Next.of(s.notice("Not in a git repository: there is no HEAD to compare with"));
    }
    return switch (g.files().get(d.get().file())) {
      case Base.Based b -> {
        var base = b.base();
        var text = d.get().text();
        var p = path.get();
        yield Next.of(
            s,
            Cmd.perform(
                () -> Patch.of(LineDiff.lines(base.toString(), text.toString()), 3),
                r -> new ChangesMessage.HeadDiffed(p, r)));
      }
      case Base.New n -> Next.of(s.notice("HEAD has no such file: all of it is new"));
      case null, default ->
          Next.of(
              s.notice(
                  "Nothing to compare: git has no text of this file (binary, too large, or still"
                      + " being read)"));
    };
  }

  private static boolean current(Studio s, Path file, Rope text) {
    return doc(s, file).filter(d -> d.text().equals(text)).isPresent();
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(t -> t instanceof Tab.Doc).map(t -> (Tab.Doc) t);
  }
}
