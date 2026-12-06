package lotus.agent.cli;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.agent.scope.ConsoleLogin;

/**
 * The agent as the command line and the ACP server drive it, without the app: the model the user's settings name
 * ({@code ~/.lotuspad/agent.properties}), AgentScope's agent or the Codex or Claude Code command line, with the user's MCP servers
 * and hooks. Claude Code loads the folder's own Claude Code files as {@code claude -p} would: the folder is the one
 * the user ran the command in. A port, so tests drive a scripted one.
 */
public interface Engine extends AutoCloseable {

    /** Sends {@code request} in session {@code session}, reporting until the run ends or pauses for approval. */
    void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit);

    /** Answers the paused calls of {@code session}: each call's id with whether it may run. */
    void answer(String session, Map<String, Boolean> allowed, Session.Mode mode, Consumer<AgentEvent> emit);

    /** Stops {@code session}'s run. */
    void stop(String session);

    @Override
    void close();

    /** The engine the user's settings name, working in {@code root}; the {@code PATH} searched is {@code path}. */
    static Engine of(Path root, List<Path> path) {
        var loaded = AgentSettings.load();
        var settings = loaded.ready() ? loaded : loaded.orInstalled(
                lotus.agent.claude.ClaudeCode.find(path).isPresent(), lotus.agent.codex.Codex.find(path).isPresent());
        var dir = root.toAbsolutePath().normalize();
        var setup = lotus.agent.setup.SetupStore.of(AgentSettings.file().getParent()); // what Lotuspad hands each (ADR 0082)
        if (settings.provider() == AgentSettings.Provider.CODEX) {
            var found = lotus.agent.codex.Codex.find(path).map(c -> new lotus.agent.codex.Codex(c, path))
                    .orElseThrow(() -> new IllegalStateException("Install Codex first: " + lotus.agent.codex.Codex.INSTALL));
            found.trustByCodex(); // a terminal's own run: the project's files load as codex exec would load them
            lotus.agent.codex.Codex codex;
            try {
                codex = found.at(setup.codexHome(dir, true));
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Could not set Codex up with what it may use: " + e.getMessage(), e);
            }
            return new Engine() {
                @Override
                public void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
                    try {
                        codex.run(dir, session, lotus.agent.Outgoing.of(request), mode, settings.model(), settings.effort().claude, emit);
                    } finally {
                        codex.codexHome().ifPresent(setup::heal);
                    }
                }

                @Override
                public void answer(String session, Map<String, Boolean> allowed, Session.Mode mode,
                                   Consumer<AgentEvent> emit) {
                    emit.accept(new AgentEvent.Finished("", false)); // Codex never stops to ask here
                }

                @Override
                public void stop(String session) {
                    codex.stop(session);
                }

                @Override
                public void close() {
                }
            };
        }
        if (settings.provider() == AgentSettings.Provider.OPENCODE) {
            var opencode = lotus.agent.opencode.OpenCode.find(path)
                    .map(o -> new lotus.agent.opencode.OpenCode(o, path))
                    .orElseThrow(() -> new IllegalStateException("Install OpenCode first: "
                            + lotus.agent.opencode.OpenCode.INSTALL));
            return new Engine() {
                @Override
                public void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
                    opencode.run(dir, session, request, mode, settings.model(), emit);
                }

                @Override
                public void answer(String session, Map<String, Boolean> allowed, Session.Mode mode,
                                   Consumer<AgentEvent> emit) {
                    opencode.answer(session, allowed, emit);
                }

                @Override
                public void stop(String session) {
                    opencode.stop(session);
                }

                @Override
                public void close() {
                    opencode.close();
                }
            };
        }
        if (settings.provider() == AgentSettings.Provider.CLAUDE_CODE) {
            var claude = lotus.agent.claude.ClaudeCode.find(path).map(c -> new lotus.agent.claude.ClaudeCode(c, path))
                    .orElseThrow(() -> new IllegalStateException("Install Claude Code first: "
                            + lotus.agent.claude.ClaudeCode.INSTALL));
            claude.trustProjects(d -> true);
            claude.setup(setup::claude);
            return new Engine() {
                @Override
                public void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
                    claude.run(dir, session, lotus.agent.Outgoing.of(request), mode, settings.model(), settings.effort().claude, c -> false, emit);
                }

                @Override
                public void answer(String session, Map<String, Boolean> allowed, Session.Mode mode,
                                   Consumer<AgentEvent> emit) {
                    claude.answer(session, allowed, emit);
                }

                @Override
                public void stop(String session) {
                    claude.stop(session);
                }

                @Override
                public void close() {
                    claude.close();
                }
            };
        }
        var login = ConsoleLogin.find(path).map(ConsoleLogin::new);
        java.util.function.Supplier<String> tokens = () -> login.orElseThrow(() -> new IllegalStateException(
                "Install the Anthropic command line: " + ConsoleLogin.INSTALL)).get();
        var agents = Agents.of(dir, settings, AgentOptions.DEFAULT, tokens);
        var home = AgentSettings.file().getParent();
        read(home.resolve("hooks.json")).map(lotus.agent.Hooks::parse).ifPresent(h -> agents.hooks(h.afterEdit()));
        var servers = lotus.agent.setup.Projection.servers(setup.read(dir, true)
                .effective(lotus.agent.setup.Target.LOTUS));
        if (!servers.isEmpty()) {
            agents.connect(servers, Map.of("PATH", String.join(java.io.File.pathSeparator,
                    path.stream().map(Path::toString).toList())));
        }
        // the command line keeps no conversation between runs: each session's memory lives under a key of this
        // process alone, deleted when the engine closes
        var launch = "cli-" + java.util.UUID.randomUUID() + "-";
        var keys = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        return new Engine() {
            @Override
            public void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
                var key = launch + session;
                keys.add(key);
                agents.run(session, key, request, Optional.empty(), mode, emit);
            }

            @Override
            public void answer(String session, Map<String, Boolean> allowed, Session.Mode mode, Consumer<AgentEvent> emit) {
                agents.answer(session, allowed, mode, emit);
            }

            @Override
            public void stop(String session) {
                agents.stop(session);
            }

            @Override
            public void close() {
                agents.close();
                keys.forEach(k -> Agents.discard(Agents.settingsFolder(), k));
            }
        };
    }

    private static Optional<String> read(Path file) {
        try {
            return java.nio.file.Files.isRegularFile(file) ? Optional.of(java.nio.file.Files.readString(file))
                    : Optional.empty();
        } catch (java.io.IOException e) {
            return Optional.empty();
        }
    }

    /** The folders of this process's {@code PATH}, and where package managers put programs. */
    static List<Path> searchPath() {
        var out = new java.util.ArrayList<Path>();
        for (var d : Optional.ofNullable(System.getenv("PATH")).orElse("").split(java.io.File.pathSeparator)) {
            if (!d.isBlank()) {
                out.add(Path.of(d));
            }
        }
        var home = System.getProperty("user.home");
        for (var d : List.of("/opt/homebrew/bin", "/usr/local/bin", home + "/.local/bin", home + "/.npm-global/bin")) {
            out.add(Path.of(d));
        }
        return out;
    }
}
