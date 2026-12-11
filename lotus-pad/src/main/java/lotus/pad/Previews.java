package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.git.Gutter;
import lotus.pad.agent.FilePreview;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;

/**
 * What opening a file in the Agent view's right-hand panel does ({@link FilePreview}): the steps
 * from a press to the model, and the one effect, reading the file in a command. Pure functions of
 * the model; the files are read in {@link #read}.
 */
final class Previews {

  private Previews() {}

  /** How long the line a link asked for stays marked. */
  static final Duration MARK = Duration.ofMillis(1600);

  /**
   * {@code path} (as a model, a link or a card wrote it) shown in {@code mode} in the panel of the
   * shown session, at {@code line} (0 for none): its tab opened or chosen, the panel opened, a
   * dialog that was over the conversation closed, and the file read.
   */
  static Next<Pad.Model, Pad.Msg> open(Pad.Model m, String path, FilePreview.Mode mode, int line) {
    var h = m.harness();
    var id = h.session().id();
    var root = h.layout().root(id, m.root());
    var key = FilePreview.key(root, path);
    var opened = h.layout().chat().preview(id).open(key, mode, line);
    var chat = h.layout().chat().preview(id, opened);
    var dialog =
        h.dialog()
            .filter(d ->
                !(d instanceof Harness.FileView
                    || d instanceof Harness.DiffView
                    || d instanceof Harness.AgentView));
    var next =
        m.harness(
            h.layout(h.layout().chat(chat).right(true))
                .dialog(dialog.isPresent() ? dialog : Optional.empty()));
    var reveal = opened.find(key).map(FilePreview.Tab::reveal).orElse(0);
    var read = read(id, root, h.session(), key);
    return Next.of(
        next,
        line > 0
            ? Cmd.batch(read, Cmd.after(MARK, new Harness.PreviewUnmark(id, key, reveal)))
            : read);
  }

  /**
   * The file {@code key} of session {@code s}, read again (a command: text, a picture, something
   * else, or why not).
   */
  static Cmd<Pad.Msg> read(String session, Path root, Session s, String key) {
    var file = root.resolve(key).normalize();
    var change = AgentFiles.changed(s, key).map(s.changes()::get);
    return Cmd.perform(
        () -> body(file, change.map(FileChange::before)),
        r -> new Harness.PreviewRead(session, key, r.fold(b -> b, e -> new FilePreview.Failed(e))));
  }

  /**
   * What is in {@code file}: with {@code before}, the text the session started from, the lines it
   * changed.
   */
  static FilePreview.Body body(Path file, Optional<String> before) {
    if (!Files.exists(file)) {
      return new FilePreview.Missing();
    }
    try {
      var contents = Disk.read(file);
      var marks =
          contents instanceof Disk.Text text && before.isPresent()
              ? Changes.marks(before.get().replace("\r\n", "\n"), text.text())
              : List.<Gutter.Mark>of();
      return new FilePreview.Read(contents, marks);
    } catch (IOException e) {
      return new FilePreview.Failed(e.getMessage() == null ? e.toString() : e.getMessage());
    }
  }

  /**
   * {@code next}, after {@code event} reached session {@code id}, with the files that session has
   * open read again when the event may have changed them: a finished turn or a command (any file),
   * an edit (the files it changed).
   */
  static Next<Pad.Model, Pad.Msg> refresh(
      Next<Pad.Model, Pad.Msg> next, Pad.Model before, String id, AgentEvent event) {
    var h = next.state().harness();
    var now = h.byId(id);
    var open = h.layout().chat().preview(id);
    if (now.isEmpty() || open.tabs().isEmpty()) {
      return next;
    }
    var s = now.get();
    var was = before.harness().byId(id).orElse(s);
    var inner = event;
    while (inner instanceof AgentEvent.Within w) {
      inner = w.event();
    }
    List<String> paths;
    switch (inner) {
      case AgentEvent.Finished _ ->
          paths = open.tabs().stream().map(FilePreview.Tab::path).toList();
      case AgentEvent.ToolResult r -> {
        boolean command =
            s.items().stream()
                .anyMatch(i ->
                    i instanceof Session.Tool t
                        && t.call().equals(r.call())
                        && t.name().equals("execute"));
        paths =
            command
                ? open.tabs().stream().map(FilePreview.Tab::path).toList()
                : touched(was, s, open);
      }
      case AgentEvent.FileChanged _ -> paths = touched(was, s, open);
      default -> {
        return next;
      }
    }
    if (paths.isEmpty()) {
      return next;
    }
    var root = h.layout().root(id, next.state().root());
    Cmd<Pad.Msg> cmd = next.cmd();
    for (var p : paths) {
      cmd = cmd.combine(read(id, root, s, p));
    }
    return Next.of(next.state(), cmd);
  }

