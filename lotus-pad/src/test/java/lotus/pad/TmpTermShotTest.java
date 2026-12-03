package lotus.pad;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Look;
import lotus.process.ProcessEvent;
import net.jqwik.api.Example;

class TmpTermShotTest {
    @Example
    void shots() throws Exception {
        Files.createDirectories(Path.of("/tmp/terminal-shots"));
        for (boolean dark : new boolean[] {false, true}) {
            var theme = Look.modern(dark).theme();
            var root = Files.createTempDirectory("shot");
            var port = new TerminalsTest.Recorded();
            var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                    Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, lotus.git.GitPort.NONE, port);
            try (var text = lotus.render.SkiaText.of(theme.fonts().sans())) {
                var app = Headless.start(Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.MAC),
                        Size.of(1100, 700), text, Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
                app.key("ctrl-backquote").settle();
                int id = app.state().terminals().shown().orElseThrow().id();
                var pid = Terminals.Tab.pid(id);
                var out = "\u001b[1;32m~/lotus-ui\u001b[0m on \u001b[35m main\u001b[0m $ ls --color\r\n"
                        + "\u001b[1;34mdocs\u001b[0m  \u001b[1;34mlotus-core\u001b[0m  pom.xml  README.md  tiếng Việt  日本語\r\n"
                        + "┌──────┬──────┐\r\n│ box  │ ok   │\r\n└──────┴──────┘\r\n"
                        + "\u001b[44;37m main \u001b[34;42m\uE0B0\u001b[30m ~/lotus \u001b[32;49m\uE0B0\u001b[0m $ ";
                port.emit(pid, new ProcessEvent.Output(pid, out.getBytes(StandardCharsets.UTF_8)));
                app.settle();
                var t = theme;
                var png = lotus.render.Snapshot.png(app.overlay(), text, new lotus.render.RenderOptions(t.background(), t.foreground(), t.ring(), 2));
                Files.write(Path.of("/tmp/terminal-shots/pad-" + (dark ? "dark" : "light") + ".png"), png);
            }
        }
    }
}
