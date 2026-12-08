package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lotus.api.Handler;
import lotus.api.Menu;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.commands.Command;
import lotus.pad.commands.CommandRegistry;
import lotus.pad.commands.Keymap;
import lotus.pad.commands.MenuBar;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad's commands, key map and menu bar: no problems, and the same menus and root keys as
 * before them.
 */
class PadCommandsTest {

  private static final List<Platform> PLATFORMS =
      List.of(Platform.MAC, Platform.WINDOWS, Platform.LINUX);

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("lotuspad-commands");
    Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
    Files.writeString(root.resolve("todo.txt"), "gamma\n");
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
        .settle();
  }

  private Headless<Model, Msg> editor() {
    return agent().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
  }

  private Headless<Model, Msg> editorWithFile() {
    return editor().doubleClick("notes.txt").settle().doubleClick("todo.txt").settle();
  }

  @Example
  void theRegistryKeyMapAndMenuBarHaveNoProblemsOnAnyPlatform() {
    for (var p : Platform.values()) {
      assertThat(PadCommands.REGISTRY.problems(PadCommands.keys(p), PadCommands.MENU_BAR, p))
          .as("%s", p)
          .isEmpty();
    }
  }

  @Example
  void theCommandPaletteHasItsOwnKeyOnEveryPlatformAndIsInTheViewMenu() {
    var id = Palette.ID;
    assertThat(PadCommands.REGISTRY.find(id))
        .isPresent()
        .get()
        .extracting(Command::category)
        .isEqualTo("View");
    for (var p : PLATFORMS) {
      var keys = PadCommands.keys(p);
      assertThat(keys.first(Keymap.Context.APP, id).map(Keymap.Keys::toString))
          .as("%s", p)
          .contains("mod-shift-p");
      assertThat(
              keys.bindings().stream()
                  .filter(b -> b.keys().equals(Keymap.Keys.parse("mod-shift-p")))
                  .map(Keymap.Bind::command))
          .containsExactly(id);
      assertThat(keys.conflicts(p)).as("%s", p).isEmpty();
    }
    assertThat(
            PadCommands.MENU_BAR.menus().stream()
                .filter(m -> m.title().equals("View"))
                .findFirst()
                .orElseThrow()
                .items())
        .contains(MenuBar.item("view.command-palette"));
  }

  @Example
  void theMenuBarShowsZedsMacKeys() {
    var bar = PadCommands.REGISTRY.menus(PadCommands.MENU_BAR, PadCommands.keys(Platform.MAC));
    var items =
        bar.stream()
            .flatMap(m -> m.items().stream())
            .filter(i -> i instanceof Menu.Command)
            .map(i -> (Menu.Command) i)
            .collect(Collectors.toMap(Menu.Command::label, Menu.Command::keystroke, (a, b) -> a));
    assertThat(items)
        .containsEntry("New Session", "mod-n")
        .containsEntry("Save", "mod-s")
        .containsEntry("Open Folder…", "mod-o")
        .containsEntry("Go to Line…", "ctrl-g")
        .containsEntry("Find Next", "mod-g")
        .containsEntry("Regular Expression", "mod-alt-x")
        .containsEntry("Stop", "mod-alt-period")
        .containsEntry("Next Tab", "mod-alt-right")
        .containsEntry("Split Right", "mod-backslash")
        .containsEntry("Run Task…", "mod-shift-r")
        .containsEntry("Rerun Last Task", "mod-alt-r")
        .containsEntry("Select Line", "mod-l")
        .containsEntry("Move Line Up", "alt-up")
        .containsEntry("Toggle Comment", "mod-slash")
        .containsEntry("Toggle Agent and Editor", "mod-shift-slash")
        .containsEntry("Go to Next Reference", "f4")
        .containsEntry("Go to Previous Reference", "shift-f4");
    assertThat(bar)
        .extracting(Menu::title)
        .containsExactly("Agent", "File", "Edit", "Find", "View", "Terminal");
  }

  @Example
  void theAgentViewBindsTheKeysOfTheDefaultMap() {
    assertThat(boundKeys(agent().state()))
        .contains("mod-n", "mod-shift-a", "mod-comma", "mod-p", "mod-k mod-s");
  }

  @Example
  void theEditorWithNoFileBindsTheKeysThatNeedNoFile() {
    var m = editor().state();
    assertThat(m.active()).isNegative();
    assertThat(m.doc()).isEmpty();
    assertThat(boundKeys(m)).contains("mod-n", "mod-p", "mod-k mod-s").doesNotContain("mod-k e");
  }

  @Example
  void theEditorWithAFileBindsTheKeysThatNeedOne() {
    var m = editorWithFile().state();
    assertThat(m.active()).isEqualTo(1);
    assertThat(m.doc().flatMap(Pad.Doc::path)).isPresent();
    assertThat(PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, m))
        .contains(
            new CommandRegistry.Key<>(
                "shift-f2", new Menus.RenameStart(m.doc().orElseThrow().path().orElseThrow())),
            new CommandRegistry.Key<>("mod-k e", new Menus.CloseLeft(m.active())),
            new CommandRegistry.Key<>("mod-k w", new Menus.CloseAll()));
  }

  private static List<String> boundKeys(Model m) {
    return PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, m).stream()
        .map(CommandRegistry.Key::keystroke)
        .toList();
  }

  @Example
  void theWindowRootCarriesTheRegistryKeys() {
    var app = editorWithFile();
    var expected =
        PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, app.state()).stream()
            .map(k -> new Handler.OnKey<Msg>(k.keystroke(), k.message()))
            .toList();
    assertThat(app.measured().root().content()).isInstanceOf(Node.Box.class);
    var box = (Node.Box<Msg>) app.measured().root().content();
    assertThat(box.handlers().stream().filter(h -> h instanceof Handler.OnKey<Msg>).toList())
        .isEqualTo(expected);
    var dump = app.dump();
    for (var k : expected) {
      assertThat(dump).contains("onKey(" + k.keystroke() + ")=" + k.message());
    }
  }
}
