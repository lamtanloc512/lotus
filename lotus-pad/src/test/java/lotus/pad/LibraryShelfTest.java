package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.files.Disk;
import lotus.pad.files.Libraries;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A Node project's packages under External Libraries, in the folder panel (ADR 0098). */
class LibraryShelfTest {

  private Path root;

  @BeforeEach
  void project() throws IOException {
    root = Files.createTempDirectory("shelf").toRealPath();
    Files.writeString(
        root.resolve("package.json"),
        """
        {"name":"app",
         "dependencies":{"react":"^18.0.0","@types/node":"^20.0.0","@types/react":"^18.0.0"},
         "devDependencies":{"vitest":"^1.0.0"}}
        """);
    for (var p : List.of("react", "@types/node", "@types/react")) {
      var dir = Files.createDirectories(root.resolve("node_modules").resolve(p));
      Files.writeString(
          dir.resolve("package.json"), "{\"name\":\"" + p + "\",\"version\":\"18.3.1\"}");
      Files.writeString(dir.resolve("index.js"), "module.exports = {};\n");
    }
    Files.writeString(root.resolve("index.js"), "require('react');\n");
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(Theme theme, TextMeasurer text) {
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
            LanguagePort.NONE);
    return Headless.start(
            Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            text,
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static List<String> labels(Headless<Pad.Model, Pad.Msg> app) {
    return PadView.rows(app.state()).stream()
        .map(r ->
            switch (r.shelf()) {
              case Tree.Heading _ -> "External Libraries";
              case Tree.Group g -> g.name();
              case Tree.Scope s -> s.name();
              case Tree.Held h when h.top() ->
                  h.lib().version().isEmpty()
                      ? h.lib().name()
                      : h.lib().name() + "@" + h.lib().version();
              default -> String.valueOf(r.path().getFileName());
            })
        .toList();
  }

  @Test
  void packagesShowUnderTheirGroupsAndScopesAndNodeModulesIsHidden() {
    var app = pad(Theme.light(), TextMeasurer.monospace());
    assertThat(labels(app))
        .contains("External Libraries", "index.js")
        .doesNotContain("node_modules");
    app.press("External Libraries").settle();
    assertThat(labels(app)).containsSubsequence("dependencies", "devDependencies", "node_modules");
    app.press("dependencies").settle();
    assertThat(labels(app)).containsSubsequence("@types", "react@18.3.1");
    app.press("@types").settle();
    assertThat(labels(app))
        .containsSubsequence("@types", "@types/node@18.3.1", "@types/react@18.3.1", "react@18.3.1");
    app.press("devDependencies").settle();
    assertThat(labels(app)).contains("vitest@^1.0.0");
    assertThat(PadView.rows(app.state()))
        .map(PadView.Row::shelf)
        .filteredOn(sh -> sh instanceof Tree.Held h && h.lib().name().equals("vitest"))
        .singleElement()
        .satisfies(sh -> {
          var lib = ((Tree.Held) sh).lib();
          assertThat(lib.installed()).isFalse();
          assertThat(lib.hint()).isEqualTo("npm install");
        });
  }

  @Test
  void aLibrarysFoldersListOnlyWhenOpenedAndItsFilesOpenReadOnly() {
    var app = pad(Theme.light(), TextMeasurer.monospace());
    app.press("External Libraries").settle().press("dependencies").settle();
    var react = root.resolve("node_modules/react");
    assertThat(app.state().listings()).doesNotContainKey(react);
    app.press("react").settle();
    assertThat(app.state().listings()).containsKey(react);
    app.send(new Pad.Open(react.resolve("index.js"), true)).settle();
    var d = app.state().doc().orElseThrow();
    assertThat(Pad.readOnly(app.state())).isTrue();
    app.send(new Pad.Open(root.resolve("index.js"), true)).settle();
    assertThat(Pad.readOnly(app.state())).isFalse();
    assertThat(d.path()).contains(react.resolve("index.js"));
  }

  @Test
  void packagesThatShareANamespaceOpenSideBySide() throws IOException {
    var site = Files.createDirectories(root.resolve(".venv/lib/python3.12/site-packages"));
    Files.writeString(root.resolve(".venv/pyvenv.cfg"), "home = /usr/bin\n");
    Files.createDirectories(site.resolve("google/auth"));
    for (var d : List.of("google_auth-2.30.0", "google_api_core-2.19.0")) {
      var info = Files.createDirectories(site.resolve(d + ".dist-info"));
      Files.writeString(info.resolve("top_level.txt"), "google\n");
    }
    var app = pad(Theme.light(), TextMeasurer.monospace());
    app.press("External Libraries").settle().press("site-packages (.venv)").settle();
    assertThat(labels(app)).contains("google_auth@2.30.0", "google_api_core@2.19.0");
    app.press("google_auth").settle();
    assertThat(labels(app)).contains("auth");
  }

  @Test
  void aLibrarysFilesChangeNeitherByAServersEditNorBySavingInAnotherEncoding() throws IOException {
    var app = pad(Theme.light(), TextMeasurer.monospace());
    var open = root.resolve("node_modules/react/index.js");
    var closed = root.resolve("node_modules/@types/node/index.js");
    var before = Files.readAllBytes(open);
    app.send(new Pad.Open(open, true)).settle();
    var at = new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0));
    var edit =
        new Lsp.WorkspaceEdit(
            Map.of(open, List.of(new Lsp.Edit(at, "x")), closed, List.of(new Lsp.Edit(at, "y"))),
            List.of());
    app.send(new Code.Event(new Lsp.ApplyEdit("Rename", edit, Map.of()))).settle();
    assertThat(app.state().doc().orElseThrow().text().toString())
        .isEqualTo("module.exports = {};\n");
    assertThat(Files.readString(closed)).isEqualTo("module.exports = {};\n");
    var utf16 = Disk.ENCODINGS.stream().filter(e -> e.charset().startsWith("UTF-16")).findFirst();
    app.send(new Encodings.Show(Pad.Panel.SAVE_ENCODING))
        .send(new Encodings.Pick(utf16.orElseThrow()))
        .settle();
    assertThat(Files.readAllBytes(open)).isEqualTo(before);
    assertThat(app.state().doc().orElseThrow().encoding()).isEqualTo("UTF-8");
    assertThat(app.dump()).contains("Read-only");
  }

