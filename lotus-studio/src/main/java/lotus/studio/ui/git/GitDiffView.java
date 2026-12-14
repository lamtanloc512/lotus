package lotus.studio.ui.git;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.git.Patch;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.ui.editor.EditorLook;
import lotus.studio.ui.files.FileSymbols;

/**
 * The diff dialog over the window: a file's hunks on one side of the index, each with the button
 * that stages or unstages it, the whole file staged or unstaged, and the file opened in the editor;
 * or the buffer against HEAD (Compare with HEAD), read only. Escape or the scrim closes it. The
 * lines are placed only near what is in view, so a long diff costs a frame what a short one does.
 * Pure view.
 */
public final class GitDiffView {

  private GitDiffView() {}

  /** The diff last drawn, in which theme, and what it drew. */
  private record Drawn(
      DiffView diff,
      Theme theme,
      SyntaxTheme syntax,
      Style code,
      boolean split,
      Node<Message> node) {}

  private static volatile Drawn last;

  /**
   * The dialog for {@code s}, while open, else a conflict's comparison ({@link ConflictDialog});
   * the same diff draws the same node.
   */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.git()
        .diff()
        .map(d -> {
          var code = EditorLook.font(s.inUse(), k.theme());
          var syntax = s.syntax();
          boolean split = DiffView.split(s.inUse().options());
          var drawn = last;
          if (drawn != null
              && drawn.diff() == d
              && drawn.theme() == k.theme()
              && drawn.syntax() == syntax
              && drawn.split() == split
              && drawn.code().equals(code)) {
            return drawn.node();
          }
          var node = dialog(d, syntax, code, split, k);
          last = new Drawn(d, k.theme(), syntax, code, split, node);
          return node;
        })
        .or(() -> ConflictDialog.layer(s, k));
  }

  private static Node<Message> dialog(
      DiffView d, SyntaxTheme syntax, Style code, boolean split, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var counts = d.tally();
    var path = d.path();
    var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    Message close = new ChangesMessage.CloseDiff();
    var side =
        switch (d.side()) {
          case STAGED -> "Staged";
          case UNSTAGED -> "Not staged";
          case HEAD -> "Against HEAD";
          case COMMIT ->
              d.commit().map(c -> "Commit " + GitRules.shortId(c.oid())).orElse("Commit");
        };
    Node<Message> whole =
        switch (d.side()) {
          case STAGED ->
              k.button(
                  "Unstage File",
                  (Message) new GitPageMessage.Unstage(List.of(path)),
                  Kit.Variant.SECONDARY,
                  Kit.Size.SM);
          case UNSTAGED ->
              ui.row(
                      k.button(
                          "Discard File…",
                          (Message) new GitPageMessage.DiscardAsk(List.of(path)),
                          Kit.Variant.GHOST,
                          Kit.Size.SM),
                      k.button(
                          "Stage File",
                          (Message) new GitPageMessage.Stage(List.of(path)),
                          Kit.Variant.SECONDARY,
                          Kit.Size.SM))
                  .gap(t.space(1));
          case HEAD, COMMIT -> ui.row();
        };
    var header =
        ui.row(
                FileSymbols.file(k, name),
                k.text(path, Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1)
                    .giveUp(1),
                k.badge(side, Kit.Variant.SECONDARY),
                k.text("+" + counts[0], Type.SM).color(t.success()),
                k.text("−" + counts[1], Type.SM).color(t.destructive()),
                layout(split, k),
                whole,
                k.button(
                    "Review…",
                    (Message) new ReviewMessage.OpenGit(path),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                k.button(
                    "Open File",
                    (Message) new GitPageMessage.OpenFile(path),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                k.iconButton(Icons.X, close, Kit.Size.SM, "Close"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(header, k.separator(), body(d, syntax, code, split, k).grow(1))
            .grow(1)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", close);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(close);
    return k.modal(scrim, panel, Align.STRETCH);
  }

  /**
   * The hunks: each {@code @@} line with its button, then its lines as the editor draws them (its
   * font, the syntax colours, the old and new line numbers).
   */
  private static Node.Box<Message> body(
      DiffView d, SyntaxTheme syntax, Style code, boolean split, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (d.patch().binary()) {
      return ui.column(k.muted("A binary file: git shows no lines."))
          .padding(Insets.all(t.space(6)));
    }
    if (d.patch().hunks().isEmpty()) {
      return ui.column(k.muted("No changes.")).padding(Insets.all(t.space(6)));
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    int n = 0;
    if (split) {
      rows.add(sideTitles(k).key("sides"));
    }
    for (int i = 0; i < d.patch().hunks().size(); i++) {
      var h = d.patch().hunks().get(i);
      var title =
          k.text("@@ −" + h.oldStart() + " +" + h.newStart() + " @@", Type.XS)
              .style(code)
              .fontSize(t.size(Type.XS))
              .lineHeight(1.3f)
              .color(t.info());
      boolean wholeFile =
          h.oldStart() == 0 && h.lines().stream().allMatch(l -> l.kind() == Patch.Kind.ADDED);
      Node<Message> button =
          wholeFile && d.side() == DiffView.Side.UNSTAGED
              ? ui.row()
              : switch (d.side()) {
                case STAGED ->
                    k.button(
                        "Unstage Hunk",
                        (Message) new GitPageMessage.Hunk(i),
                        Kit.Variant.SECONDARY,
                        Kit.Size.XS);
                case UNSTAGED ->
                    ui.row(
                            k.button(
                                "Discard",
                                (Message) new GitPageMessage.DiscardHunkAsk(i),
                                Kit.Variant.GHOST,
                                Kit.Size.XS),
                            k.button(
                                "Stage Hunk",
                                (Message) new GitPageMessage.Hunk(i),
                                Kit.Variant.SECONDARY,
                                Kit.Size.XS))
                        .gap(t.space(1));
                case HEAD, COMMIT -> ui.row();
              };
      rows.add(
          ui.row(title, ui.spacer(), button)
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .background(t.info().withAlpha(0.08))
              .key("h" + n++));
      var lines = new ArrayList<Diff.Line>(h.lines().size());
      int before = h.oldStart();
      int after = h.newStart();
      for (var l : h.lines()) {
        lines.add(
            switch (l.kind()) {
              case SAME -> new Diff.Line(Diff.Kind.SAME, before++, after++, l.text());
              case ADDED -> new Diff.Line(Diff.Kind.ADDED, 0, after++, l.text());
              case REMOVED -> new Diff.Line(Diff.Kind.REMOVED, before++, 0, l.text());
            });
      }
      if (split) {
        rows.add(ConflictDialog.sides(d.path(), lines, syntax, code, null, k).key("s" + n++));
      } else {
        for (var row : ConflictDialog.lines(d.path(), lines, syntax, code, k)) {
          rows.add(row.key("l" + n++));
        }
      }
    }
    return ui.column(ui.column(rows).windowed()).scrollY();
  }

  /** Unified and Split, the one shown chosen; a press keeps the choice in the settings. */
  public static Node.Box<Message> layout(boolean split, Kit<Message> k) {
    return k.segmented(
        k.segment("Unified", !split, (Message) DiffView.layout(false), Kit.Size.XS),
        k.segment("Split", split, (Message) DiffView.layout(true), Kit.Size.XS));
  }

  /** Before and After over a split diff's sides, the gutter's room between them. */
  public static Node.Box<Message> sideTitles(Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            ui.row(k.text("Before", Type.XS).color(t.mutedForeground()))
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .width(0)
                .grow(1),
            ui.row().width(ConflictDialog.GUTTER),
            ui.row(k.text("After", Type.XS).color(t.mutedForeground()))
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .width(0)
                .grow(1))
        .background(t.muted().withAlpha(0.5));
  }
}
