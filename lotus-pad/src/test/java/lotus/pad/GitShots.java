package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.git.GitCli;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the git page on a scratch repository: the changes as a tree, and the history. {@code
 * main(dir)}.
 */
final class GitShots {

  private GitShots() {}

  public static void main(String[] args) throws IOException, InterruptedException {
    var out = Path.of(args.length > 0 ? args[0] : "target/git-shots");
    Files.createDirectories(out);
    var home = Files.createTempDirectory("git-shots-home");
    var root = Files.createTempDirectory("git-shots");
    var env = new HashMap<String, String>();
    env.put("GIT_CONFIG_GLOBAL", home.resolve("none").toString());
    env.put("GIT_CONFIG_NOSYSTEM", "1");
    env.put("HOME", home.toString());
    env.put("GIT_AUTHOR_NAME", "Ada Lovelace");
    env.put("GIT_AUTHOR_EMAIL", "ada@example.com");
    env.put("GIT_COMMITTER_NAME", "Ada Lovelace");
    env.put("GIT_COMMITTER_EMAIL", "ada@example.com");
    env.put("GIT_CONFIG_COUNT", "2");
    env.put("GIT_CONFIG_KEY_0", "init.defaultBranch");
    env.put("GIT_CONFIG_VALUE_0", "main");
    env.put("GIT_CONFIG_KEY_1", "commit.gpgsign");
    env.put("GIT_CONFIG_VALUE_1", "false");
    var engine = GitCli.onPath().withEnvironment(env);
    git(engine, env, root, "init", "-q");
    write(root, "README.md", "# Shop\n");
    write(root, "src/main/java/shop/Cart.java", "class Cart {}\n");
    write(root, "src/main/java/shop/Order.java", "class Order {}\n");
    write(root, "src/test/java/shop/CartTest.java", "class CartTest {}\n");
    write(root, "docs/guide.md", "Guide\n");
    git(engine, env, root, "add", "-A");
    git(engine, env, root, "commit", "-q", "-m", "First cut of the shop");
    write(root, "docs/guide.md", "Guide, longer\n");
    git(engine, env, root, "commit", "-qam", "Explain checkout in the guide");
    write(root, "src/main/java/shop/Cart.java", "class Cart { int total; }\n");
    write(root, "src/main/java/shop/Order.java", "class Order { Cart cart; }\n");
    write(root, "src/main/java/shop/Payment.java", "class Payment {}\n");
    write(root, "src/test/java/shop/CartTest.java", "class CartTest { void total() {} }\n");
    write(root, "README.md", "# Shop\n\nA small shop.\n");
    git(engine, env, root, "add", "src/main/java/shop/Order.java", "README.md");
    git(engine, env, root, "remote", "add", "origin", home.resolve("remote.git").toString());
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var padEnv =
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
                engine);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), padEnv, PadView.Chrome.PLAIN),
                    Size.of(1200, 760),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new StatusBar.Page(Workspace.Page.GIT)).settle();
        app.send(new GitPanel.SetListing(GitPanel.Listing.TREE)).settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("git-tree" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new GitPanel.SetGrouping(GitPanel.Grouping.NONE)).settle();
        Files.write(
            out.resolve("git-none" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new GitPanel.ShowOptions(new Anchor(330, 50, 1200, 760))).settle();
        Files.write(
            out.resolve("git-menu" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new Menus.CloseMenu()).settle();
        app.send(new GitPanel.ShowTab(GitPanel.Tab.HISTORY)).settle();
        var log = app.state().projects().panel().log().orElseThrow();
        app.send(new GitPanel.Expand(log.getLast().oid())).settle();
        Files.write(
            out.resolve("git-history" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.send(new StatusBar.Page(Workspace.Page.FILES)).settle();
        Files.write(
            out.resolve("files" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new StatusBar.Page(Workspace.Page.FILES)).settle();
        Files.write(
            out.resolve("closed" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        System.out.println("wrote " + out);
      }
    }
  }

  private static void write(Path root, String file, String text) throws IOException {
    Files.createDirectories(
        root.resolve(file).getParent() == null ? root : root.resolve(file).getParent());
    Files.writeString(root.resolve(file), text);
  }

  private static void git(GitCli engine, Map<String, String> env, Path root, String... args)
      throws IOException, InterruptedException {
    var command = new ArrayList<String>();
    command.add(engine.program().toString());
    command.addAll(List.of(args));
    var b = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
    b.environment().putAll(env);
    var p = b.start();
    p.getInputStream().readAllBytes();
    p.waitFor(30, TimeUnit.SECONDS);
  }
}
