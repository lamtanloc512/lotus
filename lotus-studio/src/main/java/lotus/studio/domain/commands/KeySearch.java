package lotus.studio.domain.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lotus.api.Platform;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * The search of the Keymap section (ADR 0135): which commands a query keeps. Pure.
 *
 * <p>Laws ({@code KeySearchLawsTest}): an empty query keeps every command in the palette's order; a
 * command is kept when every word of the query is in its category, title, id or the keys that run
 * it as this platform writes them ({@code Ctrl+Shift+P}) or as a key map file does ({@code
 * mod-shift-p}), ignoring case; a longer query keeps no more than a shorter one it starts with.
 */
public final class KeySearch {

  private KeySearch() {}

  /** The draft key the section's field keeps its text under ({@code SettingsMessage.Typed}). */
  public static final String FIELD = "keymap.search";

  /**
   * The commands of {@code all} that {@code query} keeps, with {@code keymap} on {@code platform}.
   */
  public static List<Command<Studio, Message>> filter(
      List<Command<Studio, Message>> all, Keymap keymap, Platform platform, String query) {
    var words = query.strip().toLowerCase(Locale.ROOT).split("\\s+");
    if (query.isBlank()) {
      return List.copyOf(all);
    }
    var out = new ArrayList<Command<Studio, Message>>();
    for (var c : all) {
      var hay = haystack(c, keymap, platform);
      boolean every = true;
      for (var w : words) {
        if (!hay.contains(w)) {
          every = false;
          break;
        }
      }
      if (every) {
        out.add(c);
      }
    }
    return List.copyOf(out);
  }

  /** What a query is looked for in: category, title, id, the keys as shown and as written. */
  static String haystack(Command<Studio, Message> c, Keymap keymap, Platform platform) {
    var keys = keymap.shownAnywhere(c.id());
    return (c.category()
            + " "
            + c.title()
            + " "
            + c.id().value()
            + " "
            + keys.map(k -> k.label(platform)).orElse("")
            + " "
            + keys.map(Object::toString).orElse(""))
        .toLowerCase(Locale.ROOT);
  }
}
