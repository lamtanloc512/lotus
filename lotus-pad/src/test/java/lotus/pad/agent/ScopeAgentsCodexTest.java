package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.codex.Codex;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * With Codex chosen, Lotuspad runs it through its app server, so Codex stops to ask as the agent
 * does, and the user's rules let calls through (a stand-in server in Python, from lotus-agent's
 * tests, answers the protocol).
 */
class ScopeAgentsCodexTest {

  Path dir;
  Path root;
  String home;
  ScopeAgents agents;

  @BeforeTry
  void fakeCodex() throws IOException {
    dir = Files.createTempDirectory("scope-codex");
    root = Files.createDirectory(dir.resolve("project"));
    home = System.getProperty("user.home");
    System.setProperty("user.home", dir.toString()); // the settings file lands here
    var script =
        Path.of("../lotus-agent/src/test/resources/fake_codex_app_server.py")
            .toAbsolutePath()
            .normalize();
    var codex = dir.resolve("codex");
    Files.writeString(codex, "#!/bin/sh\nexec python3 -u \"" + script + "\"\n");
    Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
    agents = new ScopeAgents(AgentOptions.DEFAULT, Optional.empty(), Optional.of(new Codex(codex)));
    agents.configure(
        new AgentSettings(
            AgentSettings.Provider.CODEX,
            "",
            "",
            "",
            AgentSettings.Effort.LOW,
            AgentSettings.Auth.KEY),
        AgentOptions.DEFAULT);
  }

  @AfterTry
  void clean() throws IOException {
    agents.stop("s1");
    System.setProperty("user.home", home);
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(f);
      }
    }
  }

  @Example
  void codexAsksAndTheAnswerLetsItRun() {
    var events = new ArrayList<AgentEvent>();
    agents.run(root, "s1", "run it", Session.Mode.ASK, events::add);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("c1")));
    var after = new ArrayList<AgentEvent>();
    agents.answer(root, "s1", Map.of("c1", true), Session.Mode.ASK, after::add);
    assertThat(root.resolve("made.txt")).exists();
    assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aRuleTheUserAddedLetsTheCommandThroughUnasked() throws IOException {
    agents.configure(
        new AgentSettings(
            AgentSettings.Provider.CODEX,
            "",
            "",
            "",
            AgentSettings.Effort.LOW,
            AgentSettings.Auth.KEY),
        AgentOptions.DEFAULT.allow(List.of("touch made.txt")));
    var events = new ArrayList<AgentEvent>();
    agents.run(root, "s1", "run it", Session.Mode.ASK, events::add);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(root.resolve("made.txt")).exists();
  }
}
