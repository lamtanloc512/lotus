package lotus.studio.ui.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lotus.agent.FileChange;
import lotus.api.Align;
import lotus.api.GutterMark;
import lotus.api.Insets;
import lotus.api.LineTint;
import lotus.api.Node;
import lotus.api.Paints;
import lotus.api.Rope;
import lotus.api.Style;
import lotus.git.Gutter;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.agent.PreviewDiff;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.ui.editor.EditorLook;
import lotus.studio.ui.files.FileSymbols;

/**
 * The files open beside the chat in the Agent view's right-hand panel (ADR 0140): a tab for each
 * after the panel's Overview and Timeline, and the shown file's viewer in the panel's body, its
 * path, a File and Diff switch when the session changed it, then its text read-only in the code's
 * font and syntax colours with the changed lines in the gutter, its diff with each line's old and
 * new numbers ({@link PreviewDiff}), its picture, that the session deleted it, or why there is
 * none. Pure view.
 */
public final class FilePreviewView {

  private FilePreviewView() {}

  /** The longest name a tab shows; longer ones are cut. */
  static final int NAME = 20;

  /**
   * The panel while it shows a file, kept by what it is drawn from, each compared by identity: the
   * session's preview and changes, the look and the settings. A frame in which none of them changed
   * (a word streamed into the chat, a tick) hands back the same node, so the runtime lays out and
   * draws none of it again.
   */
  private static final Memo<PanelKey, Node.Box<Message>> PANELS = new Memo<>(4, 40, key -> 1);

  /** Each change's diff as shown, kept by the change's identity, so a look's change keeps it. */
  private static final Memo<Ids.Same, PreviewDiff> DIFFS = new Memo<>(16, 160, key -> 1);

  /** How many times a panel was built rather than taken from its memo: for tests. */
  public static volatile int built;

  private record PanelKey(
      Ids.Same open,
      Ids.Same changes,
      Optional<Path> root,
      Ids.Hashed theme,
      Ids.Same syntax,
      Ids.Same settings,
      Ids.Same project) {}

  /**
   * The panel showing {@code tab} of {@code open}: {@code strip}, the tabs, over the file's viewer.
   * The same node while {@code open}, the session's changes, the look and the settings are the same
   * instances.
   */
  static Node.Box<Message> panel(
      Studio s,
      FilePreview open,
      FilePreview.Tab tab,
      Supplier<Node<Message>> strip,
      Kit<Message> k) {
    var key =
        new PanelKey(
            new Ids.Same(open),
            new Ids.Same(s.agent().session().changes()),
            s.folder().root(),
            new Ids.Hashed(k.theme()),
            new Ids.Same(s.syntax()),
            new Ids.Same(s.settings()),
            new Ids.Same(s.project()));
    return PANELS.get(
        key,
        x -> {
          built++;
          var ui = k.ui();
          return ui.column(
                  strip.get().key("strip"),
                  k.separator().key("rule"),
                  viewer(s, tab, k).grow(1).key("file-" + tab.path()))
              .background(k.theme().background());
        });
  }

  /** A tab for each file open in {@code open}: its icon, its name and a close button. */
  public static List<Node.Keyed<Message>> tabs(FilePreview open, Kit<Message> k) {
    var out = new ArrayList<Node.Keyed<Message>>(open.tabs().size());
    for (var tab : open.tabs()) {
      boolean shown = open.shown().equals(Optional.of(tab.path()));
      var name = tab.name().length() > NAME ? tab.name().substring(0, NAME - 1) + "…" : tab.name();
      out.add(
          k.tab(
                  FileSymbols.file(k, tab.name()),
                  name,
                  shown,
                  false,
                  k.iconButton(
                      Icons.X, (Message) new FilePreviewMessage.Close(tab.path()), Kit.Size.XS),
                  (Message) new FilePreviewMessage.Show(tab.path()))
              .onMiddlePress(new FilePreviewMessage.Close(tab.path()))
              .onDoublePress(new FilePreviewMessage.Edit(tab.path()))
              .tooltip(tab.path())
              .key("file-" + tab.path()));
    }
    return out;
  }

