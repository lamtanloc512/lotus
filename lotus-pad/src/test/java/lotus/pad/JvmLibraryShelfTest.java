package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lotus.api.Access;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Role;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Icons;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.files.Disk;
import lotus.pad.files.Libraries;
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
 * A Maven project's jars under External Libraries, headless (ADR 0100): the class path comes from
 * the Java server through the port, a jar's row opens its sources jar (else the jar) as a folder,
 * and its files open read-only.
 */
class JvmLibraryShelfTest {

  private Path root;
  private Path m2;
  private Path home;
  private LibraryStore store;
  private String before;

  @BeforeTry
  void project() throws IOException {
    root = Files.createTempDirectory("jvm-root").toRealPath();
    m2 = Files.createTempDirectory("jvm-m2").toRealPath();
    home = Files.createTempDirectory("jvm-home").toRealPath();
    store = new LibraryStore(home);
    Files.writeString(root.resolve("pom.xml"), "<project><artifactId>app</artifactId></project>\n");
    var app = Files.createDirectories(root.resolve("src/main/java/app"));
    Files.writeString(app.resolve("Main.java"), "package app;\nclass Main {}\n");
    jar(gson("gson-2.15.0.jar"), Map.of("com/google/gson/Gson.class", "Êþº¾"));
    jar(
        gson("gson-2.15.0-sources.jar"),
        Map.of(
            "com/google/gson/Gson.java",
            "package com.google.gson;\npublic final class Gson {}\n",
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\n"));
    jar(
        m2.resolve("org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar"),
        Map.of("org/slf4j/Logger.class", "Êþº¾", "org/slf4j/NOTES.txt", "notes\n"));
    before = System.getProperty("maven.repo.local");
    System.setProperty("maven.repo.local", m2.toString());
  }

  @AfterTry
  void clean() throws IOException {
    if (before == null) {
      System.clearProperty("maven.repo.local");
    } else {
      System.setProperty("maven.repo.local", before);
    }
    for (var dir : List.of(root, m2, home)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Path gson(String file) {
    return m2.resolve("com/google/code/gson/gson/2.15.0").resolve(file);
  }

  private static void jar(Path jar, Map<String, String> entries) throws IOException {
    Files.createDirectories(jar.getParent());
    try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
      for (var e : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue().getBytes(StandardCharsets.ISO_8859_1));
        zip.closeEntry();
      }
    }
  }

  /** The class path jdtls gives: module folders, the jars, and one jar not fetched yet. */
  private List<String> served() {
    return List.of(
        root.resolve("target/test-classes").toString(),
        root.resolve("target/classes").toString(),
        root.resolveSibling("sibling/target/classes").toString(),
        gson("gson-2.15.0.jar").toString(),
        m2.resolve("org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar").toString(),
        m2.resolve("junit/junit/4.13.2/junit-4.13.2.jar").toString());
  }

  /** A port whose Java server gives the class path and knows Gson's type. */
  final class Port implements LanguagePort {
    final List<String> log = Collections.synchronizedList(new ArrayList<>());

    @Override
    public Optional<String> language(Path file) {
      return file.getFileSystem() == FileSystems.getDefault() && file.toString().endsWith(".java")
          ? Optional.of("java")
          : Optional.empty();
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
      return List.of();
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public List<String> classpath(Path folder) {
      log.add("classpath " + folder.getFileName());
      return folder.equals(root) ? served() : List.of();
    }

    @Override
    public Optional<Path> typeSource(Path r, String qualified) throws IOException {
      log.add("type " + qualified);
      return qualified.equals("com.google.gson.Gson")
          ? Optional.of(
              store.keep(
                  "java",
                  "jdt://contents/gson-2.15.0.jar/com.google.gson/Gson.class",
                  "package com.google.gson;\n/** Gson as the server gives it. */\n"
                      + "public final class Gson {}\n"))
          : Optional.empty();
    }

    @Override
    public Path keepEntry(Path entry) throws IOException {
      log.add("keep " + entry);
      return store.keep("jar", entry.toUri().toString(), Files.readAllBytes(entry));
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private Headless<Pad.Model, Pad.Msg> pad(Port port, Theme theme, TextMeasurer text) {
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
            Size.of(1200, 800),
            text,
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle()
        .send(new Code.Event(new Lsp.Status("java", "jdtls ready")))
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> pad(Port port) {
    return pad(port, Theme.light(), TextMeasurer.monospace());
  }

  private static Libraries.Lib lib(Headless<Pad.Model, Pad.Msg> app, String name) {
    return app.state().projects().tree().libraries().values().stream()
        .flatMap(List::stream)
        .filter(l -> l.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  @Example
  void theServersJarsShowAsMavenLibrariesAndItsFoldersDoNot() {
    var port = new Port();
    var app = pad(port);
    assertThat(port.log).contains("classpath " + root.getFileName());
    assertThat(app.state().projects().tree().libraries().keySet()).containsExactly(root);
    assertThat(app.state().projects().tree().libraries().get(root))
        .extracting(Libraries.Lib::name)
        .containsExactly("com.google.code.gson:gson", "junit:junit", "org.slf4j:slf4j-api");
    app.press("External Libraries").settle().press("Maven").settle();
    assertThat(app.dump())
        .contains("com.google.code.gson:gson", "2.15.0", "org.slf4j:slf4j-api", "junit:junit")
        .doesNotContain("test-classes");
    var junit = lib(app, "junit:junit");
    assertThat(junit.installed()).isFalse();
    assertThat(junit.hint()).isEqualTo("mvn dependency:resolve");
    assertThat(app.dump()).contains("ndency:resolve\"");
    var slf4j = lib(app, "org.slf4j:slf4j-api");
    assertThat(slf4j.installed()).isTrue();
    assertThat(slf4j.hint()).isEqualTo("mvn dependency:sources");
    assertThat(lib(app, "com.google.code.gson:gson").path())
        .isEqualTo(gson("gson-2.15.0-sources.jar"));
  }

  @Example
  void aJarOpensAsAFolderOnlyWhenItsRowIsOpenedAndItsTypesOpenThroughTheServer() {
    var port = new Port();
    var app = pad(port);
    app.press("External Libraries").settle().press("Maven").settle();
    var sources = gson("gson-2.15.0-sources.jar");
    assertThat(app.state().listings()).doesNotContainKey(sources);
    app.press("com.google.code.gson:gson").settle();
    assertThat(app.state().listings()).containsKey(sources);
    app.press("com").settle().press("google").settle().press("gson").settle();
    assertThat(app.dump()).contains("Gson.java");
    app.press("Gson.java").settle();
    assertThat(port.log).contains("type com.google.gson.Gson");
    var d = app.state().doc().orElseThrow();
    assertThat(d.text().toString()).contains("Gson as the server gives it");
    assertThat(Library.holds(d.path().orElseThrow())).isTrue();
    assertThat(Pad.readOnly(app.state())).isTrue();
  }

  @Example
  void aFileThatHoldsNoTypeOrThatTheServerDoesNotKnowOpensAsAReadOnlyCopy() {
    var port = new Port();
    var app = pad(port);
    app.press("External Libraries").settle().press("Maven").settle();
    app.press("com.google.code.gson:gson").settle().press("META-INF").settle();
    app.press("MANIFEST.MF").settle();
    var d = app.state().doc().orElseThrow();
    assertThat(d.text().toString()).contains("Manifest-Version");
    var copy = d.path().orElseThrow();
    assertThat(copy.getFileSystem()).isEqualTo(FileSystems.getDefault());
    assertThat(Library.holds(copy)).isTrue();
    assertThat(Library.label(copy)).isEqualTo("MANIFEST.MF \u2014 gson-2.15.0-sources.jar");
    assertThat(Pad.readOnly(app.state())).isTrue();
    app.press("MANIFEST.MF").settle();
    assertThat(app.state().docs()).hasSize(1);

    app.press("org.slf4j:slf4j-api").settle().press("org").settle().press("slf4j").settle();
    app.press("Logger.class").settle();
    assertThat(port.log).contains("type org.slf4j.Logger");
    var logger = app.state().tab().flatMap(Pad.Tab::path).orElseThrow();
    assertThat(logger.getFileName().toString()).isEqualTo("Logger.class");
    assertThat(Library.holds(logger)).isTrue();
    assertThat(Pad.readOnly(app.state())).isTrue();
  }

  @Example
  void aChangeToTheBuildFileReadsTheClassPathAgain() throws IOException {
    var port = new Port();
    var app = pad(port);
    port.log.clear();
    app.send(new Pad.Listed(root, Result.ok(Disk.list(root)), Tree.Peek.NONE)).settle();
    assertThat(port.log).contains("classpath " + root.getFileName());
  }

  /** A row of the folder panel as laid out: its level, its chevron's middle, its hairlines'. */
  private record Drawn(String label, int level, OptionalDouble chevron, List<Float> lines) {}

  private static List<Drawn> drawn(LayoutBox<Pad.Msg> b, List<Drawn> out) {
    if (b.content() instanceof Node.Box<Pad.Msg> box
        && box.style().access().flatMap(Access::role).orElse(null) == Role.TREE_ITEM
        && box.style().access().get().level().isPresent()) {
      var lead = b.children().getFirst();
      var lines = new ArrayList<Float>();
      for (var level : lead.children().getFirst().children()) {
        var line = level.children().getFirst().bounds();
        lines.add(line.x() + line.width() / 2);
      }
      var chevron = chevron(lead);
      out.add(new Drawn(label(b), box.style().access().get().level().getAsInt(), chevron, lines));
      return out;
    }
    b.children().forEach(c -> drawn(c, out));
    return out;
  }

  private static OptionalDouble chevron(LayoutBox<Pad.Msg> b) {
    if (b.content() instanceof Node.Graphic<Pad.Msg> g
        && (g.icon() == Icons.CHEVRON_DOWN || g.icon() == Icons.CHEVRON_RIGHT)) {
      return OptionalDouble.of(b.bounds().x() + b.bounds().width() / 2);
    }
    return b.children().stream()
        .map(JvmLibraryShelfTest::chevron)
        .filter(OptionalDouble::isPresent)
        .findFirst()
        .orElse(OptionalDouble.empty());
  }

  private static String label(LayoutBox<Pad.Msg> b) {
    if (b.content() instanceof Node.Text<Pad.Msg> t) {
      return t.content();
    }
    return b.children().stream()
        .map(c -> label(c))
        .filter(l -> !l.isEmpty())
        .findFirst()
        .orElse("");
  }

  @Example
  void theGuidesUnderAJarsFoldersRunFromTheirParentsChevronAsUnderAnyFolder() {
    var app = pad(new Port());
    app.press("src").settle().press("main").settle().press("java").settle();
    app.press("External Libraries").settle().press("Maven").settle();
    app.press("com.google.code.gson:gson")
        .settle()
        .press("com")
        .settle()
        .press("META-INF")
        .settle();
    app.press("org.slf4j:slf4j-api").settle().press("org").settle();
    var rows = drawn(app.measured().root(), new ArrayList<>());
    assertThat(rows)
        .extracting(Drawn::label)
        .contains("src", "java", "Maven", "META-INF", "google", "org", "slf4j");
    var levels = new HashMap<Integer, Float>();
    for (var r : rows) {
      for (int level = 0; level < r.lines().size(); level++) {
        var x = levels.putIfAbsent(level, r.lines().get(level));
        assertThat(r.lines().get(level))
            .as("%s, level %d", r.label(), level)
            .isEqualTo(x == null ? r.lines().get(level) : x);
      }
    }
    int pairs = 0;
    for (int i = 0; i + 1 < rows.size(); i++) {
      var parent = rows.get(i);
      var child = rows.get(i + 1);
      if (child.level() == parent.level() + 1 && parent.chevron().isPresent()) {
        assertThat((double) child.lines().getLast())
            .as(
                "the hairline of %s covers the middle of %s's chevron",
                child.label(), parent.label())
            .isCloseTo(parent.chevron().getAsDouble(), within(0.5));
        pairs++;
      }
    }
    assertThat(pairs).isGreaterThanOrEqualTo(10);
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
        var app = pad(new Port(), theme, text);
        app.press("External Libraries")
            .settle()
            .press("Maven")
            .settle()
            .press("com.google.code.gson:gson")
            .settle()
            .press("com")
            .settle()
            .press("META-INF")
            .settle()
            .press("org.slf4j:slf4j-api")
            .settle()
            .press("org")
            .settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("library-shelf-maven" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }
}
