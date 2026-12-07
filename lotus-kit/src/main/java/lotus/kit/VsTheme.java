package lotus.kit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Color;
import lotus.api.Result;

/**
 * A VS Code colour theme read into values: its name, whether it is dark, its {@code colors} (the
 * workbench keys, with everything it {@code include}s merged in) and its syntax colours. {@link
 * #theme()} maps the colours onto Lotus's {@link Theme} tokens and {@link #look()} pairs them with
 * the syntax colours.
 *
 * <p>The mapping is total: a key the theme lacks is taken from VS Code's own default for its kind
 * (light or dark, {@link VsDefaults}), so any theme, however few keys it sets, gives every token.
 * Surfaces come out opaque; colours that stand for text (muted text, success, warning, error, info)
 * are moved toward the foreground just far enough to keep 4.5:1 on the page and on cards, since a
 * theme's own palette (a gutter green, an error red) is often made for a line or a glyph, not for
 * small text. The theme's text, button and selection colours are never adjusted: a theme that is
 * short of contrast there keeps its own colours.
 *
 * <p>Value type: immutable. Pure.
 *
 * @param name the theme's name
 * @param dark a dark theme (its {@code type}, else read from the editor's background)
 * @param colors the {@code colors} of the file and of what it includes, an opaque or see-through
 *     colour per key
 * @param syntax the syntax colours (scope rules, with the editor's own colours)
 */
public record VsTheme(String name, boolean dark, Map<String, Color> colors, SyntaxTheme syntax) {

  /** The deepest chain of {@code include}s read. */
  static final int DEPTH = 8;

  public VsTheme {
    Objects.requireNonNull(name, "name");
    colors = Map.copyOf(colors);
    Objects.requireNonNull(syntax, "syntax");
  }

  // ---- reading ----------------------------------------------------------------------------------

  /**
   * Reads a VS Code theme file (JSON with comments and trailing commas), following {@code include}
   * and a {@code tokenColors} that names a file. {@code files} gives the text of a file by the path
   * the theme wrote (relative to the theme), or nothing.
   *
   * @return the theme, or why the file is not one (including a file it names that {@code files}
   *     cannot give)
   */
  public static Result<VsTheme> parse(
      String file, String fallbackName, Function<String, Optional<String>> files) {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(fallbackName, "fallbackName");
    Objects.requireNonNull(files, "files");
    try {
      var merged = merged(file, files, 0);
      var name =
          merged.name.isBlank()
              ? fallbackName.isBlank() ? "VS Code theme" : fallbackName
              : merged.name;
      var root = new LinkedHashMap<String, Object>();
      root.put("name", name);
      root.put("colors", merged.colors);
      root.put("tokenColors", merged.tokens);
      var parsed = SyntaxTheme.fromVsCode(root, name);
      if (parsed instanceof Result.Err<SyntaxTheme>(var message)) {
        return Result.err(message);
      }
      var syntax = ((Result.Ok<SyntaxTheme>) parsed).value();
      var colors = new LinkedHashMap<String, Color>();
      merged.colors.forEach(
          (key, value) -> SyntaxTheme.colour(value).ifPresent(c -> colors.put(key, c)));
      boolean dark =
          switch (merged.type) {
            case "dark", "hc", "hc-black" -> true;
            case "light", "hc-light" -> false;
            default ->
                colors.containsKey("editor.background")
                    && Colors.luminance(colors.get("editor.background")) < 0.4;
          };
      return Result.ok(new VsTheme(name, dark, colors, syntax));
    } catch (ThemeFiles.Malformed e) {
      return Result.err("not a theme file: " + e.getMessage());
    } catch (IncludeError e) {
      return Result.err(e.getMessage());
    }
  }

  private static final class Merged {
    String name = "";
    String type = "";
    final Map<String, Object> colors = new LinkedHashMap<>();
    final List<Object> tokens = new ArrayList<>();
  }

  private static final class IncludeError extends Exception {
    private static final long serialVersionUID = 1L;

    IncludeError(String message) {
      super(message);
    }
  }

