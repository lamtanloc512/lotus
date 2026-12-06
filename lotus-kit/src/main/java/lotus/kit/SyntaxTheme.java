package lotus.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Result;
import lotus.api.Style;

/**
 * Syntax colours as TextMate themes define them: rules that give scopes ({@code comment},
 * {@code string.quoted}, {@code entity.name.type}...) a colour, boldness and italics, plus the editor's own
 * colours. {@link #parse} imports a TextMate or Sublime Text {@code .tmTheme} file or a VS Code theme
 * ({@code tokenColors} JSON); {@link #of(Theme)} is the default, from the Auvyx tokens.
 *
 * <p>A lexer names what it found with a scope and asks {@link #style(String, String)} how it looks.
 * Selectors match as in TextMate: {@code string} matches {@code string.quoted.double} (by whole dotted
 * parts); {@code source.python string} matches only in Python; {@code a, b} is either; {@code a - b} is
 * {@code a} but not {@code b}. When several rules match, each property comes from the most specific one
 * (the longest match, then the deepest context), and a later rule wins a tie, so themes behave as they do in
 * TextMate and VS Code. Value type.
 *
 * @param name       the theme's name
 * @param rules      the scope rules, in file order
 * @param foreground the editor's text colour, if the theme sets it
 * @param background the editor's background, if set
 * @param selection  the selection's colour, if set
 * @param guides     the indent guides' colour, if set
 * @param lineNumbers the line numbers' colour, if set
 */
