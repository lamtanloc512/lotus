package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * The composer follows the settings: a model named there that the sessions do not show is taken up
 * with the effort it names, and whether it can run is asked again; a message that leaves the model
 * as it was asks nothing.
 */
class ComposerFollowsSettingsTest {

  private static final String MODEL = "claude-sonnet-4-5";

  private final ComposerFollowsSettings reaction = new ComposerFollowsSettings();

  /** The settings name {@link #MODEL}, thinking hard; the session as they say or not. */
  private static Studio on(boolean settled) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var model = new Model(AgentSettings.Provider.ANTHROPIC, MODEL, "", AgentSettings.Effort.HIGH);
    s = s.settings(model.write(s.settings()));
    return settled ? s.agent(s.agent().model(MODEL, AgentSettings.Effort.HIGH)) : s;
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    var leaves =
        switch (next.cmd()) {
          case Cmd.None<Message> n -> List.<Cmd<Message>>of();
          case Cmd.Leaf<Message> leaf -> List.<Cmd<Message>>of(leaf);
          case Cmd.Batch<Message>(var all) -> List.copyOf(all);
        };
    var work = new ArrayList<Object>();
    for (var leaf : leaves) {
      if (leaf instanceof Cmd.Perform<?, Message> p) {
        work.addAll(
            switch (p.work()) {
              case Requests.Send send -> List.of(send.message());
              case Requests.Ask<?> ask -> List.of(ask.request());
              default -> List.of();
            });
      }
    }
    return work;
  }

  @Test
  void aModelNamedInTheSettingsIsTakenUpAndItsReadinessAskedAgain() {
    var next = reaction.react(on(false), new AgentMessage.Draft("x"), Next.of(on(false)));
    assertThat(asked(next))
        .anyMatch(a ->
            a instanceof AgentMessage.ModelPicked m
                && m.model().equals(MODEL)
                && m.effort() == AgentSettings.Effort.HIGH)
        .anyMatch(a -> a instanceof ModelReady);
  }

  @Test
  void aMessageThatLeavesTheModelAsItWasAsksNothing() {
    var s = on(true);
    assertThat(asked(reaction.react(s, new AgentMessage.Draft("y"), Next.of(s)))).isEmpty();
  }
}
