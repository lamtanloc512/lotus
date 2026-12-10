package lotus.kit;

import java.util.Objects;
import lotus.api.Color;
import lotus.api.Shadow;

/**
 * The colours of an agent's conversation, worked out from a {@link Theme} so that every look,
 * bundled or imported, draws the chat in its own colours: ink, muted ink and the page are the
 * theme's; the request's bubble is the accent faintly over the page in a light look and a step of
 * ink over the page in a dark one; the composer sits on the page in a light look and on the
 * bubble's grey in a dark one; the hairline is black or white at a tenth.
 *
 * <p>Laws ({@code ChatLookLawsTest}): ink and muted ink keep {@link Colors#AA} on the page and on
 * the bubble; the bubble and the composer differ from the page only by a tint, never past the muted
 * ink.
 *
 * <p>Value type: immutable.
 *
 * @param ink the chat's text
 * @param muted what tells about the work: a turn's header, thinking, tool rows, footers, stats
 * @param secondary chips and a card's head, between ink and muted ink
 * @param accent the send button
 * @param onAccent the send button's arrow
 * @param page what the conversation lies on
 * @param bubble the fill of the user's request
 * @param hairline the ring of cards and the composer, and the rule under a turn's header
 * @param composer the composer's fill
 * @param shadow the composer's soft shadow
 */
public record ChatLook(
    Color ink,
    Color muted,
    Color secondary,
    Color accent,
    Color onAccent,
    Color page,
    Color bubble,
    Color hairline,
    Color composer,
    Shadow shadow) {

  public ChatLook {
    for (var c : new Color[] {ink, muted, secondary, accent, onAccent, page, bubble, hairline}) {
      Objects.requireNonNull(c, "every colour must be set");
    }
    Objects.requireNonNull(composer, "composer");
    Objects.requireNonNull(shadow, "shadow");
  }

  /** The last look worked out, with its theme: a theme lasts many frames. */
  private record Held(Theme theme, ChatLook look) {}

  private static volatile Held held = new Held(null, null);

  /** The chat's colours in {@code theme}. Pure; the last one is kept. */
  public static ChatLook of(Theme theme) {
    var h = held;
    if (h.theme() == theme) {
      return h.look();
    }
    var look = derive(theme);
    held = new Held(theme, look);
    return look;
  }

  private static ChatLook derive(Theme t) {
    var page = t.background();
    var bubble =
        t.darkMode() ? Colors.mix(page, t.foreground(), 0.08) : Colors.mix(page, t.info(), 0.08);
    return new ChatLook(
        t.foreground(),
        t.mutedForeground(),
        Colors.mix(t.foreground(), t.mutedForeground(), 0.6),
        t.info(),
        Color.WHITE,
        page,
        bubble,
        t.darkMode() ? Color.rgba(255, 255, 255, 31) : Color.rgba(0, 0, 0, 26),
        t.darkMode() ? bubble : page,
        new Shadow(0, 4, 16, 0, Color.rgba(0, 0, 0, t.darkMode() ? 20 : 8)));
  }
}
