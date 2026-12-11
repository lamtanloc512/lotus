package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.GutterMark;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.git.Gutter;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.FilePreview;
import lotus.pad.diff.Diffs;
import lotus.pad.files.Disk;
import lotus.pad.syntax.Languages;

/**
 * The Agent view's right-hand panel ({@link FilePreview}): a strip of tabs, the Overview and the
 * Timeline first and alone when no file is open, and under it the shown file's viewer, the Timeline
 * ({@link TimelineView}) or the overview itself. Pure functions of the model.
 */
final class FilePreviewView {

  private FilePreviewView() {}

  /** The longest name a tab shows; longer ones are cut. */
  static final int NAME = 20;

  /**
   * {@code overview} (the panel as it was) under a strip of tabs, or a file's viewer in its place.
   */
  static Node.Box<Pad.Msg> panel(Pad.Model m, Kit<Pad.Msg> k, Node.Box<Pad.Msg> overview) {
    var h = m.harness();
    var s = h.session();
    var open = h.layout().chat().preview(s.id());
    var ui = k.ui();
    var t = k.theme();
    Node.Box<Pad.Msg> body =
        open.current()
            .map(tab -> viewer(m, s, tab, open.blurs(), k))
            .orElseGet(() -> open.showsTimeline() ? TimelineView.panel(m, k) : overview);
    var key =
        open.shown().map(p -> "file-" + p).orElse(open.showsTimeline() ? "timeline" : "overview");
    return ui.column(strip(open, k).key("strip"), k.separator().key("rule"), body.grow(1).key(key))
        .background(t.background());
  }

