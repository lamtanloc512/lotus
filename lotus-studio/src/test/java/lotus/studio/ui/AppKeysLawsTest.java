package lotus.studio.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Handler;
import lotus.api.Platform;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

/**
 * The laws of {@link AppKeys}: its key handlers are the registry's keys for the state, in order;
 * states whose bindings send the same messages get the same list back; the root's handlers add
 * Escape, ⌘↩ and the chord handler after them.
 */
class AppKeysLawsTest {

  private static final Studio START = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  private static Studio state(int pick) {
    return switch (pick % 4) {
      case 0 -> START;
      case 1 -> START.sidebar(!START.sidebar());
      case 2 -> START.sidebarWidth(START.sidebarWidth() + 40);
      default -> START.sidebar(!START.sidebar()).sidebarWidth(START.sidebarWidth() + 40);
    };
  }

  private static List<Handler<Message>> expected(Studio s) {
    var out = new ArrayList<Handler<Message>>();
    for (var k : StudioCommands.REGISTRY.keys(s.commands().keymap(), Keymap.Context.APP, s)) {
      out.add(new Handler.OnKey<>(k.keystroke(), k.message()));
    }
    return out;
  }

  @Property(tries = 50)
  void theKeysAreTheRegistrysAndKeptWhileTheirMessagesStay(
      @ForAll @Size(min = 1, max = 8)
          List<@net.jqwik.api.constraints.IntRange(min = 0, max = 3) Integer> picks) {
    List<Handler<Message>> last = null;
    List<Handler<Message>> lastExpected = null;
    for (int pick : picks) {
      var s = state(pick);
      var keys = AppKeys.keys(s);
      var want = expected(s);
      assertThat(keys).isEqualTo(want);
      if (last != null && want.equals(lastExpected)) {
        assertThat(keys).isSameAs(last);
      }
      last = keys;
      lastExpected = want;
    }
  }

  @Property(tries = 20)
  void theRootAddsEscapeAcceptAndTheChordAfterTheKeys(
      @ForAll boolean escape, @ForAll boolean accept) {
    var s = START;
    Optional<Message> esc = escape ? Optional.of(new MenuMessage.Close()) : Optional.empty();
    List<Message> acc = accept ? List.of(new MenuMessage.Close()) : List.of();
    var root = AppKeys.root(s, esc, acc);
    var keys = AppKeys.keys(s);
    assertThat(root.subList(0, keys.size())).isEqualTo(keys);
    var rest = root.subList(keys.size(), root.size());
    assertThat(rest).hasSize(1 + (escape ? 1 : 0) + (accept ? 1 : 0));
    assertThat(rest.getLast()).isInstanceOf(Handler.OnChord.class);
    if (escape) {
      assertThat(rest.getFirst()).isEqualTo(new Handler.OnKey<Message>("escape", esc.get()));
    }
    if (accept) {
      assertThat(rest.get(rest.size() - 2))
          .isEqualTo(new Handler.OnKey<Message>("mod-enter", acc.getFirst()));
    }
  }
}
