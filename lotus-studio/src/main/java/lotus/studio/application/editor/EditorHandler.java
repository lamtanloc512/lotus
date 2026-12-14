package lotus.studio.application.editor;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.Copies;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.SaveAs;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.editor.text.CopyTrim;
import lotus.studio.domain.editor.text.SelectedLines;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.markdown.PreviewRules;
import lotus.studio.domain.save.SaveRules;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * The editor: tabs opened, shown, edited, saved and closed ({@link EditorRules}), and the I/O it
 * asks: a file read when it is opened, written when it is saved. Closing a file with unsaved edits
 * asks first. A file changed on disk is read again ({@link EditorRules#reread}): a tab without
 * edits takes it, a tab with edits asks whether to reload or keep them, a gone file's tab keeps its
 * text and saving writes it again, or closes when Close tabs of deleted files is on and it holds no
 * edits. Closing a tab with none open quits when Closing with no tabs open says so. A file renamed
 * in the folder panel keeps its tab, which is read again at its new place.
 *
 * <p>New File makes an untitled document ({@link Untitled}); saving it asks for a path first in
 * Save As's bar, as Save As does for any text tab, and the tab then names that file. Autosave
 * leaves untitled documents alone.
 *
 * <p>A save reads the file's {@code .editorconfig}, has it formatted when Format on save is on
 * ({@link FormatText}), makes the fixes the settings and the {@code .editorconfig} ask ({@link
 * SaveRules#prepared}) and writes it; an autosave writes the text as it is. A file opened takes the
 * indent and line break its {@code .editorconfig} names.
 */
@Singleton
public final class EditorHandler implements Handler<EditorMessage> {

  @Override
  public Class<EditorMessage> owns() {
    return EditorMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ReadFile.class,
        WriteFile.class,
        RereadFile.class,
        ReadEditorConfig.class,
        FormatText.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, EditorMessage msg) {
    var e = s.editors();
    return switch (msg) {
      case EditorMessage.Open(var file) ->
          e.tab(file).isPresent()
              ? Next.of(s.editors(EditorRules.kept(EditorRules.show(e, file), file)))
              : Next.of(s, Requests.ask(new ReadFile(file), r -> new EditorMessage.Read(file, r)));
      case EditorMessage.Read(var file, var contents) -> read(s, file, contents, false);
      case EditorMessage.Preview(var file) when !s.inUse().options().bool("preview_tabs.enabled") ->
          update(s, new EditorMessage.Open(file));
      case EditorMessage.Preview(var file) ->
          e.tab(file).isPresent()
              ? Next.of(s.editors(EditorRules.show(e, file)))
              : Next.of(
                  s, Requests.ask(new ReadFile(file), r -> new EditorMessage.Previewed(file, r)));
      case EditorMessage.Previewed(var file, var contents) -> read(s, file, contents, true);
      case EditorMessage.Keep(var file) -> Next.of(s.editors(EditorRules.kept(e, file)));
      case EditorMessage.Show(var file) -> Next.of(s.editors(EditorRules.show(e, file)));
      case EditorMessage.Edit(var file, var change) ->
          Next.of(s.editors(EditorRules.edited(e, file, change.after())));
      case EditorMessage.Caret(var file, var at) ->
          Next.of(s.editors(EditorRules.caret(e, file, at)));
      case EditorMessage.Save() ->
          e.current()
              .map(t ->
                  !t.untitled() && EditorRules.readOnly(t.file(), s.folder().facts())
                      ? refuse(s, t)
                      : save(s, t, false))
              .orElseGet(() -> Next.of(s));
      case EditorMessage.New() ->
          Next.of(
              s.editors(
                  EditorRules.untitled(
                      e,
                      s.inUse().indent(),
                      SaveRules.newEol(s.inUse().options().text("line_ending")))));
      case EditorMessage.SaveAsShow() ->
          e.current()
              .filter(Tab.Doc.class::isInstance)
              .map(t -> saveAs(s, t, false))
              .orElseGet(() -> Next.of(s));
      case EditorMessage.SaveAsTyped(var text) ->
          Next.of(s.editors(e.saveAs(e.saveAs().map(a -> a.text(text)))));
      case EditorMessage.SaveAsCancel() -> Next.of(s.editors(e.saveAs(Optional.empty())));
      case EditorMessage.SaveAsConfirm() ->
          e.saveAs().map(a -> savedAs(s, a)).orElseGet(() -> Next.of(s));
      case EditorMessage.Written(var file, var written, var thenClose) ->
          written.fold(
              text -> {
                var saved = EditorRules.saved(e, file, text);
                return Next.of(
                    s.editors(thenClose ? EditorRules.close(saved, file, left(s)) : saved));
              },
              err -> Next.of(s.notice("Could not save " + file.getFileName() + ": " + err)));
      case EditorMessage.DiskChanged(var files) -> {
        Cmd<Message> reads = Cmd.none();
        for (var file : files) {
          if (e.tab(file).orElse(null) instanceof Tab.Doc d) {
            var charset = Optional.of(d.charset()).filter(c -> !c.equals(Encodings.UTF_8));
            reads =
                reads.combine(
                    Requests.ask(
                        new RereadFile(file, charset), r -> new EditorMessage.Reread(file, r)));
          }
        }
        yield Next.of(s, reads);
      }
      case EditorMessage.Reread(var file, var contents) ->
          Next.of(
              contents.fold(
                  now ->
                      now.isEmpty()
                              && s.inUse().closing().closeOnDelete()
                              && e.tab(file).filter(t -> !t.dirty()).isPresent()
                          ? s.editors(EditorRules.close(e, file, left(s)))
                          : s.editors(EditorRules.reread(e, file, now)),
                  err -> s));
      case EditorMessage.Resolve(var file, var choice) ->
          Next.of(s.editors(EditorRules.resolve(e, file, choice)));
      case EditorMessage.Moved(var from, var to) -> {
        var moved = EditorRules.moved(e, from, to);
        var files = new HashSet<Path>();
        for (var t : moved.tabs()) {
          if (t.file().startsWith(to) && t instanceof Tab.Doc) {
            files.add(t.file());
          }
        }
        yield files.isEmpty()
            ? Next.of(s.editors(moved))
            : Next.of(s.editors(moved), Requests.send(new EditorMessage.DiskChanged(files)));
      }
      case EditorMessage.Shaped(var file, var config) ->
          Next.of(
              config.fold(
                  c -> s.editors(EditorRules.doc(e, file, d -> SaveRules.shaped(d, c))), err -> s));
      case EditorMessage.Configured(var file, var config, var thenClose) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d
              ? s.settings().saving().format()
                  ? Next.of(
                      s,
                      Requests.ask(
                          new FormatText(file, d.text(), d.indent()),
                          r -> new EditorMessage.Formatted(file, d.text(), config, thenClose, r)))
                  : write(s, d, config, thenClose)
              : Next.of(s);
      case EditorMessage.Formatted(
              var file,
              var before,
              var config,
              var thenClose,
              var formatted) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d
              ? write(
                  s,
                  formatted
                      .fold(f -> f, err -> Optional.<Rope>empty())
                      .filter(f -> d.text().equals(before))
                      .map(d::text)
                      .orElse(d),
                  config,
                  thenClose)
              : Next.of(s);
      case EditorMessage.Autosave(var file, var text) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d
                  && !d.untitled()
                  && d.dirty()
                  && d.text().equals(text)
              ? Next.of(
                  s,
                  Requests.ask(
                      new WriteFile(file, d.text(), d.eol(), d.charset()),
                      r -> new EditorMessage.Written(file, r, false)))
              : Next.of(s);
      case EditorMessage.Close(var file) -> close(s, file);
      case EditorMessage.CloseOthers(var keep) ->
          Next.of(s.editors(EditorRules.closeWhere(e, f -> !f.equals(keep))));
      case EditorMessage.CloseBeside(var file, var left) -> {
        var side = Set.copyOf(EditorRules.beside(e, file, left));
        yield Next.of(s.editors(EditorRules.closeWhere(e, side::contains)));
      }
      case EditorMessage.CloseSaved() ->
          Next.of(s.editors(EditorRules.closeWhere(e, f -> e.tab(f).filter(Tab::dirty).isEmpty())));
      case EditorMessage.CloseAll() -> Next.of(s.editors(EditorRules.closeWhere(e, f -> true)));
      case EditorMessage.SetIndent(var file, var indent) ->
          Next.of(s.editors(EditorRules.doc(s.editors(), file, d -> d.indent(indent))));
      case EditorMessage.CopyTrimmed() -> {
        var d = FindRules.doc(s).filter(x -> x.caret().selected() > 0);
        if (d.isEmpty()) {
          yield Next.of(s.notice("Select some lines first to copy them"));
        }
        var text = d.get().text();
        var caret = d.get().caret();
        var trimmed = CopyTrim.of(SelectedLines.of(text, caret.start(), caret.end()).in(text));
        long n = trimmed.lines().count();
        yield Next.of(s, Copies.copy(trimmed, r -> new EditorMessage.Copied(r, n)));
      }
      case EditorMessage.Copied(var copied, var lines) ->
          Next.of(
              copied.fold(
                  ok ->
                      s.notice(
                          "Copied "
                              + lines
                              + (lines == 1 ? " line" : " lines")
                              + " without their indentation"),
                  err -> s.notice("Could not copy: " + err)));
      case EditorMessage.UseSyntax() ->
          Next.of(
              FindRules.doc(s)
                  .map(d ->
                      SyntaxTheme.parse(d.text().toString(), baseName(d.name()))
                          .fold(
                              theme ->
                                  s.tabSyntax(Optional.of(theme))
                                      .notice("Syntax colours: " + theme.name()),
                              err ->
                                  s.tabSyntax(Optional.empty())
                                      .notice(
                                          "Syntax colours: the theme's own ("
                                              + d.name()
                                              + " is "
                                              + err
                                              + ")")))
                  .orElse(s));
      case EditorMessage.CloseShown() ->
          e.shown()
              .map(file -> close(s, file))
              .orElseGet(() ->
                  e.tabs().isEmpty() && s.inUse().closing().closesWindow(s.commands().platform())
                      ? Next.of(s, Requests.send(new WorkspaceMessage.Quit()))
                      : Next.of(s));
      case EditorMessage.Answer(var choice) ->
          e.asking()
              .flatMap(e::tab)
              .map(t ->
                  switch (choice) {
                    case SAVE -> save(s.editors(EditorRules.answered(e)), t, true);
                    case DISCARD ->
                        Next.<Studio, Message>of(
                            s.editors(
                                EditorRules.answered(EditorRules.close(e, t.file(), left(s)))));
                    case CANCEL -> Next.<Studio, Message>of(s.editors(EditorRules.cancelled(e)));
                  })
              .orElseGet(() -> Next.of(s));
    };
  }

  /** {@code name} without its last extension. */
  private static String baseName(String name) {
    int dot = name.lastIndexOf('.');
    return dot > 0 ? name.substring(0, dot) : name;
  }

  private static Next<Studio, Message> close(Studio s, Path file) {
    var e = s.editors();
    return e.tab(file).map(Tab::dirty).orElse(false)
        ? Next.of(s.editors(EditorRules.ask(e, file)))
        : Next.of(s.editors(EditorRules.close(e, file, left(s))));
  }

  /**
   * Save As's bar opened for {@code tab}, offering its path under the open folder, or a name made
   * from an untitled document's.
   */
  private static Next<Studio, Message> saveAs(Studio s, Tab tab, boolean thenClose) {
    var file = tab.file();
    var offered =
        tab.untitled()
            ? Untitled.suggestion(file)
            : s.folder()
                .root()
                .filter(file::startsWith)
                .map(r -> r.relativize(file))
                .orElse(file)
                .toString();
    return Next.of(
        s.editors(s.editors().saveAs(Optional.of(new SaveAs(file, offered, thenClose)))));
  }

  /**
   * Save As confirmed: the tab takes the file typed and is saved there. A path that names no file,
   * or a file open in another tab, is refused with a line saying why.
   */
  private static Next<Studio, Message> savedAs(Studio s, SaveAs a) {
    var e = s.editors();
    var target = EditorRules.target(s.folder().root(), a.text());
    if (target.isEmpty()) {
      return Next.of(
          s.notice(
              s.folder().root().isPresent() || a.text().isBlank()
                  ? "Type a path to save to"
                  : "Open a folder first, or type the whole path to save to"));
    }
    var to = target.get();
    if (to.equals(a.file())) {
      return e.tab(to)
          .map(t -> save(s.editors(e.saveAs(Optional.empty())), t, a.thenClose()))
          .orElseGet(() -> Next.of(s.editors(e.saveAs(Optional.empty()))));
    }
    if (e.tab(to).isPresent()) {
      return Next.of(s.notice(to.getFileName() + " is open in another tab: close it first"));
    }
    if (e.tab(a.file()).isEmpty()) {
      return Next.of(s.editors(e.saveAs(Optional.empty())));
    }
    var moved = s.editors(EditorRules.savingAs(e, a.file(), to));
    return save(moved, moved.editors().tab(to).orElseThrow(), a.thenClose());
  }

  /** Says that {@code tab}'s file cannot be changed or saved, and how to get a copy that can. */
  private static Next<Studio, Message> refuse(Studio s, Tab tab) {
    return Notify.show(
        s,
        Kit.Tone.INFO,
        tab.name() + " is read-only",
        "It is a library's source. Save As keeps a copy you can edit.");
  }

  private static Next<Studio, Message> save(Studio s, Tab tab, boolean thenClose) {
    if (tab.untitled()) {
      return saveAs(s, tab, thenClose);
    }
    if (!(tab instanceof Tab.Doc d)
        || (!d.dirty() && !thenClose && !(d.onDisk() instanceof OnDisk.Gone))) {
      return Next.of(s);
    }
    var file = d.file();
    return Next.of(
        s,
        Requests.ask(
            new ReadEditorConfig(file),
            r -> new EditorMessage.Configured(file, r.fold(c -> c, err -> Map.of()), thenClose)));
  }

  /**
   * The last step of a save: {@code d} with the fixes the settings and {@code config} ask (shown in
   * its tab), written.
   */
  private static Next<Studio, Message> write(
      Studio s, Tab.Doc d, Map<String, String> config, boolean thenClose) {
    var ready =
        SaveRules.prepared(
            d, s.settings().saving(), s.inUse().options().text("line_ending"), config);
    var file = ready.file();
    var shown = ready == d ? s : s.editors(EditorRules.doc(s.editors(), file, x -> ready));
    return Next.of(
        shown,
        Requests.ask(
            new WriteFile(file, ready.text(), ready.eol(), ready.charset()),
            r -> new EditorMessage.Written(file, r, thenClose)));
  }

  /**
   * {@code file} read as {@code contents}: opened in a tab, as the preview tab when {@code
   * preview}, no more tabs kept than {@code max_tabs} says; a text file's {@code .editorconfig} is
   * asked for, and a Markdown file is previewed with {@code
   * markdown_preview.open_markdown_files_in_preview} on.
   */
  private static Next<Studio, Message> read(
      Studio s, Path file, Result<Contents> contents, boolean preview) {
    var e = s.editors();
    return contents.fold(
        c -> {
          boolean added = e.tab(file).isEmpty();
          var opened = EditorRules.opened(e, file, c, s.inUse().indent(), preview);
          var limited =
              added && opened.tabs().size() > e.tabs().size()
                  ? EditorRules.limited(opened, s.inUse().options().integer("max_tabs"))
                  : opened;
          var shown = s.editors(limited);
          if (!(c instanceof Contents.Text) || !added) {
            return Next.of(shown);
          }
          var asked =
              Requests.ask(new ReadEditorConfig(file), r -> new EditorMessage.Shaped(file, r));
          boolean previewed =
              s.inUse().options().bool("markdown_preview.open_markdown_files_in_preview")
                  && shown.editors().tab(file).filter(PreviewRules::markdown).isPresent();
          return Next.of(
              shown, previewed ? asked.combine(Requests.send(new PreviewMessage.Open())) : asked);
        },
        err -> Next.of(s.notice("Could not open " + file.getFileName() + ": " + err)));
  }

  /**
   * Whether the tab to the left shows after the shown one closes ({@code tabs.activate_on_close}).
   */
  private static boolean left(Studio s) {
    return s.inUse().options().text("tabs.activate_on_close").equals("left_neighbour");
  }
}