  private static Merged merged(String file, Function<String, Optional<String>> files, int depth)
      throws ThemeFiles.Malformed, IncludeError {
    var text = file.strip();
    if (text.startsWith("﻿")) {
      text = text.substring(1);
    }
    if (!(ThemeFiles.json(text) instanceof Map<?, ?> dict)) {
      throw new IncludeError("not a VS Code theme: not a JSON object");
    }
    var out = new Merged();
    if (dict.get("include") instanceof String path) {
      if (depth >= DEPTH) {
        throw new IncludeError("the theme includes files more than " + DEPTH + " deep");
      }
      var parent =
          files
              .apply(path)
              .orElseThrow(() ->
                  new IncludeError("the theme includes " + path + ", which could not be read"));
      var base = merged(parent, files, depth + 1);
      out.type = base.type; // a file is its own theme: its name is not its base's
      out.colors.putAll(base.colors);
      out.tokens.addAll(base.tokens);
    }
    if (dict.get("name") instanceof String n) {
      out.name = n;
    }
    if (dict.get("type") instanceof String t) {
      out.type = t;
    }
    if (dict.get("colors") instanceof Map<?, ?> colors) {
      colors.forEach((k, v) -> out.colors.put(String.valueOf(k), v));
    }
    var tokens = dict.get("tokenColors") != null ? dict.get("tokenColors") : dict.get("settings");
    if (tokens instanceof List<?> list) {
      out.tokens.addAll(list);
    } else if (tokens instanceof String path) {
      var other =
          files
              .apply(path)
              .orElseThrow(() ->
                  new IncludeError(
                      "the theme's tokenColors are in " + path + ", which could not be read"));
      out.tokens.addAll(tokenRules(other));
    }
    return out;
  }

  /**
   * The scope rules of a file that holds only them: a JSON array or object, or a TextMate property
   * list.
   */
  private static List<?> tokenRules(String file) throws ThemeFiles.Malformed, IncludeError {
    var text = file.strip();
    var value = text.startsWith("<") ? ThemeFiles.plist(text) : ThemeFiles.json(text);
    if (value instanceof List<?> list) {
      return list;
    }
    if (value instanceof Map<?, ?> dict) {
      var inner = dict.get("tokenColors") != null ? dict.get("tokenColors") : dict.get("settings");
      if (inner instanceof List<?> list) {
        return list;
      }
    }
    throw new IncludeError("a tokenColors file has no rules in it");
  }

  // ---- the mapping
  // --------------------------------------------------------------------------------

  /**
   * This theme's colour for the first of {@code keys} it sets, else VS Code's default for the first
   * it has.
   */
  private Optional<Color> pick(String... keys) {
    for (var key : keys) {
      if (colors.containsKey(key)) {
        return Optional.of(colors.get(key));
      }
    }
    var defaults = VsDefaults.of(dark);
    for (var key : keys) {
      if (defaults.containsKey(key)) {
        return Optional.of(defaults.get(key));
      }
    }
    return Optional.empty();
  }

  /**
   * The page: the editor's background, opaque, over VS Code's own default page for this kind of
   * theme.
   */
  private Color page() {
    var base = VsDefaults.of(dark).get("editor.background");
    return Colors.over(colors.getOrDefault("editor.background", base), base);
  }

  private Color pick(Color ground, String... keys) {
    return Colors.over(pick(keys).orElse(ground), ground);
  }

