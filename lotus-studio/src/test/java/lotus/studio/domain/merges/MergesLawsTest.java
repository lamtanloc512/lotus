package lotus.studio.domain.merges;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.git.Conflicts;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of {@link Merges}: the regions kept per document follow every edit as reading the text
 * again would; accepting a region gives its resolution in its place; the region at a line; Next and
 * Previous Conflict go round; Compare takes the two sides and their labels.
 */
class MergesLawsTest {

  static final String TEXT =
      """
      class Shop {
      <<<<<<< HEAD
        int total = 1;
      =======
        int total = 2;
      >>>>>>> feature
        void pay() {}
      <<<<<<< HEAD
        String name = "cart";
      ||||||| base
        String name = "basket";
      =======
        String name = "bag";
        int size = 3;
      >>>>>>> feature
      }
      """;

  private static final Path ROOT = Path.of("/p");

  private static final AtomicInteger IDS = new AtomicInteger();

  private static Path fresh() {
    return ROOT.resolve("Shop" + IDS.incrementAndGet() + ".java");
  }

  /** {@code text} open as a fresh file, its caret on line {@code line}, from 1. */
  private static Tab.Doc doc(String text, int line) {
    var rope = Rope.of(text);
    return Tab.Doc.read(fresh(), rope, "\n", "UTF-8")
        .caret(new Position(line, 1, rope.lineStart(line - 1), 0));
  }

  @Example
  void aFileWithConflictsHasTheirRegionsAndAFileWithoutHasNone() {
    var regions = Merges.of(doc(TEXT, 1));
    assertThat(regions).hasSize(2);
    assertThat(regions.getFirst().whole().from()).isEqualTo(1);
    assertThat(regions.getLast().whole().from()).isEqualTo(7);
    assertThat(regions.getLast().base()).isPresent();
    assertThat(Merges.of(doc("class Plain {}\n", 1))).isEmpty();
  }

  @Example
  void acceptingTheIncomingChangePutsItInTheRegionsPlace() {
    var d = doc(TEXT, 1);
    var r = Merges.starting(Merges.of(d), 1).orElseThrow();
    var text = Merges.accepted(d.text(), r, Conflicts.Choice.THEIRS).toString();
    assertThat(text).startsWith("class Shop {\n  int total = 2;\n  void pay() {}\n<<<<<<< HEAD\n");
    assertThat(Merges.of(d.file(), Rope.of(text))).hasSize(1);
    assertThat(Merges.of(d.file(), Rope.of(text)).getFirst().whole().from()).isEqualTo(3);
    assertThat(Merges.accepted(Conflicts.Choice.THEIRS)).isEqualTo("Accepted the incoming change");
    assertThat(Merges.accepted(Conflicts.Choice.OURS)).isEqualTo("Accepted the current change");
    assertThat(Merges.accepted(Conflicts.Choice.BOTH)).isEqualTo("Accepted both changes");
  }

  @Example
  void bothAndCurrentResolveTheDiff3Region() {
    var d = doc(TEXT, 1);
    var both =
        Merges.accepted(
            d.text(), Merges.starting(Merges.of(d), 7).orElseThrow(), Conflicts.Choice.BOTH);
    assertThat(both.toString())
        .endsWith(
            "  void pay() {}\n"
                + "  String name = \"cart\";\n"
                + "  String name = \"bag\";\n"
                + "  int size = 3;\n"
                + "}\n");
    var current =
        Merges.accepted(
            both,
            Merges.starting(Merges.of(d.file(), both), 1).orElseThrow(),
            Conflicts.Choice.OURS);
    assertThat(current.toString()).startsWith("class Shop {\n  int total = 1;\n  void pay() {}\n");
    assertThat(Merges.of(d.file(), current)).isEmpty();
  }

  @Example
  void theRegionAtTheCaretIsTheOneWhoseLinesHoldIt() {
    assertThat(Merges.atCaret(doc(TEXT, 10)).map(r -> r.whole().from())).contains(7);
    assertThat(Merges.atCaret(doc(TEXT, 3)).map(r -> r.whole().from())).contains(1);
    assertThat(Merges.atCaret(doc(TEXT, 7))).isEmpty();
    assertThat(Merges.atCaret(doc(TEXT, 1))).isEmpty();
  }

  @Example
  void nextAndPreviousConflictGoRound() {
    assertThat(Merges.hop(doc(TEXT, 1), true)).contains(new Lsp.Pos(1, 0));
    assertThat(Merges.hop(doc(TEXT, 2), true)).contains(new Lsp.Pos(7, 0));
    assertThat(Merges.hop(doc(TEXT, 8), true)).contains(new Lsp.Pos(1, 0));
    assertThat(Merges.hop(doc(TEXT, 2), false)).contains(new Lsp.Pos(7, 0));
    assertThat(Merges.hop(doc("class Plain {}\n", 1), true)).isEmpty();
  }

  @Example
  void compareTakesTheCurrentChangeAgainstTheIncomingOne() {
    var d = doc(TEXT, 1);
    var region = Merges.starting(Merges.of(d), 7).orElseThrow();
    var view = Merges.compared(Optional.of(ROOT), d, region);
    assertThat(view.change().path()).isEqualTo(d.file().getFileName().toString());
    assertThat(view.change().before()).isEqualTo("  String name = \"cart\";\n");
    assertThat(view.change().after()).isEqualTo("  String name = \"bag\";\n  int size = 3;\n");
    assertThat(view.ours()).isEqualTo("HEAD");
    assertThat(view.theirs()).isEqualTo("feature");
  }

  @Example
  void typingInASideMovesTheRegionsBelow() {
    var d = doc(TEXT, 1);
    Merges.of(d);
    var text = d.text();
    int at = text.lineEnd(2);
    var typed = text.replace(at, at, Rope.of("\nint more;"));
    var regions = Merges.of(d.file(), typed);
    assertThat(regions).isEqualTo(Conflicts.regions(typed));
    assertThat(regions).extracting(r -> r.whole().from()).containsExactly(1, 8);
  }

  record Edit(int at, int length, String insert) {}

  @Provide
  Arbitrary<List<Edit>> edits() {
    var insert =
        Arbitraries.of(
            "", "x", "\n", "y\n", "<<<<<<< a\n", "=======\n", ">>>>>>> b\n", "|||||||\n", "<", ">");
    return Combinators.combine(
            Arbitraries.integers().between(0, 400), Arbitraries.integers().between(0, 12), insert)
        .as(Edit::new)
        .list()
        .ofMaxSize(12);
  }

  /** Law: the regions kept for a document are those of its text, after any run of edits. */
  @Property(tries = 300)
  void theKeptRegionsAreTheTextsRegions(@ForAll("edits") List<Edit> edits) {
    var file = fresh();
    var text = Rope.of(TEXT);
    assertThat(Merges.of(file, text)).isEqualTo(Conflicts.regions(text));
    for (var e : edits) {
      int at = Math.min(e.at(), text.length());
      int to = Math.min(at + e.length(), text.length());
      text = text.replace(at, to, Rope.of(e.insert()));
      assertThat(Merges.of(file, text)).isEqualTo(Conflicts.regions(text));
      assertThat(Merges.of(file, text)).isSameAs(Merges.of(file, text));
    }
  }
}
