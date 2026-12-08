package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.files.Libraries;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import lotus.render.SkiaText;

/**
 * What the folder panel costs a frame on a real project: the folder given (the repository by
 * default) opened down to {@code lotus-pad/src/main/java/lotus/pad} and its test folder, then
 * frames in which every row is built again (the indent changes) and frames in which none is (the
 * tabs' git colours switch), and {@code PadView.rows} alone. With {@code --crates N}, a made-up
 * Rust project whose {@code Cargo.lock} pins {@code N} crates, its External Libraries and {@code
 * Cargo.lock} group open. With {@code --jars N}, a made-up Maven project whose Java server gives
 * {@code N} jars of a made-up repository, its External Libraries and {@code Maven} group open. Not
 * a test.
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.TreeBench .
 * java ... lotus.pad.TreeBench --crates 3000
 * java ... lotus.pad.TreeBench --jars 300
 * </pre>
 */
final class TreeBench {

  private TreeBench() {}

  private static Pad.Env env() {
    return env(LanguagePort.NONE);
  }

  private static Pad.Env env(LanguagePort port) {
    return new Pad.Env(
        () -> {},
        Optional::empty,
        p -> {},
        AgentPort.NONE,
        p -> {},
        Pad.Watcher.NONE,
        Pad.Shell.NONE,
        List::of,
        port,
        SessionStore.NONE);
  }

  /** A Rust project in a new folder whose lockfile pins {@code n} registry crates. */
  private static Path crates(int n) throws IOException {
    var root = Files.createTempDirectory("treebench").toRealPath();
    var lock = new StringBuilder("version = 3\n");
    for (int i = 0; i < n; i++) {
      lock.append("\n[[package]]\nname = \"crate")
          .append(i)
          .append("\"\nversion = \"1.0.")
          .append(i)
          .append("\"\nsource = \"registry+https://github.com/rust-lang/crates.io-index\"\n");
    }
    Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"app\"\n");
    Files.writeString(root.resolve("Cargo.lock"), lock);
    return root;
  }

  /**
   * A Maven project in a new folder whose Java server gives {@code n} jars of a repository made
   * beside it, which {@code maven.repo.local} names.
   */
  private static Path jars(int n, List<String> classpath) throws IOException {
    var root = Files.createTempDirectory("treebench-jars").toRealPath();
    var m2 = Files.createDirectories(root.resolveSibling(root.getFileName() + "-m2"));
    System.setProperty("maven.repo.local", m2.toString());
    Files.writeString(root.resolve("pom.xml"), "<project/>\n");
    for (int i = 0; i < n; i++) {
      var dir = Files.createDirectories(m2.resolve("org/bench/lib" + i + "/1." + i));
      var jar = Files.createFile(dir.resolve("lib" + i + "-1." + i + ".jar"));
      classpath.add(jar.toString());
    }
    classpath.add(root.resolve("target/classes").toString());
    return root;
  }

  /** A server that answers only the class path. */
  private record ClassPathPort(List<String> classpath) implements LanguagePort {
    @Override
    public Optional<String> language(Path file) {
      return Optional.empty();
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
      return classpath;
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  public static void main(String[] args) throws Exception {
    boolean crates = args.length > 1 && args[0].equals("--crates");
    boolean jars = args.length > 1 && args[0].equals("--jars");
    boolean libraries = crates || jars;
    var classpath = new ArrayList<String>();
    var root =
        crates
            ? crates(Integer.parseInt(args[1]))
            : jars
                ? jars(Integer.parseInt(args[1]), classpath)
                : Path.of(args.length > 0 ? args[0] : ".").toRealPath();
    LanguagePort port = jars ? new ClassPathPort(List.copyOf(classpath)) : LanguagePort.NONE;
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app =
          Headless.start(
                  Lotuspad.program(root, theme, Optional.empty(), env(port), PadView.Chrome.PLAIN),
                  Size.of(1280, 800),
                  text,
                  Platform.MAC,
                  true)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      var pad = root.resolve("lotus-pad");
      if (libraries) {
        app.send(new Tree.ToggleShelf(new Tree.Heading(root).id()))
            .send(
                new Tree.ToggleShelf(
                    new Tree.Group(root, jars ? Libraries.MAVEN : Libraries.CARGO_LOCKED).id()))
            .settle();
      }
      for (var f :
          List.of(
              "",
              "src",
              "src/main",
              "src/main/java",
              "src/main/java/lotus",
              "src/main/java/lotus/pad",
              "src/test",
              "src/test/java",
              "src/test/java/lotus",
              "src/test/java/lotus/pad")) {
        if (libraries) {
          break;
        }
        app.send(new Pad.Toggle(f.isEmpty() ? pad : pad.resolve(f))).settle();
      }
      int rows = PadView.rows(app.state()).size();
      for (int round = 0; round < 3; round++) {
        long t0 = System.nanoTime();
        for (int i = 0; i < 50; i++) {
          app.send(new Settings.Set("project_panel.indent_size", i % 2 == 0 ? "20" : "21")).frame();
        }
        long rebuilt = (System.nanoTime() - t0) / 50;
        t0 = System.nanoTime();
        for (int i = 0; i < 50; i++) {
          app.send(new Settings.Set("tabs.git_status", i % 2 == 0 ? "true" : "false")).frame();
        }
        long kept = (System.nanoTime() - t0) / 50;
        var m = app.state();
        t0 = System.nanoTime();
        for (int i = 0; i < 1_000; i++) {
          PadView.rows(m);
        }
        long walk = (System.nanoTime() - t0) / 1_000;
        System.out.printf(
            Locale.ROOT,
            "rows=%d  frame, every row rebuilt: %.2f ms  frame, rows kept: %.2f ms  rows(): %.1f us%n",
            rows,
            rebuilt / 1e6,
            kept / 1e6,
            walk / 1e3);
      }
    }
  }
}
