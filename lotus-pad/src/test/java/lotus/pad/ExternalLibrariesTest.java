package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.files.Picked;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.LibraryStore;
import lotus.pad.lsp.Lsp;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * External Libraries, headless: once the Java server is ready the folder panel shows the sources of
 * the JDK it named, a file there opens as its type's read-only source, and a command-click on a
 * package of a {@code package} or {@code import} line shows its folder, in the project or in the
 * JDK.
 */
class ExternalLibrariesTest {

  private static final String MAIN =
      """
      package app;

      import java.util.List;

      class Main {
          List<String> names;
      }
      """;

  private Path root;
  private Path home;
  private Path jdk;
  private LibraryStore store;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("external-root").toRealPath();
    home = Files.createTempDirectory("external-home").toRealPath();
    jdk = Files.createTempDirectory("external-jdk").toRealPath();
    store = new LibraryStore(home);
    var app = Files.createDirectories(root.resolve("src/main/java/app"));
    Files.writeString(app.resolve("Main.java"), MAIN);
    Files.writeString(jdk.resolve("release"), "IMPLEMENTOR=\"Test\"\nJAVA_VERSION=\"25.0.4\"\n");
    Files.createDirectories(jdk.resolve("lib"));
    try (var zip = new ZipOutputStream(Files.newOutputStream(jdk.resolve("lib/src.zip")))) {
      for (var type :
          List.of(
              "java.base/java/lang/Object",
              "java.base/java/lang/String",
              "java.base/java/util/List",
              "java.sql/java/sql/Date")) {
        zip.putNextEntry(new ZipEntry(type + ".java"));
        zip.write(source(type).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, home, jdk)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static String source(String type) {
    var parts = type.split("/");
    var pkg = String.join(".", Arrays.copyOfRange(parts, 1, parts.length - 1));
    return "package "
        + pkg
        + ";\n/** The JDK's own "
        + parts[parts.length - 1]
        + ". */\npublic class "
        + parts[parts.length - 1]
        + " {\n}\n";
  }

  /**
   * jdtls's address of a JDK type: the JDK's folder in its query, each slash after a backslash, as
   * jdtls writes it.
   */
  private String uri(String qualified) {
    int dot = qualified.lastIndexOf('.');
    return "jdt://contents/java.base/"
        + qualified.substring(0, dot)
        + "/"
        + qualified.substring(dot + 1)
        + ".java?=app/"
        + jdk.toString().replace("/", "%5C/")
        + "%5C/lib%5C/jrt-fs.jar%60java.base";
  }

  /** A port whose Java server knows the JDK's types, as {@code LspClients} answers them. */
  final class Port implements LanguagePort {
    final List<String> log = Collections.synchronizedList(new ArrayList<>());

    @Override
    public Optional<String> language(Path file) {
      return file.toString().endsWith(".java") ? Optional.of("java") : Optional.empty();
    }

    @Override
    public void open(Path r, Path file, String text, long seq) {}

    @Override
    public void change(Path r, Path file, Rope text, long seq) {}

    @Override
    public void save(Path file, long seq) {}

    @Override
    public void close(Path file, long seq) {}

    @Override
    public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public Optional<String> hover(Path file, Lsp.Pos at) {
      return Optional.empty();
    }

    @Override
    public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
      log.add("definition " + file.getFileName());
      return List.of();
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public Optional<Path> typeSource(Path r, String qualified) throws IOException {
      log.add("type " + qualified);
      var path = qualified.replace('.', '/');
      var module = qualified.startsWith("java.sql") ? "java.sql" : "java.base";
      return Optional.of(store.keep("java", uri(qualified), source(module + "/" + path)));
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private Headless<Pad.Model, Pad.Msg> pad(Port port, Theme theme, Size size, TextMeasurer text) {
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
            Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
            size,
            text,
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle()
        .send(new Code.Event(new Lsp.Status("java", "jdtls ready")))
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> pad(Port port) {
    return pad(port, Theme.light(), Size.of(1200, 800), TextMeasurer.monospace());
  }

  private static Path sources(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().code().servers().jdk().found().orElseThrow().zip();
  }

  @Example
  void theJdkTheServerNamesShowsUnderExternalLibraries() {
    var port = new Port();
    var app = pad(port);
    assertThat(port.log).contains("type java.lang.Object");
    var found = app.state().code().servers().jdk().found().orElseThrow();
    assertThat(found.home()).isEqualTo(jdk);
    assertThat(found.label()).isEqualTo("JDK 25.0.4");
    assertThat(app.dump()).contains("External Libraries").doesNotContain("JDK 25.0.4");

    app.press("External Libraries").settle();
    assertThat(app.dump()).contains("JDK 25.0.4").doesNotContain("java.base");
    app.press("JDK 25.0.4").settle();
    assertThat(app.dump()).contains("java.base").contains("java.sql");
    app.press("java.base").settle().press("java").settle().press("lang").settle();
    assertThat(app.dump()).contains("Object.java").contains("String.java");
  }

  @Example
  void theJdkShowsUnderTheJavaProjectNotUnderAWorkingProjectInAnotherLanguage() throws IOException {
    Files.writeString(root.resolve("pom.xml"), "<project><artifactId>app</artifactId></project>\n");
    var go = Files.createTempDirectory("external-go").toRealPath();
    try {
      Files.writeString(go.resolve("main.go"), "package main\n\nfunc main() {}\n");
      var app = pad(new Port());
      app.send(new Projects.Open(go)).settle();
      assertThat(app.state().root()).isEqualTo(go);
      assertThat(PadView.javaProject(app.state())).isEqualTo(root);
      if (!app.state().expanded().contains(root)) {
        app.send(new Pad.Toggle(root)).settle();
      }
      app.press("External Libraries").settle();
      var dump = app.dump();
      assertThat(dump).contains("JDK 25.0.4");
      assertThat(dump.indexOf("JDK 25.0.4"))
          .isGreaterThan(dump.indexOf("Other Projects".toUpperCase()));
    } finally {
      try (var walk = Files.walk(go)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Example
  void aFileOfTheJdkOpensAsItsTypesReadOnlySource() {
    var port = new Port();
    var app = pad(port);
    app.press("External Libraries")
        .settle()
        .press("JDK 25.0.4")
        .settle()
        .press("java.base")
        .settle()
        .press("java")
        .settle()
        .press("lang")
        .settle();
    app.press("String.java").settle();
    assertThat(port.log).contains("type java.lang.String");
    var d = app.state().doc().orElseThrow();
    assertThat(d.readOnly()).isTrue();
    assertThat(d.text().toString()).contains("The JDK's own String");
    assertThat(d.path().orElseThrow().getFileSystem()).isEqualTo(FileSystems.getDefault());
    assertThat(Library.holds(d.path().orElseThrow())).isTrue();
  }

  @Example
  void aCommandClickOnAnImportedPackageShowsItsFolderInTheJdk() {
    var port = new Port();
    var app = pad(port);
    app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true)).settle();
    int at = MAIN.indexOf("util") + 1;
    app.send(new Code.CommandClicked(at, new Anchor(0, 0, 0, 0))).settle();
    var util = sources(app).resolve("java.base").resolve("java").resolve("util");
    assertThat(app.state().expanded())
        .contains(util, sources(app), sources(app).resolve("java.base"));
    assertThat(app.state().projects().picked().reveal().map(Picked.Reveal::path)).contains(util);
    assertThat(app.dump()).contains("List.java");
    assertThat(port.log).doesNotContain("definition Main.java");
  }

  @Example
  void aCommandClickOnTheFilesOwnPackageShowsItsFolderInTheProject() {
    var app = pad(new Port());
    app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true)).settle();
    app.send(new Code.CommandClicked(MAIN.indexOf("app;") + 1, new Anchor(0, 0, 0, 0))).settle();
    assertThat(app.state().projects().picked().reveal().map(Picked.Reveal::path))
        .contains(root.resolve("src/main/java/app"));
  }

  @Example
  void holdingTheCommandKeyOverAnImportUnderlinesTheWholePathAtOnce() {
    var port = new Port();
    var app = pad(port);
    app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true)).settle();
    int at = MAIN.indexOf("util") + 1;
    app.send(new Code.LinkOver(at, new Anchor(0, 0, 0, 0))).settle();
    var shown = app.state().code().links().shown();
    assertThat(shown).isPresent();
    assertThat(MAIN.substring(shown.get().range().start(), shown.get().range().end()))
        .isEqualTo("java.util.List");
    assertThat(app.state().code().links().asking()).isEmpty();
  }

  @Example
  void aCommandClickOnAnImportedTypeStillAsksForItsDefinition() {
    var port = new Port();
    var app = pad(port);
    app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true)).settle();
    app.send(new Code.CommandClicked(MAIN.indexOf("List;") + 1, new Anchor(0, 0, 0, 0))).settle();
    assertThat(port.log).contains("definition Main.java");
  }

  @Example
  void drawsThePanelWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = pad(new Port(), theme, Size.of(1280, 800), text);
        app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true)).settle();
        app.send(new Code.CommandClicked(MAIN.indexOf("util") + 1, new Anchor(0, 0, 0, 0)))
            .settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("external-libraries" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }
}