  @Test
  void aGroupShowsAtMostAFoldersRowsAndSaysHowManyMore() throws IOException {
    int crates = PadView.FOLDER_ROWS + 234;
    var lock = new StringBuilder("version = 3\n");
    for (int i = 0; i < crates; i++) {
      lock.append("\n[[package]]\nname = \"c")
          .append(i)
          .append("\"\nversion = \"1.0.0\"\n")
          .append("source = \"registry+https://github.com/rust-lang/crates.io-index\"\n");
    }
    Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"app\"\n");
    Files.writeString(root.resolve("Cargo.lock"), lock);
    var app = pad(Theme.light(), TextMeasurer.monospace());
    app.press("External Libraries")
        .settle()
        .send(new Tree.ToggleShelf(new Tree.Group(root, Libraries.CARGO_LOCKED).id()))
        .settle();
    var rows = PadView.rows(app.state());
    assertThat(rows)
        .filteredOn(r -> r.shelf() instanceof Tree.Held h && h.lib().group().equals("Cargo.lock"))
        .hasSize(PadView.FOLDER_ROWS);
    assertThat(rows)
        .filteredOn(r -> r.hidden() > 0)
        .singleElement()
        .satisfies(r -> {
          assertThat(r.hidden()).isEqualTo(234);
          assertThat(r.shelf()).isEqualTo(new Tree.Group(root, Libraries.CARGO_LOCKED));
        });
  }

  @Test
  void theOptionShowsNodeModulesAmongTheFilesAgain() {
    var app = pad(Theme.light(), TextMeasurer.monospace());
    app.send(new Settings.Set("project_panel.show_node_modules", "true")).settle();
    assertThat(labels(app)).contains("node_modules");
  }

  @Test
  void drawsThePanelWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = pad(theme, text);
        app.press("External Libraries")
            .settle()
            .press("dependencies")
            .settle()
            .press("react")
            .settle()
            .press("@types")
            .settle()
            .press("devDependencies")
            .settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("library-shelf-node" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
    var site = Files.createDirectories(root.resolve(".venv/lib/python3.12/site-packages"));
    Files.writeString(root.resolve(".venv/pyvenv.cfg"), "home = /usr/bin\n");
    Files.createDirectories(site.resolve("google/auth"));
    Files.writeString(site.resolve("google/auth/__init__.py"), "\"\"\"Google auth.\"\"\"\n");
    for (var d : List.of("google_auth-2.30.0", "google_api_core-2.19.0")) {
      var info = Files.createDirectories(site.resolve(d + ".dist-info"));
      Files.writeString(info.resolve("top_level.txt"), "google\n");
    }
    var lock = new StringBuilder("version = 3\n");
    for (int i = 0; i < PadView.FOLDER_ROWS + 3; i++) {
      lock.append("\n[[package]]\nname = \"crate")
          .append(String.format("%04d", i))
          .append("\"\nversion = \"1.0.0\"\n")
          .append("source = \"registry+https://github.com/rust-lang/crates.io-index\"\n");
    }
    Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"app\"\n");
    Files.writeString(root.resolve("Cargo.lock"), lock);
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = pad(theme, text);
      app.press("External Libraries")
          .settle()
          .press("site-packages (.venv)")
          .settle()
          .press("google_auth")
          .settle()
          .press("auth")
          .settle()
          .send(new Pad.Open(site.resolve("google/auth/__init__.py"), true))
          .settle();
      var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
      Files.write(
          out.resolve("library-shelf-namespace.png"), Snapshot.png(app.overlay(), text, options));
      app.send(new Tree.ToggleShelf(new Tree.Group(root, Libraries.CARGO_LOCKED).id())).settle();
      for (int i = 0; i < 80; i++) {
        app.scroll(150, 400, 2_000);
      }
      app.settle();
      Files.write(
          out.resolve("library-shelf-more.png"), Snapshot.png(app.overlay(), text, options));
    }
  }
}
