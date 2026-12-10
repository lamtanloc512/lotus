package lotus.studio.application.filegit;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.git.ReadGit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.filegit.FileGitMessage;
import lotus.studio.domain.filegit.FileGitRules;
import lotus.studio.domain.filegit.FileHistory;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitRules;

/**
 * What git says about the file in the editor, asked for by the user: a link to its lines on the
 * repository's web host, copied ({@link FileGitRules#permalink}); the commits that changed it,
 * listed over the editor, each a press from the diff it made to the file, shown in the diff dialog;
 * and the commit of the caret's line, from its blame.
 */
@Singleton
public final class FileGitHandler implements Handler<FileGitMessage> {

  @Override
  public Class<FileGitMessage> owns() {
    return FileGitMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadGit.History.class, ReadGit.Change.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, FileGitMessage msg) {
    return switch (msg) {
      case FileGitMessage.CopyPermalink() ->
          FileGitRules.permalink(s)
              .fold(
                  link ->
                      Next.<Studio, Message>of(
                          link.changed()
                              ? s.notice(
                                  "This file has changes not committed: the link shows its"
                                      + " committed lines")
                              : s,
                          Requests.send(new PanelMessage.Copy(link.url()))),
                  why -> Next.of(s.notice(why)));
      case FileGitMessage.ShowHistory() -> {
        var d = FileGitRules.shown(s);
        var repo = s.git().repo();
        var path = d.flatMap(x -> repo.flatMap(r -> r.relative(x.file())));
        if (path.isEmpty()) {
          yield Next.of(s.notice("Not in a git repository: history is kept for its files"));
        }
        var top = repo.get().top();
        var file = d.get().file();
        yield Next.of(
            s,
            Requests.ask(
                new ReadGit.History(top, path.get()),
                r -> new FileGitMessage.Historied(top, file, path.get(), r)));
      }
      case FileGitMessage.Historied(var top, var file, var path, var commits) -> {
        if (FileGitRules.shown(s).filter(d -> d.file().equals(file)).isEmpty()) {
          yield Next.of(s);
        }
        yield commits.fold(
            list ->
                Next.<Studio, Message>of(
                    list.isEmpty()
                        ? s.notice("No history yet: " + file.getFileName() + " is in no commit")
                        : s.history(Optional.of(new FileHistory(top, file, path, list)))),
            why -> Next.of(s.notice("Could not read the history: " + why)));
      }
      case FileGitMessage.CloseHistory() -> Next.of(s.history(Optional.empty()));
      case FileGitMessage.OpenCommit(var top, var path, var commit) ->
          Next.of(
              s,
              Requests.ask(
                  new ReadGit.Change(top, commit.oid(), path),
                  r -> new FileGitMessage.CommitRead(path, commit, r)));
      case FileGitMessage.CommitRead(var path, var commit, var change) ->
          Next.of(
              change.fold(
                  patch ->
                      s.git(
                          s.git()
                              .diff(
                                  Optional.of(
                                      new DiffView(
                                          path,
                                          DiffView.Side.COMMIT,
                                          patch,
                                          Optional.of(commit))))),
                  why ->
                      s.notice("Could not read " + GitRules.shortId(commit.oid()) + ": " + why)));
      case FileGitMessage.ShowLineCommit() -> {
        var d = FileGitRules.shown(s);
        var repo = s.git().repo();
        var path = d.flatMap(x -> repo.flatMap(r -> r.relative(x.file())));
        if (path.isEmpty()) {
          yield Next.of(s.notice("Not in a git repository: there is no commit to show"));
        }
        var commit = FileGitRules.lineCommit(s);
        if (commit.isEmpty()) {
          yield Next.of(
              s.notice("Reading the blame: git is still being asked who changed this line"));
        }
        if (commit.get().uncommitted()) {
          yield Next.of(s.notice("Not committed yet: this line is in no commit"));
        }
        yield update(s, new FileGitMessage.OpenCommit(repo.get().top(), path.get(), commit.get()));
      }
    };
  }
}
