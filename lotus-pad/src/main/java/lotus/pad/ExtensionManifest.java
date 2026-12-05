package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.api.Result;

/**
 * What an extension says it is and what it gives, read from its manifest before anything else of it is used. Two
 * shapes are read: a VS Code extension's {@code package.json} ({@code publisher} and {@code name} make its id) and
 * Lotuspad's own {@code lotus-extension.json}:
 *
 * <pre>{@code
 * {
 *   "id": "acme.midnight",
 *   "name": "Midnight",
 *   "version": "1.0.0",
 *   "lotus": "^1.0.0",
 *   "description": "A dark theme.",
 *   "contributes": {
 *     "themes": [{ "label": "Midnight", "uiTheme": "vs-dark", "path": "themes/midnight.json" }]
 *   }
 * }
 * }</pre>
 *
 * Both name what they contribute under {@code contributes}, with VS Code's keys, so one theme file serves both. A theme
 * is a VS Code colour theme file. {@code lotus} is the range of {@link #API} versions the extension is written for. A
 * value; reading is pure and names every mistake at once.
 *
 * <p>Laws ({@code ExtensionManifestLawsTest}): {@link #lotus} of {@link #render} is the manifest; every path a
 * manifest holds stays inside the extension's folder; reading never throws.
 *
 * @param id          {@code publisher.name}, in lower case, unique among installed extensions
 * @param version     its version
 * @param name        its name for people
 * @param description one line about it, or {@code ""}
 * @param format      which manifest it was read from
 * @param api         the {@link #API} versions it accepts
 * @param themes      the colour themes it contributes, in the manifest's order
 */
