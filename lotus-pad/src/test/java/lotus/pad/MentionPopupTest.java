package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Skills;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Typing {@code @} in the composer offers the project's files and folders above it: the arrows
 * choose, Enter or Tab takes, Escape closes, and while it shows Enter never sends. The {@code /}
 * commands work the same way.
 */
class MentionPopupTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("mention-popup");
    Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n}\n");
    Files.writeString(root.resolve("README.md"), "# Read me\n");
    Files.createDirectories(root.resolve("src/main"));
    Files.writeString(root.resolve("src/main/App.java"), "class App {\n}\n");
    Files.writeString(root.resolve("src/main/Greeter.java"), "class Greeter {\n}\n");
    Files.createDirectories(root.resolve("my notes"));
    Files.writeString(root.resolve("my notes/Plan b.md"), "plan\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** An agent that keeps the requests it is sent and ends each turn at once. */
  static final class Keeping extends WorkingStatusTest.IdleAgent {
    final List<String> requests = new ArrayList<>();

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      requests.add(request);
      emit.accept(new AgentEvent.Finished("", false));
    }
  }

  private Headless<Pad.Model, Pad.Msg> start(Keeping agent) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1500, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle()
        .send(new Harness.ShowView(Harness.View.AGENT))
        .settle();
  }

  private static LayoutBox<Pad.Msg> find(LayoutBox<Pad.Msg> box, String key) {
    if (box.node() instanceof Node.Keyed<Pad.Msg> keyed && keyed.key().value().equals(key)) {
      return box;
    }
    for (var c : box.children()) {
      var found = find(c, key);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static boolean offered(Headless<Pad.Model, Pad.Msg> app) {
    var h = app.state().harness();
    return h.suggest().offersFiles(h.draft());
  }

  private static String chosen(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().suggest().pick().map(Suggestions.Pick::path).orElse("");
  }

  @Example
  void anAtOffersTheFilesAndEnterTakesTheChosenOneWithoutSending() {
    var agent = new Keeping();
    var app = start(agent);
    app.type("look at @gre").settle();
    assertThat(offered(app)).isTrue();
    assertThat(app.dump())
        .contains("key=mention-Greeting.java ")
        .contains("key=mention-src/main/Greeter.java ");
    assertThat(chosen(app)).isEqualTo("Greeting.java");
    app.key("down").settle();
    assertThat(chosen(app)).isEqualTo("src/main/Greeter.java");
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEqualTo("look at @src/main/Greeter.java ");
    assertThat(agent.requests).isEmpty();
    assertThat(offered(app)).isFalse();
    app.type("please").settle();
    assertThat(app.state().harness().draft()).isEqualTo("look at @src/main/Greeter.java please");
    app.key("enter").settle();
    assertThat(agent.requests).containsExactly("look at @src/main/Greeter.java please");
  }

  @Example
  void upGoesRoundAndTabTakesToo() {
    var app = start(new Keeping());
    app.type("@gre").settle();
    app.key("up").settle();
    assertThat(chosen(app)).isEqualTo("src/main/Greeter.java");
    app.key("tab").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@src/main/Greeter.java ");
  }

  @Example
  void escapeClosesWithTheDraftAsItIsAndThenEnterSends() {
    var agent = new Keeping();
    var app = start(agent);
    app.type("see @READ").settle();
    assertThat(offered(app)).isTrue();
    app.key("escape").settle();
    assertThat(offered(app)).isFalse();
    assertThat(app.state().harness().draft()).isEqualTo("see @READ");
    assertThat(app.dump()).doesNotContain("key=mention-");
    app.key("enter").settle();
    assertThat(agent.requests).containsExactly("see @READ");
  }

  @Example
  void aFolderStaysOpenAndOffersWhatIsInIt() {
    var app = start(new Keeping());
    app.type("@sr").settle();
    assertThat(chosen(app)).isEqualTo("src");
    assertThat(app.dump()).contains("key=mention-src/ ");
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@src/");
    assertThat(offered(app)).isTrue();
    assertThat(chosen(app)).isEqualTo("src/main");
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@src/main/");
    app.type("Ap").settle();
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@src/main/App.java ");
  }

  @Example
  void aPathWithSpacesIsQuotedAndShowsAsAChip() {
    var app = start(new Keeping());
    app.type("@plan").settle();
    assertThat(chosen(app)).isEqualTo("my notes/Plan b.md");
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@\"my notes/Plan b.md\" ");
    assertThat(app.overlay().editors().values())
        .as("the quoted mention is one chip in the text")
        .flatExtracting(Interaction.EditorView::pills)
        .hasSize(1);
  }

  @Example
  void aPressTakesTheRow() {
    var app = start(new Keeping());
    app.type("fix @READ").settle();
    var row = find(app.measured().root(), "mention-README.md").bounds().center();
    app.click(row.x(), row.y()).settle();
    assertThat(app.state().harness().draft()).isEqualTo("fix @README.md ");
  }

  @Example
  void nothingTypedOffersTheOpenFilesFirst() {
    var app = start(new Keeping());
    app.send(new Pad.Open(root.resolve("src/main/App.java")))
        .settle()
        .send(new Harness.ShowView(Harness.View.AGENT))
        .settle();
    app.type("@").settle();
    assertThat(offered(app)).isTrue();
    assertThat(chosen(app)).isEqualTo("src/main/App.java");
  }

  @Example
  void theCommandsTakeTheSameKeys() {
    var agent = new Keeping();
    var app = start(agent);
    app.type("/").settle();
    app.key("down").settle();
    app.key("tab").settle();
    assertThat(app.state().harness().draft()).isEqualTo("/new ");
    app.send(new Harness.Draft("")).settle();
    app.type("/mo").settle();
    app.key("escape").settle();
    assertThat(app.dump()).doesNotContain("text \"/mode\"");
    assertThat(app.state().harness().draft()).isEqualTo("/mo");
  }

  @Example
  void enterOnACommandRunsTheChosenOne() {
    var app = start(new Keeping());
    app.type("/he").settle();
    app.key("enter").settle();
    assertThat(app.state().harness().draft()).isEmpty();
    assertThat(app.dump()).contains("text \"Commands\"");
  }

  @Example
  void theCommandTypedWholeIsChosenFirst() {
    var app = start(new Keeping());
    app.type("/model").settle();
    assertThat(HarnessView.commands(app.state().harness()).getFirst().name()).isEqualTo("model");
    app.send(new Harness.Draft("/mode")).settle();
    assertThat(HarnessView.commands(app.state().harness()))
        .extracting(c -> c.name())
        .startsWith("mode", "model");
  }

  @Property(tries = 300)
  void everyCommandOfferedHoldsWhatIsTypedAndTheOneNamedWholeLeads(
      @ForAll("commandNames") List<String> names, @ForAll("typed") String typed) {
    var all = names.stream().distinct().map(n -> new Skills.Command(n, "", "")).toList();
    var offered = HarnessView.matching(all, typed, HarnessView.SLASH_ROWS);
    var q = typed.toLowerCase(Locale.ROOT);
    assertThat(offered)
        .hasSizeLessThanOrEqualTo(HarnessView.SLASH_ROWS)
        .allMatch(c -> c.name().contains(q));
    assertThat(offered.size())
        .isEqualTo(
            Math.min(
                HarnessView.SLASH_ROWS,
                (int) all.stream().filter(c -> c.name().contains(q)).count()));
    all.stream()
        .filter(c -> c.name().equals(q))
        .findFirst()
        .ifPresent(whole -> assertThat(offered.getFirst()).isEqualTo(whole));
  }

  @Provide
  Arbitrary<List<String>> commandNames() {
    return Arbitraries.of(
            "tdd",
            "pstack:tdd",
            "review",
            "code-review:code-review",
            "re",
            "model",
            "mode",
            "simplify",
            "deslop",
            "pstack:deslop")
        .list()
        .ofMaxSize(12);
  }

  @Provide
  Arbitrary<String> typed() {
    return Arbitraries.of("", "t", "td", "tdd", "re", "review", "mod", "slop", "pstack:", "x");
  }

  @Example
  void aPluginsSkillIsFoundByItsOwnName() {
    var all =
        List.of(new Skills.Command("tdd-lite", "", ""), new Skills.Command("pstack:tdd", "", ""));
    assertThat(HarnessView.matching(all, "tdd", 8))
        .extracting(Skills.Command::name)
        .containsExactly("pstack:tdd", "tdd-lite");
  }
}