  /** The shown file of session shown in {@code s}: its head, then its text, diff or picture. */
  private static Node.Box<Message> viewer(Studio s, FilePreview.Tab tab, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var change = FilePreview.change(s.agent().session(), s.folder().root(), tab.path());
    boolean diff = tab.mode() == FilePreview.Mode.DIFF && change.isPresent();
    var actions = new ArrayList<Node.Keyed<Message>>();
    if (change.isPresent()) {
      actions.add(
          k.segmented(
                  k.segment(
                      "File",
                      !diff,
                      (Message) new FilePreviewMessage.Mode(tab.path(), FilePreview.Mode.FILE)),
                  k.segment(
                      "Diff",
                      diff,
                      (Message) new FilePreviewMessage.Mode(tab.path(), FilePreview.Mode.DIFF)))
              .key("mode"));
    }
    actions.add(ui.spacer().key("space"));
    actions.add(
        k.iconButton(
                Icons.COPY, (Message) new PanelMessage.Copy(tab.path()), Kit.Size.XS, "Copy path")
            .key("copy"));
    actions.add(
        k.iconButton(
                Icons.FILE_CODE,
                (Message) new FilePreviewMessage.Edit(tab.path()),
                Kit.Size.XS,
                "Open in Editor")
            .key("editor"));
    actions.add(
        k.iconButton(
                Icons.X,
                (Message) new FilePreviewMessage.Close(tab.path()),
                Kit.Size.XS,
                "Close File Preview")
            .key("close"));
    var head =
        ui.column(
                k.text(tab.path(), Type.XS).color(t.mutedForeground()).keepEnd().key("path"),
                ui.row(actions).gap(t.space(1)).align(Align.CENTER).key("actions"))
            .gap(t.space(1))
            .padding(Insets.symmetric(t.space(2), t.space(3)));
    Node<Message> body = diff ? diffBody(s, tab.path(), change.get(), k) : fileBody(s, tab, k);
    return ui.column(head.key("head"), k.separator().key("rule"), body.key("content")).grow(1);
  }

