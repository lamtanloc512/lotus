package lotus.studio.ui.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.review.Review;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.ui.KeyLabels;
import lotus.studio.ui.agent.AgentView;
import lotus.studio.ui.editor.EditorLook;
import lotus.studio.ui.files.FileSymbols;
import lotus.studio.ui.git.ConflictDialog;
import lotus.studio.ui.git.GitDiffView;
import lotus.studio.ui.settings.Actions;

/**
 * The review of a session's changes, as a dialog over the window: the files it changed on the left,
 * each with the box that takes it into the commit and the button that shows its diff, and on the
 * right that file's hunks, line by line, whose hunk titles and lines are pressed to pick one; the
 * commit message and the button under them, and what went wrong. Only the rows in view are drawn,
 * and a diff is built once for the patch it shows, so a frame costs what a short diff does however
 * long the file is. Escape or the scrim closes it. Pure view.
 */
public final class ReviewView {

  private ReviewView() {}

  /** How wide the list of files is. */
  static final float FILES = 260;

  /** How wide a line number is. */
  static final float NUMBER = 34;

  /** The diff drawn last, what it read, and what it drew: a patch draws the same rows again. */
  private record Drawn(
      Patch patch,
      Optional<Review.Spot> spot,
      List<Review.Comment> comments,
      Theme theme,
      Style code,
      boolean split,
      SyntaxTheme syntax,
      Node<Message> node) {}

  private static volatile Drawn last;

  /** The review for {@code s}, while it is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var code = EditorLook.font(s.inUse(), k.theme());
    boolean split = DiffView.split(s.inUse().options());
    var syntax = s.syntax();
    return s.review().map(r -> dialog(r, code, split, syntax, k));
  }

  private static Node<Message> dialog(
      Review r, Style code, boolean split, SyntaxTheme syntax, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var counts = r.patch().map(ReviewView::tally).orElse(new int[] {0, 0});
    var subtitle =
        r.files().isEmpty()
            ? "The session changed no file."
            : r.files().size()
                + (r.files().size() == 1 ? " file changed" : " files changed")
                + (r.shown().isEmpty() ? "" : " · click a line to comment on it");
    var header =
        ui.row(
                k.icon(Icons.GIT_PULL_REQUEST, 16).color(t.foreground()),
                ui.column(
                        k.text("Review changes", Type.SM)
                            .fontWeight(FontWeight.MEDIUM)
                            .color(t.foreground()),
                        k.text(subtitle, Type.XS)
                            .color(t.mutedForeground())
                            .maxLines(1)
                            .grow(1)
                            .giveUp(1))
                    .grow(1)
                    .giveUp(1),
                asker(r, k),
                r.files().isEmpty() ? ui.row() : GitDiffView.layout(split, k),
                r.files().isEmpty()
                    ? ui.row()
                    : ui.row(
                            k.text("+" + counts[0], Type.SM).color(t.success()),
                            k.text("−" + counts[1], Type.SM).color(t.destructive()))
                        .gap(t.space(1.5f))
                        .align(Align.CENTER),
                k.iconButton(Icons.X, new ReviewMessage.Close(), Kit.Size.SM, "Close"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(
                header,
                k.separator(),
                body(r, code, split, syntax, k).grow(1),
                k.separator(),
                footer(r, k))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new ReviewMessage.Close());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress(new ReviewMessage.Close());
    return k.modal(scrim, panel, Align.STRETCH);
  }

  /** The files on the left and the shown file's diff on the right. */
  private static Node.Box<Message> body(
      Review r, Style code, boolean split, SyntaxTheme syntax, Kit<Message> k) {
    if (r.files().isEmpty()) {
      return k.ui()
          .column(k.muted("Ask the agent for a change and its files show here, to commit."))
          .padding(Insets.all(k.theme().space(6)))
          .grow(1);
    }
    var right =
        r.assist().review().isEmpty()
            ? hunks(r, code, split, syntax, k).grow(1)
            : k.ui()
                .column(
                    written(r.assist().review().get(), k),
                    k.separator(),
                    hunks(r, code, split, syntax, k).grow(1))
                .grow(1);
    return k.ui().row(files(r, k), k.separatorVertical(), right).grow(1);
  }

