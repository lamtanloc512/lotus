package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.agent.AgentEvent;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;

/**
 * What a run tells the engine: a session the engine does not remember is told the conversation it
 * had, ending with the request, so a request sent in a session read back from the last launch runs
 * with what was said; one nothing was said in is just the request; and one a backend that keeps
 * conversations between launches knows is not told again. The conversation of a session is
 * remembered under the folder it works in and its id.
 */
class SettingsAgentTest {

  /** A session that asked {@code request} and answered it. */
  private static Session asked(String request) {
    var s = Session.start("s4", Session.Mode.ASK).ask(request);
    s = Session.apply(s, new AgentEvent.Text("b1", "As you asked."));
    return Session.apply(s, new AgentEvent.Finished("", false));
  }

  /** Law: what the engine is told is the whole conversation, ending with the request. */
  @Property
  void aSessionTheEngineDoesNotRememberIsToldWhatWasSaid(
      @ForAll @AlphaChars @StringLength(min = 1, max = 20) String request) {
    var replay = SettingsAgent.replay(asked("rename the field"), request).orElseThrow();

    assertThat(replay)
        .startsWith(Replay.HEAD)
        .contains("User: rename the field")
        .contains("Agent: As you asked.")
        .endsWith(request);
    assertThat(replay).isEqualTo(Replay.message(asked("rename the field"), request));
  }

  @Example
  void aSessionNothingWasSaidInIsSentTheRequestItself() {
    var fresh = Session.start("s1", Session.Mode.ASK);
    assertThat(SettingsAgent.replay(fresh, "do it")).isEmpty();
  }

  @Example
  void aBackendThatKeepsTheConversationIsNotToldItAgain() {
    var known = Session.apply(asked("rename the field"), new AgentEvent.Backend("CLAUDE", "c-7"));

    assertThat(known.backend().known()).isTrue();
    assertThat(SettingsAgent.replay(known, "and again")).isEmpty();
  }

  /** Law: the key of a session is its folder and its id, the same however the folder is written. */
  @Property
  void aSessionsKeyIsItsFolderAndItsId(
      @ForAll @AlphaChars @StringLength(min = 1, max = 8) String id) {
    var root = Path.of("/p/project");
    assertThat(SettingsAgent.key(root, id))
        .isEqualTo(SettingsAgent.key(Path.of("/p/x/../project"), id));
    assertThat(SettingsAgent.key(root, id)).isEqualTo(SettingsAgent.key(root.resolve("."), id));
    assertThat(SettingsAgent.key(root, id))
        .isNotEqualTo(SettingsAgent.key(Path.of("/p/other"), id));
    assertThat(SettingsAgent.key(root, id)).endsWith("/" + id);
  }

  /** A steer with no turn running on the folder is not taken: it waits for the turn's end. */
  @Example
  void aSteerWithNoTurnRunningIsNotTaken() {
    try (var port =
        new SettingsAgent(
            new KeyFile(Path.of("/tmp/studio-home")),
            () -> Model.of(Settings.DEFAULT),
            () -> AgentOptions.DEFAULT)) {
      assertThat(port.steer(Path.of("/p/project"), "s1", "steer-1", "also this")).isFalse();
    }
  }

  /** Only an OpenAI-compatible service on this machine is sent a stand-in for a key. */
  @Example
  void onlyAServiceOnThisMachineGoesWithoutAKey() {
    var local = Settings.DEFAULT.option(Model.PROVIDER, "openai");
    assertThat(
            SettingsAgent.local(
                Model.of(local.option(Model.BASE_URL, "http://localhost:11434/v1"))))
        .isTrue();
    assertThat(SettingsAgent.local(Model.of(local.option(Model.BASE_URL, "http://127.0.0.1:8080"))))
        .isTrue();
    assertThat(
            SettingsAgent.local(
                Model.of(local.option(Model.BASE_URL, "https://api.openai.com/v1"))))
        .isFalse();
    assertThat(SettingsAgent.local(Model.of(local))).isFalse();
    assertThat(
            SettingsAgent.local(
                Model.of(Settings.DEFAULT.option(Model.BASE_URL, "http://localhost:1"))))
        .isFalse();
  }
}
