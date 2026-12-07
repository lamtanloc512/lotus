package lotus.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.api.Color;

/**
 * The colours a look gives its terminals: VS Code's {@code terminal.*} keys ({@code
 * terminal.foreground}, {@code terminal.background}, the sixteen {@code terminal.ansi*}, {@code
 * terminalCursor.foreground}, {@code terminal.selectionBackground}), each falling back to the
 * look's own colours or to VS Code's defaults for a light or dark theme. Value type.
 *
 * @param foreground the default text colour
 * @param background the default cell colour
 * @param ansi black, red, green, yellow, blue, magenta, cyan, white, then their bright forms
 * @param cursor the cursor's colour
 * @param selection a selected cell's background
 */
public record TermColors(
    Color foreground, Color background, List<Color> ansi, Color cursor, Color selection) {

  /** The keys of the sixteen ANSI colours, in order. */
  public static final List<String> ANSI_KEYS =
      List.of(
          "terminal.ansiBlack",
          "terminal.ansiRed",
          "terminal.ansiGreen",
          "terminal.ansiYellow",
          "terminal.ansiBlue",
          "terminal.ansiMagenta",
          "terminal.ansiCyan",
          "terminal.ansiWhite",
          "terminal.ansiBrightBlack",
          "terminal.ansiBrightRed",
          "terminal.ansiBrightGreen",
          "terminal.ansiBrightYellow",
          "terminal.ansiBrightBlue",
          "terminal.ansiBrightMagenta",
          "terminal.ansiBrightCyan",
          "terminal.ansiBrightWhite");

  private static final int[] DARK = {
    0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5, 0x666666,
    0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xE5E5E5
  };
  private static final int[] LIGHT = {
    0x000000, 0xCD3131, 0x00BC00, 0x949800, 0x0451A5, 0xBC05BC, 0x0598BC, 0x555555, 0x666666,
    0xCD3131, 0x14CE14, 0xB5BA00, 0x0451A5, 0xBC05BC, 0x0598BC, 0xA5A5A5
  };

  /**
   * @throws IllegalArgumentException unless there are 16 ANSI colours
   */
  public TermColors {
    Objects.requireNonNull(foreground, "foreground");
    Objects.requireNonNull(background, "background");
    Objects.requireNonNull(cursor, "cursor");
    Objects.requireNonNull(selection, "selection");
    ansi = List.copyOf(ansi);
    if (ansi.size() != 16) {
      throw new IllegalArgumentException("A terminal has 16 ANSI colours, not " + ansi.size());
    }
  }

  /** VS Code's default ANSI colours for a light or dark theme ({@code terminalColorRegistry}). */
  public static List<Color> defaultAnsi(boolean dark) {
    var out = new ArrayList<Color>(16);
    for (int c : dark ? DARK : LIGHT) {
      out.add(Color.hex(c));
    }
    return List.copyOf(out);
  }

  /** A look's terminal colours from its tokens alone: its page and text, VS Code's ANSI colours. */
  public static TermColors of(Theme t) {
    return new TermColors(
        t.foreground(),
        t.background(),
        defaultAnsi(t.darkMode()),
        t.foreground(),
        t.primary().withAlpha(t.darkMode() ? 0.45 : 0.25));
  }
}