  /** The open files {@code after} changed since {@code before}. */
  private static List<String> touched(Session before, Session after, FilePreview open) {
    var changed = AgentFiles.differing(before, after);
    return open.tabs().stream()
        .map(FilePreview.Tab::path)
        .filter(p ->
            AgentFiles.changed(after, p).filter(changed::contains).isPresent()
                || changed.contains(p))
        .toList();
  }

  /** A place in a file: {@code path} as the link wrote it, and {@code line} from 1 (0 for none). */
  record Place(String path, int line) {}

  private static final Pattern LINE = Pattern.compile("^L?(\\d{1,9})");

  /**
   * The file a link in the conversation points to (a path in {@code root}, absolute, or a {@code
   * file:} address, with {@code :12} or {@code #L12}), if it points to one; a web address or
   * anything else is not a place. Pure.
   */
  static Optional<Place> place(Path root, String target) {
    URI uri;
    try {
      uri = new URI(Harness.chatLink(root, target));
    } catch (URISyntaxException e) {
      return Optional.empty();
    }
    if (!"file".equalsIgnoreCase(uri.getScheme())) {
      return Optional.empty();
    }
    try {
      var file = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
      var line = LINE.matcher(uri.getFragment() == null ? "" : uri.getFragment());
      return Optional.of(
          new Place(file.toString(), line.find() ? Integer.parseInt(line.group(1)) : 0));
    } catch (URISyntaxException | RuntimeException e) {
      return Optional.empty();
    }
  }

  /** The messages that act on the panel's tabs. */
  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Harness.Msg msg, Pad.Env env) {
    var h = m.harness();
    var id = h.session().id();
    var chat = h.layout().chat();
    return switch (msg) {
      case Harness.Preview(var path, var mode, var line) -> open(m, path, mode, line);
      case Harness.PreviewRead(var session, var path, var body) ->
          Next.of(
              h.byId(session).isEmpty()
                  ? m
                  : m.harness(
                      h.layout(
                          h.layout()
                              .chat(
                                  chat.preview(session, chat.preview(session).read(path, body))))));
      case Harness.PreviewShow(var path) -> change(m, chat.preview(id).show(path));
      case Harness.PreviewOverview() -> change(m, chat.preview(id).overview());
      case Harness.PreviewTimeline() -> timeline(m.harness(h.layout(h.layout().right(true))));
      case Harness.TimelineToggle() ->
          h.layout().right() && chat.preview(id).showsTimeline()
              ? Next.of(m.harness(h.layout(h.layout().right(false))))
              : timeline(m.harness(h.layout(h.layout().right(true))));
      case Harness.TimelineFold(var key) -> change(m, chat.preview(id).fold(key));
      case Harness.PreviewClose(var path) -> change(m, chat.preview(id).close(path));
      case Harness.ClosePreview() ->
          change(
              m,
              chat.preview(id)
                  .current()
                  .map(t -> chat.preview(id).close(t.path()))
                  .orElse(chat.preview(id)));
      case Harness.PreviewMode(var path, var mode) -> change(m, chat.preview(id).mode(path, mode));
      case Harness.PreviewBlur() -> change(m, chat.preview(id).blurred());
      case Harness.PreviewViewed(var path, var view) ->
          change(m, chat.preview(id).viewed(path, view));
      case Harness.PreviewUnmark(var session, var path, var reveal) ->
          Next.of(
              h.byId(session).isEmpty()
                  ? m
                  : m.harness(
                      h.layout(
                          h.layout()
                              .chat(
                                  chat.preview(
                                      session, chat.preview(session).unmarked(path, reveal))))));
      case Harness.PreviewEditor(var path, var line) -> {
        var file = h.layout().root(id, m.root()).resolve(path).normalize();
        var editor = m.harness(h.dialog(Optional.empty()).view(Harness.View.EDITOR));
        if (line <= 0) {
          yield Pad.update(editor, new Pad.Open(file), env);
        }
        var at = new Lsp.Pos(line - 1, 0);
        yield Code.update(editor, new Code.GoTo(file, new Lsp.Span(at, at)), env);
      }
      default -> Next.of(m);
    };
  }

  /** The panel's Timeline shown, the file shown before it left open in its tab. */
  private static Next<Pad.Model, Pad.Msg> timeline(Pad.Model m) {
    var h = m.harness();
    return change(m, h.layout().chat().preview(h.session().id()).showTimeline());
  }

  private static Next<Pad.Model, Pad.Msg> change(Pad.Model m, FilePreview p) {
    var h = m.harness();
    return Next.of(
        m.harness(h.layout(h.layout().chat(h.layout().chat().preview(h.session().id(), p)))));
  }
}
