package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Anchor;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The bar above each editor: its breadcrumbs, its buttons and its two menus, headless, with a
 * scripted server.
 */
class ToolbarTest {

  private Path root;
  private Path file;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("toolbar").toRealPath();
    file = Files.createDirectories(root.resolve("src")).resolve("greet.py");
    Files.writeString(file, "class Greeter:\n    def greet(self):\n        pass\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static Lsp.Span span(int l1, int c1, int l2, int c2) {
    return new Lsp.Span(new Lsp.Pos(l1, c1), new Lsp.Pos(l2, c2));
  }

  /** A Python server whose outline is a class holding a method. */
  final class Scripted implements LanguagePort {
    int asked;

    @Override
    public Optional<String> language(Path f) {
      return f.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
    }

    @Override
    public void open(Path r, Path f, String text, long seq) {}

    @Override
    public void change(Path r, Path f, Rope text, long seq) {}

    @Override
    public void save(Path f, long seq) {}

    @Override
    public void close(Path f, long seq) {}

    @Override
    public List<Lsp.Completion> complete(Path f, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public Optional<String> hover(Path f, Lsp.Pos at) {
      return Optional.empty();
    }

    @Override
    public List<Lsp.Location> definition(Path f, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public List<Lsp.Edit> format(Path f, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public List<Lsp.Symbol> documentSymbols(Path f) {
      asked++;
      return List.of(
          new Lsp.Symbol(
              "Greeter",
              Lsp.SymbolKind.CLASS,
              "",
              new Lsp.Location(f, span(0, 6, 0, 13)),
              0,
              span(0, 0, 2, 12)),
          new Lsp.Symbol(
              "greet",
              Lsp.SymbolKind.FUNCTION,
              "Greeter",
              new Lsp.Location(f, span(1, 8, 1, 13)),
              1,
              span(1, 4, 2, 12)));
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            port);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .send(new Pad.Open(file))
        .settle();
  }

  private static LayoutBox<?> tooltip(LayoutBox<?> box, String label) {
    if (box.content() instanceof Node.Box<?> node
        && node.style().tooltip().filter(t -> t.startsWith(label)).isPresent()) {
      return box;
    }
    for (var child : box.children()) {
      var found = tooltip(child, label);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, String tip) {
    var button = tooltip(Scrolling.copy(app.overlay().placed()).root(), tip);
    assertThat(button).as(tip).isNotNull();
    var at = button.bounds().center();
    app.click(at.x(), at.y()).settle();
  }

  private static List<MenuEntry.Item<Pad.Msg>> items(List<MenuEntry<Pad.Msg>> entries) {
    return entries.stream()
        .filter(e -> e instanceof MenuEntry.Item<Pad.Msg>)
        .map(e -> (MenuEntry.Item<Pad.Msg>) e)
        .toList();
  }

  private static MenuEntry.Item<Pad.Msg> item(List<MenuEntry<Pad.Msg>> entries, String label) {
    return items(entries).stream().filter(i -> i.label().equals(label)).findFirst().orElseThrow();
  }

  @Example
  void theBarNamesTheFileFromTheProjectsFolderAndHasItsFourButtons() {
    var app = pad(new Scripted());
    var place = root.getFileName() + "/src/greet.py";
    assertThat(Toolbar.place(app.state(), app.state().doc().orElseThrow())).isEqualTo(place);
    assertThat(app.dump())
        .contains("\"" + root.getFileName() + "\"")
        .contains("\"src\"")
        .contains("\"greet.py\"");
    var placed = Scrolling.copy(app.overlay().placed()).root();
    for (var tip :
        List.of(
            "Show Symbol Outline", "Find", "Inline Assist", "Selection Menu", "Editor Controls")) {
      assertThat(tooltip(placed, tip)).as(tip).isNotNull();
    }
  }

  @Example
  void aMarkdownFileHasThePreviewButtonThatOpensItsPreviewBeside() throws IOException {
    var app = pad(new Scripted());
    assertThat(tooltip(app.overlay().placed().root(), "Open Preview to the Side")).isNull();
    var readme = root.resolve("README.md");
    Files.writeString(readme, "# Hello\n");
    app.send(new Pad.Open(readme)).settle();
    click(app, "Open Preview to the Side");
    assertThat(app.state().docs()).anyMatch(tab -> tab instanceof Pad.Preview);
  }

  @Example
  void theBreadcrumbsFollowTheCaretThroughTheOutline() {
    var port = new Scripted();
    var app = pad(port);
    app.key("down").key("end").settle();
    app.advance(Outline.REST.plus(Duration.ofMillis(50))).settle();
    assertThat(port.asked).isPositive();
    assertThat(app.dump()).contains("Greeter").contains("greet");
    app.key("cmd-up").settle();
    var crumbs =
        Outline.path(
            Outline.state(app.state()).symbols(app.state().doc().orElseThrow().id()),
            new Lsp.Pos(0, 0));
    assertThat(crumbs).extracting(Lsp.Symbol::name).containsExactly("Greeter");
  }

  @Example
  void withTheBreadcrumbsOffNoOutlineIsAsked() {
    var port = new Scripted();
    var app = pad(port);
    app.send(new Settings.Set(Toolbar.BREADCRUMBS, "false")).settle();
    app.key("down").settle();
    app.advance(Outline.REST.plus(Duration.ofMillis(50))).settle();
    assertThat(port.asked).isZero();
    assertThat(tooltip(app.overlay().placed().root(), "Show Symbol Outline")).isNull();
    assertThat(tooltip(app.overlay().placed().root(), "Editor Controls")).isNotNull();
  }

  @Example
  void pressingTheBreadcrumbsOpensGoToSymbol() {
    var app = pad(new Scripted());
    click(app, "Show Symbol Outline");
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
  }

  @Example
  void theFindButtonOpensFindAndClosesIt() {
    var app = pad(new Scripted());
    click(app, "Find");
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.FIND);
    click(app, "Find");
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
  }

  @Example
  void editorControlsAreTheSettingsCheckedWhenOnAndAPressTurnsOneOver() {
    var app = pad(new Scripted());
    click(app, "Editor Controls");
    assertThat(app.state().menu()).map(Menus.Menu::target).containsInstanceOf(Menus.Controls.class);
    var entries = Toolbar.controls(app.state());
    assertThat(items(entries))
        .extracting(MenuEntry.Item::label)
        .containsExactly(
            "Inlay Hints",
            "Semantic Highlights",
            "Minimap",
            "Edit Predictions",
            "Diagnostics",
            "Inline Diagnostics",
            "Line Numbers",
            "Selection Menu",
            "Auto Signature Help",
            "Inline Git Blame");
    assertThat(item(entries, "Minimap").checked()).isEqualTo(app.state().prefs().minimap());
    boolean before = app.state().prefs().minimap();
    app.press("Minimap").settle();
    assertThat(app.state().prefs().minimap()).isEqualTo(!before);
    assertThat(item(Toolbar.controls(app.state()), "Minimap").checked()).isEqualTo(!before);
  }

  @Example
  void inlineDiagnosticsWaitForDiagnostics() {
    var app = pad(new Scripted());
    app.send(new Settings.Set("diagnostics_max_severity", "off")).settle();
    var entries = Toolbar.controls(app.state());
    assertThat(item(entries, "Diagnostics").checked()).isFalse();
    assertThat(item(entries, "Inline Diagnostics").enabled()).isFalse();
    assertThat(item(entries, "Diagnostics").message())
        .isEqualTo(new Settings.Set("diagnostics_max_severity", "all"));
  }

  @Example
  void turningTheSelectionMenuOffTakesItsButtonAway() {
    var app = pad(new Scripted());
    app.send(new Settings.Set(Toolbar.SELECTIONS_MENU, "false")).settle();
    assertThat(tooltip(app.overlay().placed().root(), "Selection Menu")).isNull();
    assertThat(item(Toolbar.controls(app.state()), "Selection Menu").checked()).isFalse();
  }

  @Example
  void theSelectionMenuPressesTheEditorsKeysWithTheEditorStillFocused() {
    var app = pad(new Scripted());
    click(app, "Selection Menu");
    assertThat(app.state().menu())
        .map(Menus.Menu::target)
        .containsInstanceOf(Menus.Selection.class);
    app.press("Select All").settle();
    var caret = app.state().doc().orElseThrow().caret();
    assertThat(caret.start()).isZero();
    assertThat(caret.end()).isEqualTo(app.state().doc().orElseThrow().text().length());
    app.type("x").settle();
    assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("x");
  }

  @Example
  void theSelectionMenuRowsAreRegisteredCommandsWithTheirKeys() {
    var app = pad(new Scripted());
    var entries = Toolbar.selection(app.state());
    assertThat(items(entries))
        .extracting(MenuEntry.Item::label)
        .startsWith("Select All", "Select Next Occurrence")
        .contains(
            "Add to Agent Thread",
            "Go to Symbol",
            "Go to Line/Column",
            "Next Problem",
            "Next Hunk",
            "Move Line Up",
            "Duplicate Selection");
    assertThat(item(entries, "Select All").shortcut()).isEqualTo("⌘A");
    assertThat(item(entries, "Go to Line/Column").message()).isEqualTo(new Pad.GoToLineShow());
  }

  @Example
  void withBothPartsOffTheBarIsEmptyAndTheEditorKeepsItsText() {
    var app = pad(new Scripted());
    app.key("end").type("!").settle();
    app.send(new Settings.Set(Toolbar.BREADCRUMBS, "false"))
        .send(new Settings.Set(Toolbar.QUICK_ACTIONS, "false"))
        .settle();
    assertThat(tooltip(app.overlay().placed().root(), "Editor Controls")).isNull();
    app.type("?").settle();
    assertThat(app.state().doc().orElseThrow().text().toString()).startsWith("class Greeter:!?\n");
  }

  private static LayoutBox<?> text(LayoutBox<?> box, String content) {
    if (box.content() instanceof Node.Text<?> node && node.content().equals(content)) {
      return box;
    }
    for (var child : box.children()) {
      var found = text(child, content);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static void clickText(Headless<Pad.Model, Pad.Msg> app, String content) {
    var box = text(Scrolling.copy(app.overlay().placed()).root(), content);
    assertThat(box).as(content).isNotNull();
    var at = box.bounds().center();
    app.click(at.x(), at.y()).settle();
  }

  private Headless<Pad.Model, Pad.Msg> outlined(Scripted port) {
    var app = pad(port);
    app.key("down").key("end").settle();
    return app.advance(Outline.REST.plus(Duration.ofMillis(50))).settle();
  }

  @Example
  void aFolderOfThePathListsItsEntriesWithTheWayCheckedAndAFileOpens() throws IOException {
    Files.writeString(root.resolve("src/other.py"), "x = 1\n");
    Files.createDirectories(root.resolve("src/sub"));
    var app = pad(new Scripted());
    click(app, root.resolve("src").toString());
    var target = (Menus.CrumbFolder) app.state().menu().orElseThrow().target();
    assertThat(target.folder()).isEqualTo(root.resolve("src"));
    var entries = Crumbs.folderEntries(target);
    assertThat(items(entries))
        .extracting(MenuEntry.Item::label)
        .containsExactly("sub", "greet.py", "other.py");
    assertThat(item(entries, "greet.py").checked()).isTrue();
    assertThat(item(entries, "other.py").checked()).isFalse();
    app.press("other.py").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("other.py");
  }

  @Example
  void aFolderInTheListOpensItsOwnListInItsPlace() {
    var app = pad(new Scripted());
    click(app, root.toString());
    var first = app.state().menu().orElseThrow();
    assertThat(((Menus.CrumbFolder) first.target()).chosen()).isEqualTo(root.resolve("src"));
    var src = item(Crumbs.folderEntries((Menus.CrumbFolder) first.target()), "src");
    assertThat(src.checked()).isTrue();
    app.send(src.message()).settle();
    var into = app.state().menu().orElseThrow();
    assertThat(((Menus.CrumbFolder) into.target()).folder()).isEqualTo(root.resolve("src"));
    assertThat(into.at()).isEqualTo(first.at());
  }

  @Example
  void aSymbolOfTheCaretListsTheFilesSymbolsWithItCheckedAndAChoiceGoesThere() {
    var app = outlined(new Scripted());
    clickText(app, "Greeter");
    var target = (Menus.CrumbSymbols) app.state().menu().orElseThrow().target();
    assertThat(target.chosen()).map(Lsp.Symbol::name).contains("Greeter");
    var entries = Crumbs.symbolEntries(app.state(), target);
    assertThat(items(entries)).extracting(MenuEntry.Item::checked).containsExactly(true, false);
    app.key("escape").settle();
    app.key("cmd-up").settle();
    app.send(new Menus.ShowMenu(target, new Anchor(0, 0, 1200, 800))).settle();
    app.press("\u2003greet").settle();
    var d = app.state().doc().orElseThrow();
    assertThat(Lsp.pos(d.text(), d.caret().index()).line()).isEqualTo(1);
  }

  @Example
  void theFileNamesListChecksTheCaretsSymbol() {
    var app = outlined(new Scripted());
    click(app, "Show Symbol Outline");
    var target = (Menus.CrumbSymbols) app.state().menu().orElseThrow().target();
    assertThat(target.chosen()).map(Lsp.Symbol::name).contains("greet");
  }

  @Example
  void movingTheCaretChangesTheSymbolsWithoutAskingTheServer() {
    var port = new Scripted();
    var app = outlined(port);
    int asked = port.asked;
    assertThat(text(app.overlay().placed().root(), "greet")).isNotNull();
    for (int i = 0; i < 5; i++) {
      app.key("up").settle().key("down").settle();
    }
    app.key("cmd-up").settle();
    assertThat(text(Scrolling.copy(app.overlay().placed()).root(), "greet")).isNull();
    assertThat(text(Scrolling.copy(app.overlay().placed()).root(), "Greeter")).isNotNull();
    app.advance(Outline.REST.plus(Duration.ofMillis(50))).settle();
    assertThat(port.asked).as("the outline is about the same text").isEqualTo(asked);
  }
}