record ExtensionManifest(String id, Semver version, String name, String description, Format format, Semver.Range api,
                         List<Theme> themes) {

    /** The version of what Lotuspad offers extensions. */
    static final Semver API = new Semver(1, 0, 0, "");

    /** The longest manifest read, in bytes. */
    static final int LIMIT = 1 << 20;

    private static final Pattern PART = Pattern.compile("[a-z0-9][a-z0-9-]{0,99}");

    ExtensionManifest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(api, "api");
        themes = List.copyOf(themes);
    }

    /** Which manifest an extension has, by its file's name. */
    enum Format {
        /** A VS Code extension. */
        VSCODE("package.json"),
        /** A Lotuspad extension. */
        LOTUS("lotus-extension.json");

        final String file;

        Format(String file) {
            this.file = file;
        }
    }

    /** Which kind of look a theme is, as VS Code's {@code uiTheme} names it. */
    enum Ui {
        LIGHT("vs"), DARK("vs-dark"), HIGH_CONTRAST_DARK("hc-black"), HIGH_CONTRAST_LIGHT("hc-light");

        final String word;

        Ui(String word) {
            this.word = word;
        }

        /** Whether its page is dark. */
        boolean dark() {
            return this == DARK || this == HIGH_CONTRAST_DARK;
        }

        static Optional<Ui> of(String word) {
            for (var u : values()) {
                if (u.word.equals(word)) {
                    return Optional.of(u);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * A colour theme.
     *
     * @param label its name for people, unique in its extension
     * @param ui    which kind of look it is
     * @param path  its file, relative to the extension's folder, with {@code /} between parts and no {@code .} or
     *              {@code ..} part
     */
    record Theme(String label, Ui ui, String path) {
        Theme {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(ui, "ui");
            if (inside(path).filter(path::equals).isEmpty()) {
                throw new IllegalArgumentException("not a path inside the extension: " + path);
            }
        }
    }

    /** Whether {@code id} is {@code publisher.name} in lower case. */
    static boolean validId(String id) {
        var dot = id.indexOf('.');
        return dot > 0 && dot == id.lastIndexOf('.') && PART.matcher(id.substring(0, dot)).matches()
                && PART.matcher(id.substring(dot + 1)).matches();
    }

    /** The manifest {@code text} in {@code format} describes, or every mistake in it. */
    static Result<ExtensionManifest> read(Format format, String text) {
        return format == Format.VSCODE ? vscode(text) : lotus(text);
    }

    /** A VS Code extension's {@code package.json}. */
    static Result<ExtensionManifest> vscode(String text) {
        var root = root(text);
        if (root.isEmpty()) {
            return Result.err("package.json is not a JSON object");
        }
        var o = root.get();
        var problems = new ArrayList<String>();
        var publisher = o.text("publisher").orElse("").strip().toLowerCase(Locale.ROOT);
        var name = o.text("name").orElse("").strip().toLowerCase(Locale.ROOT);
        var id = publisher + "." + name;
        if (!validId(id)) {
            problems.add("publisher and name must be letters, digits and dashes: \"" + publisher + "\", \"" + name + "\"");
        }
        var version = version(o, problems);
        var display = o.text("displayName").filter(s -> !s.isBlank()).orElse(name);
        return finish(problems, id, version, display, o, Format.VSCODE, Semver.Range.ANY);
    }

    /** Lotuspad's {@code lotus-extension.json}. */
    static Result<ExtensionManifest> lotus(String text) {
        var root = root(text);
        if (root.isEmpty()) {
            return Result.err(Format.LOTUS.file + " is not a JSON object");
        }
        var o = root.get();
        var problems = new ArrayList<String>();
        var id = o.text("id").orElse("").strip();
        if (!validId(id)) {
            problems.add("id must be publisher.name in lower-case letters, digits and dashes: \"" + id + "\"");
        }
        var version = version(o, problems);
        var api = o.text("lotus").map(Semver.Range::parse).orElse(Optional.of(Semver.Range.ANY));
        if (api.isEmpty()) {
            problems.add("lotus must be a range such as ^1.0.0: \"" + o.text("lotus").orElse("") + "\"");
        } else if (!api.get().accepts(API)) {
            problems.add("written for Lotuspad's extension API " + api.get() + ", and this Lotuspad offers " + API);
        }
        var name = o.text("name").filter(s -> !s.isBlank()).orElse(id);
        return finish(problems, id, version, name, o, Format.LOTUS, api.orElse(Semver.Range.ANY));
    }

    private static Optional<Json.Obj> root(String text) {
        if (text == null || text.length() > LIMIT) {
            return Optional.empty();
        }
        var t = text.startsWith("﻿") ? text.substring(1) : text;
        return Json.object(t);
    }

    private static Semver version(Json.Obj o, List<String> problems) {
        var text = o.text("version").orElse("");
        var v = Semver.parse(text);
        if (v.isEmpty()) {
            problems.add("version must be like 1.0.0: \"" + text + "\"");
        }
        return v.orElse(new Semver(0, 0, 0, ""));
    }

    private static Result<ExtensionManifest> finish(List<String> problems, String id, Semver version, String name,
                                                    Json.Obj o, Format format, Semver.Range api) {
        var themes = themes(o, problems);
        if (!problems.isEmpty()) {
            return Result.err(String.join("; ", problems));
        }
        return Result.ok(new ExtensionManifest(id, version, name.strip(), o.text("description").orElse("").strip(),
                format, api, themes));
    }

    private static List<Theme> themes(Json.Obj o, List<String> problems) {
        var contributes = o.get("contributes").filter(j -> j instanceof Json.Obj).map(j -> (Json.Obj) j);
        var out = new ArrayList<Theme>();
        var labels = new java.util.HashSet<String>();
        for (var item : contributes.map(c -> c.array("themes")).orElse(List.of())) {
            if (!(item instanceof Json.Obj t)) {
                problems.add("a theme must be an object");
                continue;
            }
            var path = t.text("path").orElse("");
            var inside = inside(path);
            var label = t.text("label").or(() -> t.text("id")).filter(s -> !s.isBlank()).map(String::strip)
                    .orElse(inside.map(ExtensionManifest::stem).orElse(""));
            var ui = Ui.of(t.text("uiTheme").orElse("vs-dark"));
            if (inside.isEmpty()) {
                problems.add("theme \"" + label + "\": its path must stay inside the extension: \"" + path + "\"");
            } else if (ui.isEmpty()) {
                problems.add("theme \"" + label + "\": uiTheme must be vs, vs-dark, hc-black or hc-light");
            } else if (label.isEmpty() || !labels.add(label)) {
                problems.add("theme \"" + label + "\": every theme needs a label of its own");
            } else {
                out.add(new Theme(label, ui.get(), inside.get()));
            }
        }
        return out;
    }

    private static String stem(String path) {
        var name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.indexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * {@code path} as a path inside an extension's folder: {@code /} between parts, without {@code .} parts; empty
     * when it is empty, absolute, names a drive, holds a NUL or goes up with {@code ..}.
     */
    static Optional<String> inside(String path) {
        if (path == null || path.isBlank() || path.indexOf('\0') >= 0) {
            return Optional.empty();
        }
        var p = path.strip().replace('\\', '/');
        if (p.startsWith("/") || p.matches("(?s)^[A-Za-z]:.*")) {
            return Optional.empty();
        }
        var parts = new ArrayList<String>();
        for (var part : p.split("/")) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                return Optional.empty();
            }
            parts.add(part);
        }
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join("/", parts));
    }

    /** This manifest as {@code lotus-extension.json} text, which {@link #lotus} reads back. */
    String render() {
        var out = new StringBuilder("{\n");
        out.append("  \"id\": ").append(quote(id)).append(",\n");
        out.append("  \"name\": ").append(quote(name)).append(",\n");
        out.append("  \"version\": ").append(quote(version.toString())).append(",\n");
        out.append("  \"lotus\": ").append(quote(api.toString())).append(",\n");
        out.append("  \"description\": ").append(quote(description)).append(",\n");
        out.append("  \"contributes\": {\n    \"themes\": [");
        for (int i = 0; i < themes.size(); i++) {
            var t = themes.get(i);
            out.append(i == 0 ? "\n" : ",\n").append("      {\"label\": ").append(quote(t.label())).append(", \"uiTheme\": ")
                    .append(quote(t.ui().word)).append(", \"path\": ").append(quote(t.path())).append('}');
        }
        out.append(themes.isEmpty() ? "]\n" : "\n    ]\n").append("  }\n}\n");
        return out.toString();
    }

    /** {@code s} as a JSON string. */
    static String quote(String s) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
