package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.SkiaText;

/**
 * What the folder panel costs a frame on a real project: the folder given (the repository by
 * default) opened down to {@code lotus-pad/src/main/java/lotus/pad} and its test folder, then
 * frames in which every row is built again (the indent changes) and frames in which none is (the
 * tabs' git colours switch), and {@code PadView.rows} alone. Not a test.
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.TreeBench .
 * </pre>
 */
final class TreeBench {

  private TreeBench() {}

  private static Pad.Env env() {
    return new Pad.Env(
        () -> {},
        Optional::empty,
        p -> {},
        AgentPort.NONE,
        p -> {},
        Pad.Watcher.NONE,
        Pad.Shell.NONE,
        List::of,
        LanguagePort.NONE,
        SessionStore.NONE);
  }

  public static void main(String[] args) throws Exception {
    var root = Path.of(args.length > 0 ? args[0] : ".").toRealPath();
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app =
          Headless.start(
                  Lotuspad.program(root, theme, Optional.empty(), env(), PadView.Chrome.PLAIN),
                  Size.of(1280, 800),
                  text,
                  Platform.MAC,
                  true)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      var pad = root.resolve("lotus-pad");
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