  /**
   * The Lotus tokens for this theme. Which VS Code keys feed which token is listed in {@code
   * docs/research/vscode-themes.md}; the fonts, radius and spacing are Lotuspad's own.
   */
  public Theme theme() {
    var bg = page();
    var fg = pick(bg, "editor.foreground", "foreground");
    var muted =
        pick(bg, "sideBar.background", "titleBar.activeBackground", "activityBar.background");
    var card = pick(bg, "editorWidget.background", "menu.background", "dropdown.background");
    var quiet = quietInk(fg, bg);
    var mutedForeground = Colors.readable(quiet, fg, bg, muted, card);
    var accent = pick(bg, "list.hoverBackground");
    var primary = pick(bg, "button.background");
    var primaryForeground = pick(primary, "button.foreground");
    var secondaryFill = pick("button.secondaryBackground");
    boolean tonal = secondaryFill.filter(c -> c.alpha() >= 128).isPresent();
    var secondary = tonal ? pick(bg, "button.secondaryBackground") : pick(bg, "badge.background");
    var secondaryForeground =
        pick(secondary, tonal ? "button.secondaryForeground" : "badge.foreground");
    var fieldBorder = pick(bg, "input.border", "dropdown.border", "checkbox.border");
    var selected =
        pick(
            muted,
            "tab.selectedBackground",
            "modernActivityBarItem.activeBackground",
            "list.inactiveSelectionBackground",
            "tab.activeBackground");
    var selectedForeground =
        Colors.readable(
            pick(selected, "tab.selectedForeground", "tab.activeForeground"),
            Colors.luminance(selected) > 0.5 ? Color.BLACK : Color.WHITE,
            selected);
    var statusBar = pick(bg, "statusBar.background");
    if (Colors.contrast(mutedForeground, statusBar) < Colors.AA
        || Colors.contrast(fg, statusBar) < Colors.AA) {
      statusBar = muted; // a coloured strip (Dark+'s blue) is made for its own white text, not ours
    }
    return new Theme(
        dark,
        bg,
        fg,
        card,
        fg,
        muted,
        mutedForeground,
        accent,
        fg,
        primary,
        primaryForeground,
        secondary,
        secondaryForeground,
        pick(muted, "panel.border", "editorGroup.border", "sideBar.border"),
        fieldBorder,
        pick(bg, "focusBorder"),
        tone(
            fg,
            bg,
            card,
            statusBar,
            "gitDecoration.addedResourceForeground",
            "editorGutter.addedBackground",
            "terminal.ansiGreen"),
        tone(
            fg,
            bg,
            card,
            statusBar,
            "editorWarning.foreground",
            "list.warningForeground",
            "terminal.ansiYellow"),
        tone(
            fg,
            bg,
            card,
            statusBar,
            "editorError.foreground",
            "errorForeground",
            "terminal.ansiRed"),
        tone(
            fg,
            bg,
            card,
            statusBar,
            "editorInfo.foreground",
            "textLink.foreground",
            "terminal.ansiBlue"),
        selected,
        selectedForeground,
        pick(bg, "input.background", "dropdown.background"),
        fieldBorder,
        statusBar,
        10f,
        Theme.DEFAULT_SPACING,
        Fonts.platform());
  }

  /**
   * The secondary text colour: the theme's description colour, unless that is the text colour
   * itself.
   */
  private Color quietInk(Color fg, Color bg) {
    for (var key :
        List.of(
            "descriptionForeground", "tab.inactiveForeground", "activityBar.inactiveForeground")) {
      var own = Optional.ofNullable(colors.get(key)).map(c -> Colors.over(c, bg));
      if (own.isPresent() && !own.get().equals(fg)) {
        return own.get();
      }
    }
    var fromDefaults = pick(bg, "descriptionForeground");
    return fromDefaults.equals(fg) ? Colors.mix(fg, bg, 0.35) : fromDefaults;
  }

  /**
   * A meaning colour (success, warning...) from the first key set, made to read as text on the
   * page, the cards and the status bar, whose icons (a problem count's) carry these colours.
   */
  private Color tone(Color fg, Color bg, Color card, Color statusBar, String... keys) {
    return Colors.readable(pick(bg, keys), fg, bg, card, Colors.over(statusBar, bg));
  }

  /**
   * The syntax colours with the editor's own colours filled in from this theme's workbench keys.
   */
  SyntaxTheme editor() {
    var bg = page();
    var fg = pick(bg, "editor.foreground", "foreground");
    return new SyntaxTheme(
        syntax.name(),
        syntax.rules(),
        Optional.of(fg),
        Optional.of(bg),
        Optional.of(pick(bg, "editor.selectionBackground")),
        Optional.of(pick(bg, "editorIndentGuide.background1", "editorIndentGuide.background")),
        Optional.of(pick(bg, "editorLineNumber.foreground")));
  }

  /**
   * The terminal's colours: the {@code terminal.*} keys, else the panel's or editor's colours, else
   * VS Code's defaults for a light or dark theme.
   */
  public TermColors terminal() {
    var bg = Colors.over(pick("terminal.background", "panel.background").orElse(page()), page());
    var fg = pick(bg, "terminal.foreground", "editor.foreground", "foreground");
    var defaults = TermColors.defaultAnsi(dark);
    var ansi = new java.util.ArrayList<Color>(16);
    for (int i = 0; i < 16; i++) {
      ansi.add(
          Optional.ofNullable(colors.get(TermColors.ANSI_KEYS.get(i)))
              .map(c -> Colors.over(c, bg))
              .orElse(defaults.get(i)));
    }
    var cursor = pick(bg, "terminalCursor.foreground", "editorCursor.foreground");
    var selection =
        pick("terminal.selectionBackground", "editor.selectionBackground")
            .orElse(fg.withAlpha(0.25));
    return new TermColors(fg, bg, ansi, cursor, selection);
  }

  /**
   * This theme as a {@link Look}: its tokens, its syntax colours and its terminal's, under no id.
   */
  public Look look() {
    return new Look("", name, theme(), editor(), terminal());
  }
}
