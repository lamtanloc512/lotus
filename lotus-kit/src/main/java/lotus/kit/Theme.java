package lotus.kit;

import java.util.Objects;
import lotus.api.Color;

/**
 * The design tokens of the Auvyx components: colours for surfaces, text and meaning, one base
 * radius and one spacing unit. Every component reads these and nothing else, so a theme restyles a
 * whole app.
 *
 * <p>{@link #light()} and {@link #dark()} are the library's own look, Lotus ({@code
 * components/bundle/tokens.css} in auvyx-kits); {@link VsTheme#theme()} maps a VS Code theme onto
 * the same tokens, and {@link Look} pairs a theme with the syntax colours that go with it. Text
 * colours keep 4.5:1 contrast on the surfaces they sit on.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param darkMode whether this is a dark theme
 * @param background the page
 * @param foreground text
 * @param card raised surfaces: cards, panels
 * @param cardForeground text on cards
 * @param muted quiet surfaces: icon tiles, tracks, hover
 * @param mutedForeground secondary text
 * @param accent the row under the pointer, the current page
 * @param accentForeground text on {@code accent}
 * @param primary the brand colour: primary buttons, progress, marks
 * @param primaryForeground text on {@code primary}
 * @param secondary secondary buttons and badges
 * @param secondaryForeground text on {@code secondary}
 * @param border lines between and around items; see-through, so it reads on every surface
 * @param input the border of fields
 * @param ring the keyboard focus outline
 * @param success complete, done, saved
 * @param warning unsaved, waiting
 * @param destructive errors to fix, dangerous actions
 * @param info neutral notes
 * @param selected the current tab, row or page: raised on the window's grey, see-through or opaque
 * @param selectedForeground text on {@code selected}
 * @param fieldBackground the fill of text fields
 * @param fieldBorder the edge of text fields
 * @param statusBar the status bar's strip
 * @param radius the base corner radius in logical pixels; see {@link #radiusSm()} and friends
 * @param spacing the unit every padding and gap is a multiple of, in logical pixels
 * @param fonts the families for text, code and headlines
 */