  /**
   * The tabs: the Overview and the Timeline, then a pill for each open file with its icon, its name
   * and a close button; many wrap.
   */
  private static Node<Pad.Msg> strip(FilePreview open, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var pills = new ArrayList<Node.Keyed<Pad.Msg>>();
    boolean overview = !open.viewing() && !open.showsTimeline();
    pills.add(
        k.tab(
                k.tabIcon(Icons.LIST, overview),
                "Overview",
                overview,
                false,
                ui.row(),
                new Harness.PreviewOverview())
            .key("overview"));
    pills.add(
        k.tab(
                k.tabIcon(Icons.LIST_TREE, open.showsTimeline()),
                "Timeline",
                open.showsTimeline(),
                false,
                ui.row(),
                new Harness.PreviewTimeline())
            .key("timeline"));
    for (var tab : open.tabs()) {
      boolean shown = open.shown().equals(Optional.of(tab.path()));
      var name = tab.name().length() > NAME ? tab.name().substring(0, NAME - 1) + "…" : tab.name();
      pills.add(
          k.tab(
                  PadView.fileGlyph(k, tab.name(), PadView.GLYPH),
                  name,
                  shown,
                  false,
                  k.iconButton(Icons.X, new Harness.PreviewClose(tab.path()), Kit.Size.XS),
                  new Harness.PreviewShow(tab.path()))
              .onMiddlePress(new Harness.PreviewClose(tab.path()))
              .onDoublePress(new Harness.PreviewEditor(tab.path(), 0))
              .key("tab-" + tab.path()));
    }
    var reload =
        k.iconButton(
            Icons.REFRESH,
            new Customize.Read(),
            Kit.Size.XS,
            "Read the plugins, servers, skills and commands from disk again");
    // tabs keep their names and wrap onto another line when there are many: the strip never clips
    // the shown one
    return ui.row(
            ui.row(pills)
                .wraps()
                .gap(t.space(1))
                .align(Align.CENTER)
                .grow(1)
                .access(Access.of(Role.TAB_LIST).label("Agent files"))
                .key("tabs"),
            reload.key("reload"))
        .gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(2), t.space(2)));
  }

  /**
   * One file: its path and the ways to use it, then its text, its change, its picture or why there
   * is none.
   */
  private static Node.Box<Pad.Msg> viewer(
      Pad.Model m, Session s, FilePreview.Tab tab, int blurs, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var root = h.layout().root(s.id(), m.root());
    var change = AgentFiles.changed(s, tab.path()).map(s.changes()::get);
    boolean diff = tab.mode() == FilePreview.Mode.DIFF && change.isPresent();
    int line = tab.line().orElse(0);
    var file = root.resolve(tab.path()).normalize();
    var path = k.text(tab.path(), Type.XS).color(t.mutedForeground()).keepEnd().grow(1);
    var actions = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (change.isPresent()) {
      actions.add(
          k.segmented(
                  k.segment(
                      "File",
                      !diff,
                      new Harness.PreviewMode(tab.path(), FilePreview.Mode.FILE),
                      Kit.Size.XS),
                  k.segment(
                      "Diff",
                      diff,
                      new Harness.PreviewMode(tab.path(), FilePreview.Mode.DIFF),
                      Kit.Size.XS))
              .key("mode"));
    }
    actions.add(ui.spacer().key("space"));
    actions.add(
        HarnessView.quiet(k, Icons.COPY, "Copy path", new Menus.Copy(tab.path())).key("copy"));
    actions.add(
        HarnessView.quiet(
                k, Icons.FILE_CODE, "Open in Editor", new Harness.PreviewEditor(tab.path(), line))
            .key("editor"));
    var head =
        ui.column(
                ui.row(
                        path,
                        k.iconButton(Icons.X, new Harness.PreviewClose(tab.path()), Kit.Size.XS))
                    .gap(t.space(1))
                    .align(Align.CENTER),
                ui.row(actions).gap(t.space(1)).align(Align.CENTER))
            .gap(t.space(1))
            .padding(Insets.symmetric(t.space(2), t.space(3)));
    Node<Pad.Msg> body = diff ? diffBody(m, change.get(), k) : fileBody(m, file, tab, blurs, k);
    return ui.column(head.key("head"), k.separator().key("rule"), body.key("content"))
        .onKey("escape", new Harness.PreviewBlur());
  }

  static Node<Pad.Msg> diffBody(Pad.Model m, FileChange change, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    if (change.reviewed()) {
      return ui.column(k.muted("Everything the agent changed here is reviewed."))
          .padding(Insets.all(t.space(4)))
          .grow(1);
    }
    var s = m.harness().session();
    var n = Diffs.counts(change);
    var comment = new Review.OpenAt(s.id(), Review.Note.file(change.path()));
    var totals =
        ui.row(
                k.text("+" + n[0], Type.XS).color(t.success()),
                k.text("−" + n[1], Type.XS).color(t.destructive()),
                ui.spacer(),
                k.text("Click a line to comment", Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .giveUp(1),
                HarnessView.quiet(k, Icons.MESSAGE_SQUARE, "Comment on file", comment))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), t.space(3)));
    var hunks =
        HarnessView.diffView(
            change, Optional.of(s.id()), m.colours(t), EditorLook.font(m.prefs(), t), k);
    return ui.column(totals.key("totals"), hunks.grow(1).scrollY().key("diff-" + change.path()))
        .grow(1);
  }

  private static Node<Pad.Msg> fileBody(
      Pad.Model m, Path file, FilePreview.Tab tab, int blurs, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (tab.body()) {
      case FilePreview.Loading _ ->
          ui.row(ui.spacer(), k.spinner(16, t.mutedForeground()), ui.spacer())
              .padding(Insets.all(t.space(6)));
      case FilePreview.Missing _ ->
          note(k, "This file is not there", "It was deleted or moved, here or by something else.");
      case FilePreview.Failed(var why) -> note(k, "This file could not be read", why);
      case FilePreview.Read(var contents, var marks) ->
          switch (contents) {
            case Disk.Text text -> editor(m, file, tab, blurs, text, marks, k);
            case Disk.Picture p ->
                ui.column(
                        Pictures.view(
                                m,
                                file.toString(),
                                p.image(),
                                t.mutedForeground().withAlpha(0.4),
                                k)
                            .key("picture-" + tab.path()))
                    .grow(1);
            case Disk.Other o -> {
              var finder =
                  Platform.current() == Platform.MAC ? "Reveal in Finder" : "Show in Folder";
              yield ui.column(
                      ui.spacer(),
                      ui.column(
                              k.icon(Icons.FILE, 32).color(t.mutedForeground()),
                              k.text(o.why(), Type.SM).color(t.mutedForeground()),
                              k.text(PadView.size(o.size()), Type.XS).color(t.mutedForeground()),
                              ui.row(
                                  ui.spacer(),
                                  k.button(
                                      finder,
                                      new Menus.Reveal(file),
                                      Kit.Variant.SECONDARY,
                                      Kit.Size.SM),
                                  ui.spacer()))
                          .gap(t.space(2))
                          .align(Align.CENTER),
                      ui.spacer())
                  .align(Align.CENTER)
                  .padding(t.space(6))
                  .grow(1);
            }
          };
    };
  }

  private static Node<Pad.Msg> note(Kit<Pad.Msg> k, String title, String detail) {
    var t = k.theme();
    return k.ui()
        .column(
            k.ui().spacer(),
            k.ui()
                .column(
                    k.text(title, Type.SM).color(t.foreground()),
                    k.text(detail, Type.XS).color(t.mutedForeground()))
                .gap(t.space(1))
                .align(Align.CENTER),
            k.ui().spacer())
        .align(Align.CENTER)
        .padding(t.space(6))
        .grow(1);
  }

  /**
   * The file's text in a read-only editor in the code's font and the look's syntax colours, with
   * the lines the session changed in the gutter. The text is the editor's own when the file is open
   * there (unsaved edits show), else what was read. A line a link asked for is revealed and marked
   * until {@link Previews#MARK} passes; else the place last viewed comes back, or, the first time,
   * the first changed line is revealed.
   */
  private static Node<Pad.Msg> editor(
      Pad.Model m,
      Path file,
      FilePreview.Tab tab,
      int blurs,
      Disk.Text text,
      List<Gutter.Mark> marks,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var syntax = m.colours(t);
    var ink = syntax.foreground().orElse(t.foreground());
    var open =
        m.docs().stream()
            .flatMap(tab0 -> tab0.asText().stream())
            .filter(
                d -> d.path().map(p -> p.toAbsolutePath().normalize().equals(file)).orElse(false))
            .findFirst();
    var rope = open.map(Pad.Doc::text).orElse(text.text());
    var style = EditorLook.font(m.prefs(), t).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    if (syntax.background().isPresent()) {
      var page = syntax.background().get();
      style = style.background(page);
      gutter = gutter.background(page).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var bars = new ArrayList<GutterMark>();
    if (open.map(d -> !d.dirty()).orElse(true)) {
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
    }
    var name = tab.name();
    var editor =
        ui.editor(rope, c -> (Pad.Msg) new Harness.Done())
            .label(name)
            .grow(1)
            .style(style)
            .gutter(gutter)
            .lineNumbers(m.prefs().lineNumbers())
            .highlight(
                EditorLook.highlighter(
                    Languages.highlighter(Languages.of(name), syntax),
                    Languages.of(name).syntax(true),
                    m.prefs(),
                    t))
            .readOnly(true)
            .wrap(m.prefs().wrap())
            .minimap(false)
            .folding(true)
            .gutterMarks(bars)
            .onView(v -> new Harness.PreviewViewed(tab.path(), v));
    editor = EditorLook.apply(editor, m.prefs(), t, syntax, ink);
    if (tab.line().isPresent() && rope.lineCount() > 0) {
      int at = Math.clamp(tab.line().get() - 1, 0, rope.lineCount() - 1);
      var from = rope.lineStart(at);
      var to = rope.lineEnd(at);
      editor =
          editor
              .select(
                  new TextRange(from, from),
                  "reveal-" + tab.path() + "-" + tab.reveal() + "-" + blurs)
              .marks(
                  List.of(new TextRange(from, Math.max(from, to))),
                  Style.empty().background(t.warning().withAlpha(0.28)));
    } else if (tab.view().isPresent()) {
      editor =
          editor.restore(
              new TextRange(0, 0), false, tab.view().get(), "restore-" + tab.path() + "-" + blurs);
    } else if (!marks.isEmpty() && rope.lineCount() > 0) {
      int first = marks.stream().mapToInt(Gutter.Mark::from).min().orElseThrow();
      var from = rope.lineStart(Math.clamp(first, 0, rope.lineCount() - 1));
      editor = editor.select(new TextRange(from, from), "first-" + tab.path() + "-" + blurs);
    }
    return ui.column(editor.key("viewer-" + tab.path() + "-" + blurs)).grow(1);
  }
}
