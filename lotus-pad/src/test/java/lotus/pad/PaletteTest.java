package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import lotus.api.Keystroke;
import lotus.api.Menu;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.commands.Command;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The command palette, headless, in both views. */
class PaletteTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("lotuspad-palette");
    Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Model, Msg> agent() {
    return Headless.start(
            Lotuspad.program(root, Theme.light()),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle()
        .send(new Harness.ShowView(Harness.View.AGENT))
        .settle();
  }

  private Headless<Model, Msg> editor() {
    return agent().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
  }

  private Headless<Model, Msg> editorWithFile() {
    return editor().doubleClick("notes.txt").settle();
  }

  private static boolean open(Headless<Model, Msg> app) {
    return app.state().code().palette().bar().isPresent();
  }

  private static List<String> rows(Headless<Model, Msg> app) {
    return Palette.rows(app.state()).stream().map(c -> c.id().value()).toList();
  }

  /** The titles drawn in the layer, top to bottom. */
  private static List<String> drawn(Headless<Model, Msg> app) {
    var titles = Palette.rows(app.state()).stream().map(Command::title).toList();
    var out = new ArrayList<String>();
    var dump = app.dump();
    var matcher =
        Pattern.compile("text \"([^\"]*)\"")
            .matcher(dump.substring(Math.max(0, dump.indexOf("palette-text"))));
    while (matcher.find()) {
      if (titles.contains(matcher.group(1))) {
        out.add(matcher.group(1));
      }
    }
    return out;
  }

  // ---- opening ---------------------------------------------------------------------------------

  @Example
  void theKeyOpensAnEmptyFieldWithTheListUnderItInTheAgentView() {
    var app = agent();
    assertThat(open(app)).isFalse();
    app.key("mod-shift-p").settle();
    assertThat(open(app)).isTrue();
    assertThat(app.state().code().palette().bar().orElseThrow()).isEqualTo(new Palette.Bar("", 0));
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(drawn(app)).startsWith("New (Session or File)", "Open Folder…");
    assertThat(app.focused()).isPresent();
  }

  @Example
  void theKeyOpensItInTheEditorViewToo() {
    var app = editorWithFile();
    app.key("mod-shift-p").settle();
    assertThat(open(app)).isTrue();
    assertThat(drawn(app)).hasSize(Picking.SHOWN).contains("Open Folder…");
  }

  @Example
  void theMenuBarsItemPressesTheKeyAndTheCommandIsInTheViewCategory() {
    var item =
        Lotuspad.MENUS.stream()
            .filter(m -> m.title().equals("View"))
            .findFirst()
            .orElseThrow()
            .items()
            .getFirst();
    assertThat(item).isEqualTo(Menu.item("Command Palette…", "mod-shift-p"));
    assertThat(PadCommands.REGISTRY.find(Palette.ID).orElseThrow().category()).isEqualTo("View");
  }

  @Example
  void itDoesNotListItselfAndKeysAreNotRunAsCommandsThatPressKeys() {
    var app = agent().key("mod-shift-p").settle();
    assertThat(rows(app))
        .doesNotContain(Palette.ID.value())
        .doesNotContain("edit.undo", "edit.copy", "edit.paste");
    assertThat(rows(app))
        .hasSize(
            (int)
                    PadCommands.REGISTRY.commands().stream()
                        .filter(c ->
                            c.action() instanceof Command.Send<Model, Msg>
                                && c.enabled(app.state()))
                        .count()
                - 1);
    assertThat(app.dump()).doesNotContain("text \"Command Palette…\"");
  }

  @Example
  void openingItAgainWhileOpenChangesNothing() {
    var app = agent().key("mod-shift-p").settle().type("sa").settle();
    var before = app.state();
    app.key("mod-shift-p").settle();
    assertThat(app.state()).isEqualTo(before);
  }

  // ---- what rows show --------------------------------------------------------------------------

  @Example
  void eachRowShowsTheCategoryTheTitleAndTheFirstKeyTheWayThePlatformWritesIt() {
    var app = agent().key("mod-shift-p").settle().type("save").settle();
    var platform = Platform.current();
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"File\"")
        .contains("text \"Save\"")
        .contains(
            "text \""
                + Palette.keys(PadCommands.KEYS, Command.Id.of("file.save"), platform).orElseThrow()
                + "\"")
        .contains(
            "text \""
                + Palette.keys(PadCommands.KEYS, Command.Id.of("file.save-as"), platform)
                    .orElseThrow()
                + "\"");
  }

  @Example
  void aCommandWithSeveralKeysShowsOnlyTheFirst() {
    var app = agent().key("mod-shift-p").settle().type("next tab").settle();
    var platform = Platform.current();
    assertThat(app.dump())
        .contains(
            "text \""
                + Palette.keys(PadCommands.KEYS, Command.Id.of("view.next-tab"), platform)
                    .orElseThrow()
                + "\"")
        .doesNotContain("text \"" + Keystroke.parse("ctrl-tab", platform).label(platform) + "\"");
  }

  // ---- filtering -------------------------------------------------------------------------------

  @Example
  void typingFiltersByTitleAndByCategoryAndTheFirstRowIsChosenAgain() {
    var app = agent().key("mod-shift-p").settle();
    app.key("down").key("down").settle();
    assertThat(app.state().code().palette().bar().orElseThrow().selected()).isEqualTo(2);
    app.type("find reg").settle();
    assertThat(rows(app)).contains("find.regex").doesNotContain("file.save", "find.next");
    assertThat(app.state().code().palette().bar().orElseThrow())
        .isEqualTo(new Palette.Bar("find reg", 0));
    assertThat(drawn(app)).contains("Regular Expression");
  }

  @Example
  void textThatMatchesNothingSaysSoAndEnterDoesNothing() {
    var app = agent().key("mod-shift-p").settle().type("zzzzq").settle();
    assertThat(rows(app)).isEmpty();
    assertThat(app.dump()).contains("No command matches");
    var before = app.state();
    app.key("enter").settle();
    assertThat(app.state()).isEqualTo(before);
  }

  @Example
  void upAndDownMoveTheChosenRowAndWrapRound() {
    var app = agent().key("mod-shift-p").settle();
    int n = rows(app).size();
    app.key("up").settle();
    assertThat(app.state().code().palette().bar().orElseThrow().selected()).isEqualTo(n - 1);
    assertThat(drawn(app))
        .hasSize(Picking.SHOWN)
        .last()
        .isEqualTo(Palette.rows(app.state()).getLast().title());
    app.key("down").settle();
    assertThat(app.state().code().palette().bar().orElseThrow().selected()).isZero();
  }

  // ---- running ---------------------------------------------------------------------------------

  @Example
  void enterRunsTheChosenCommandsMessageAndClosesTheBar() {
    var app = agent().key("mod-shift-p").settle().type("show editor").settle();
    assertThat(rows(app)).startsWith("agent.show-editor");
    app.key("enter").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
  }

  @Example
  void aClickRunsTheRowAndClosesTheBar() {
    var app = agent().key("mod-shift-p").settle().type("right panel").settle();
    assertThat(app.state().harness().layout().right()).isFalse();
    app.clickOn("Toggle Right Panel").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.state().harness().layout().right()).isTrue();
  }

  @Example
  void aCommandRunsInTheEditorViewToo() {
    var app = editorWithFile().key("mod-shift-p").settle().type("toggle right").settle();
    app.key("enter").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.state().harness().layout().right()).isTrue();
  }

  @Example
  void aCommandThatOpensABarOpensItWhereItsKeyWould() {
    var app = editorWithFile().key("mod-shift-p").settle().type("go to line").settle();
    app.key("enter").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.GO_TO_LINE);
  }

  @Example
  void runningACommandSendsTheSameMessageAsItsKey() {
    var viaKey = editorWithFile().key("mod-b").settle().state();
    var viaPalette =
        editorWithFile()
            .key("mod-shift-p")
            .settle()
            .type("folder panel")
            .settle()
            .key("enter")
            .settle()
            .state();
    assertThat(viaPalette.sidebar()).isEqualTo(viaKey.sidebar());
    assertThat(viaPalette.code().palette().recent())
        .containsExactly(Command.Id.of("view.folder-panel"));
    assertThat(viaPalette.code(viaPalette.code().palette(Palette.State.CLOSED))).isEqualTo(viaKey);
  }

  @Example
  void focusGoesBackToWhereItWasWhenTheBarCloses() {
    var app = editorWithFile();
    var before = app.focused();
    assertThat(before).isPresent();
    app.key("mod-shift-p").settle();
    assertThat(app.focused()).isNotEqualTo(before);
    app.key("escape").settle();
    assertThat(app.focused()).isEqualTo(before);
    app.key("mod-shift-p").settle().type("show editor").settle().key("enter").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.focused()).isEqualTo(before);
  }

  // ---- closing ---------------------------------------------------------------------------------

  @Example
  void escapeClosesTheBarAndChangesNothing() {
    var app = editorWithFile();
    var before = app.state();
    app.key("mod-shift-p").settle().type("save").settle().key("down").settle();
    assertThat(open(app)).isTrue();
    app.key("escape").settle();
    assertThat(open(app)).isFalse();
    assertThat(app.state()).isEqualTo(before);
  }

  @Example
  void aClickOutsideTheCardClosesItAndAClickInsideDoesNot() {
    var app = editorWithFile().key("mod-shift-p").settle();
    app.click(600, 90).settle(); // the field
    assertThat(open(app)).isTrue();
    app.click(40, 700).settle();
    assertThat(open(app)).isFalse();
  }

  // ---- recent ----------------------------------------------------------------------------------

  @Example
  void anEmptyFieldStartsWithTheCommandsRunLastMostRecentFirstWithoutRepeats() {
    var app = agent();
    for (var title : List.of("show editor", "toggle right", "show agent", "toggle right")) {
      app.key("mod-shift-p").settle().type(title).settle().key("enter").settle();
    }
    app.key("mod-shift-p").settle();
    assertThat(app.state().code().palette().recent().stream().map(Command.Id::value))
        .containsExactly("view.right-panel", "agent.show", "agent.show-editor");
    assertThat(rows(app))
        .startsWith("view.right-panel", "agent.show", "agent.show-editor")
        .doesNotHaveDuplicates();
    assertThat(app.dump()).contains("text \"recently used\"");
    app.type("show").settle();
    assertThat(app.dump()).doesNotContain("text \"recently used\"");
    assertThat(rows(app)).doesNotHaveDuplicates();
  }

  @Example
  void atMostFiveAreKeptInTheModelAndNothingIsWrittenToDisk() throws IOException {
    var app = agent();
    for (var title :
        List.of(
            "show editor",
            "toggle right",
            "show agent",
            "folder panel",
            "next tab",
            "previous tab")) {
      app.key("mod-shift-p").settle().type(title).settle().key("enter").settle();
    }
    assertThat(app.state().code().palette().recent()).hasSize(Palette.RECENT);
    assertThat(app.state().code().palette().recent().getFirst().value())
        .isEqualTo("view.previous-tab");
    try (var files = Files.list(root)) {
      assertThat(files.map(p -> p.getFileName().toString()).toList()).containsExactly("notes.txt");
    }
  }
}
