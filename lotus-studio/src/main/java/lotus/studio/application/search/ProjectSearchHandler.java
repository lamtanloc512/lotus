package lotus.studio.application.search;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.git.Git;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.quickopen.Globs;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.ProjectSearchRules;

/**
 * The sidebar's Search page ({@link ProjectSearchRules}): typing rests {@link
 * ProjectSearch#REST_MS} before the query runs ({@link Rest}, which also stops the older search),
 * and so does typing in the files to include or to exclude (ADR 0117) while {@code
 * search.search_on_type} is on, Enter or an option switched runs it at once ({@link SearchFiles}),
 * matches arrive file by file
 * from the {@code Inbox} (files git ignores left out once the status is read), a result opens its
 * file with the match selected, and Replace All changes the open tabs in memory and asks for the
 * other files to be rewritten ({@link ReplaceInFiles}).
 */
@Singleton
public final class ProjectSearchHandler implements Handler<ProjectSearchMessage> {

  @Override
  public Class<ProjectSearchMessage> owns() {
    return ProjectSearchMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(Rest.class, SearchFiles.class, ReplaceInFiles.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ProjectSearchMessage msg) {
    var p = s.find().project();
    return switch (msg) {
      case ProjectSearchMessage.Show() -> {
        var shown = ProjectSearchRules.show(s);
        yield shown.find().project().generation() != p.generation() ? start(shown) : Next.of(shown);
      }
      case ProjectSearchMessage.Hide() -> Next.of(ProjectSearchRules.hide(s));
      case ProjectSearchMessage.Query(var text) -> {
        var asked = ProjectSearchRules.asked(s, text, p.options());
        int gen = asked.find().project().generation();
        long wait = text.isEmpty() ? 0 : ProjectSearch.REST_MS;
        yield Next.of(
            asked, Requests.ask(new Rest(gen, wait), r -> new ProjectSearchMessage.Due(gen, r)));
      }
      case ProjectSearchMessage.ReplaceTyped(var text) ->
          Next.of(s.find(s.find().project(p.replace(text))));
      case ProjectSearchMessage.Include(var text) -> filters(s, text, p.exclude());
      case ProjectSearchMessage.Exclude(var text) -> filters(s, p.include(), text);
      case ProjectSearchMessage.Toggle(var option) ->
          start(ProjectSearchRules.asked(s, p.query(), p.options().flip(option)));
      case ProjectSearchMessage.Run() -> start(ProjectSearchRules.asked(s, p.query(), p.options()));
      case ProjectSearchMessage.Due(var gen, var rested) ->
          gen == p.generation() && !p.query().isEmpty() && p.phase() instanceof Phase.Idle
              ? start(s)
              : Next.of(s);
      case ProjectSearchMessage.Found(var gen, var files) ->
          Next.of(ProjectSearchRules.found(s, gen, files));
      case ProjectSearchMessage.Ended(var gen, var done) ->
          Next.of(ProjectSearchRules.ended(s, gen, done));
      case ProjectSearchMessage.Fold(var file) -> Next.of(ProjectSearchRules.fold(s, file));
      case ProjectSearchMessage.Open(var file, var hit) ->
          Next.of(
              s,
              Requests.send(new EditorMessage.Open(file))
                  .combine(Requests.send(new FindMessage.Reveal(file, hit.range()))));
      case ProjectSearchMessage.ReplaceAll() -> replaceAll(s);
      case ProjectSearchMessage.Replaced(var files, var matches, var written) ->
          Next.of(s.notice(replaced(files, matches, written)));
    };
  }

  /**
   * New filters: the query runs again as typing it would, after {@link ProjectSearch#REST_MS},
   * when {@code search.search_on_type} is on; off, Enter runs it.
   */
  private static Next<Studio, Message> filters(Studio s, String include, String exclude) {
    var filtered = ProjectSearchRules.filters(s, include, exclude);
    if (!s.inUse().options().bool("search.search_on_type")) {
      return Next.of(filtered);
    }
    var p = filtered.find().project();
    int gen = p.generation();
    long wait = p.query().isEmpty() ? 0 : ProjectSearch.REST_MS;
    return Next.of(
        filtered, Requests.ask(new Rest(gen, wait), r -> new ProjectSearchMessage.Due(gen, r)));
  }

  /**
   * The current query run: when it is a pattern, its filters are globs and a folder is open, {@link
   * SearchFiles} over the folder's index, the open tabs read as edited, the filters and the size
   * limit ({@code search.max_file_size}) left to the reader.
   */
  private static Next<Studio, Message> start(Studio s) {
    var p = s.find().project();
    int gen = p.generation();
    if (p.query().isEmpty()) {
      return Next.of(s, Requests.ask(new Rest(gen, 0), r -> new ProjectSearchMessage.Due(gen, r)));
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(
          s.find(s.find().project(p.phase(new Phase.Failed("Open a folder to search in it")))));
    }
    var started = ProjectSearchRules.started(s);
    if (started.find().project().phase() instanceof Phase.Failed) {
      return Next.of(started);
    }
    var files =
        s.quickOpen()
            .index()
            .filter(i -> i.root().equals(root.get()))
            .map(i ->
                paths(
                    i,
                    s.inUse().options().bool("search.include_ignored")
                        ? Optional.empty()
                        : s.git().repo()));
    var request =
        new SearchFiles(
            gen,
            root.get(),
            files,
            ProjectSearchRules.open(s.editors()),
            p.find(),
            ((Result.Ok<Globs>) ProjectSearchRules.globs(p.include())).value(),
            ((Result.Ok<Globs>) ProjectSearchRules.globs(p.exclude())).value(),
            ProjectSearchRules.maxBytes(s.inUse().options()));
    return Next.of(started, Requests.ask(request, r -> new ProjectSearchMessage.Ended(gen, r)));
  }

  /**
   * The index's files, those git ignores left out when the folder is in a repository and {@code
   * search.include_ignored} is off.
   */
  private static List<Path> paths(FileIndex index, Optional<Repo> repo) {
    return index.files().stream()
        .map(FileIndex.File::path)
        .filter(p -> repo.flatMap(r -> r.tint(p, false)).orElse(null) != Git.Tint.IGNORED)
        .toList();
  }

  private static Next<Studio, Message> replaceAll(Studio s) {
    var p = s.find().project();
    if (p.results().isEmpty() || !(p.phase() instanceof Phase.Done) || p.query().isEmpty()) {
      return Next.of(s);
    }
    var found = ProjectSearchRules.files(p);
    var find = p.find();
    var with = p.replace();
    return ProjectSearchRules.replaceOpen(s.editors(), found, find, with)
        .fold(
            memory -> {
              var after =
                  ProjectSearchRules.asked(s.editors(memory.editors()), p.query(), p.options());
              var disk = ProjectSearchRules.onDisk(s.editors(), found);
              Cmd<Message> write =
                  disk.isEmpty()
                      ? Requests.send(
                          new ProjectSearchMessage.Replaced(
                              memory.files(),
                              memory.matches(),
                              Result.ok(new ProjectSearchMessage.ReplaceSummary(0, 0, List.of()))))
                      : Requests.ask(
                          new ReplaceInFiles(
                              disk, find, with, ProjectSearchRules.maxBytes(s.inUse().options())),
                          r ->
                              new ProjectSearchMessage.Replaced(
                                  memory.files(), memory.matches(), r));
              return Next.<Studio, Message>of(after, write);
            },
            why -> Next.of(s.notice("Cannot replace: " + why)));
  }

  private static String replaced(
      int files, int matches, Result<ProjectSearchMessage.ReplaceSummary> written) {
    return written.fold(
        w -> {
          int m = matches + w.matches();
          int f = files + w.files();
          var said =
              "Replaced "
                  + m
                  + (m == 1 ? " match in " : " matches in ")
                  + f
                  + (f == 1 ? " file" : " files");
          return w.failed().isEmpty()
              ? said
              : said + "; could not change " + String.join(", ", w.failed());
        },
        why -> "Replace All failed: " + why);
  }
}
