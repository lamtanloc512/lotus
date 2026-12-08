package lotus.kit;

import lotus.api.Color;

/**
 * A colour the user may give a group of tabs, by name. Each has a shade for light looks and one for
 * dark looks ({@link #shade}), so a chip filled with it keeps its ink ({@link Kit#groupInk})
 * readable in either: 4.5:1 in every bundled look ({@code GroupHueTest}). A value.
 */
public enum Hue {
  GREY("Grey", 0x5F6368, 0xDADCE0),
  BLUE("Blue", 0x1A73E8, 0x8AB4F8),
  PURPLE("Purple", 0xA142F4, 0xD7AEFB),
  PINK("Pink", 0xD01884, 0xFF8BCB),
  RED("Red", 0xD93025, 0xF28B82),
  ORANGE("Orange", 0xFA903E, 0xFCAD70),
  YELLOW("Yellow", 0xF9AB00, 0xFDD663),
  GREEN("Green", 0x188038, 0x81C995),
  CYAN("Cyan", 0x007B83, 0x78D9EC);

  private final String label;
  private final int light;
  private final int dark;

  Hue(String label, int light, int dark) {
    this.label = label;
    this.light = light;
    this.dark = dark;
  }

  /** Its name as a reader says it: "Blue". */
  public String label() {
    return label;
  }

  /** Its shade for a dark look ({@code true}) or a light one. */
  public Color shade(boolean dark) {
    return Color.hex(dark ? this.dark : light);
  }
}