public record SyntaxTheme(String name, List<Rule> rules, Optional<Color> foreground, Optional<Color> background,
                          Optional<Color> selection, Optional<Color> guides, Optional<Color> lineNumbers) {

    public SyntaxTheme {
        Objects.requireNonNull(name, "name");
        rules = List.copyOf(rules);
        Objects.requireNonNull(foreground, "foreground");
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(guides, "guides");
        Objects.requireNonNull(lineNumbers, "lineNumbers");
    }

    /** A theme with no line number colour: the editor takes its own. */
    public SyntaxTheme(String name, List<Rule> rules, Optional<Color> foreground, Optional<Color> background,
                       Optional<Color> selection, Optional<Color> guides) {
        this(name, rules, foreground, background, selection, guides, Optional.empty());
    }

    /**
     * One rule: the scopes it applies to and how they look; an unset property leaves the scope's other rules
     * (or the text colour) in charge.
     *
     * @param selectors scope selectors, each one alternative of the rule's comma-separated list
     * @param color     the text colour
     * @param weight    the weight: TextMate's {@code bold} is {@link FontWeight#BOLD}, and a style without it
     *                  {@link FontWeight#REGULAR}
     * @param italic    italic, or explicitly not
     */
    public record Rule(List<String> selectors, Optional<Color> color, Optional<FontWeight> weight,
                       Optional<Boolean> italic) {
        public Rule {
            selectors = selectors.stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
            Objects.requireNonNull(color, "color");
            Objects.requireNonNull(weight, "weight");
            Objects.requireNonNull(italic, "italic");
        }

        /** A rule for the comma-separated {@code selectors} in {@code color}. */
        public static Rule of(String selectors, Color color) {
            return new Rule(List.of(selectors.split(",")), Optional.of(color), Optional.empty(), Optional.empty());
        }

        /** This rule in {@code w}. */
        public Rule weight(FontWeight w) {
            return new Rule(selectors, color, Optional.of(w), italic);
        }

        /** This rule, italic. */
        public Rule slanted() {
            return new Rule(selectors, color, weight, Optional.of(true));
        }
    }

    // ---- matching ---------------------------------------------------------------------------------

    /** How {@code scope} looks with no context: see {@link #style(String, String)}. */
    public Style style(String scope) {
        return style("", scope);
    }

    /**
     * How a token with {@code scope} looks inside {@code root} (a language's scope such as
     * {@code source.java}, or empty): each of colour, weight and italics from the most specific rule that
     * sets it. Unmatched properties stay unset.
     */
    public Style style(String root, String scope) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(scope, "scope");
        long colourAt = -1;
        long weightAt = -1;
        long italicAt = -1;
        Color colour = null;
        FontWeight weight = null;
        Boolean italic = null;
        for (int r = 0; r < rules.size(); r++) {
            var rule = rules.get(r);
            int best = -1;
            for (var selector : rule.selectors()) {
                best = Math.max(best, score(selector, root, scope));
            }
            if (best < 0) {
                continue;
            }
            long rank = (long) best * 100_000 + r; // specificity first, then the later rule
            if (rule.color().isPresent() && rank > colourAt) {
                colourAt = rank;
                colour = rule.color().get();
            }
            if (rule.weight().isPresent() && rank > weightAt) {
                weightAt = rank;
                weight = rule.weight().get();
            }
            if (rule.italic().isPresent() && rank > italicAt) {
                italicAt = rank;
                italic = rule.italic().get();
            }
        }
        var style = Style.empty();
        if (colour != null) {
            style = style.color(colour);
        }
        if (weight != null) {
            style = style.fontWeight(weight);
        }
        if (italic != null) {
            style = style.italic(italic);
        }
        return style;
    }

    /**
     * How specifically {@code selector} matches {@code scope} in {@code root}, or -1: the matched dotted
     * parts of the scope, weighted far above the parts of the context before it.
     */
    static int score(String selector, String root, String scope) {
        var parts = selector.strip().split("\\s+-\\s*|\\s*-\\s+", -1); // "a - b": a, excluding b
        var include = parts[0].strip();
        for (int i = 1; i < parts.length; i++) {
            if (!parts[i].isBlank() && score(parts[i], root, scope) >= 0) {
                return -1;
            }
        }
        if (include.isEmpty()) {
            return -1;
        }
        var path = include.split("\\s+");
        int last = prefixParts(path[path.length - 1], scope);
        if (last < 0) {
            return -1;
        }
        int context = 0;
        for (int i = 0; i < path.length - 1; i++) { // context selectors: only the language's root scope is known
            int c = prefixParts(path[i], root);
            if (c < 0) {
                return -1;
            }
            context += c;
        }
        return last * 100 + context;
    }

    /** The dotted parts of {@code scope} that {@code selector} names ({@code string} of {@code string.quoted}: 1). */
    private static int prefixParts(String selector, String scope) {
        if (selector.equals("*") || selector.isEmpty()) {
            return 0;
        }
        if (!(scope.equals(selector) || scope.startsWith(selector + "."))) {
            return -1;
        }
        return selector.split("\\.").length;
    }

    // ---- the default ------------------------------------------------------------------------------

    /**
     * The Auvyx syntax colours from {@code t}'s tokens: keywords in {@code info}, strings in {@code success},
     * numbers and annotations in {@code warning}, comments muted and italic, types and headings in the text
     * colour, a diff's added lines in {@code success} and removed ones in {@code destructive}.
     */
    public static SyntaxTheme of(Theme t) {
        var rules = List.of(
                Rule.of("comment, punctuation.definition.comment", t.mutedForeground()).slanted(),
                Rule.of("string, markup.inline.raw, markup.fenced_code", t.success()),
                Rule.of("constant.numeric, storage.type.annotation, punctuation.definition.annotation, "
                        + "entity.other.attribute-name", t.warning()),
                Rule.of("constant.language", t.info()),
                Rule.of("keyword, storage, storage.modifier", t.info()).weight(FontWeight.MEDIUM),
                Rule.of("entity.name.type, entity.name.class, support.class, support.type.property-name",
                        t.foreground()).weight(FontWeight.MEDIUM),
                Rule.of("markup.heading, entity.name.section", t.foreground()).weight(FontWeight.BOLD),
                Rule.of("entity.name.tag, markup.underline.link, punctuation.definition.list", t.info()),
                Rule.of("markup.inserted", t.success()),
                Rule.of("markup.deleted", t.destructive()));
        return new SyntaxTheme("Auvyx", rules, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    // ---- import -----------------------------------------------------------------------------------

    /**
     * Reads a theme file: a TextMate or Sublime Text {@code .tmTheme} property list, or a VS Code theme in
     * JSON (comments and trailing commas allowed) with {@code tokenColors} inline. A theme that includes
     * another file ({@code "include"}, or {@code tokenColors} as a path) is read without it.
     *
     * @return the theme, or why the file is not one
     */
    public static Result<SyntaxTheme> parse(String file) {
        return parse(file, "");
    }

    /** As {@link #parse(String)}, named {@code fallbackName} when the file names no theme (blank: a generic name). */
    public static Result<SyntaxTheme> parse(String file, String fallbackName) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(fallbackName, "fallbackName");
        try {
            var trimmed = file.strip();
            if (trimmed.startsWith("﻿")) {
                trimmed = trimmed.substring(1);
            }
            if (trimmed.startsWith("<")) {
                return fromTmTheme(ThemeFiles.plist(trimmed), fallbackName);
            }
            return fromVsCode(ThemeFiles.json(trimmed), fallbackName);
        } catch (ThemeFiles.Malformed e) {
            return Result.err("not a theme file: " + e.getMessage());
        }
    }

    private static Result<SyntaxTheme> fromTmTheme(Object root, String fallbackName) {
        if (!(root instanceof Map<?, ?> dict) || !(dict.get("settings") instanceof List<?> settings)) {
            return Result.err("not a TextMate theme: no settings array");
        }
        var name = dict.get("name") instanceof String n ? n : fallbackName.isBlank() ? "TextMate theme" : fallbackName;
        Map<?, ?> global = Map.of();
        var rules = new ArrayList<Rule>();
        for (var item : settings) {
            if (!(item instanceof Map<?, ?> entry) || !(entry.get("settings") instanceof Map<?, ?> look)) {
                continue;
            }
            var scope = entry.get("scope");
            if (scope == null) {
                if (global.isEmpty()) {
                    global = look;
                }
                continue;
            }
            rule(scope, look).ifPresent(rules::add);
        }
        var g = global;
        return Result.ok(new SyntaxTheme(name, rules, colour(g.get("foreground")),
                colour(g.get("background")), colour(g.get("selection")),
                colour(g.get("guide")).or(() -> colour(g.get("invisibles"))), Optional.empty()));
    }

    static Result<SyntaxTheme> fromVsCode(Object root, String fallbackName) {
        if (!(root instanceof Map<?, ?> dict)) {
            return Result.err("not a VS Code theme: not a JSON object");
        }
        var name = dict.get("name") instanceof String n ? n : fallbackName.isBlank() ? "VS Code theme" : fallbackName;
        var tokens = dict.get("tokenColors") != null ? dict.get("tokenColors") : dict.get("settings");
        if (!(tokens instanceof List<?> list)) {
            return Result.err(tokens instanceof String path
                    ? "the theme's tokenColors are in another file (" + path + "): open that file instead"
                    : "not a VS Code theme: no tokenColors array");
        }
        var colours = dict.get("colors") instanceof Map<?, ?> c ? c : Map.of();
        Map<?, ?> global = Map.of();
        var rules = new ArrayList<Rule>();
        for (var item : list) {
            if (!(item instanceof Map<?, ?> entry) || !(entry.get("settings") instanceof Map<?, ?> look)) {
                continue;
            }
            var scope = entry.get("scope");
            if (scope == null) {
                global = look;
                continue;
            }
            rule(scope, look).ifPresent(rules::add);
        }
        var g = global;
        return Result.ok(new SyntaxTheme(name, rules,
                colour(colours.get("editor.foreground")).or(() -> colour(g.get("foreground"))),
                colour(colours.get("editor.background")).or(() -> colour(g.get("background"))),
                colour(colours.get("editor.selectionBackground")),
                colour(colours.get("editorIndentGuide.background1"))
                        .or(() -> colour(colours.get("editorIndentGuide.background"))),
                colour(colours.get("editorLineNumber.foreground"))));
    }

    private static Optional<Rule> rule(Object scope, Map<?, ?> look) {
        var selectors = new ArrayList<String>();
        if (scope instanceof String s) {
            selectors.addAll(List.of(s.split(",")));
        } else if (scope instanceof List<?> l) {
            for (var o : l) {
                if (o instanceof String s) {
                    selectors.addAll(List.of(s.split(",")));
                }
            }
        }
        var font = look.get("fontStyle") instanceof String f ? f.toLowerCase(Locale.ROOT) : null;
        Optional<FontWeight> weight = font == null ? Optional.empty()
                : Optional.of(font.contains("bold") ? FontWeight.BOLD : FontWeight.REGULAR);
        Optional<Boolean> italic = font == null ? Optional.empty() : Optional.of(font.contains("italic"));
        var rule = new Rule(selectors, colour(look.get("foreground")), weight, italic);
        if (rule.selectors().isEmpty() || (rule.color().isEmpty() && weight.isEmpty() && italic.isEmpty())) {
            return Optional.empty();
        }
        return Optional.of(rule);
    }

    /** {@code #rgb}, {@code #rgba}, {@code #rrggbb} or {@code #rrggbbaa}; anything else is no colour. */
    static Optional<Color> colour(Object value) {
        if (!(value instanceof String s) || !s.startsWith("#")) {
            return Optional.empty();
        }
        var hex = s.substring(1);
        if (hex.length() == 3 || hex.length() == 4) {
            var b = new StringBuilder();
            for (char c : hex.toCharArray()) {
                b.append(c).append(c);
            }
            hex = b.toString();
        }
        if (hex.length() != 6 && hex.length() != 8) {
            return Optional.empty();
        }
        try {
            int r = Integer.parseInt(hex.substring(0, 2), 16);
            int g = Integer.parseInt(hex.substring(2, 4), 16);
            int b = Integer.parseInt(hex.substring(4, 6), 16);
            int a = hex.length() == 8 ? Integer.parseInt(hex.substring(6, 8), 16) : 255;
            return Optional.of(Color.rgba(r, g, b, a));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
