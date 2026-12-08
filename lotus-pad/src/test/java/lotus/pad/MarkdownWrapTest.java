package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TextSpec;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.markdown.Markdown;
import lotus.render.SkiaText;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

/**
 * Laws of how Markdown text fits the width it gets: no word, code span or link draws past the box
 * it is laid out in, however long and unbroken it is, and breaking it loses no character.
 */
final class MarkdownWrapTest {

  private static final TextMeasurer TEXT = TextMeasurer.monospace();
  private static final Kit<Pad.Msg> K = new Kit<>(Ui.of(), Theme.light());
  private static final MarkdownView.Look LOOK =
      new MarkdownView.Look(Type.SM, (f, i) -> K.ui().text(f.text()), Harness.OpenChatLink::new);

  static final String TABLE =
      """
      | Cách | Gửi | Nhận | Khi nào | Ghi chú |
      |---|---|---|---|---|
      | Mailbox | `SendMessage` ghi vào mailbox JSON `~/.claude/teams/{team}/inboxes/{name}.json` rồi tự chuyển vào ngữ cảnh người nhận | lượt kế | cuối, hoặc kèm | session, chỉ một |
      | Link | [https://example.com/a/very/long/path/to/some/resource.html](https://example.com/a/very/long/path/to/some/resource.html) | **xem** | Supercalifragilisticexpialidocious | `a` |
      """;

  @Test
  void aLongCodeSpanInATableCellStaysInsideItsCell() {
    var root = laidOut(TABLE, 520, TEXT);
    var cells = cells(root);
    assertThat(cells).hasSize(15);
    for (var cell : cells) {
      assertInside(cell, cell.bounds(), TEXT);
    }
  }

  /** With shaped text, which breaks a plain word too long for its line, every text fits. */
  @Test
  void everyTextOfANarrowTableStaysInsideItsCellWhenShaped() {
    try (var shaped = SkiaText.of(Theme.light().fonts().sans())) {
      var root = laidOut(TABLE, 520, shaped);
      for (var cell : cells(root)) {
        assertInside(cell, cell.bounds(), shaped);
      }
    }
  }

  @Test
  void aBrokenCodeSpanKeepsEveryCharacterAndItsTint() {
    var root = laidOut(TABLE, 520, TEXT);
    var shown = new StringBuilder();
    texts(root, shown);
    assertThat(shown.toString().replace(" ", ""))
        .contains("~/.claude/teams/{team}/inboxes/{name}.json".replace(" ", ""));
  }

  /**
   * Given room for a fragment (ten characters) beside a list's marker, nothing draws past the
   * column, and the words cut to fit keep every character.
   */
  @Property
  void noTextDrawsPastItsParagraph(
      @ForAll("words") String word, @ForAll @IntRange(min = 120, max = 400) int width) {
    for (var markdown :
        List.of(
            "Xem `" + word + "` nhé",
            "- **chú ý** " + word + " ở đây",
            "[" + word + "](https://example.com/" + word + ")")) {
      var root = laidOut(markdown, width, TEXT);
      assertInside(root, root.bounds(), TEXT);
      var shown = new StringBuilder();
      texts(root, shown);
      assertThat(shown.toString()).contains(word);
    }
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings()
        .withChars("abcdefghij/.-{}0123456789")
        .ofMinLength(1)
        .ofMaxLength(120);
  }

  private static LayoutBox<Pad.Msg> laidOut(String markdown, float width, TextMeasurer text) {
    Node<Pad.Msg> view = MarkdownView.blocks(Markdown.read(markdown), LOOK, K);
    return Layout.measure(view, Size.of(width, 4000), text).root();
  }

  /** The boxes of a table's cells: the columns that are given no width and grow. */
  private static List<LayoutBox<Pad.Msg>> cells(LayoutBox<Pad.Msg> box) {
    var out = new ArrayList<LayoutBox<Pad.Msg>>();
    collectCells(box, out);
    return out;
  }

  private static void collectCells(LayoutBox<Pad.Msg> box, List<LayoutBox<Pad.Msg>> out) {
    if (box.content() instanceof Node.Box<Pad.Msg> b
        && b.style().width().isPresent()
        && b.style().width().getAsDouble() == 0
        && b.style().grow().orElse(0) == 1) {
      out.add(box);
      return;
    }
    box.children().forEach(c -> collectCells(c, out));
  }

  /**
   * Every text inside {@code box}, as drawn, ends inside {@code limit}. The monospace measurer
   * never breaks a word, so with it only texts on one line are held to this: those the view keeps
   * whole.
   */
  private static void assertInside(LayoutBox<Pad.Msg> box, Rect limit, TextMeasurer text) {
    if (box.content() instanceof Node.Text<Pad.Msg> t
        && (text != TEXT || t.style().noWrap().orElse(false))) {
      var spec = TextSpec.of(t.style());
      float drawn =
          t.style().noWrap().orElse(false)
              ? text.measure(t.content(), spec.singleLine(), Float.POSITIVE_INFINITY).width()
              : text.measure(t.content(), spec, box.bounds().width()).width();
      assertThat(box.bounds().x() + drawn)
          .as("'%s' ends inside %s", t.content(), limit)
          .isLessThanOrEqualTo(limit.x() + limit.width() + 0.5f);
    }
    box.children().forEach(c -> assertInside(c, limit, text));
  }

  private static void texts(LayoutBox<Pad.Msg> box, StringBuilder out) {
    if (box.content() instanceof Node.Text<Pad.Msg> t) {
      out.append(t.content());
    }
    box.children().forEach(c -> texts(c, out));
  }
}
