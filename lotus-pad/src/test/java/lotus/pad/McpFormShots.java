package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.References;
import lotus.agent.scope.McpProbe;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.McpScope;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentSetup;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the add-MCP-server dialog to look at, light and dark: empty, a command with its
 * secret masked, an address, a project refusing a secret's value, testing, connected with the
 * tools, failed with the server's last lines, and a secret in the arguments or in the address.
 * {@code main(dir)} writes them as PNG.
 */
final class McpFormShots {

  private McpFormShots() {}

  private static final List<String> TOOLS =
      List.of(
          "echo",
          "get-annotated-message",
          "get-env",
          "get-resource-links",
          "get-resource-reference",
          "get-structured-content",
          "get-sum",
          "get-tiny-image",
          "gzip-file-as-resource",
          "toggle-simulated-logging",
          "toggle-subscriber-updates",
          "trigger-long-running-operation",
          "simulate-research-query");

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/mcp-shots");
    Files.createDirectories(out);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      var dir = Files.createTempDirectory("mcp-shots").toRealPath();
      var settings = Files.createDirectories(dir.resolve("home/.lotuspad"));
      var root = Files.createDirectories(dir.resolve("lotus-ui"));
      var store =
          new PluginStore(
              settings.resolve("plugins"),
              (u, r, s, i) -> {
                throw new IOException("no git");
              },
              dir.resolve("home"));
      var probe = new AtomicReference<McpProbe.Outcome>(new McpProbe.Outcome.Connected(TOOLS));
      var secrets = Secrets.memory();
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var port =
            new AgentPanelTest.Quiet() {
              @Override
              public AgentSetup setup(Path folder) {
                return AgentSetup.read(settings, folder, store, AgentSetup.Connections.NONE);
              }

              @Override
              public Optional<Path> settingsFolder() {
                return Optional.of(settings);
              }

              @Override
              public Secrets secrets() {
                return new Secrets() {
                  @Override
                  public void put(String service, String account, String value) throws IOException {
                    secrets.put(service, account, value);
                  }

                  @Override
                  public Optional<String> get(String service, String account) throws IOException {
                    return secrets.get(service, account);
                  }

                  @Override
                  public void delete(String service, String account) throws IOException {
                    secrets.delete(service, account);
                  }

                  @Override
                  public String where() {
                    return "macOS Keychain";
                  }
                };
              }

              @Override
              public McpProbe.Outcome probeMcp(
                  McpServers.Server server, References.Namespace namespace) {
                return probe.get();
              }
            };
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
        var hold = new AtomicBoolean();
        var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
        var program =
            new Program<Pad.Model, Pad.Msg>(
                base.init(),
                base.initCmd(),
                base.view(),
                (s, msg) -> {
                  var next = base.update().apply(s, msg);
                  boolean testing =
                      next.state().harness().dialog().orElse(null) instanceof McpForm.Open o
                          && o.testing();
                  return hold.get() && testing ? Next.of(next.state()) : next;
                },
                base.faults(),
                base.joins());
        var app = Headless.start(program, Size.of(1200, 900), text, Platform.MAC, true).settle();
        app.send(new Customize.Add(Customize.Adding.MCP)).settle();
        write(out, "mcp-empty" + suffix, app, text, theme);
        app.send(
                new McpForm.Paste(
                    """
                    {"mcpServers": {"github": {"command": "npx", "args": ["-y",\
                     "@modelcontextprotocol/server-github"], "env":\
                     {"GITHUB_PERSONAL_ACCESS_TOKEN": "ghp_R8x2kP0qLm7vN4sT9wYz1aB3cD5eF6gH",\
                     "LOG_LEVEL": "info"}}}}\
                    """))
            .settle();
        write(out, "mcp-stdio-secrets" + suffix, app, text, theme);
        hold.set(true);
        app.send(new McpForm.Add()).settle();
        write(out, "mcp-testing" + suffix, app, text, theme);
        hold.set(false);
        app.send(new McpForm.Name("github-tools")).send(new McpForm.Add()).settle();
        write(out, "mcp-connected" + suffix, app, text, theme);
        app.send(new McpForm.Add()).send(new Customize.Add(Customize.Adding.MCP)).settle();
        app.send(
                new McpForm.Paste(
                    "claude mcp add --transport http linear -H \"Authorization: Bearer"
                        + " lin_api_7Hq2Zx9Lp4Rk8Vm3Nw6Ty1Bc\" https://mcp.linear.app/mcp"))
            .settle();
        write(out, "mcp-http" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).send(new Customize.Add(Customize.Adding.MCP)).settle();
        app.send(
                new McpForm.Paste(
                    "SENTRY_AUTH_TOKEN=sntrys_eyJpYXQiOjE3 npx -y @sentry/mcp-server"))
            .send(new McpForm.Scope(McpScope.PROJECT))
            .send(new McpForm.Keep(0, false))
            .send(new McpForm.Add())
            .settle();
        write(out, "mcp-project-refused" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).send(new Customize.Add(Customize.Adding.MCP)).settle();
        probe.set(
            new McpProbe.Outcome.Failed(
                "Connection closed",
                List.of(
                    "npm warn exec The following package was not found and will be installed",
                    "Error: POSTGRES_URL is not set",
                    "    at main (/Users/me/.npm/_npx/4f2a/node_modules/pg-mcp/dist/index.js:12:11)")));
        app.send(new McpForm.Paste("npx -y pg-mcp")).send(new McpForm.Add()).settle();
        write(out, "mcp-failed" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).send(new Customize.Add(Customize.Adding.MCP)).settle();
        app.send(
                new McpForm.Paste(
                    "npx -y @brave/brave-search-mcp-server --api-key BSAk2Lr9Xq7Pz4Wm1Vn8Tc3"))
            .settle();
        write(out, "mcp-args-secret" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).send(new Customize.Add(Customize.Adding.MCP)).settle();
        app.send(new McpForm.Paste("https://mcp.example.dev/mcp?apiKey=sk-live-9Fq2Lm7Xz4Rp1Wb8"))
            .settle();
        write(out, "mcp-url-secret" + suffix, app, text, theme);
      }
    }
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
