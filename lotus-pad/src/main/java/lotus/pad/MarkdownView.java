package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Draws what {@link Markdown#read} reads: paragraphs as runs that wrap, headings, list items with a
 * hanging indent, quotes with a bar beside them, tables, rules, and fenced code as the caller draws
 * it (plain in a hover card, coloured with a copy button in the conversation). Pure: blocks in,
 * nodes out.
 *
 * <p>A paragraph of plain text is one text that wraps by itself. One with styled runs is a wrapping
 * row of words, each word a row of its pieces (so a link or a code span stays whole and joined to
 * the punctuation beside it), each word's text carrying the space after it, so a selection over
 * them copies the words with their spaces. Blocks are keyed by their place: a reply that grows
 * keeps the nodes it had.
 */
final class MarkdownView {

  private MarkdownView() {}

  /**
   * How the blocks are drawn.
   *
   * @param size the size of running text
   * @param fence how a code block is drawn, given its place among the blocks
   * @param link what pressing a link sends, given its address
   * @param font laid over every text after its size: a family and a size of its own (the code's, in
   *     a hover card), or nothing for the type scale's
   * @param held what pressing a link with the command key held sends, given its address and the
   *     word pressed; none for the plain press's message
   */
  record Look(
      Type size,
      java.util.function.BiFunction<Markdown.Fence, Integer, Node<Pad.Msg>> fence,
      Function<String, Pad.Msg> link,
      Style font,
      java.util.Optional<java.util.function.BiFunction<String, String, Pad.Msg>> held) {
    Look {
      java.util.Objects.requireNonNull(font, "font");
      java.util.Objects.requireNonNull(held, "held");
    }

    /** In {@code font}, a command-press the same as a press. */
    Look(
        Type size,
        java.util.function.BiFunction<Markdown.Fence, Integer, Node<Pad.Msg>> fence,
        Function<String, Pad.Msg> link,
        Style font) {
      this(size, fence, link, font, java.util.Optional.empty());
    }

    /**
     * This look, a command-press on a link sending {@code onHeld} of its address and the word
     * pressed.
     */
    Look held(java.util.function.BiFunction<String, String, Pad.Msg> onHeld) {
      return new Look(size, fence, link, font, java.util.Optional.of(onHeld));
    }

    /** In the type scale's font at {@code size}. */
    Look(
        Type size,
        java.util.function.BiFunction<Markdown.Fence, Integer, Node<Pad.Msg>> fence,
        Function<String, Pad.Msg> link) {
      this(size, fence, link, Style.empty());
    }
  }

  /** {@code content} at {@code size}, then in the look's own font, if it has one. */
  private static Node.Text<Pad.Msg> text(String content, Type size, Look look, Kit<Pad.Msg> k) {
    return k.text(content, size).style(look.font());
  }

  /** {@code blocks} as a column, in {@code look}. */
  static Node.Box<Pad.Msg> blocks(List<Markdown.Block> blocks, Look look, Kit<Pad.Msg> k) {
    return blocks(blocks, look, k, (i, b) -> block(b, i, look, k));
  }

  /**
   * {@code blocks} as a column, each drawn by {@code drawn} from its place and itself: a caller
   * that hands back the node it drew before for an equal block at the same place keeps that node,
   * so a reply being written draws only the block that grows.
   */
  static Node.Box<Pad.Msg> blocks(
      List<Markdown.Block> blocks,
      Look look,
      Kit<Pad.Msg> k,
      java.util.function.BiFunction<Integer, Markdown.Block, Node<Pad.Msg>> drawn) {
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    var list = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < blocks.size(); i++) {
      var node = drawn.apply(i, blocks.get(i));
      if (blocks.get(i) instanceof Markdown.Item) {
        list.add(node.key(i)); // a list's items sit closer together than paragraphs
        continue;
      }
      if (!list.isEmpty()) {
        keyed.add(
            k.ui()
                .column(List.copyOf(list))
                .gap(t.space(1))
                .key("list-" + list.getFirst().key().value()));
        list.clear();
      }
      keyed.add(node.key(i));
    }
    if (!list.isEmpty()) {
      keyed.add(
          k.ui()
              .column(List.copyOf(list))
              .gap(t.space(1))
              .key("list-" + list.getFirst().key().value()));
    }
    return k.ui().column(keyed).gap(t.space(2.5f));
  }

  static Node<Pad.Msg> block(Markdown.Block block, int index, Look look, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (block) {
      case Markdown.Paragraph p -> flow(p.spans(), look.size(), null, look, k);
      case Markdown.Heading h ->
          flow(h.spans(), heading(h.level(), look.size()), FontWeight.SEMI_BOLD, look, k);
      case Markdown.Item item ->
          ui.row(
                  ui.row(
                          text(item.marker(), look.size(), look, k)
                              .color(t.mutedForeground())
                              .noWrap())
                      .width(t.space(item.marker().length() > 2 ? 6 : 5)),
                  flow(item.spans(), look.size(), null, look, k).grow(1))
              .padding(Insets.of(0, 0, 0, item.depth() * t.space(5)));
      case Markdown.Fence f -> look.fence().apply(f, index);
      case Markdown.Rule _ -> k.separator();
      case Markdown.Quote q ->
          ui.row(
                  ui.row().width(3).radius(1.5f).background(t.border()),
                  blocks(q.blocks(), look, k).grow(1))
              .gap(t.space(3));
      case Markdown.Table table -> table(table, look, k);
    };
  }

  /**
   * A heading's size: a step or two above the running text for the first levels, the running text's
   * after.
   */
  private static Type heading(int level, Type size) {
    var steps = Type.values();
    int up = level == 1 ? 2 : level == 2 ? 1 : 0;
    return steps[Math.min(steps.length - 1, size.ordinal() + up)];
  }

  /**
   * A table: the header in bold over a rule, each column as wide as the others, rows parted by
   * hairlines.
   */
  private static Node<Pad.Msg> table(Markdown.Table table, Look look, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    rows.add(row(table.header(), FontWeight.SEMI_BOLD, look, k).background(t.muted()).key("head"));
    for (var row : table.rows()) {
      rows.add(ui.column(k.separator(), row(row, null, look, k)).key(rows.size()));
    }
    return ui.column(rows).radius(t.radiusMd()).border(1, t.border()).clip();
  }

  private static Node.Box<Pad.Msg> row(
      List<Markdown.Cell> cells, FontWeight weight, Look look, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var cell : cells) {
      keyed.add(
          ui.column(
                  flow(
                      cell.spans(),
                      Type.values()[Math.max(0, look.size().ordinal() - 1)],
                      weight,
                      look,
                      k))
              .width(0)
              .grow(1)
              .padding(Insets.symmetric(t.space(1.5f), t.space(3)))
              .key(keyed.size()));
    }
    return ui.row(keyed);
  }

  /**
   * Runs as lines (a line break starts another), in {@code size}, all in {@code weight} if it is
   * set.
   */
  static Node.Box<Pad.Msg> flow(
      List<Markdown.Span> spans, Type size, FontWeight weight, Look look, Kit<Pad.Msg> k) {
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    var line = new ArrayList<Markdown.Span>();
    for (var span : spans) {
      if (span instanceof Markdown.Break) {
        if (!line.isEmpty()) {
          lines.add(line(line, size, weight, look, k).key(lines.size()));
        }
        line.clear();
      } else {
        line.add(span);
      }
    }
    if (!line.isEmpty()) {
      lines.add(line(line, size, weight, look, k).key(lines.size()));
    }
    return k.ui().column(lines);
  }

  /**
   * A link under the pointer: faded a little, every piece of it alike, instead of a tint behind one
   * word.
   */
  private static final Style LINK_HOVER = Style.empty().opacity(0.7f);

  /** A code span up to this long is never broken at its spaces. */
  private static final int CODE_WORD = 40;

  /** A piece of a word: its text and how it is drawn. */
  private record Piece(String text, Markdown.Text style) {}

  /** One line: unstyled text is one text that wraps by itself, anything else flows word by word. */
  private static Node<Pad.Msg> line(
      List<Markdown.Span> spans, Type size, FontWeight weight, Look look, Kit<Pad.Msg> k) {
    var t = k.theme();
    boolean plain =
        spans.stream()
            .allMatch(s ->
                s instanceof Markdown.Text r
                    && !r.strong()
                    && !r.emphasis()
                    && !r.code()
                    && r.link().isEmpty());
    if (plain) {
      var text = text(Markdown.shown(spans), size, look, k).color(t.foreground());
      return weight == null ? text : text.fontWeight(weight);
    }
    var words = new ArrayList<Node.Keyed<Pad.Msg>>();
    var word = new ArrayList<Piece>();
    for (var span : spans) {
      if (span instanceof Markdown.Text run && run.code() && run.text().length() <= CODE_WORD) {
        word.add(new Piece(run.text(), run)); // a short code span stays whole: `mvn -q test`
      } else if (span instanceof Markdown.Text run) {
        var text = run.text();
        int i = 0;
        while (i < text.length()) {
          int j = i;
          boolean space = Character.isWhitespace(text.charAt(i));
          while (j < text.length() && Character.isWhitespace(text.charAt(j)) == space) {
            j++;
          }
          if (space) {
            if (!word.isEmpty()) {
              var last = word.removeLast();
              word.add(new Piece(last.text() + " ", last.style()));
            }
            endWord(word, words, size, weight, look, k);
          } else {
            word.add(new Piece(text.substring(i, j), run));
          }
          i = j;
        }
      }
    }
    endWord(word, words, size, weight, look, k);
    return k.ui().row(words).wraps().align(Align.CENTER);
  }

  private static void endWord(
      List<Piece> word,
      List<Node.Keyed<Pad.Msg>> words,
      Type size,
      FontWeight weight,
      Look look,
      Kit<Pad.Msg> k) {
    if (word.isEmpty()) {
      return;
    }
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var piece : word) {
      var style = piece.style();
      boolean pathLink =
          style.code()
              && style.link().isEmpty()
              && look.held().isPresent()
              && Harness.pathLike(piece.text().strip());
      boolean linked = style.link().isPresent() || pathLink;
      var text =
          text(piece.text(), size, look, k).noWrap().color(linked ? t.info() : t.foreground());
      if (style.code()) {
        text = text.fontFamily(t.fonts().mono()).fontSize(t.size(size) * 0.9f).style(look.font());
      }
      if (style.strong()) {
        text = text.fontWeight(FontWeight.BOLD);
      } else if (weight != null) {
        text = text.fontWeight(weight);
      }
      if (style.emphasis()) {
        text = text.style(Style.empty().italic(true));
      }
      Node<Pad.Msg> node = text;
      if (style.code() && !pathLink) {
        // the space after a code span lies outside its tint
        var body = piece.text().stripTrailing();
        var tinted =
            ui.row(
                    text.content().equals(body)
                        ? text
                        : text(body, size, look, k)
                            .noWrap()
                            .fontFamily(t.fonts().mono())
                            .fontSize(t.size(size) * 0.9f)
                            .style(look.font())
                            .color(text.style().color().orElse(t.foreground())))
                .background(t.muted())
                .radius(t.radiusSm())
                .padding(Insets.symmetric(0, 3));
        node =
            body.length() == piece.text().length()
                ? tinted
                : ui.row(
                    tinted, text(piece.text().substring(body.length()), size, look, k).noWrap());
      }
      if (pathLink
          && !piece
              .text()
              .equals(piece.text().stripTrailing())) { // the space after a path is not its own
        var body =
            text(piece.text().stripTrailing(), size, look, k)
                .noWrap()
                .color(t.info())
                .fontFamily(t.fonts().mono())
                .fontSize(t.size(size) * 0.9f)
                .style(look.font());
        node =
            ui.row(
                underlined(body, t.info(), k),
                text(piece.text().substring(piece.text().stripTrailing().length()), size, look, k)
                    .noWrap());
      } else if (linked) {
        node = underlined(node, t.info(), k);
      }
      if (pathLink) { // a path in a code span opens as a link to it does
        var path = piece.text().strip();
        node =
            ui.row(node)
                .onPress(look.link().apply(path))
                .onPressHeld("mod", look.held().get().apply(path, ""))
                .cursor(lotus.api.Cursor.HAND)
                .hover(LINK_HOVER)
                .tooltip(
                    "Show beside \u00b7 "
                        + (lotus.api.Platform.current() == lotus.api.Platform.MAC
                            ? "\u2318"
                            : "Ctrl")
                        + "-click to open in the editor");
      }
      if (style.link().isPresent()) {
        var address = style.link().get();
        var box =
            ui.row(node)
                .onPress(look.link().apply(address))
                .cursor(lotus.api.Cursor.HAND)
                .hover(LINK_HOVER)
                .tooltip(address);
        // the whole word pressed, as the element it names: "Pad.update" though its pieces differ in
        // style
        var pressed =
            word.stream()
                .filter(p -> p.style().link().equals(style.link()))
                .map(Piece::text)
                .collect(java.util.stream.Collectors.joining())
                .strip();
        node = look.held().map(f -> box.onPressHeld("mod", f.apply(address, pressed))).orElse(box);
      }
      parts.add(node.key(parts.size()));
    }
    words.add((parts.size() == 1 ? parts.getFirst().node() : ui.row(parts)).key(words.size()));
    word.clear();
  }

  /**
   * {@code node} over a line one pixel high in {@code color}: a link's underline, drawn under each
   * of its pieces with the space after it, so a link of several words is underlined from end to
   * end.
   */
  private static Node<Pad.Msg> underlined(
      Node<Pad.Msg> node, lotus.api.Color color, Kit<Pad.Msg> k) {
    return k.ui().column(node, k.ui().row().height(1).background(color.withAlpha(0.7)));
  }
}
