package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Conflicts;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Merge conflicts in the editor: a file with conflicts shows each region tinted with its buttons
 * and a count in the status bar; a button resolves its region as one undo step; Next and Previous
 * Conflict go round; Compare shows the two sides; the regions kept per document follow every edit
 * as reading the text again would.
 */
class MergesTest {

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

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("merges");
    Files.writeString(root.resolve("Shop.java"), TEXT);
    Files.writeString(root.resolve("Plain.java"), "class Plain {}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(String file) {
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light()),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    app.send(new Pad.Open(root.resolve(file), true)).settle();
    return app;
  }

  private static String text(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().doc().orElseThrow().text().toString();
  }

  private static Interaction.EditorView editor(Headless<Pad.Model, Pad.Msg> app) {
    return app.overlay().editors().values().stream()
        .filter(v ->
            v.box().content() instanceof Node.Editor<?> e
                && e.text().toString().startsWith("class"))
        .findFirst()
        .orElseThrow();
  }

  private static void press(Headless<Pad.Model, Pad.Msg> app, int region, String label) {
    var button =
        editor(app).toolbars().get(region).buttons().stream()
            .filter(b -> b.label().equals(label))
            .findFirst()
            .orElseThrow();
    app.click(
            button.rect().x() + button.rect().width() / 2,
            button.rect().y() + button.rect().height() / 2)
        .settle();
  }

  @Example
  void aFileWithConflictsShowsThemTintedWithTheirButtons() {
    var app = pad("Shop.java");
    var dump = app.dump();
    assertThat(dump)
        .contains("block@1=\"\"[Accept Current,Accept Incoming,Accept Both,Compare]")
        .contains("block@7=\"\"[Accept Current,Accept Incoming,Accept Both,Compare]")
        .contains("lineTints=")
        .contains("2 conflicts");
    var t = Theme.light();
    var tints = app.state().doc().map(Merges::of).orElseThrow();
    assertThat(tints).hasSize(2);
    assertThat(tints.getLast().base()).isPresent();
    var drawn = editor(app);
    assertThat(drawn.toolbars()).hasSize(2);
    assertThat(drawn.toolbars().getFirst().buttons())
        .extracting(Interaction.Button::label)
        .containsExactly("Accept Current", "Accept Incoming", "Accept Both", "Compare");
    assertThat(t.success()).isNotEqualTo(t.info()); // ours and theirs apart
  }

  @Example
  void aFileWithoutConflictsShowsNothing() {
    var app = pad("Plain.java");
    assertThat(app.dump()).doesNotContain("block@").doesNotContain("conflict");
    assertThat(Merges.command(app.state(), new Merges.Go(true), false)).isEmpty();
  }

  @Example
  void aButtonResolvesItsRegionAndOneUndoBringsItBack() {
    var app = pad("Shop.java");
    press(app, 0, "Accept Incoming");
    assertThat(text(app))
        .startsWith("class Shop {\n  int total = 2;\n  void pay() {}\n<<<<<<< HEAD\n");
    assertThat(app.state().notice()).isEqualTo("Accepted the incoming change");
    assertThat(app.dump()).contains("1 conflict").contains("block@3=");

    app.key("mod-z").settle();
    assertThat(text(app)).isEqualTo(TEXT);
    assertThat(app.dump()).contains("2 conflicts");
  }

  @Example
  void bothAndCurrentResolveTheDiff3Region() {
    var app = pad("Shop.java");
    int id = app.state().doc().orElseThrow().id();
    app.send(new Merges.Accept(id, 7, Conflicts.Choice.BOTH)).settle();
    assertThat(text(app))
        .endsWith(
            "  void pay() {}\n"
                + "  String name = \"cart\";\n"
                + "  String name = \"bag\";\n"
                + "  int size = 3;\n"
                + "}\n");
    app.send(new Merges.Accept(id, 1, Conflicts.Choice.OURS)).settle();
    assertThat(text(app)).startsWith("class Shop {\n  int total = 1;\n  void pay() {}\n");
    assertThat(app.dump()).doesNotContain("block@").doesNotContain("conflict");
  }

  @Example
  void acceptAtTheCaretTakesTheRegionTheCaretIsIn() {
    var app = pad("Shop.java");
    app.key("cmd-up");
    for (int i = 0; i < 9; i++) {
      app.key("down");
    }
    app.frame();
    assertThat(Merges.command(app.state(), new Merges.AcceptAtCaret(Conflicts.Choice.THEIRS), true))
        .isPresent();
    app.send(new Merges.AcceptAtCaret(Conflicts.Choice.THEIRS)).settle();
    assertThat(text(app)).contains("  void pay() {}\n  String name = \"bag\";\n  int size = 3;\n}");
    assertThat(text(app)).contains("<<<<<<< HEAD\n  int total = 1;");
  }

  @Example
  void nextAndPreviousConflictGoRound() {
    var app = pad("Shop.java");
    assertThat(Merges.command(app.state(), new Merges.Go(true), false)).isPresent();
    app.send(new Merges.Go(true)).settle();
    assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(2);
    app.send(new Merges.Go(true)).settle();
    assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(8);
    app.send(new Merges.Go(true)).settle();
    assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(2);
    app.send(new Merges.Go(false)).settle();
    assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(8);
  }

  @Example
  void compareShowsTheCurrentChangeAgainstTheIncomingOne() {
    var app = pad("Shop.java");
    press(app, 1, "Compare");
    var shown = app.state().harness().dialog().orElseThrow();
    assertThat(shown).isInstanceOf(Harness.ConflictView.class);
    var view = (Harness.ConflictView) shown;
    assertThat(view.change().path()).isEqualTo("Shop.java");
    assertThat(view.change().before()).isEqualTo("  String name = \"cart\";\n");
    assertThat(view.change().after()).isEqualTo("  String name = \"bag\";\n  int size = 3;\n");
    assertThat(view.ours()).isEqualTo("HEAD");
    assertThat(view.theirs()).isEqualTo("feature");
    assertThat(app.dump()).contains("Current", "Incoming", "against");
    assertThat(text(app)).isEqualTo(TEXT);
  }

  @Example
  void typingInASideMovesTheRegionsBelow() {
    var app = pad("Shop.java");
    app.key("cmd-up").key("down").key("down").key("cmd-right").type("\nint more;").frame();
    assertThat(app.dump()).contains("block@1=").contains("block@8=");
    assertThat(app.state().doc().map(Merges::of).orElseThrow())
        .isEqualTo(Conflicts.regions(text(app)));
  }

  // ---- the regions kept per document ----------------------------------------------------------

  private static final AtomicInteger IDS = new AtomicInteger(1_000_000);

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
    int id = IDS.incrementAndGet();
    var text = Rope.of(TEXT);
    assertThat(Merges.of(id, text)).isEqualTo(Conflicts.regions(text));
    for (var e : edits) {
      int at = Math.min(e.at(), text.length());
      int to = Math.min(at + e.length(), text.length());
      text = text.replace(at, to, Rope.of(e.insert()));
      assertThat(Merges.of(id, text)).isEqualTo(Conflicts.regions(text));
      assertThat(Merges.of(id, text)).isSameAs(Merges.of(id, text));
    }
  }
}