  private static Node<Message> diffBody(Studio s, String path, FileChange change, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var diff = DIFFS.get(new Ids.Same(change), x -> PreviewDiff.of(change));
    var totals =
        ui.row(
                k.text("+" + diff.added(), Type.XS).color(t.success()),
                k.text("−" + diff.removed(), Type.XS).color(t.destructive()))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), t.space(3)));
    return ui.column(totals.key("totals"), hunks(s, path, change, diff, k).key("diff")).grow(1);
  }

  /**
   * Each hunk's {@code @@} line, then its lines after their old and new numbers and their sign, in
   * a read-only editor in the code's font and syntax colours, the numbers faded, added and removed
   * lines on their tints: the editor draws only the lines in view, however long the change.
   */
  private static Node<Message> hunks(
      Studio s, String path, FileChange change, PreviewDiff diff, Kit<Message> k) {
    var t = k.theme();
    var text = diff.text();
    var tints = new ArrayList<LineTint>(diff.runs().size());
    var numbers = new ArrayList<Paints.Paint>(text.lineCount());
    var faded = Style.empty().color(t.mutedForeground());
    int width = 2 * diff.digits() + 1;
    for (var run : diff.runs()) {
      var tint =
          switch (run.kind()) {
            case HEAD -> t.info().withAlpha(0.10);
            case ADDED -> t.success().withAlpha(0.13);
            case REMOVED -> t.destructive().withAlpha(0.13);
            case SAME -> null;
          };
      if (tint != null) {
        tints.add(new LineTint(run.from(), run.to(), tint));
      }
      if (run.kind() != PreviewDiff.Kind.HEAD) {
        for (int line = run.from(); line < run.to(); line++) {
          int at = text.lineStart(line);
          numbers.add(new Paints.Paint(at, at + width, faded));
        }
      }
    }
    var name =
        change.path().contains("/")
            ? change.path().substring(change.path().lastIndexOf('/') + 1)
            : change.path();
    return code(s, path, name, text, k)
        .lineNumbers(false)
        .lineTints(tints)
        .paints(Paints.of(numbers));
  }

  private static Node<Message> fileBody(Studio s, FilePreview.Tab tab, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (tab.body()) {
      case FilePreview.Loading l ->
          ui.row(ui.spacer(), k.spinner(16, t.mutedForeground()), ui.spacer())
              .padding(Insets.all(t.space(6)));
      case FilePreview.Failed(var why) -> note(k, "This file could not be read", why);
      case FilePreview.Missing m ->
          FilePreview.change(s.agent().session(), s.folder().root(), tab.path())
                  .filter(FileChange::deleted)
                  .isPresent()
              ? note(k, "Deleted by the session", "What it held is in the Diff.")
              : note(k, "This file is no longer on disk", tab.path());
      case FilePreview.Read(var contents, var marks) ->
          switch (contents) {
            case Contents.Text text -> editor(s, tab, text, marks, k);
            case Contents.Picture p ->
                ui.column(
                        ui.picture(p.image())
                            .fit(Node.Picture.Fit.SCALE_DOWN)
                            .grow(1)
                            .key("picture-" + tab.path()))
                    .padding(Insets.all(t.space(3)))
                    .grow(1);
            case Contents.Unreadable(var why) -> note(k, "This file is not shown here", why);
          };
    };
  }

  private static Node<Message> note(Kit<Message> k, String title, String detail) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.spacer(),
            ui.column(
                    k.text(title, Type.SM).color(t.foreground()),
                    k.text(detail, Type.XS).color(t.mutedForeground()))
                .gap(t.space(1))
                .align(Align.CENTER),
            ui.spacer())
        .align(Align.CENTER)
        .padding(t.space(6))
        .grow(1);
  }

  /**
   * The file's text in a read-only editor in the code's font and the look's syntax colours, the
   * lines the session changed marked in the gutter.
   */
  private static Node<Message> editor(
      Studio s, FilePreview.Tab tab, Contents.Text text, List<Gutter.Mark> marks, Kit<Message> k) {
    var t = k.theme();
    var bars = new ArrayList<GutterMark>(marks.size());
    for (var mark : marks) {
      bars.add(
          new GutterMark(
              mark.from(),
              mark.to(),
              switch (mark.kind()) {
                case ADDED -> t.success();
                case MODIFIED -> t.info();
                case REMOVED -> t.destructive();
              }));
    }
    var editor =
        code(s, tab.path(), tab.name(), text.text(), k)
            .lineNumbers(s.inUse().options().bool("gutter.line_numbers"))
            .gutterMarks(bars);
    return k.ui().column(editor.key("viewer-" + tab.path())).grow(1);
  }

  /**
   * {@code text}, named {@code name}, in a read-only editor in the code's font and the look's
   * syntax colours for the language its name says.
   */
  private static Node.Editor<Message> code(
      Studio s, String path, String name, Rope text, Kit<Message> k) {
    var t = k.theme();
    var syntax = s.syntax();
    var prefs = s.inUse();
    var ink = syntax.foreground().orElse(t.foreground());
    var style = EditorLook.font(prefs, t).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    var page = syntax.background();
    if (page.isPresent()) {
      style = style.background(page.get());
      gutter =
          gutter.background(page.get()).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var language = Languages.of(name);
    var editor =
        k.ui()
            .editor(text, c -> (Message) new FilePreviewMessage.Show(path))
            .label(name)
            .style(style)
            .gutter(gutter)
            .highlight(
                EditorLook.highlighter(
                    Languages.highlighter(language, syntax), language.syntax(true), prefs, t))
            .readOnly(true)
            .minimap(false)
            .grow(1);
    return EditorLook.apply(editor, prefs, t, syntax, ink);
  }
}
