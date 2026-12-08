package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.kit.Theme;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * A diff line longer than the review is wide keeps its text: its code is cut at the edge, never
 * squeezed to nothing.
 */
class ReviewLongLineTest {

  @Example
  void aLongLineKeepsItsCodeInTheReview() throws Exception {
    var root = Files.createTempDirectory("long").toRealPath();
    var git = GitCli.onPath();
    Assume.that(git.available());
    var line =
        "- [0059 Incremental frames](docs/adr/0059.md): "
            + "the same node instance is the same layout; ".repeat(8);
    Files.writeString(root.resolve("NOTES.md"), "# Notes\n");
    for (var c :
        List.of(
            List.of("git", "init", "-q"),
            List.of("git", "add", "-A"),
            List.of("git", "-c", "user.name=a", "-c", "user.email=a@b", "commit", "-qm", "x"))) {
      Assume.that(new ProcessBuilder(c).directory(root.toFile()).start().waitFor() == 0);
    }
    Files.writeString(root.resolve("NOTES.md"), "# Notes\n" + line + "\n");
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new AgentPanelTest.Quiet(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 860),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.send(new GitPanel.ReviewAt("NOTES.md", false)).settle().idle().settle();
    var dump = app.dump();
    assertThat(dump).contains("[0059 Incremental frames](docs/adr/0059.md)");
    assertThat(dump)
        .doesNotContainPattern(
            Pattern.compile("row \\[[\\d.]+,[\\d.]+ 0x[\\d.]+\\] width=0 grow=1"));
    assertThat(dump)
        .doesNotContainPattern(
            Pattern.compile("row \\[[\\d.]+,[\\d.]+ 0x[\\d.]+\\] grow=1 giveUp=1"));
  }
}
