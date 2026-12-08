package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the text a selection of rendered text copies ({@link TextSelections#copied}). */
class TextSelectionsLawsTest {

  /** A text and the row it sits on. */
  record Word(String content, int row) {}

  @Provide
  Arbitrary<List<Word>> words() {
    var content =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars(' ', '.')
            .ofMinLength(1)
            .ofMaxLength(8);
    var word = Combinators.combine(content, Arbitraries.integers().between(0, 3)).as(Word::new);
    return word.list().ofMinSize(1).ofMaxSize(8);
  }

  /**
   * Pieces laid out as the words say: left to right on their row, rows 20 px apart, in the order
   * given.
   */
  static List<TextSelections.Piece> pieces(List<Word> words) {
    var out = new ArrayList<TextSelections.Piece>();
    float x = 0;
    int row = 0;
    for (int i = 0; i < words.size(); i++) {
      var w = words.get(i);
      int next = Math.max(row, w.row()); // rows never go back up: tree order is reading order
      if (next != row) {
        row = next;
        x = 0;
      }
      float width = w.content().length() * 7;
      var box =
          new LayoutBox<Object>(
              new Node.Text<>(w.content(), Style.empty()),
              new Rect(x, row * 20, width, 17.5f),
              List.of());
      out.add(new TextSelections.Piece(NodeId.ROOT.child(i), box));
      x += width;
    }
    return out;
  }

  private static TextSelection.Mark mark(List<TextSelections.Piece> pieces, int piece, int index) {
    var p = pieces.get(Math.floorMod(piece, pieces.size()));
    return new TextSelection.Mark(p.id(), Math.floorMod(index, p.content().length() + 1));
  }

  private static String copied(
      List<TextSelections.Piece> pieces, TextSelection.Mark from, TextSelection.Mark to) {
    return TextSelections.copied(TextSelections.parts(pieces, new TextSelection(from, to)));
  }

  /** Law: a selection over the whole of one text copies its content. */
  @Property
  void allOfOneTextCopiesItsContent(@ForAll("words") List<Word> words, @ForAll int which) {
    var pieces = pieces(words);
    var p = pieces.get(Math.floorMod(which, pieces.size()));
    assertThat(
            copied(
                pieces,
                new TextSelection.Mark(p.id(), 0),
                new TextSelection.Mark(p.id(), p.content().length())))
        .isEqualTo(p.content());
  }

  /** Law: dragged from either end, a selection copies the same text. */
  @Property
  void eitherEndGivesTheSameText(
      @ForAll("words") List<Word> words,
      @ForAll int a,
      @ForAll int ai,
      @ForAll int f,
      @ForAll int fi) {
    var pieces = pieces(words);
    var anchor = mark(pieces, a, ai);
    var focus = mark(pieces, f, fi);
    assertThat(copied(pieces, anchor, focus)).isEqualTo(copied(pieces, focus, anchor));
  }

  /**
   * Law: from the start of the first of a run of words that carry their trailing space to the end
   * of the last: them joined.
   */
  @Property
  void wordsWithTheirSpacesCopyJoined(@ForAll("words") List<Word> words) {
    var spaced = words.stream().map(w -> new Word(w.content().strip() + "x ", w.row())).toList();
    var pieces = pieces(spaced);
    var all =
        copied(
            pieces,
            new TextSelection.Mark(pieces.getFirst().id(), 0),
            new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length()));
    assertThat(all).isEqualTo(String.join("", spaced.stream().map(Word::content).toList()));
  }

  /**
   * Law: what is copied is the characters selected, in order, with only line breaks put between
   * them.
   */
  @Property
  void onlyLineBreaksAreAdded(
      @ForAll("words") List<Word> words,
      @ForAll int a,
      @ForAll int ai,
      @ForAll int f,
      @ForAll int fi) {
    var pieces = pieces(words);
    var parts =
        TextSelections.parts(pieces, new TextSelection(mark(pieces, a, ai), mark(pieces, f, fi)));
    var bare = new StringBuilder();
    parts.forEach(p -> bare.append(p.piece().content(), p.from(), p.to()));
    assertThat(TextSelections.copied(parts).replace("\n", ""))
        .isEqualTo(bare.toString().replace("\n", ""));
  }

  /**
   * Law: texts that flow in one wrapping row copy joined, whatever lines it breaks them onto: a
   * word broken into fragments copies whole.
   */
  @Property
  void textsOfOneFlowCopyJoined(@ForAll("words") List<Word> words) {
    var flow = NodeId.ROOT.child(99);
    var pieces =
        pieces(words).stream()
            .map(p -> new TextSelections.Piece(p.id(), p.box(), p.dx(), p.dy(), flow))
            .toList();
    var all =
        copied(
            pieces,
            new TextSelection.Mark(pieces.getFirst().id(), 0),
            new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length()));
    assertThat(all).isEqualTo(String.join("", words.stream().map(Word::content).toList()));
  }

  /**
   * A paragraph cut into texts: each inner list is one text's graphemes, some with marks of their
   * own (precomposed and decomposed), some texts empty.
   */
  @Provide
  Arbitrary<List<List<String>>> paragraphs() {
    var grapheme =
        Arbitraries.of("a", "b", "c", "1", "\u1EBF", "e\u0302\u0301", "\u0111", " ", ".", "/", "_");
    return grapheme.list().ofMaxSize(6).list().ofMinSize(1).ofMaxSize(6);
  }

  /** The texts of {@code paragraph} on one line of one wrapping row. */
  private static List<TextSelections.Piece> flowing(List<List<String>> paragraph) {
    var flow = NodeId.ROOT.child(99);
    return pieces(paragraph.stream().map(g -> new Word(String.join("", g), 0)).toList()).stream()
        .map(p -> new TextSelections.Piece(p.id(), p.box(), p.dx(), p.dy(), flow))
        .toList();
  }

  /**
   * Law: a double click selects the same word however the paragraph is cut into texts: what it
   * selects at a place of the cut paragraph is what it selects there in the paragraph as one text.
   */
  @Property
  void aDoubleClickSelectsTheSameWordHoweverTheParagraphIsCut(
      @ForAll("paragraphs") List<List<String>> paragraph, @ForAll int which, @ForAll int where) {
    var cut = flowing(paragraph);
    int k = Math.floorMod(which, cut.size());
    int graphemes = Math.floorMod(where, paragraph.get(k).size() + 1);
    int index = String.join("", paragraph.get(k).subList(0, graphemes)).length();
    int before = cut.subList(0, k).stream().mapToInt(p -> p.content().length()).sum();
    var whole = flowing(List.of(paragraph.stream().flatMap(List::stream).toList()));
    var one = whole.getFirst();
    var expected = TextSelections.word(whole, new TextSelection.Mark(one.id(), before + index));
    var selected = TextSelections.word(cut, new TextSelection.Mark(cut.get(k).id(), index));
    assertThat(TextSelections.copied(TextSelections.parts(cut, selected)))
        .isEqualTo(TextSelections.copied(TextSelections.parts(whole, expected)));
  }

  /** Law: a triple click selects the whole paragraph however it is cut into texts. */
  @Property
  void aTripleClickSelectsTheParagraphHoweverItIsCut(
      @ForAll("paragraphs") List<List<String>> paragraph) {
    var cut = flowing(paragraph);
    assertThat(TextSelections.copied(TextSelections.parts(cut, TextSelections.whole(cut))))
        .isEqualTo(paragraph.stream().flatMap(List::stream).collect(Collectors.joining()));
  }

  @Example
  void aWrappingRowOfFragmentsCopiesWithoutLineBreaks() {
    var ui = Ui.<Object>of();
    var row =
        ui.row(ui.text("~/.claude/"), ui.text("teams/"), ui.text("{team}.json"))
            .wraps()
            .selectable();
    var placed = Layout.measure(row, Size.of(80, 200), TextMeasurer.monospace());
    var pieces = TextSelections.pieces(placed);
    assertThat(pieces.get(0).box().bounds().y()).isLessThan(pieces.get(2).box().bounds().y());
    assertThat(
            copied(
                pieces,
                new TextSelection.Mark(pieces.getFirst().id(), 0),
                new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length())))
        .isEqualTo("~/.claude/teams/{team}.json");
  }

  @Example
  void textsOneAboveTheOtherAreCopiedOnTheirOwnLines() {
    var pieces = pieces(List.of(new Word("First", 0), new Word("line", 0), new Word("Second", 1)));
    assertThat(
            copied(
                pieces,
                new TextSelection.Mark(pieces.get(0).id(), 2),
                new TextSelection.Mark(pieces.get(2).id(), 3)))
        .isEqualTo("rstline\nSec");
  }
}
