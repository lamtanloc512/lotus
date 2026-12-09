package lotus.studio.application.files;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.files.FolderRules;

/**
 * The folder panel: what each of its messages does to the state ({@link FolderRules}), and the I/O
 * it asks: a folder listed when it is opened, unfolded or changed on disk, the watcher told which
 * folders to follow, the folder remembered in the settings, the folder dialog. A file picked is
 * opened by sending the editor {@link EditorMessage.Open}.
 */
@Singleton
public final class FilesHandler implements Handler<FilesMessage> {

  @Override
  public Class<FilesMessage> owns() {
    return FilesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ChooseFolder.class, ListFolder.class, WatchFolders.class, SaveSettings.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, FilesMessage msg) {
    var f = s.folder();
    return switch (msg) {
      case FilesMessage.Choose() ->
          Next.of(s, Requests.ask(new ChooseFolder(), FilesMessage.Chosen::new));
      case FilesMessage.Chosen(var chosen) ->
          chosen.fold(
              folder -> folder.map(root -> open(s, root)).orElseGet(() -> Next.of(s)),
              e -> Next.of(s.notice("Could not open a folder: " + e)));
      case FilesMessage.Open(var root) -> open(s, root);
      case FilesMessage.Listed(var dir, var entries) ->
          entries.fold(
              list -> Next.of(s.folder(FolderRules.listed(f, dir, list))),
              e -> {
                var after = FolderRules.gone(f, dir);
                return Next.of(s.folder(after), watch(after));
              });
      case FilesMessage.Toggle(var dir) -> {
        var after = FolderRules.toggle(f, dir);
        yield Next.of(
            s.folder(after),
            after.open().contains(dir) ? list(dir).combine(watch(after)) : watch(after));
      }
      case FilesMessage.Select(var file) ->
          Next.of(
              s.folder(f.selected(Optional.of(file))), Requests.send(new EditorMessage.Open(file)));
      case FilesMessage.Changed(var folders) -> {
        Cmd<Message> relist = Cmd.none();
        for (var dir : FolderRules.stale(f, folders)) {
          relist = relist.combine(list(dir));
        }
        yield Next.of(s, relist);
      }
      case FilesMessage.Watched(var watched) ->
          Next.of(watched.fold(ok -> s, e -> s.notice("Could not follow changes on disk: " + e)));
      case FilesMessage.Saved(var saved) ->
          Next.of(saved.fold(ok -> s, e -> s.notice("Could not save the settings: " + e)));
    };
  }

  private static Next<Studio, Message> open(Studio s, Path root) {
    var folder = root.toAbsolutePath().normalize();
    var opened = FolderRules.opened(folder);
    var settings = s.settings().folder(Optional.of(folder));
    var next = s.folder(opened).settings(settings);
    return Next.of(
        next,
        list(folder)
            .combine(watch(opened))
            .combine(Requests.ask(new SaveSettings(settings), FilesMessage.Saved::new)));
  }

  private static Cmd<Message> list(Path dir) {
    return Requests.ask(new ListFolder(dir), r -> new FilesMessage.Listed(dir, r));
  }

  private static Cmd<Message> watch(Folder f) {
    return Requests.ask(new WatchFolders(f.watched()), FilesMessage.Watched::new);
  }
}
