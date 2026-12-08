package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.git.Git;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the title bar's project and branch pickers in Lotus Light and Lotus Dark: closed,
 * each picker open, and a narrow window. {@code main(dir)}.
 */
final class TitleShots {

  private TitleShots() {}

  private static final String OID = "1111111111111111111111111111111111111111";

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/title-shots");
    Files.createDirectories(out);
    var home = Files.createTempDirectory("title-shots").toRealPath();
    var root = Files.createDirectories(home.resolve("lotus-ui"));
    var other = Files.createDirectories(home.resolve("auvyx-site"));
    var tree = Files.createDirectories(home.resolve("lotus-ui-wip"));
    Files.writeString(root.resolve("README.md"), "# lotus-ui\n");
    var git = new ScriptedGit(root);
    git.status = new Git.Status(new Git.Head(OID, "feat/title-pickers", "", 0, 0), List.of());
    git.branchList =
        List.of(
            branch("feat/title-pickers", true, 2),
            branch("main", false, 0),
            branch("fix/table-code-wrap", false, 0),
            branch("wip", false, 0));
    git.worktreeList =
        List.of(
            new Git.Worktree(root, OID, "feat/title-pickers", false, false),
            new Git.Worktree(tree, OID, "wip", false, false));
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "-light";
      try (var text = SkiaText.of(theme.fonts().sans())) {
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
                LanguagePort.NONE,
                SessionStore.NONE,
                git);
        var app =
            Headless.start(
                    Lotuspad.program(
                        root,
                        theme,
                        Optional.empty(),
                        env,
                        PadView.Chrome.MAC,
                        Prefs.DEFAULT.projects(List.of(root, other))),
                    Size.of(1200, 520),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("title" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.press("lotus-ui").settle();
        Files.write(
            out.resolve("title-projects" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.key("escape").settle().press("feat/title-pickers").settle();
        Files.write(
            out.resolve("title-branches" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.type("fi").settle();
        Files.write(
            out.resolve("title-branches-typed" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.key("escape").settle().send(new Harness.ShowView(Harness.View.AGENT)).settle();
        Files.write(
            out.resolve("title-agent" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.send(new Pad.Open(root.resolve("README.md"), true)).settle();
        app.resize(Size.of(560, 520)).settle();
        Files.write(
            out.resolve("title-narrow" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }

  private static Git.Branch branch(String name, boolean current, int ahead) {
    return new Git.Branch(
        "refs/heads/" + name,
        OID,
        current,
        ahead > 0 ? "refs/remotes/origin/" + name : "",
        ahead,
        0,
        false);
  }
}