  /** How tall the model's review may grow before it scrolls. */
  static final float WRITTEN = 220;

  /**
   * The header's button that asks the model for its review, or a line while it writes one; nothing
   * with no file to read.
   */
  private static Node<Message> asker(Review r, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (r.files().isEmpty()) {
      return ui.row();
    }
    if (r.assist().reviewing()) {
      return ui.row(
              k.spinner(12, t.mutedForeground()),
              k.text("The model is reading the changes…", Type.XS).color(t.mutedForeground()))
          .gap(t.space(1.5f))
          .align(Align.CENTER);
    }
    return Actions.button(
            k,
            Icons.SPARKLES,
            r.assist().review().isPresent() ? "Review again" : "Review with the model",
            new ReviewMessage.AskReview())
        .tooltip("The model reads every change of the session and says what it would fix");
  }

  /**
   * The review the model wrote, as Markdown above the diff, with the buttons that hand it to the
   * agent or put it away.
   */
  private static Node.Box<Message> written(String review, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var head =
        ui.row(
                k.icon(Icons.SPARKLES, 13).color(t.mutedForeground()),
                k.text("The model's review", Type.XS)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.mutedForeground())
                    .grow(1),
                Actions.button(k, Icons.ARROW_UP, "Send to Agent", new ReviewMessage.SendReview())
                    .tooltip("Put the review in the session's draft, for the agent to fix"),
                k.iconButton(Icons.X, new ReviewMessage.DismissReview(), Kit.Size.XS, "Dismiss"))
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    return ui.column(
            head,
            ui.column(ui.column(AgentView.reply(review, k)).selectable())
                .maxHeight(WRITTEN)
                .scrollY())
        .gap(t.space(1.5f))
        .padding(Insets.symmetric(t.space(3), t.space(4)))
        .background(t.muted().withAlpha(0.35));
  }

  /** The files the session changed: the box that takes one into the commit, and its diff. */
  private static Node.Box<Message> files(Review r, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    rows.add(k.checkbox("All files", r.allSelected(), new ReviewMessage.ToggleAll()).key("all"));
    for (var path : r.files()) {
      var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
      var chosen = r.selected().contains(path);
      rows.add(
          k.item(
                  Kit.Size.SM,
                  r.shown().filter(path::equals).isPresent(),
                  List.of(
                      k.iconButton(
                          chosen ? Icons.CHECK : Icons.CIRCLE,
                          new ReviewMessage.Toggle(path),
                          Kit.Size.XS,
                          chosen ? "Leave out of the commit" : "Commit this file"),
                      FileSymbols.file(k, name),
                      k.text(name, Type.SM).color(t.foreground()).maxLines(1).noWrap().grow(1)))
              .onPress(new ReviewMessage.Pick(path))
              .tooltip(path)
              .key(path));
    }
    return ui.column(ui.column(rows).gap(t.space(0.5f)).windowed())
        .width(FILES)
        .shrinkTo(FILES / 2)
        .padding(Insets.symmetric(t.space(2), t.space(2)))
        .scrollY();
  }

  /** The shown file's diff: each hunk's title, then its lines, either pressed to pick one. */
  private static Node.Box<Message> hunks(
      Review r, Style code, boolean split, SyntaxTheme syntax, Kit<Message> k) {
    var drawn = last;
    if (drawn != null
        && drawn.patch() == r.patch().orElse(null)
        && drawn.theme() == k.theme()
        && drawn.code().equals(code)
        && drawn.split() == split
        && drawn.syntax() == syntax
        && drawn.spot().equals(r.spot())
        && drawn.comments().equals(r.comments(r.shown().orElse("")))) {
      return bordered(drawn.node(), k);
    }
    var node = rows(r, code, split, syntax, k);
    last =
        new Drawn(
            r.patch().orElse(null),
            r.spot(),
            r.comments(r.shown().orElse("")),
            k.theme(),
            code,
            split,
            syntax,
            node);
    return bordered(node, k);
  }

  private static Node.Box<Message> bordered(Node<Message> node, Kit<Message> k) {
    return node instanceof Node.Box<Message> b ? b : k.ui().column(node);
  }

  /** What the shown file's diff reads, or what keeps it from being read. */
  private static Node<Message> rows(
      Review r, Style code, boolean split, SyntaxTheme syntax, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (r.patch().isEmpty()) {
      return ui.column(k.muted(r.loading() ? "Reading the diff…" : "Pick a file to see its diff."))
          .padding(Insets.all(t.space(6)))
          .grow(1);
    }
    var patch = r.patch().get();
    if (patch.binary()) {
      return ui.column(k.muted("A binary file: there are no lines to read."))
          .padding(Insets.all(t.space(6)))
          .grow(1);
    }
    if (patch.hunks().isEmpty()) {
      return ui.column(k.muted("No changes: the file is as the last commit has it."))
          .padding(Insets.all(t.space(6)))
          .grow(1);
    }
    var file = r.shown().orElse("");
    var rows = new ArrayList<Node.Keyed<Message>>();
    int n = 0;
    if (split) {
      rows.add(GitDiffView.sideTitles(k).key("sides"));
    }
    for (int i = 0; i < patch.hunks().size(); i++) {
      var hunk = patch.hunks().get(i);
      var heading = Review.Spot.hunk(i);
      var hunkPicked = r.spot().filter(heading::equals).isPresent();
      rows.add(
          ui.row(
                  k.text(title(hunk), Type.XS)
                      .style(code)
                      .fontSize(t.size(Type.XS))
                      .color(t.info())
                      .grow(1),
                  hunkPicked ? k.badge("picked", Kit.Variant.SECONDARY) : ui.row())
              .gap(t.space(1))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .background(t.info().withAlpha(0.10))
              .onPress(new ReviewMessage.ChooseSpot(i, -1))
              .key("h" + n++));
      if (hunkPicked) {
        rows.add(note(r, k, heading).key("hc" + n++));
      } else {
        var noted = r.commentAt(file, heading);
        if (noted.isPresent()) {
          rows.add(said(noted.get(), k).key("hc" + n++));
        }
      }
      if (split) {
        n = splitRows(r, file, i, hunk, code, rows, n, syntax, k);
        continue;
      }
      int before = hunk.oldStart();
      int after = hunk.newStart();
      for (int j = 0; j < hunk.lines().size(); j++) {
        var line = hunk.lines().get(j);
        int oldLine = 0;
        int newLine = 0;
        switch (line.kind()) {
          case SAME -> {
            oldLine = before++;
            newLine = after++;
          }
          case REMOVED -> oldLine = before++;
          case ADDED -> newLine = after++;
        }
        var sign =
            switch (line.kind()) {
              case SAME -> " ";
              case ADDED -> "+";
              case REMOVED -> "−";
            };
        var row =
            ui.row(
                    number(oldLine, code, k),
                    number(newLine, code, k),
                    k.text(sign, Type.SM).style(code).color(t.mutedForeground()).noWrap(),
                    k.text(line.text().isEmpty() ? " " : line.text(), Type.SM)
                        .style(code)
                        .color(t.foreground())
                        .maxLines(1)
                        .noWrap()
                        .grow(1))
                .gap(t.space(1))
                .padding(Insets.symmetric(0, t.space(3)))
                .onPress(new ReviewMessage.ChooseSpot(i, j));
        int hunkAt = i;
        int lineAt = j;
        boolean picked = r.spot().filter(s -> s.hunk() == hunkAt && s.line() == lineAt).isPresent();
        row =
            switch (line.kind()) {
              case SAME -> picked ? row.background(t.info().withAlpha(0.16)) : row;
              case ADDED -> row.background(t.success().withAlpha(picked ? 0.30 : 0.14));
              case REMOVED -> row.background(t.destructive().withAlpha(picked ? 0.30 : 0.14));
            };
        rows.add(row.key("l" + n++));
        var at = new Review.Spot(hunkAt, lineAt);
        if (picked) {
          rows.add(note(r, k, at).key("c" + n++));
        } else {
          var noted = r.commentAt(file, at);
          if (noted.isPresent()) {
            rows.add(said(noted.get(), k).key("c" + n++));
          }
        }
      }
    }
    return ui.column(ui.column(rows).windowed()).scrollY();
  }

  /**
   * Hunk {@code i}'s lines side by side, joined by bands ({@link ConflictDialog#sides}), each line
   * pressed to comment on it; the comments on its lines under it, in order. Returns the next row
   * key's number.
   */
  private static int splitRows(
      Review r,
      String file,
      int i,
      Patch.Hunk hunk,
      Style code,
      List<Node.Keyed<Message>> rows,
      int n,
      SyntaxTheme syntax,
      Kit<Message> k) {
    var lines = new ArrayList<Diff.Line>(hunk.lines().size());
    int before = hunk.oldStart();
    int after = hunk.newStart();
    for (var l : hunk.lines()) {
      lines.add(
          switch (l.kind()) {
            case SAME -> new Diff.Line(Diff.Kind.SAME, before++, after++, l.text());
            case ADDED -> new Diff.Line(Diff.Kind.ADDED, 0, after++, l.text());
            case REMOVED -> new Diff.Line(Diff.Kind.REMOVED, before++, 0, l.text());
          });
    }
    rows.add(
        ConflictDialog.sides(file, lines, syntax, code, j -> new ReviewMessage.ChooseSpot(i, j), k)
            .key("s" + n++));
    for (int j = 0; j < lines.size(); j++) {
      var at = new Review.Spot(i, j);
      if (r.spot().filter(at::equals).isPresent()) {
        rows.add(note(r, k, at).key("c" + n++));
      } else {
        var noted = r.commentAt(file, at);
        if (noted.isPresent()) {
          rows.add(said(noted.get(), k).key("c" + n++));
        }
      }
    }
    return n;
  }

  /** The one-line field that writes the comment on {@code at} of the shown file. */
  private static Node<Message> note(Review r, Kit<Message> k, Review.Spot at) {
    var t = k.theme();
    var said = r.commentAt(r.shown().orElse(""), at).map(Review.Comment::text).orElse("");
    return k.ui()
        .row(
            k.icon(Icons.MESSAGE_SQUARE, 14).color(t.info()),
            k.input(said, "Comment on this line", ReviewMessage.CommentTyped::new, Kit.Size.SM)
                .grow(1))
        .gap(t.space(2))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1), t.space(3)));
  }

  /** A comment written on a line, under the line it is about. */
  private static Node<Message> said(Review.Comment comment, Kit<Message> k) {
    var t = k.theme();
    return k.ui()
        .row(
            k.icon(Icons.MESSAGE_SQUARE, 14).color(t.info()),
            k.text(comment.text(), Type.SM).color(t.foreground()).grow(1).maxLines(2))
        .gap(t.space(2))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1), t.space(3)))
        .background(t.info().withAlpha(0.06));
  }

  /** A line's number on one side of the diff, in the room {@link #NUMBER} leaves, or nothing. */
  private static Node<Message> number(int line, Style code, Kit<Message> k) {
    var t = k.theme();
    var text =
        k.text(line == 0 ? "" : Integer.toString(line), Type.XS)
            .style(code)
            .fontSize(t.size(Type.XS))
            .lineHeight(1.3f)
            .color(t.mutedForeground())
            .noWrap();
    return k.ui().row(k.ui().spacer(), text).width(NUMBER);
  }

  /** The commit: the message, the button, and what the last thing asked said. */
  private static Node.Box<Message> footer(Review r, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    r.error()
        .ifPresent(why -> {
          var failed = r.patch().isEmpty() || r.loading();
          rows.add(
              ui.row(
                      k.icon(failed ? Icons.WARNING : Icons.INFO, 14).color(t.destructive()),
                      k.text(why, Type.SM).color(t.destructive()).grow(1).maxLines(2))
                  .gap(t.space(2))
                  .align(Align.CENTER)
                  .key("error"));
        });
    int notes = r.comments().size();
    if (notes > 0) {
      rows.add(
          ui.row(
                  k.icon(Icons.MESSAGE_SQUARE, 14).color(t.mutedForeground()),
                  k.text(
                          notes == 1
                              ? "1 comment goes with the commit"
                              : notes + " comments go with the commit",
                          Type.SM)
                      .color(t.mutedForeground())
                      .grow(1)
                      .maxLines(1),
                  Actions.button(
                      k,
                      Icons.ARROW_UP,
                      "Send Comments to Agent",
                      new ReviewMessage.SendComments()))
              .gap(t.space(2))
              .align(Align.CENTER)
              .key("comments"));
    }
    rows.add(
        ui.row(
                ui.column(message(r, k)).grow(1),
                r.assist().suggesting()
                    ? ui.row(
                            k.spinner(12, t.mutedForeground()),
                            k.text("Writing…", Type.XS).color(t.mutedForeground()))
                        .gap(t.space(1.5f))
                        .align(Align.CENTER)
                        .key("suggest")
                    : k.iconButton(
                            Icons.SPARKLES,
                            new ReviewMessage.Suggest(),
                            Kit.Size.SM,
                            "Let the model write the message")
                        .key("suggest"),
                k.button(
                        r.loading() ? "Working…" : "Commit",
                        (Message) new ReviewMessage.Commit(),
                        r.committable() ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY,
                        Kit.Size.SM)
                    .key("commit"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("commit-row"));
    return ui.column(rows).gap(t.space(2)).padding(Insets.symmetric(t.space(3), t.space(4)));
  }

  /** The commit message: as many lines as it holds, two at least, committed with ⌘↩. */
  private static Node<Message> message(Review r, Kit<Message> k) {
    var t = k.theme();
    float size = t.size(Type.SM);
    int lines = Math.clamp(r.message().split("\n", -1).length, 2, 6);
    var editor =
        k.ui()
            .editor(r.message(), text -> (Message) new ReviewMessage.Typed(text))
            .label("Commit message")
            .lineNumbers(false)
            .autofocus(true)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .captures(Map.of("mod-enter", (Message) new ReviewMessage.Commit()));
    if (!r.message().isEmpty()) {
      return editor;
    }
    var hint =
        k.ui()
            .column(
                k.text("Commit message (" + KeyLabels.of("mod-enter") + " to commit)", Type.SM)
                    .color(t.mutedForeground()))
            .padding(Insets.of(0, 0, 0, size));
    return k.ui().column(k.ui().stack(hint, editor)).padding(Insets.symmetric(t.space(1), 0));
  }

  /** A hunk's title as git writes it: its start and line count on each side. */
  static String title(Patch.Hunk hunk) {
    return "@@ −"
        + hunk.oldStart()
        + (hunk.oldCount() == 1 ? "" : "," + hunk.oldCount())
        + " +"
        + hunk.newStart()
        + (hunk.newCount() == 1 ? "" : "," + hunk.newCount())
        + " @@";
  }

  /** How many lines the patch adds and removes, as {@code {added, removed}}. */
  static int[] tally(Patch patch) {
    int added = 0;
    int removed = 0;
    for (var hunk : patch.hunks()) {
      for (var line : hunk.lines()) {
        switch (line.kind()) {
          case ADDED -> added++;
          case REMOVED -> removed++;
          case SAME -> {}
        }
      }
    }
    return new int[] {added, removed};
  }
}
