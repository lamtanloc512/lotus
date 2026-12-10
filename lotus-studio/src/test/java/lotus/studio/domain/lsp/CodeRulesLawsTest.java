package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.api.Syntax;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The completion list's and the hover card's rules ({@link CodeRules}). */
class CodeRulesLawsTest {

  private static final Path FILE = Path.of("/p/A.java");
  private static final Anchor AT = new Anchor(10, 10, 800, 600);

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab .(\n").ofMaxLength(20);
  }

  @Provide
  Arbitrary<List<Lsp.Completion>> items() {
    return Arbitraries.strings()
        .withChars("abp")
        .ofMinLength(1)
        .ofMaxLength(4)
        .list()
        .ofMaxSize(15)
        .map(labels -> {
          var out = new ArrayList<Lsp.Completion>();
          for (var l : labels) {
            out.add(new Lsp.Completion(l, "", l, Lsp.Kind.OTHER, Optional.empty(), l));
          }
          return out;
        });
  }

  private static Tab.Doc doc(String text, int caret) {
    var d = Tab.Doc.read(FILE, Rope.of(text), "\n", "UTF-8");
    int i = Math.clamp(caret, 0, text.length());
    var p = Lsp.pos(text, i);
    return d.caret(new Position(p.line() + 1, p.character() + 1, i, 0, i));
  }

  /**
   * Law: accepting a completion leaves the text before the word and after the caret as they were,
   * with the item's text between them and the caret after it.
   */
  @Property
  void acceptingKeepsWhatIsAroundTheWord(
      @ForAll("texts") String text,
      @ForAll @IntRange(max = 20) int caret,
      @ForAll("items") List<Lsp.Completion> items,
      @ForAll @IntRange(max = 12) int row) {
    var d = doc(text, caret);
    int at = d.caret().index();
    int from = Lsp.wordStart(text, at);
    var list = new Popup.Completions(FILE, from, items, 0, AT);
    var shown = CodeRules.shown(list, d);
    var done = CodeRules.accept(list, d, row);
    assertThat(done.isPresent()).isEqualTo(row < shown.size());
    done.ifPresent(a -> {
      var insert = shown.get(row).insert();
      assertThat(a.text()).isEqualTo(text.substring(0, from) + insert + text.substring(at));
      assertThat(a.caret()).isEqualTo(from + insert.length());
    });
  }

  /** Law: moving through the list keeps the chosen row among those shown. */
  @Property
  void movingStaysAmongTheRows(
      @ForAll("items") List<Lsp.Completion> items, @ForAll @IntRange(min = -30, max = 30) int by) {
    var d = doc("p", 1);
    var list = new Popup.Completions(FILE, 0, items, 0, AT);
    var moved = CodeRules.move(list, d, by);
    int n = Math.min(CodeRules.SHOWN, CodeRules.shown(list, d).size());
    assertThat(moved.selected()).isBetween(0, Math.max(0, n - 1));
  }

  /** Law: the rows shown all match what was typed of the word, and are at most the limit. */
  @Property
  void theRowsMatchWhatWasTyped(@ForAll("items") List<Lsp.Completion> items) {
    var d = doc("x.pa", 4);
    var list = new Popup.Completions(FILE, 2, items, 0, AT);
    assertThat(CodeRules.typed(list, d)).isEqualTo("pa");
    assertThat(CodeRules.shown(list, d))
        .allMatch(c -> c.label().toLowerCase().contains("pa"))
        .hasSizeLessThanOrEqualTo(Popup.Completions.LIMIT);
  }

  /** Law: an answer for a word the card is no longer for changes nothing. */
  @Property
  void aLateHoverAnswerChangesNothing(
      @ForAll @IntRange(max = 10) int index, @ForAll @IntRange(max = 10) int other) {
    var card =
        new Popup.Hover(
            FILE, "", List.of(), AT, new TextRange(index, index + 2), false, false, 0, true);
    var s = LspState.NONE.popup(Optional.of(card));
    var elsewhere = new TextRange(index + 3 + other, index + 5 + other);
    assertThat(CodeRules.hoverShown(s, FILE, elsewhere, index + 3, Optional.of("x"))).isSameAs(s);
    var answered = CodeRules.hoverShown(s, FILE, card.over(), index, Optional.of(" said "));
    assertThat(CodeRules.hover(answered).orElseThrow().text()).isEqualTo("said");
  }

  /** Law: one character added is typed one; any other change of length is not. */
  @Property
  void oneCharacterIsTypedOne(@ForAll("texts") String text, @ForAll @IntRange(max = 20) int at) {
    int i = Math.clamp(at, 0, text.length());
    var was = Rope.of(text);
    var syntax = Syntax.NONE;
    assertThat(
            CodeRules.typedOne(
                was, Rope.of(text.substring(0, i) + "x" + text.substring(i)), syntax))
        .isTrue();
    assertThat(CodeRules.typedOne(was, was, syntax)).isFalse();
    assertThat(CodeRules.typedOne(was, Rope.of(text + "xyz"), syntax)).isFalse();
  }

