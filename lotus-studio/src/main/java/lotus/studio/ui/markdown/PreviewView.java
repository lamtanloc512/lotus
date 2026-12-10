package lotus.studio.ui.markdown;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Rope;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.markdown.Markdown;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.syntax.Languages;

/**
 * The Markdown preview beside the editor: a bar naming the file with a button that closes it, then
 * the file's text as the editor holds it drawn as a page ({@link MarkdownView}) that scrolls, as
 * wide as {@link #MEASURE} at most. Fenced code is coloured by its language in the worn look; a
 * link sends {@link PreviewMessage.Follow}.
 *
 * <p>The page is drawn once per version of the text: it is kept for the text's identity (a {@link
 * Rope} is a new value only when edited) and the worn look, so a frame that changes neither returns
 * the same node and costs nothing however long the file; an edit reads the text again and keeps the
 * nodes of the blocks that did not change. Pure from outside: the memo never changes an answer.
 */
public final class PreviewView {

  private PreviewView() {}

  /** The widest a page's text runs, in logical pixels, as a page reads best. */
  static final float MEASURE = 760;

  private static final float CODE = 13;
  private static final float CODE_LINE = 1.5f;

  /** The last page drawn, with what it was drawn from. */
  private record Drawn(
      Rope text,
      Look look,
      Path folder,
      List<Markdown.Block> blocks,
      List<Node<Message>> nodes,
      Node<Message> page) {}

  private static volatile Drawn last;

  /** The preview, while it is open. */
  public static Optional<Node<Message>> side(Studio s, Kit<Message> k) {
    if (s.preview().source().isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var file = s.preview().source().get();
    var name = file.getFileName() == null ? file.toString() : file.getFileName().toString();
    var bar =
        ui.row(
                k.icon(Icons.EYE, 16).color(t.mutedForeground()),
                k.text("Preview " + name, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                k.iconButton(Icons.X, (Message) new PreviewMessage.Close(), Kit.Size.XS, "Close"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)))
            .background(t.card());
    Node<Message> body =
        s.editors()
            .tab(file)
            .filter(Tab.Doc.class::isInstance)
            .map(t2 -> page((Tab.Doc) t2, s.look(), k))
            .orElseGet(() -> closed(name, k));
    return Optional.of(
        ui.column(bar.key("bar"), body.key("page"))
            .width(0)
            .grow(1)
            .border(1, t.border())
            .background(t.background()));
  }

  private static Node<Message> closed(String name, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.spacer(),
            ui.row(ui.spacer(), k.icon(Icons.FILE, 32).color(t.mutedForeground()), ui.spacer()),
            ui.row(
                ui.spacer(),
                k.muted(name + " was closed, so there is nothing to preview."),
                ui.spacer()),
            ui.spacer())
        .gap(t.space(3))
        .grow(1);
  }

  /** The page of {@code d}, drawn again only when its text or the look changed. */
  static Node<Message> page(Tab.Doc d, Look look, Kit<Message> k) {
    var folder = d.file().toAbsolutePath().getParent();
    var before = last;
    if (before != null
        && before.text() == d.text()
        && before.look() == look
        && before.folder().equals(folder)) {
      return before.page();
    }
    var blocks = Markdown.read(d.text().toString());
    var reusable =
        before != null && before.look() == look && before.folder().equals(folder) ? before : null;
    var nodes = new ArrayList<Node<Message>>(blocks.size());
    var t = k.theme();
    var syntax = look.syntax();
    var shape =
        new MarkdownView.Look(
            Type.BASE,
            (f, i) -> code(f, syntax, k),
            target -> new PreviewMessage.Follow(folder, target));
    Node<Message> body;
    if (blocks.isEmpty()) {
      body = k.muted("This file is empty.");
    } else {
      body =
          MarkdownView.blocks(
                  blocks,
                  shape,
                  k,
                  (i, b) -> {
                    Node<Message> node =
                        reusable != null
                                && i < reusable.blocks().size()
                                && reusable.blocks().get(i).equals(b)
                            ? reusable.nodes().get(i)
                            : MarkdownView.block(b, i, shape, k);
                    nodes.add(node);
                    return node;
                  })
              .gap(t.space(4));
    }
    var column = k.ui().column(body).maxWidth(MEASURE).grow(1).selectable();
    Node<Message> page =
        k.ui()
            .column(
                k.ui()
                    .row(k.ui().spacer(), column, k.ui().spacer())
                    .align(Align.START)
                    .padding(Insets.symmetric(t.space(8), t.space(10))))
            .scrollY()
            .grow(1)
            .background(t.background());
    last = new Drawn(d.text(), look, folder, blocks, List.copyOf(nodes), page);
    return page;
  }

  /** A fenced code block: read-only, coloured by the language its info word names. */
  private static Node<Message> code(Markdown.Fence f, SyntaxTheme syntax, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var language = Languages.ofFence(f.language());
    int lines = Math.max(1, f.text().split("\n", -1).length);
    var editor =
        ui.editor(f.text(), x -> (Message) new PreviewMessage.Open())
            .label(f.language().isBlank() ? "Code" : f.language() + " code")
            .readOnly(true)
            .lineNumbers(false)
            .highlight(Languages.highlighter(language, syntax))
            .style(
                Style.empty()
                    .fontFamily(t.fonts().mono())
                    .fontSize(CODE)
                    .lineHeight(CODE_LINE)
                    .color(syntax.foreground().orElse(t.foreground()))
                    .height(lines * CODE * CODE_LINE + 2));
    var label =
        f.language().isEmpty()
            ? ""
            : language.lexer().equals("none") ? f.language() : language.name();
    var head =
        ui.row(k.text(label, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(1.5f), t.space(3), 0, t.space(3)));
    return ui.column(
            head,
            ui.column(editor).padding(Insets.of(t.space(1), t.space(3), t.space(2.5f), t.space(3))))
        .radius(t.radiusMd())
        .border(1, t.border())
        .background(t.muted().withAlpha(0.45))
        .clip();
  }
}
