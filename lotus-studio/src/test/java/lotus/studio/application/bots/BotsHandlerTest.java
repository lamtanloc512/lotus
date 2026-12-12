package lotus.studio.application.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * What the bots ask and when: the list read at launch, kept after a save or a delete, never written
 * over when it could not be read, and the dialog opened and shut.
 */
class BotsHandlerTest {

  private final BotsHandler handler = new BotsHandler();

  private static Studio start() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    var leaves =
        switch (next.cmd()) {
          case Cmd.None<Message> n -> List.<Cmd.Leaf<Message>>of();
          case Cmd.Leaf<Message> leaf -> List.of(leaf);
          case Cmd.Batch<Message>(var all) -> List.copyOf(all);
        };
    var out = new ArrayList<Object>();
    for (var leaf : leaves) {
      if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> ask) {
        out.add(ask.request());
      }
    }
    return out;
  }

  private Studio read(Studio s) {
    return handler.update(s, new BotsMessage.Read(Result.ok(List.of()))).state();
  }

  @Test
  void theListIsReadAtLaunchAndKeptAfterASave() {
    assertThat(asked(handler.update(start(), new BotsMessage.Load())))
        .containsExactly(new BotsRequest.ReadBots());
    var s = handler.update(read(start()), new BotsMessage.New()).state();
    var draft = s.crew().editing().orElseThrow();
    assertThat(draft.isNew()).isTrue();
    s = handler.update(s, new BotsMessage.Edit(draft.bot().named("Reviewer"))).state();
    var saved = handler.update(s, new BotsMessage.Save());
    assertThat(saved.state().crew().editing()).isEmpty();
    var bots = saved.state().crew().state().bots();
    assertThat(bots).extracting(b -> b.id()).containsExactly("reviewer");
    assertThat(asked(saved)).containsExactly(new BotsRequest.KeepBots(bots));
    var deleted = handler.update(saved.state(), new BotsMessage.Delete("reviewer"));
    assertThat(deleted.state().crew().state().bots()).isEmpty();
    assertThat(asked(deleted)).containsExactly(new BotsRequest.KeepBots(List.of()));
  }

  @Test
  void aListThatCouldNotBeReadIsNeverWrittenOver() {
    var s = handler.update(start(), new BotsMessage.Read(Result.err("not a list of bots"))).state();
    assertThat(s.crew().read()).isFalse();
    assertThat(s.toasts().shown()).isNotEmpty();
    s = handler.update(s, new BotsMessage.New()).state();
    var saved = handler.update(s, new BotsMessage.Save());
    assertThat(saved.state().crew().state().bots()).hasSize(1);
    assertThat(asked(saved)).isEmpty();
  }

  @Test
  void discardShutsTheDialogAndKeepsNothing() {
    var s = handler.update(read(start()), new BotsMessage.New()).state();
    var shut = handler.update(s, new BotsMessage.Discard());
    assertThat(shut.state().crew().editing()).isEmpty();
    assertThat(shut.state().crew().state().bots()).isEmpty();
    assertThat(asked(shut)).isEmpty();
  }
}
