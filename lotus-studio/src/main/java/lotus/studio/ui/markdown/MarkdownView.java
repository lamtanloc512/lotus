package lotus.studio.ui.markdown;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.markdown.Markdown;

/**
 * Draws what {@link Markdown#read} reads: paragraphs as runs that wrap, headings, list items with a
 * hanging indent, quotes with a bar beside them, tables, rules, and fenced code as the caller draws
 * it (plain in a hover card, coloured with a copy button in the conversation). Pure: blocks in,
 * nodes out.
 *
 * <p>A paragraph of plain text is one text that wraps by itself. One with styled runs is a wrapping
 * row of words, each word a row of its pieces (so a link or a code span stays joined to the
 * punctuation beside it), each word's text carrying the space after it, so a selection over them
 * copies the words with their spaces. A word longer than {@link #LONG_WORD} is cut into fragments
 * ({@link #cut}), so one longer than its column breaks where the line ends instead of drawing past
 * it. Blocks are keyed by their place: a reply that grows keeps the nodes it had.
 */
public final class MarkdownView {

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
  public record Look(
      Type size,
      BiFunction<Markdown.Fence, Integer, Node<Message>> fence,
      Function<String, Message> link,
      Style font,
      Optional<BiFunction<String, String, Message>> held) {
    public Look {
      Objects.requireNonNull(font, "font");
      Objects.requireNonNull(held, "held");
    }

    /** In {@code font}, a command-press the same as a press. */
    public Look(
        Type size,
        BiFunction<Markdown.Fence, Integer, Node<Message>> fence,
        Function<String, Message> link,
        Style font) {
      this(size, fence, link, font, Optional.empty());
    }

    /**
     * This look, a command-press on a link sending {@code onHeld} of its address and the word
     * pressed.
     */
    public Look held(BiFunction<String, String, Message> onHeld) {
      return new Look(size, fence, link, font, Optional.of(onHeld));
    }

    /** In the type scale's font at {@code size}. */
    public Look(
        Type size,
        BiFunction<Markdown.Fence, Integer, Node<Message>> fence,
        Function<String, Message> link) {
      this(size, fence, link, Style.empty());
    }
  }

  /** {@code content} at {@code size}, then in the look's own font, if it has one. */
  private static Node.Text<Message> text(String content, Type size, Look look, Kit<Message> k) {
    return k.text(content, size).style(look.font());
  }

  /** {@code blocks} as a column, in {@code look}. */
  public static Node.Box<Message> blocks(List<Markdown.Block> blocks, Look look, Kit<Message> k) {
    return blocks(blocks, look, k, (i, b) -> block(b, i, look, k));
  }