public record Theme(
    boolean darkMode,
    Color background,
    Color foreground,
    Color card,
    Color cardForeground,
    Color muted,
    Color mutedForeground,
    Color accent,
    Color accentForeground,
    Color primary,
    Color primaryForeground,
    Color secondary,
    Color secondaryForeground,
    Color border,
    Color input,
    Color ring,
    Color success,
    Color warning,
    Color destructive,
    Color info,
    Color selected,
    Color selectedForeground,
    Color fieldBackground,
    Color fieldBorder,
    Color statusBar,
    float radius,
    float spacing,
    Fonts fonts,
    float textScale) {

  /** Nine units make a 32 px control: {@code calc(2rem / 9)} at a 16 px root. */
  public static final float DEFAULT_SPACING = 32f / 9f;

  /**
   * @throws IllegalArgumentException if {@code radius} is negative or {@code spacing} not positive
   */
  public Theme {
    for (var c :
        new Color[] {
          background,
          foreground,
          card,
          cardForeground,
          muted,
          mutedForeground,
          accent,
          accentForeground,
          primary,
          primaryForeground,
          secondary,
          secondaryForeground,
          border,
          input,
          ring,
          success,
          warning,
          destructive,
          info,
          selected,
          selectedForeground,
          fieldBackground,
          fieldBorder,
          statusBar
        }) {
      Objects.requireNonNull(c, "every colour token must be set");
    }
    if (!Float.isFinite(radius) || radius < 0) {
      throw new IllegalArgumentException("radius must be finite and >= 0, got " + radius);
    }
    if (!Float.isFinite(spacing) || spacing <= 0) {
      throw new IllegalArgumentException("spacing must be finite and > 0, got " + spacing);
    }
    Objects.requireNonNull(fonts, "fonts");
    if (!Float.isFinite(textScale) || textScale <= 0) {
      throw new IllegalArgumentException("textScale must be finite and > 0, got " + textScale);
    }
  }

  /** A theme at text scale 1. */
  public Theme(
      boolean darkMode,
      Color background,
      Color foreground,
      Color card,
      Color cardForeground,
      Color muted,
      Color mutedForeground,
      Color accent,
      Color accentForeground,
      Color primary,
      Color primaryForeground,
      Color secondary,
      Color secondaryForeground,
      Color border,
      Color input,
      Color ring,
      Color success,
      Color warning,
      Color destructive,
      Color info,
      Color selected,
      Color selectedForeground,
      Color fieldBackground,
      Color fieldBorder,
      Color statusBar,
      float radius,
      float spacing,
      Fonts fonts) {
    this(
        darkMode,
        background,
        foreground,
        card,
        cardForeground,
        muted,
        mutedForeground,
        accent,
        accentForeground,
        primary,
        primaryForeground,
        secondary,
        secondaryForeground,
        border,
        input,
        ring,
        success,
        warning,
        destructive,
        info,
        selected,
        selectedForeground,
        fieldBackground,
        fieldBorder,
        statusBar,
        radius,
        spacing,
        fonts,
        1f);
  }

  /** Lotus light: the Auvyx components' default light look, set in the platform's UI fonts. */
  public static Theme light() {
    var foreground = Color.hex(0x09090B);
    var muted = Color.hex(0xF4F4F5);
    var border = Color.rgba(0, 0, 0, 26);
    return new Theme(
        false,
        Color.WHITE,
        foreground,
        Color.WHITE,
        foreground,
        muted,
        Color.hex(0x6B6B74),
        muted,
        foreground,
        Color.hex(0x18181B),
        Color.WHITE,
        Color.oklch(0.97, 0, 0),
        Color.oklch(0.205, 0, 0),
        border,
        Color.hex(0xD4D4D8),
        Color.hex(0x71717A),
        Color.oklch(0.527, 0.154, 150.069),
        Color.oklch(0.555, 0.163, 48.998),
        Color.oklch(0.577, 0.245, 27.325),
        Color.oklch(0.488, 0.243, 264.376),
        border,
        foreground,
        Color.WHITE,
        Color.rgba(0, 0, 0, 30),
        muted.withAlpha(0.5),
        10f,
        DEFAULT_SPACING,
        Fonts.platform());
  }

  /** Lotus dark: the Auvyx components' default dark look, set in the platform's UI fonts. */
  public static Theme dark() {
    var foreground = Color.hex(0xFAFAFA);
    var muted = Color.hex(0x171717);
    var border = Color.rgba(255, 255, 255, 26);
    return new Theme(
        true,
        Color.hex(0x0A0A0A),
        foreground,
        Color.hex(0x0F0F10),
        foreground,
        muted,
        Color.hex(0x8A8A8A),
        muted,
        foreground,
        Color.hex(0xFAFAFA),
        Color.hex(0x18181B),
        Color.oklch(0.269, 0, 0),
        Color.oklch(0.985, 0, 0),
        border,
        Color.hex(0x3F3F46),
        Color.hex(0xA1A1AA),
        Color.oklch(0.792, 0.209, 151.711),
        Color.oklch(0.828, 0.189, 84.429),
        Color.oklch(0.704, 0.191, 22.216),
        Color.oklch(0.707, 0.165, 254.624),
        border,
        foreground,
        Color.rgba(255, 255, 255, 10),
        Color.rgba(255, 255, 255, 30),
        muted.withAlpha(0.5),
        10f,
        DEFAULT_SPACING,
        Fonts.platform());
  }

  /**
   * This theme with {@code primary} as its primary colour, and black or white on it, whichever
   * reads better: a surface that names its own accent.
   */
  public Theme withPrimary(Color primary) {
    double luma = 0.2126 * primary.red() + 0.7152 * primary.green() + 0.0722 * primary.blue();
    var on = luma > 150 ? Color.BLACK : Color.WHITE;
    return new Theme(
        darkMode,
        background,
        foreground,
        card,
        cardForeground,
        muted,
        mutedForeground,
        accent,
        accentForeground,
        primary,
        on,
        secondary,
        secondaryForeground,
        border,
        input,
        ring,
        success,
        warning,
        destructive,
        info,
        selected,
        selectedForeground,
        fieldBackground,
        fieldBorder,
        statusBar,
        radius,
        spacing,
        fonts,
        textScale);
  }

  /**
   * This theme set in {@code fonts}, for example {@link Fonts#auvyx()} for the bundled Auvyx faces.
   */
  public Theme withFonts(Fonts fonts) {
    return new Theme(
        darkMode,
        background,
        foreground,
        card,
        cardForeground,
        muted,
        mutedForeground,
        accent,
        accentForeground,
        primary,
        primaryForeground,
        secondary,
        secondaryForeground,
        border,
        input,
        ring,
        success,
        warning,
        destructive,
        info,
        selected,
        selectedForeground,
        fieldBackground,
        fieldBorder,
        statusBar,
        radius,
        spacing,
        fonts,
        textScale);
  }

  /**
   * This theme with every text size of the {@link Type} scale times {@code scale}: the workbench
   * font size (1 is the scale's own, where body text is 14 px).
   */
  public Theme withTextScale(float scale) {
    return new Theme(
        darkMode,
        background,
        foreground,
        card,
        cardForeground,
        muted,
        mutedForeground,
        accent,
        accentForeground,
        primary,
        primaryForeground,
        secondary,
        secondaryForeground,
        border,
        input,
        ring,
        success,
        warning,
        destructive,
        info,
        selected,
        selectedForeground,
        fieldBackground,
        fieldBorder,
        statusBar,
        radius,
        spacing,
        fonts,
        scale);
  }

  /** {@code type}'s size in this theme, in logical pixels. */
  public float size(Type type) {
    return type.size() * textScale;
  }

  /** {@code units} spacing units in logical pixels: {@code space(9)} is a 32 px control. */
  public float space(double units) {
    return (float) (units * spacing);
  }

  /** Small marks: chips, checkboxes. */
  public float radiusSm() {
    return Math.max(0, radius - 6);
  }

  /** Buttons, fields, menu items. */
  public float radiusMd() {
    return Math.max(0, radius - 4);
  }

  /** Surfaces: cards, panels, lists, alerts, menus. */
  public float radiusLg() {
    return radius;
  }

  /** Large surfaces. */
  public float radiusXl() {
    return radius;
  }

  /** Dialogs. */
  public float radius2xl() {
    return radius + 6;
  }

  /** A pill: fully rounded ends. */
  public float radiusPill() {
    return 9_999f;
  }
}