  /** Law: the next problem after the caret, round the file, is one of the file's. */
  @Property
  void theNextProblemIsOneOfTheFiles(
      @ForAll @IntRange(max = 30) int caret, @ForAll boolean forward) {
    var text = "aaaa\nbbbb\ncccc\n";
    var d = doc(text, caret);
    var p1 =
        new Lsp.Diagnostic(
            new Lsp.Span(new Lsp.Pos(0, 1), new Lsp.Pos(0, 3)), Lsp.Severity.ERROR, "a", "");
    var p2 =
        new Lsp.Diagnostic(
            new Lsp.Span(new Lsp.Pos(2, 0), new Lsp.Pos(2, 2)), Lsp.Severity.WARNING, "b", "");
    var s = LspRules.event(LspState.NONE, new Lsp.Diagnostics(FILE, List.of(p1, p2)));
    var next = CodeRules.nextProblem(s, d, forward).orElseThrow();
    assertThat(next).isIn(new TextRange(1, 3), new TextRange(10, 12));
    assertThat(CodeRules.nextProblem(LspState.NONE, d, forward)).isEmpty();
  }

  private static Lsp.Location place(int line) {
    return new Lsp.Location(FILE, new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(line, 0)));
  }

  /**
   * Law: going back from {@code here} and then forward from where that went comes to {@code here}
   * again, with the history as it was.
   */
  @Property
  void backThenForwardComesBack(
      @ForAll @IntRange(min = 1, max = 60) int jumps, @ForAll @IntRange(max = 99) int here) {
    var s = LspState.NONE;
    for (int i = 0; i < jumps; i++) {
      s = CodeRules.jumped(s, Optional.of(place(i)));
    }
    assertThat(s.back()).hasSize(Math.min(jumps, CodeRules.HISTORY));
    assertThat(s.forward()).isEmpty();
    var back = CodeRules.step(s, place(100 + here), false).orElseThrow();
    assertThat(back.getValue()).isEqualTo(place(jumps - 1));
    var forth = CodeRules.step(back.getKey(), back.getValue(), true).orElseThrow();
    assertThat(forth.getValue()).isEqualTo(place(100 + here));
    assertThat(forth.getKey().back()).isEqualTo(s.back());
    assertThat(forth.getKey().forward()).isEmpty();
    assertThat(CodeRules.step(LspState.NONE, place(0), false)).isEmpty();
  }

  /**
   * Law: an edit across files changes each open text file to {@link Lsp#apply} of its edits and
   * leaves the edits of the files no tab holds for the disk, untouched.
   */
  @Property
  void anEditChangesOpenFilesAndLeavesTheOthersForTheDisk(
      @ForAll("texts") String text, @ForAll @IntRange(max = 20) int at) {
    int i = Math.clamp(at, 0, text.length());
    var closed = Path.of("/p/Closed.java");
    var opened =
        Studio.initial(Settings.DEFAULT, false, Platform.MAC)
            .editors(
                EditorRules.opened(
                    Editors.NONE, FILE, new Contents.Text(Rope.of(text), "\n", "UTF-8")));
    var here = List.of(new Lsp.Edit(new Lsp.Span(Lsp.pos(text, i), Lsp.pos(text, i)), "zz"));
    var there = List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "y"));
    var applied =
        CodeRules.apply(
            opened, new Lsp.WorkspaceEdit(Map.of(FILE, here, closed, there), List.of()));
    var d = (Tab.Doc) applied.studio().editors().tab(FILE).orElseThrow();
    assertThat(d.text().toString()).isEqualTo(Lsp.apply(text, here));
    assertThat(applied.disk()).containsOnlyKeys(closed).containsEntry(closed, there);
  }

  /**
   * Format Selection's lines start at a line's start and end at a line's end, and hold every
   * character selected but a last line break.
   */
  @Property
  void theTouchedLinesAreWholeLinesThatHoldTheSelection(
      @ForAll("lines") String text,
      @ForAll @IntRange(min = 0, max = 400) int a,
      @ForAll @IntRange(min = 0, max = 400) int b) {
    var rope = Rope.of(text);
    int from = Math.min(Math.min(a, b), text.length());
    int to = Math.min(Math.max(a, b), text.length());
    var span = CodeRules.touchedLines(rope, a, b);
    int start = Lsp.index(text, span.start());
    int end = Lsp.index(text, span.end());
    assertThat(start == 0 || text.charAt(start - 1) == '\n').isTrue();
    assertThat(end == text.length() || text.charAt(end) == '\n').isTrue();
    assertThat(start).isLessThanOrEqualTo(from);
    int last = to > from && text.charAt(to - 1) == '\n' ? to - 1 : to;
    assertThat(end).isGreaterThanOrEqualTo(last);
  }

  @Provide
  Arbitrary<String> lines() {
    return Arbitraries.strings().withChars("ab \n").ofMaxLength(120);
  }
}
