package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.PluginStore;
import lotus.agent.Plugins;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentSetup;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the right-hand panel's Customize section to look at: plugins with their switches, MCP
 * servers with how they connected, and the skills, commands and subagents with whose each is.
 * {@code main(dir)} writes them as PNG.
 */
final class CustomizeShots {

  private CustomizeShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/customize-shots");
    Files.createDirectories(out);
    var dir = Files.createTempDirectory("customize-shots").toRealPath();
    var settings = Files.createDirectories(dir.resolve("home/.lotuspad"));
    var root = Files.createDirectories(dir.resolve("lotus-ui"));
    var store =
        new PluginStore(
            settings.resolve("plugins"),
            (u, r, s, i) -> {
              throw new IOException("no git");
            },
            dir.resolve("home"));
    plugin(
        dir.resolve("code-review"),
        "code-review",
        "1.2.0",
        "Reviews a change before it is pushed",
        List.of("review", "security"),
        List.of("review-pr"),
        Map.of("github", "npx"));
    plugin(
        dir.resolve("db-tools"),
        "db-tools",
        "0.4.1",
        "Query and migrate the database",
        List.of("migrate"),
        List.of(),
        Map.of("postgres", "uvx"));
    store.installFolder(dir.resolve("code-review"));
    store.installFolder(dir.resolve("db-tools"));
    store.enable("db-tools", false);
    write(
        settings.resolve("skills/release-notes/SKILL.md"),
        "---\ndescription: Write the release notes\n---\nx\n");
    write(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"docs\": {\"type\": \"http\", \"url\":"
            + " \"https://docs.example/mcp\"}}}");
    write(
        root.resolve(".claude/skills/paradigm-choice/SKILL.md"),
        "---\ndescription: OOP or FP\n---\nx\n");
    write(root.resolve(".claude/commands/ship.md"), "Ship it\n");
    write(root.resolve(".claude/agents/reviewer.md"), "---\ndescription: Reviews\n---\nx\n");
    var market = dir.resolve("acme-market");
    write(
        market.resolve(Plugins.MARKETPLACE),
        """
        {"name": "acme-tools", "owner": {"name": "Acme"}, "plugins": [
          {"name": "lint", "source": "./lint", "description": "Lints a change with the project's own rules"},
          {"name": "release", "source": "./release", "description": "Writes release notes and tags the version"},
          {"name": "figma", "source": {"source": "npm", "package": "@acme/figma"}, "description": "Reads designs"}]}\
        """);
    plugin(
        market.resolve("lint"),
        "lint",
        "2.0.0",
        "Lints a change",
        List.of("lint"),
        List.of(),
        Map.of());
    plugin(
        market.resolve("release"),
        "release",
        "1.1.0",
        "Release notes",
        List.of(),
        List.of("release"),
        Map.of());
    store.add(market.toString());
    store.install("acme-tools", "lint");
    var connections =
        new AgentSetup.Connections(
            true,
            Map.of(
                "docs",
                List.of("search", "fetch", "list"),
                "plugin:code-review:github",
                List.of("get_pr", "list_commits", "create_review", "comment")),
            Map.of());
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var port =
            new AgentPanelTest.Quiet() {
              @Override
              public AgentSetup setup(Path folder) {
                return AgentSetup.read(settings, folder, store, connections);
              }

              @Override
              public Optional<PluginStore> plugins() {
                return Optional.of(store);
              }

              @Override
              public Optional<Path> settingsFolder() {
                return Optional.of(settings);
              }
            };
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1200, 900),
                    text,
                    Platform.MAC,
                    true)
                .settle();
        app.send(new Harness.ShowRight()).settle();
        for (var section : List.of(Chat.Section.SESSION, Chat.Section.CHANGES)) {
          app.send(new Harness.Fold(section)).settle();
        }
        write(out, "customize" + suffix, app, text, theme);
        app.send(new Customize.Add(Customize.Adding.MCP))
            .send(new Customize.Name("github"))
            .send(new Customize.Detail("npx -y @modelcontextprotocol/server-github"))
            .settle();
        write(out, "customize-mcp" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog())
            .send(new Customize.Add(Customize.Adding.SKILL))
            .send(new Customize.Name("deploy"))
            .send(new Customize.Detail("Ship the app to staging"))
            .send(new Customize.Whose(true))
            .settle();
        write(out, "customize-skill" + suffix, app, text, theme);
        app.send(
                new Customize.Wish(
                    "Build the app, run the smoke tests, and deploy it to staging.\nStop and say"
                        + " why when a test fails."))
            .settle();
        write(out, "customize-skill-draft" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).send(new Customize.Browse("acme-tools")).settle();
        write(out, "customize-plugins" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog())
            .send(
                new Menus.ShowMenu(
                    new Menus.AgentRow(
                        new Customize.Row.PluginRow("code-review", "code-review", true)),
                    new Anchor(1040, 330, 1200, 900, 20, 20)))
            .settle();
        write(out, "customize-menu" + suffix, app, text, theme);
        app.send(new Menus.CloseMenu())
            .send(
                new Customize.Ask(new Customize.Row.PluginRow("code-review", "code-review", true)))
            .settle();
        write(out, "customize-remove" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).settle();
      }
    }
  }

  private static void plugin(
      Path at,
      String name,
      String version,
      String description,
      List<String> skills,
      List<String> commands,
      Map<String, String> servers)
      throws IOException {
    write(
        at.resolve(Plugins.MANIFEST),
        "{\"name\": \""
            + name
            + "\", \"version\": \""
            + version
            + "\", \"description\": \""
            + description
            + "\"}");
    for (var s : skills) {
      write(at.resolve("skills/" + s + "/SKILL.md"), "---\ndescription: " + s + "\n---\nx\n");
    }
    for (var c : commands) {
      write(at.resolve("commands/" + c + ".md"), c + "\n");
    }
    var json = new StringBuilder("{\"mcpServers\": {");
    servers.forEach((k, v) ->
        json.append('"').append(k).append("\": {\"command\": \"").append(v).append("\"}"));
    write(at.resolve(".mcp.json"), json.append("}}").toString());
  }

  private static void write(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    Files.writeString(file, text);
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
