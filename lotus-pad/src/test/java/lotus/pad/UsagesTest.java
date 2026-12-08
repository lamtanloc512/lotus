package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Position;
import lotus.core.Headless;
import lotus.kit.MenuEntry;
import lotus.pad.commands.Command;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Show Usages, headless, on a scripted server: ⌥⌘F7 opens a popup of the symbol's uses at the
 * caret, grouped by file; the keys walk it, Enter opens a place, Escape closes it, and the header
 * (or the key again) opens the results tab.
 */
class UsagesTest {

  private Path root;
  private ReferencesFixture fx;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("usages").toRealPath();
    fx = new ReferencesFixture(root).write(6, 3);
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> opened() {
    var app = fx.pad();
    app.send(
            new Pad.Open(
                root.resolve(
                    "core/src/main/java/com/tvd12/ezyfox/core/"
                        + ReferencesFixture.SYMBOL
                        + ".java")))
        .settle();
    var d = app.state().doc().orElseThrow();
    int at = d.text().toString().indexOf(ReferencesFixture.SYMBOL);
    return app.send(new Pad.Caret(new Position(2, 17, at, 0))).settle();
  }

  private static References.Choice choice(Headless<Pad.Model, Pad.Msg> app) {
    return ((Menus.Choose) app.state().menu().orElseThrow().target()).choice();
  }

  private static boolean resultsOpen(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().docs().stream().anyMatch(t -> t instanceof Pad.Results);
  }

  @Example
  void theKeyOpensAPopupOfTheUsesGroupedByFileNotATab() throws IOException {
    var app = opened().key("mod-alt-f7").settle();
    assertThat(resultsOpen(app)).as("a popup, not a tab").isFalse();
    var c = choice(app);
    assertThat(c.usages()).isTrue();
    assertThat(c.found()).isEqualTo(fx.uses().size());
    var dump = app.dump();
    assertThat(dump)
        .contains("Usages of")
        .contains("(" + fx.uses().size() + ")")
        .contains("EzyAbstractResponseApi1.java")
        .contains("EzyPacketTest.java");
    var files = c.drawn().groups().stream().map(References.Group::file).toList();
    assertThat(files.getFirst().getFileName().toString()).isEqualTo("EzyPacket.java");
    assertThat(files).doesNotHaveDuplicates();
  }

  @Example
  void theArrowsWalkTheUsesAndEnterOpensThePlace() {
    var app = opened().key("mod-alt-f7").settle();
    var c = choice(app);
    int skip = c.drawn().groups().getFirst().hits().size();
    for (int i = 0; i < skip; i++) {
      app.key("down");
    }
    app.settle();
    var chosen = choice(app).drawn().hits().get(choice(app).selected());
    assertThat(chosen.file()).isNotEqualTo(c.drawn().groups().getFirst().file());
    app.key("enter").settle();
    assertThat(app.state().menu()).isEmpty();
    var d = app.state().doc().orElseThrow();
    assertThat(d.path()).contains(chosen.file());
    assertThat(d.caret().selected()).isEqualTo(ReferencesFixture.SYMBOL.length());
  }

  @Example
  void escapeClosesItAndLeavesTheEditorWhereItWas() {
    var app = opened().key("mod-alt-f7").settle();
    app.key("escape").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
    assertThat(resultsOpen(app)).isFalse();
  }

  @Example
  void theKeyAgainOpensTheResultsTabWithEveryUse() throws IOException {
    var app = opened().key("mod-alt-f7").settle();
    app.key("mod-alt-f7").settle();
    assertThat(app.state().menu()).isEmpty();
    var r = References.newest(app.state()).orElseThrow();
    assertThat(r.view().found()).isEqualTo(fx.uses().size());
    assertThat(fx.port.references).as("the tab reuses the answer").isEqualTo(1);
  }

  @Example
  void theHeaderButtonOpensTheResultsTab() {
    var app = opened().key("mod-alt-f7").settle();
    app.send(new References.ChoiceTab()).settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(References.newest(app.state())).isPresent();
  }

  @Example
  void manyUsesShowTheFirstHundredAndSayHowManyMore() throws IOException {
    new ReferencesFixture(root).write(30, 5);
    int all = fx.uses().size();
    assertThat(all).isGreaterThan(References.USAGES_MAX);
    var app = opened().key("mod-alt-f7").settle();
    var c = choice(app);
    assertThat(c.drawn().hits()).hasSize(References.USAGES_MAX);
    assertThat(c.drawn().more()).isEqualTo(all - References.USAGES_MAX);
    assertThat(app.dump()).contains(all - References.USAGES_MAX + " more");
  }

  @Example
  void itIsInTheEditorsMenuAndThePalette() {
    var app = opened();
    assertThat(Menus.text(app.state(), true))
        .filteredOn(e -> e instanceof MenuEntry.Item<?> i && i.label().equals("Show Usages"))
        .hasSize(1);
    assertThat(PadCommands.REGISTRY.palette("Show Usages"))
        .anyMatch(cmd -> cmd.id().equals(Command.Id.of("code.usages")));
  }
}
