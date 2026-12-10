package lotus.parity;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.PadParity;
import lotus.process.Processes;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ExploreTest {

  @Inject Instance<Program<Studio, Message>> programs;

  @Test
  void explore() throws Exception {
    var out = Files.createDirectories(Path.of("target/explore"));
    var root = Files.createTempDirectory("parity").toRealPath();
    Files.createDirectories(root.resolve("src/demo"));
    Files.writeString(root.resolve("src/demo/App.java"), "class App {\n  void run() {}\n}\n");
    Files.writeString(root.resolve("README.md"), "# Demo\n");
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans());
        var processes = Processes.local()) {
      var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
      var pad =
          Headless.start(
                  PadParity.program(root, false, processes), Size.of(1200, 800), text, Platform.MAC, true)
              .send(PadParity.showEditor())
              .settle()
              .send(PadParity.toggle(root.resolve("src")))
              .send(PadParity.open(root.resolve("src/demo/App.java")))
              .settle();
      Files.write(out.resolve("pad.png"), Snapshot.png(pad.overlay(), text, options));
      Files.writeString(out.resolve("pad.txt"), pad.dump());
      var studio =
          Headless.start(programs.get(), Size.of(1200, 800), text, Platform.MAC, true).settle();
      studio.send(new FilesMessage.Open(root)).settle();
      studio.send(new FilesMessage.Toggle(root.resolve("src"))).settle();
      studio.send(new EditorMessage.Open(root.resolve("src/demo/App.java"))).settle();
      Files.write(out.resolve("studio.png"), Snapshot.png(studio.overlay(), text, options));
      Files.writeString(out.resolve("studio.txt"), studio.dump());
    }
  }
}
