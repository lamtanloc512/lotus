package lotus.studio.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Handler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.CommandRegistry;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.commands.StudioCommands;

/**
 * The window's key handlers: a binding per command of the key map's app context that can run in the
 * state, in key map order, then the Escape and ⌘↩ the open dialogs ask for, then the handler that
 * says which strokes of a sequence wait for the rest.
 *
 * <p>Laws ({@code AppKeysLawsTest}): the key handlers are {@code REGISTRY.keys(keymap, APP, s)},
 * each as an {@link Handler.OnKey} of its keystroke and message, in order; a state whose bindings
 * send the same messages gets the same list instance back. The key map is resolved once per
 * instance and each handler is kept while its message stays, so a frame that changes no binding
 * builds none.
 */
final class AppKeys {

  private AppKeys() {}

  private static final Handler<Message> CHORD =
      new Handler.OnChord<Message>(CommandsMessage.Waiting::new);

  private record Kept(
      Keymap keymap,
      List<CommandRegistry.Bound<Studio, Message>> bound,
      Handler.OnKey<Message>[] byBound,
      List<Handler<Message>> keys,
      List<Handler<Message>> withChord) {}

  private static volatile Kept kept;

  /** The handlers of the key map's bindings that can run in {@code s}, in key map order. */
  static List<Handler<Message>> keys(Studio s) {
    return current(s).keys();
  }

  /**
   * Every handler the window's root takes in {@code s}: {@link #keys}, then {@code escape} on
   * Escape, then each of {@code accept} on ⌘↩, then the chord handler.
   */
  static List<Handler<Message>> root(Studio s, Optional<Message> escape, List<Message> accept) {
    var k = current(s);
    if (escape.isEmpty() && accept.isEmpty()) {
      return k.withChord();
    }
    var out = new ArrayList<Handler<Message>>(k.keys().size() + accept.size() + 2);
    out.addAll(k.keys());
    escape.ifPresent(m -> out.add(new Handler.OnKey<>("escape", m)));
    for (var m : accept) {
      out.add(new Handler.OnKey<>("mod-enter", m));
    }
    out.add(CHORD);
    return List.copyOf(out);
  }

  private static Kept current(Studio s) {
    var keymap = s.commands().keymap();
    var k = kept;
    if (k != null && k.keymap() == keymap && unchanged(k, s)) {
      return k;
    }
    var bound =
        k != null && k.keymap() == keymap
            ? k.bound()
            : StudioCommands.REGISTRY.bound(keymap, Keymap.Context.APP);
    var was = k != null && k.bound() == bound ? k.byBound() : null;
    @SuppressWarnings({"unchecked", "rawtypes"})
    Handler.OnKey<Message>[] now = new Handler.OnKey[bound.size()];
    var keys = new ArrayList<Handler<Message>>(bound.size());
    for (int i = 0; i < bound.size(); i++) {
      var b = bound.get(i);
      var m = b.command().message(s);
      if (m.isEmpty()) {
        continue;
      }
      var old = was == null ? null : was[i];
      now[i] =
          old != null && old.message().equals(m.get())
              ? old
              : new Handler.OnKey<>(b.keystroke(), m.get());
      keys.add(now[i]);
    }
    var withChord = new ArrayList<Handler<Message>>(keys.size() + 1);
    withChord.addAll(keys);
    withChord.add(CHORD);
    var next = new Kept(keymap, bound, now, List.copyOf(keys), List.copyOf(withChord));
    kept = next;
    return next;
  }

  private static boolean unchanged(Kept k, Studio s) {
    var bound = k.bound();
    var was = k.byBound();
    for (int i = 0; i < bound.size(); i++) {
      var m = bound.get(i).command().message(s);
      var old = was[i];
      if (old == null ? m.isPresent() : m.isEmpty() || !old.message().equals(m.get())) {
        return false;
      }
    }
    return true;
  }
}