  /**
   * {@code blocks} as a column, each drawn by {@code drawn} from its place and itself: a caller
   * that hands back the node it drew before for an equal block at the same place keeps that node,
   * so a reply being written draws only the block that grows.
   */
  public static Node.Box<Message> blocks(
      List<Markdown.Block> blocks,
      Look look,
      Kit<Message> k,
      BiFunction<Integer, Markdown.Block, Node<Message>> drawn) {
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Message>>();
    var list = new ArrayList<Node.Keyed<Message>>();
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

  public static Node<Message> block(Markdown.Block block, int index, Look look, Kit<Message> k) {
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
  private static Node<Message> table(Markdown.Table table, Look look, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    rows.add(row(table.header(), FontWeight.SEMI_BOLD, look, k).background(t.muted()).key("head"));
    for (var row : table.rows()) {
      rows.add(ui.column(k.separator(), row(row, null, look, k)).key(rows.size()));
    }
    return ui.column(rows).radius(t.radiusMd()).border(1, t.border()).clip();
  }

  private static Node.Box<Message> row(
      List<Markdown.Cell> cells, FontWeight weight, Look look, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Message>>();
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
  public static Node.Box<Message> flow(
      List<Markdown.Span> spans, Type size, FontWeight weight, Look look, Kit<Message> k) {
    var lines = new ArrayList<Node.Keyed<Message>>();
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
   * word. The pieces of one link in a line (its words, and the fragments of a long one) share a
   * {@link Style#hoverGroup}, so the whole link fades wherever the pointer is on it.
   */
  private static final Style LINK_HOVER = Style.empty().opacity(0.7f);

  /** A code span up to this long is never broken at its spaces. */
  private static final int CODE_WORD = 40;

  /** A word longer than this many characters may break between its fragments; see {@link #cut}. */
  private static final int LONG_WORD = 10;

  /** Characters a long word breaks after, before breaking anywhere. */
  private static final String AFTER = "/\\.-_}),:;=&?#|@+~>]";

  /** Characters a long word breaks before: openers, which go with what they open. */
  private static final String BEFORE = "{(<[";

  /**
   * A piece of a word: its text, how it is drawn, the whole text of the span it was cut from, and
   * whether it starts and ends that span (its tint's rounded ends).
   */
  private record Piece(String text, Markdown.Text style, String span, boolean head, boolean tail) {
    Piece(String text, Markdown.Text style) {
      this(text, style, text, true, true);
    }

    Piece withText(String text) {
      return new Piece(text, style, span, head, tail);
    }
  }

  /** One line: unstyled text is one text that wraps by itself, anything else flows word by word. */
  private static Node<Message> line(
      List<Markdown.Span> spans, Type size, FontWeight weight, Look look, Kit<Message> k) {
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
    var words = new ArrayList<Node.Keyed<Message>>();
    var word = new ArrayList<Piece>();
    var scope = Integer.toHexString(System.identityHashCode(spans));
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
              word.add(last.withText(last.text() + " "));
            }
            endWord(word, words, scope, size, weight, look, k);
          } else {
            word.add(new Piece(text.substring(i, j), run));
          }
          i = j;
        }
      }
    }
    endWord(word, words, scope, size, weight, look, k);
    return k.ui().row(words).wraps().align(Align.CENTER);
  }

  /**
   * Ends {@code word}: adds it to {@code words} as one child of the wrapping row, or, when it is
   * longer than {@link #LONG_WORD}, as the fragments {@link #cut} gives, so a line too narrow for
   * it breaks between them.
   */
  private static void endWord(
      List<Piece> word,
      List<Node.Keyed<Message>> words,
      String scope,
      Type size,
      FontWeight weight,
      Look look,
      Kit<Message> k) {
    if (word.isEmpty()) {
      return;
    }
    for (var fragment : cut(word)) {
      words.add(fragment(fragment, word, scope, size, weight, look, k).key(words.size()));
    }
    word.clear();
  }

  /**
   * {@code word} in fragments a line may break between, in order, their texts joined giving the
   * word's: after a run of {@link #AFTER} characters, before a run of {@link #BEFORE} ones, and in
   * a run of other characters longer than {@link #LONG_WORD} every {@code LONG_WORD} characters,
   * never inside a grapheme. A word up to {@code LONG_WORD} long is one fragment; a piece's
   * trailing space stays on its last fragment.
   */
  private static List<List<Piece>> cut(List<Piece> word) {
    int length = 0;
    for (var piece : word) {
      length += piece.text().strip().length();
    }
    if (length <= LONG_WORD) {
      return List.of(List.copyOf(word));
    }
    var fragments = new ArrayList<List<Piece>>();
    var fragment = new ArrayList<Piece>();
    for (var piece : word) {
      var body = piece.text().stripTrailing();
      var ends = ends(body);
      int from = 0;
      for (int i = 0; i < ends.size(); i++) {
        int to = ends.get(i);
        boolean last = i == ends.size() - 1;
        if (i > 0) {
          fragments.add(List.copyOf(fragment));
          fragment.clear();
        }
        fragment.add(
            new Piece(
                last ? piece.text().substring(from) : body.substring(from, to),
                piece.style(),
                piece.span(),
                piece.head() && i == 0,
                piece.tail() && last));
        from = to;
      }
    }
    fragments.add(List.copyOf(fragment));
    return List.copyOf(fragments);
  }

