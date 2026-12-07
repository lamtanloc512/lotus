package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The law of hover: everything Lotuspad lets the user press shows it under the pointer, as CSS
 * {@code :hover} does. Every box with a press handler has a hover style, in each of the states
 * below; the only boxes that do not are the scrims that cover the window to catch a press outside a
 * dialog, a menu or the palette (they are not controls).
 */
class HoverLawTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("lotuspad-hover").toRealPath();
    Files.createDirectories(root.resolve("src/inner"));
    Files.writeString(root.resolve("src/inner/C.java"), "class C {}\n");
    Files.writeString(root.resolve("A.java"), "public class A {\n    int f() { return 1; }\n}\n");
    Files.writeString(root.resolve("B.md"), "# B\n");
    Files.createDirectories(root.resolve(".lotuspad/sources/jdk"));
    Files.writeString(root.resolve(".lotuspad/sources/jdk/String.java"), "class String {}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static final Size WINDOW = Size.of(1300, 800);

  private Headless<Model, Msg> start(Theme theme) {
    return Headless.start(
            Lotuspad.program(root, theme), WINDOW, TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  /** The app drawn in the bundled look {@code look}, whatever the system's appearance is. */
  private Headless<Model, Msg> start(lotus.kit.Look look) {
    var prefs = Prefs.DEFAULT.theme(new ThemeChoice.Bundled(look.id()));
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                java.util.Optional.empty(),
                Pad.Env.quitting(() -> {}),
                PadView.Chrome.PLAIN,
                prefs),
            WINDOW,
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Headless<Model, Msg> editor(Theme theme) {
    return editor(start(theme));
  }

  private Headless<Model, Msg> editor(Headless<Model, Msg> started) {
    var app = started.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Pad.Toggle(root.resolve("src"))).settle();
    app.doubleClick("A.java").settle().clickOn("B.md").settle();
    app.send(new Pad.Open(root.resolve(".lotuspad/sources/jdk/String.java"), true)).settle();
    app.send(new Pad.Open(root.resolve("A.java"), true)).settle();
    return app;
  }

  /** Boxes with a press handler and no hover style, as {@code kind: handler} lines. */
  static List<String> bare(Headless<Model, Msg> app) {
    var out = new ArrayList<String>();
    walk(app.measured().root(), new int[] {255, 255, 255}, out);
    return out;
  }

  /**
   * The smallest step in any colour channel that the eye takes for a change: well under what the
   * kit uses.
   */
  private static final int VISIBLE = 8;

  private static void walk(LayoutBox<Msg> box, int[] under, List<String> out) {
    var surface = under;
    if (box.content() instanceof Node.Box<Msg> b) {
      if (pressable(b) && !scrim(box)) {
        var what =
            box.bounds()
                + " "
                + b.handlers().stream()
                    .filter(HoverLawTest::press)
                    .map(h -> h.getClass().getSimpleName() + "=" + describe(h))
                    .toList();
        if (b.style().hover().isEmpty()) {
          out.add("no hover: " + what);
        } else if (b.style().hover().get().background().isPresent()) {
          var rest = over(b.style().background().orElse(lotus.api.Color.TRANSPARENT), under);
          var hovered = over(b.style().hover().get().background().get(), under);
          int step =
              Math.max(
                  Math.abs(rest[0] - hovered[0]),
                  Math.max(Math.abs(rest[1] - hovered[1]), Math.abs(rest[2] - hovered[2])));
          if (step < VISIBLE) {
            out.add("hover too faint (" + step + "/255) over the surface: " + what);
          }
        }
      }
      surface = over(b.style().background().orElse(lotus.api.Color.TRANSPARENT), under);
    }
    for (var c : box.children()) {
      walk(c, surface, out);
    }
  }

  /** {@code top} over the opaque colour {@code under}. */
  private static int[] over(lotus.api.Color top, int[] under) {
    double a = top.alpha() / 255.0;
    return new int[] {
      (int) Math.round(top.red() * a + under[0] * (1 - a)),
      (int) Math.round(top.green() * a + under[1] * (1 - a)),
      (int) Math.round(top.blue() * a + under[2] * (1 - a))
    };
  }

  private static boolean press(Handler<Msg> h) {
    return h instanceof Handler.OnPress<Msg> || h instanceof Handler.OnPressAt<Msg>;
  }

  private static String describe(Handler<Msg> h) {
    return h instanceof Handler.OnPress<Msg> p ? String.valueOf(p.message()) : "at";
  }

  private static boolean pressable(Node.Box<Msg> b) {
    return b.handlers().stream().anyMatch(HoverLawTest::press);
  }

  /** A scrim: a press catcher over the whole window, which is not a control. */
  private static boolean scrim(LayoutBox<Msg> box) {
    var r = box.bounds();
    return r.width() >= WINDOW.width() - 1 && r.height() >= WINDOW.height() - 1;
  }

  private final List<String> found = new ArrayList<>();

  private void assertNoBare(String state, Headless<Model, Msg> app) {
    bare(app).forEach(b -> found.add(state + ": " + b));
  }

  private void everyStateWasClean() {
    assertThat(found.stream().distinct().toList()).isEmpty();
  }

  /**
   * The model menu over five providers, in the states a user can put it in, and the effort menu, in
   * every bundled look.
   */
  @Example
  void theModelMenuAndTheEffortMenuInEveryStateAndLook() {
    for (var look : lotus.kit.Look.bundled()) {
      var port = ModelMenuTest.multi();
      port.failing.add("openrouter.ai");
      var env =
          new Pad.Env(
              () -> {},
              java.util.Optional::empty,
              p -> {},
              port,
              p -> {},
              Pad.Watcher.NONE,
              Pad.Shell.NONE,
              List::of);
      var prefs = Prefs.DEFAULT.theme(new ThemeChoice.Bundled(look.id()));
      var app =
          Headless.start(
                  Lotuspad.program(
                      root,
                      Theme.light(),
                      java.util.Optional.empty(),
                      env,
                      PadView.Chrome.PLAIN,
                      prefs),
                  WINDOW,
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .settle();
      app.clickOn(HarnessView.shownModel(app.state().harness())).settle();
      assertNoBare(look.name() + ": model menu open", app);
      var star = ModelMenu.key("opencode.ai", "gpt-5");
      app.send(new ModelMenu.ToggleFavourite(star))
          .send(new ModelMenu.Fold("api.anthropic.com"))
          .settle();
      assertNoBare(look.name() + ": model menu with a favourite and a folded provider", app);
      app.send(new ModelMenu.Typed("claude")).settle();
      assertNoBare(look.name() + ": model menu searching", app);
      app.send(new ModelMenu.Typed("")).send(new ModelMenu.Manage()).settle();
      assertNoBare(look.name() + ": model menu managing", app);
      app.send(new Menus.CloseMenu()).settle();
      app.clickOn("Medium").settle();
      assertNoBare(look.name() + ": effort menu", app);
    }
    everyStateWasClean();
  }

  /**
   * A change opened inline, in every bundled look: each of its buttons is drawn on a visibly
   * different background under the pointer, and each gutter bar a press opens widens under it.
   */
  @Example
  void anOpenChangesButtonsAndTheGuttersBarsInEveryBundledLook() {
    var base = "public class A {\n    int g() { return 2; }\n    int h;\n}\n";
    for (var look : lotus.kit.Look.bundled()) {
      var app = editor(start(look));
      var file = root.resolve("A.java");
      var text = app.state().doc().orElseThrow().text();
      var marks = Changes.marks(base, text);
      app.send(
              new Changes.Fetched(
                  file,
                  text,
                  lotus.api.Result.ok(new Changes.Found(lotus.api.Rope.of(base), marks))))
          .settle();
      for (var mark : marks) {
        app.send(new Hunks.Toggle(file, mark.baseFrom())).settle();
      }
      assertNoBare(look.name() + ": an open change", app);
      var view =
          app.overlay().editors().values().stream()
              .filter(v -> v.box().content() instanceof Node.Editor<?> e && e.text().equals(text))
              .findFirst()
              .orElseThrow();
      var shown = new ArrayList<lotus.core.Interaction.Toolbar>();
      for (var row : view.blockRows()) {
        app.hover(view.left() + 4, row.y() + 2);
        shown.addAll(app.overlay().editors().get(view.box()).toolbars());
      }
      assertThat(shown.stream().map(lotus.core.Interaction.Toolbar::rect).distinct())
          .as(look.name())
          .hasSize(marks.size());
      for (var bar : shown) {
        var rest = over(bar.look().background().orElseThrow(), new int[] {255, 255, 255});
        var hover = over(bar.look().hover().orElseThrow().background().orElseThrow(), rest);
        int step =
            Math.max(
                Math.abs(rest[0] - hover[0]),
                Math.max(Math.abs(rest[1] - hover[1]), Math.abs(rest[2] - hover[2])));
        assertThat(step).as(look.name() + ": a button's hover").isGreaterThanOrEqualTo(VISIBLE);
        for (var button : bar.buttons()) {
          var r = button.rect();
          app.hover(r.x() + r.width() / 2, r.y() + r.height() / 2);
          var now =
              app.overlay().editors().get(view.box()).toolbars().stream()
                  .flatMap(t -> t.buttons().stream())
                  .filter(b -> b.rect().equals(r))
                  .findFirst()
                  .orElseThrow();
          assertThat(now.hot()).as(look.name() + ": " + button.label()).isTrue();
        }
      }
      for (int i = 0; i < view.bars().size(); i++) {
        var r = view.bars().get(i).rect();
        app.hover(r.x() + 1, r.y() + r.height() / 2);
        var now = app.overlay().editors().get(view.box()).bars().get(i);
        assertThat(now.hot()).as(look.name() + ": bar " + i).isTrue();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
      }
    }
    everyStateWasClean();
  }

  @Example
  void theEditorWithTabsAndTheFolderInEveryBundledLook() {
    for (var look : lotus.kit.Look.bundled()) {
      var app = editor(start(look));
      assertNoBare(look.name() + ": editor, tabs, folder", app);
      app.send(new Harness.ToggleRight()).settle();
      assertNoBare(look.name() + ": editor, right panel", app);
      app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
      assertNoBare(look.name() + ": the appearance page and its theme list", app);
    }
    everyStateWasClean();
  }

  /**
   * Every pressable item of the status bar, in both views, with everything it can show, in every
   * bundled look.
   */
  @Example
  void theStatusBarInBothViewsAndEveryBundledLook() {
    for (var look : lotus.kit.Look.bundled()) {
      var app = editor(start(look));
      var file = root.resolve("A.java");
      app.send(
              new Code.Event(
                  new Lsp.Diagnostics(
                      file,
                      List.of(
                          new Lsp.Diagnostic(
                              new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 4)),
                              Lsp.Severity.ERROR,
                              "broken",
                              "x")))))
          .settle();
      app.send(
              new Code.Event(
                  new Lsp.Diagnostics(
                      root.resolve("B.java"),
                      List.of(
                          new Lsp.Diagnostic(
                              new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 4)),
                              Lsp.Severity.WARNING,
                              "meh",
                              "x")))))
          .settle();
      app.send(new Code.Event(Lsp.Status.failed("kotlin", "boom"))).settle();
      app.send(new Code.Event(Lsp.Status.loading("java", "jdtls", "Building 98%"))).settle();
      app.send(new Pad.Caret(new lotus.api.Position(1, 3, 6, 4, 2))).settle();
      assertNoBare(look.name() + ": the status bar with everything", app);
      app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
      assertNoBare(look.name() + ": the status bar in the agent view", app);
    }
    everyStateWasClean();
  }

  /**
   * The welcome screen with no folder open, a recent folder listed, in every bundled look, and
   * Settings over it.
   */
  @Example
  void theWelcomeScreenInEveryBundledLook() {
    for (var look : lotus.kit.Look.bundled()) {
      var prefs =
          Prefs.DEFAULT
              .theme(new ThemeChoice.Bundled(look.id()))
              .projects(List.of(root.resolve("src")));
      var app =
          Headless.start(
                  Lotuspad.welcome(
                      root,
                      Theme.light(),
                      java.util.Optional.empty(),
                      Pad.Env.quitting(() -> {}),
                      PadView.Chrome.PLAIN,
                      prefs,
                      UserKeys.NONE),
                  WINDOW,
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .settle();
      assertNoBare(look.name() + ": the welcome screen", app);
      app.clickOn("AI Settings").settle();
      assertNoBare(look.name() + ": Settings over the welcome screen", app);
    }
    everyStateWasClean();
  }

  @Example
  void theSidebarPagesAndTheProjectsPanel() {
    var app = start(Theme.light());
    assertNoBare("agent view with the projects panel", app);
    app = editor(Theme.light());
    app.send(new GitPanel.Show(true)).settle();
    assertNoBare("git page", app);
    app.send(new ProjectSearch.Show()).settle();
    assertNoBare("search page", app);
    everyStateWasClean();
  }

  @Example
  void barsMenusAndDialogs() {
    var app = editor(Theme.light());
    app.send(new Pad.FindShow()).settle();
    assertNoBare("find bar", app);
    app.send(new Pad.PanelClose()).send(new Pad.QuickShow()).settle();
    assertNoBare("quick open", app);
    app.send(new Pad.PanelClose())
        .send(new Menus.ShowMenu(new Menus.Text(), new lotus.api.Anchor(500, 300, 1300, 800)))
        .settle();
    assertNoBare("text menu", app);
    app.send(new Menus.CloseMenu()).send(new Palette.Show()).settle();
    assertNoBare("palette", app);
    var zen =
        new ModelMenu.Backend(
            "OpenCode Zen",
            lotus.agent.scope.AgentSettings.Provider.OPENAI,
            "https://opencode.ai/zen/v1");
    var router =
        new ModelMenu.Backend(
            "OpenRouter",
            lotus.agent.scope.AgentSettings.Provider.OPENAI,
            "https://openrouter.ai/api/v1");
    app.send(new Palette.Close())
        .send(
            new Menus.ShowMenu(
                new Menus.ModelPick(
                    new ModelMenu.Open(
                        "", "", List.of(router, zen), zen, java.util.Set.of(), false)),
                new lotus.api.Anchor(900, 700, 1300, 800, 100, 28)))
        .settle();
    assertNoBare("model menu", app);
    app.send(new Menus.CloseMenu()).send(new Settings.Show(Settings.Section.MODEL)).settle();
    assertNoBare("settings", app);
    everyStateWasClean();
  }

  @Example
  void theTerminalPanelItsTabsAndTheWayBackToTheNewestOutput() {
    var port = new TerminalsTest.Recorded();
    var env =
        new Pad.Env(
            () -> {},
            java.util.Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            lotus.git.GitPort.NONE,
            port);
    var app =
        Headless.start(
                Lotuspad.program(
                    root, Theme.light(), java.util.Optional.empty(), env, PadView.Chrome.PLAIN),
                WINDOW,
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Terminals.Toggle()).settle();
    int first = app.state().terminals().active();
    app.send(new Terminals.NewShell(java.util.Optional.empty())).settle();
    var lines = new StringBuilder();
    for (int i = 0; i < 80; i++) {
      lines.append("line ").append(i).append("\r\n");
    }
    for (int id : List.of(first, app.state().terminals().active())) {
      var pid = Terminals.Tab.pid(id);
      port.emit(
          pid,
          new lotus.process.ProcessEvent.Output(
              pid, lines.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    app.settle().send(new Terminals.Scroll(app.state().terminals().active(), 20)).settle();
    assertNoBare("terminal tabs, a tab with news, scrolled back", app);
    app.send(new Settings.Show(Settings.Section.EDITOR)).settle();
    assertNoBare("the editor settings with the terminal's", app);
    everyStateWasClean();
  }

  @Example
  void theResultsTabItsExcerptsItsPopupAndItsMenu() throws IOException {
    for (var look : List.of(lotus.kit.Look.modern(false), lotus.kit.Look.modern(true))) {
      var fx = new ReferencesFixture(root).write(5, 3);
      var prefs = Prefs.DEFAULT.theme(new ThemeChoice.Bundled(look.id()));
      var app =
          Headless.start(
                  Lotuspad.program(
                      root,
                      Theme.light(),
                      java.util.Optional.empty(),
                      fx.env(),
                      PadView.Chrome.PLAIN,
                      prefs),
                  WINDOW,
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      fx.searched(app);
      var tab = References.newest(app.state()).orElseThrow();
      assertNoBare(look.name() + ": results, excerpts", app);
      app.send(new References.Context(tab.id(), 0)).settle();
      assertNoBare(look.name() + ": results, compact", app);
      app.send(new References.TogglePin(tab.id()))
          .send(new References.Fold(tab.id(), tab.view().groups().get(1).file()))
          .settle();
      assertNoBare(look.name() + ": results, pinned and a file folded", app);
      app.send(
              new References.Select(
                  tab.id(), tab.view().groups().get(2).hits().getFirst(), References.How.PEEK))
          .settle();
      assertNoBare(look.name() + ": results with a place shown beside", app);
      app.send(
              new Menus.ShowMenu(
                  new Menus.Reference(tab.id(), tab.view().groups().get(2).hits().getFirst()),
                  new lotus.api.Anchor(500, 300, 1300, 800)))
          .settle();
      assertNoBare(look.name() + ": a place's menu", app);
      app.send(new Menus.CloseMenu()).settle();
      var main = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
      var query =
          new References.Query(
              References.Kind.PLACES,
              "definition",
              "Definitions",
              "EzyPacket",
              main.resolve("EzyPacket.java"),
              new Lsp.Pos(0, 0));
      var choice =
          new References.Choice(
              query,
              List.of(
                  new References.Hit(
                      main.resolve("EzyPacket.java"),
                      new Lsp.Span(new Lsp.Pos(2, 17), new Lsp.Pos(2, 26)),
                      ""),
                  new References.Hit(
                      main.resolve("EzyAbstractResponseApi1.java"),
                      new Lsp.Span(new Lsp.Pos(5, 13), new Lsp.Pos(5, 20)),
                      "")),
              java.util.Map.of(),
              root,
              "",
              0);
      app.send(
              new Menus.ShowMenu(
                  new Menus.Choose(choice), new lotus.api.Anchor(400, 300, 1300, 800, 0, 20)))
          .settle();
      assertNoBare(look.name() + ": the popup of a short choice", app);
    }
    everyStateWasClean();
  }

  @Example
  void theAgentViewsFilePanelInEveryState() throws IOException {
    Files.writeString(
        root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    Files.write(root.resolve("logo.png"), AgentFilesTest.PNG);
    Files.write(root.resolve("blob.bin"), new byte[] {0, 1, 2, (byte) 0xff, (byte) 0xfe, 0, 0, 9});
    for (var look : List.of(lotus.kit.Look.modern(false), lotus.kit.Look.modern(true))) {
      var env =
          new Pad.Env(
              () -> {},
              java.util.Optional::empty,
              p -> {},
              new AgentFilesTest.Making(),
              p -> {},
              Pad.Watcher.NONE,
              Pad.Shell.NONE,
              List::of);
      var prefs = Prefs.DEFAULT.theme(new ThemeChoice.Bundled(look.id()));
      var app =
          Headless.start(
                  Lotuspad.program(
                      root,
                      Theme.light(),
                      java.util.Optional.empty(),
                      env,
                      PadView.Chrome.PLAIN,
                      prefs),
                  WINDOW,
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .settle();
      app.type("Make Fresh").key("enter").settle();
      app.send(new Harness.ToggleRight()).settle();
      assertNoBare(look.name() + ": the panel's overview", app);
      app.send(new Harness.OpenDiff("Greeting.java")).settle();
      assertNoBare(look.name() + ": a changed file's diff, with its tab strip", app);
      app.send(new Harness.PreviewMode("Greeting.java", FilePreview.Mode.FILE)).settle();
      assertNoBare(look.name() + ": a changed file's text", app);
      app.send(new Harness.OpenChatLink("A.java:2")).settle();
      assertNoBare(look.name() + ": a file a link named, its line marked", app);
      app.send(new Harness.OpenFile("logo.png")).settle();
      assertNoBare(look.name() + ": a picture", app);
      app.send(new Harness.OpenFile("blob.bin")).settle();
      assertNoBare(look.name() + ": a file it cannot show", app);
      app.send(new Harness.OpenFile("gone.txt")).settle();
      assertNoBare(look.name() + ": a file that is not there", app);
    }
    everyStateWasClean();
  }

  /** The pictures of one kind of file are one size in the tabs and in the folder rows. */
  @Example
  void aFileIconIsTheSameSizeInTheTabsAndInTheFolderRows() {
    var app = editor(Theme.light());
    var sides = new java.util.TreeSet<Float>();
    pictures(app.measured().root(), sides);
    assertThat(sides).as("sizes of the pictures on screen").containsExactly(PadView.GLYPH);
  }

  private static void pictures(LayoutBox<Msg> box, java.util.Set<Float> sides) {
    if (box.content() instanceof Node.Picture<Msg> && box.bounds().width() < 40) {
      sides.add(box.bounds().width());
      assertThat(box.bounds().height()).isEqualTo(box.bounds().width());
    }
    box.children().forEach(c -> pictures(c, sides));
  }
}