  /** Where {@code text}'s fragments end, the last at its length; see {@link #cut}. */
  private static List<Integer> ends(String text) {
    var ends = new ArrayList<Integer>();
    var graphemes = BreakIterator.getCharacterInstance();
    graphemes.setText(text);
    int run = 0;
    int at = 0;
    for (int next = graphemes.next(); next != BreakIterator.DONE; next = graphemes.next()) {
      char here = text.charAt(at);
      char then = next < text.length() ? text.charAt(next) : ' ';
      boolean after = AFTER.indexOf(here) >= 0 && AFTER.indexOf(then) < 0;
      boolean before = BEFORE.indexOf(then) >= 0 && BEFORE.indexOf(here) < 0;
      run = AFTER.indexOf(here) >= 0 || BEFORE.indexOf(here) >= 0 ? 0 : run + 1;
      if (next < text.length() && (after || before || run == LONG_WORD)) {
        ends.add(next);
        run = 0;
      }
      at = next;
    }
    ends.add(text.length());
    return ends;
  }

  /**
   * One fragment of {@code word} as a node: a row of its pieces, each in its style, a code piece on
   * its tint and a link underlined and pressable.
   */
  private static Node<Message> fragment(
      List<Piece> fragment,
      List<Piece> word,
      String scope,
      Type size,
      FontWeight weight,
      Look look,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    for (var piece : fragment) {
      var style = piece.style();
      boolean pathLink =
          style.code()
              && style.link().isEmpty()
              && look.held().isPresent()
              && pathLike(piece.span().strip());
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
      Node<Message> node = text;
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
                .radius(piece.head() && piece.tail() ? t.radiusSm() : 0)
                .padding(Insets.of(0, piece.tail() ? 3 : 0, 0, piece.head() ? 3 : 0));
        node =
            body.length() == piece.text().length()
                ? tinted
                : ui.row(
                        tinted, text(piece.text().substring(body.length()), size, look, k).noWrap())
                    .align(Align.CENTER);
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
                    text(
                            piece.text().substring(piece.text().stripTrailing().length()),
                            size,
                            look,
                            k)
                        .noWrap())
                .align(Align.CENTER);
      } else if (linked) {
        node = underlined(node, t.info(), k);
      }
      if (pathLink) { // a path in a code span opens as a link to it does
        var path = piece.span().strip();
        node =
            ui.row(node)
                .onPress(look.link().apply(path))
                .onPressHeld("mod", look.held().get().apply(path, ""))
                .cursor(Cursor.HAND)
                .hover(LINK_HOVER)
                .hoverGroup(scope + " " + path)
                .tooltip(
                    "Show beside \u00b7 "
                        + (Platform.current() == Platform.MAC ? "\u2318" : "Ctrl")
                        + "-click to open in the editor");
      }
      if (style.link().isPresent()) {
        var address = style.link().get();
        var box =
            ui.row(node)
                .onPress(look.link().apply(address))
                .cursor(Cursor.HAND)
                .hover(LINK_HOVER)
                .hoverGroup(scope + " " + address)
                .tooltip(address);
        // the whole word pressed, as the element it names: "Pad.update" though its pieces differ in
        // style
        var pressed =
            word.stream()
                .filter(p -> p.style().link().equals(style.link()))
                .map(Piece::text)
                .collect(Collectors.joining())
                .strip();
        node = look.held().map(f -> box.onPressHeld("mod", f.apply(address, pressed))).orElse(box);
      }
      parts.add(node.key(parts.size()));
    }
    return parts.size() == 1 ? parts.getFirst().node() : ui.row(parts);
  }

  /**
   * {@code node} over a line one pixel high in {@code color}: a link's underline, drawn under each
   * of its pieces with the space after it, so a link of several words is underlined from end to
   * end.
   */
  private static Node<Message> underlined(Node<Message> node, Color color, Kit<Message> k) {
    return k.ui().column(node, k.ui().row().height(1).background(color.withAlpha(0.7)));
  }

  private static final Pattern BARE =
      Pattern.compile(
          "[\\w.-]*\\.[A-Za-z0-9]{1,10}(?::\\d+(?::\\d+)?(?:-\\d+)?|#L\\d+(?:-L?\\d+)?)?");

  /** Whether {@code text}, a code span, reads as a path to a file. */
  static boolean pathLike(String text) {
    if (text.isEmpty()
        || text.length() > 260
        || text.startsWith("-")
        || text.chars()
            .anyMatch(c -> Character.isWhitespace(c) || "()[]{}<>|;$*?\"'`=,&!".indexOf(c) >= 0)) {
      return false;
    }
    if (text.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
      return false;
    }
    return text.contains("/") || text.startsWith("~") || BARE.matcher(text).matches();
  }
}
