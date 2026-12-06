package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.Json;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;

/**
 * The settings as a {@code settings.json} in Zed's shape: the user's in {@code ~/.lotuspad/settings.json}, written each
 * time a setting changes and read over the rest at launch and when it is saved in an editor; a project's in its
 * {@code .lotuspad/settings.json}, read over the user's for the settings kept in {@link Options}; and the defaults,
 * written out to read. Keys nest at their dots ({@code "terminal": {"font_size": 14}}); comments and trailing commas
 * are allowed, as Zed allows them.
 *
 * <p>Laws ({@code SettingsFileLawsTest}): reading what {@link #print} wrote gives back every setting that differs from
 * its default; {@link #read} never throws, and names each key it does not know.
 */
final class SettingsFile {

    private SettingsFile() {
    }

    /** The file's name, in {@code ~/.lotuspad} and in a project's {@code .lotuspad}. */
    static final String NAME = "settings.json";

    /** What {@link #read} found: the values by key, and a line for each key or value it could not use. */
    record Read(Map<String, String> values, List<String> problems) {
        Read {
            values = Map.copyOf(values);
            problems = List.copyOf(problems);
        }
    }

    /** The settings in {@code p} that differ from their defaults, as a {@code settings.json}. */
    static String print(Prefs p) {
        var values = new LinkedHashMap<String, String>();
        for (var s : SettingsCatalog.ALL) {
            var v = s.value(p);
            if (!v.equals(s.fallback())) {
                values.put(s.key(), v);
            }
        }
        return "// Lotuspad settings: what differs from the defaults (Settings ▸ Open Default Settings).\n"
                + "// Saving this file applies it.\n" + json(values) + "\n";
    }

    /** Every setting at its default, each with what it does, as a {@code settings.json} to read. */
    static String defaults() {
        var out = new StringBuilder("// Lotuspad's default settings. Copy what you want to change into your settings.json\n"
                + "// (Settings ▸ Open Settings File); this file is written again each time it is opened.\n{\n");
        for (int i = 0; i < SettingsCatalog.ALL.size(); i++) {
            var s = SettingsCatalog.ALL.get(i);
            out.append("  // ").append(s.page().title).append(" ▸ ").append(s.title()).append(": ").append(s.about())
                    .append('\n');
            if (s.control() instanceof Setting.Choice c) {
                out.append("  // One of: ").append(String.join(", ", c.options().stream().map(Setting.Option::value)
                        .toList())).append('\n');
            }
            out.append("  ").append(quote(s.key())).append(": ").append(literal(s, s.fallback()))
                    .append(i < SettingsCatalog.ALL.size() - 1 ? ",\n" : "\n");
        }
        return out.append("}\n").toString();
    }

    /** {@code values} by dotted key as a JSON object, nested at the dots, two spaces to a level. */
    static String json(Map<String, String> values) {
        var tree = new LinkedHashMap<String, Object>();
        for (var e : values.entrySet()) {
            var parts = e.getKey().split("\\.");
            Map<String, Object> at = tree;
            for (int i = 0; i < parts.length - 1; i++) {
                @SuppressWarnings("unchecked")
                var next = (Map<String, Object>) at.computeIfAbsent(parts[i], x -> new LinkedHashMap<String, Object>());
                at = next;
            }
            at.put(parts[parts.length - 1], SettingsCatalog.find(e.getKey()).map(s -> literal(s, e.getValue()))
                    .orElse(quote(e.getValue())));
        }
        var out = new StringBuilder();
        write(tree, 0, out);
        return out.toString();
    }

    private static void write(Map<String, Object> tree, int depth, StringBuilder out) {
        if (tree.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append("{\n");
        int i = 0;
        for (var e : tree.entrySet()) {
            out.append("  ".repeat(depth + 1)).append(quote(e.getKey())).append(": ");
            if (e.getValue() instanceof Map<?, ?> inner) {
                @SuppressWarnings("unchecked")
                var map = (Map<String, Object>) inner;
                write(map, depth + 1, out);
            } else {
                out.append(e.getValue());
            }
            out.append(++i < tree.size() ? ",\n" : "\n");
        }
        out.append("  ".repeat(depth)).append('}');
    }

    /** {@code value} of {@code s} as JSON: a boolean, a number, a list for a list setting, else a string. */
    static String literal(Setting s, String value) {
        return switch (s.control()) {
            case Setting.Toggle t -> value;
            case Setting.Number n -> value;
            case Setting.Decimal d -> value;
            case Setting.Choice c -> quote(value);
            case Setting.Text t -> t.list() ? list(value) : quote(value);
            case Setting.Font f -> quote(value);
        };
    }

    private static String list(String value) {
        var items = new ArrayList<String>();
        for (var item : value.split(",")) {
            if (!item.isBlank()) {
                items.add(quote(item.strip()));
            }
        }
        return "[" + String.join(", ", items) + "]";
    }

    static String quote(String text) {
        var out = new StringBuilder("\"");
        for (var ch : text.toCharArray()) {
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\r' -> out.append("\\r");
                default -> {
                    if (ch < 0x20) {
                        out.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /**
     * The settings {@code text} sets, by dotted key, each made a value its setting allows; nested objects and dotted keys
     * both name a setting. A key Lotuspad has no setting for, or a value of the wrong kind, is a problem and is skipped.
     */
    static Read read(String text) {
        var parsed = Json.object(plain(text));
        if (parsed.isEmpty()) {
            return new Read(Map.of(), text.isBlank() ? List.of() : List.of("Not a JSON object: the settings were not read."));
        }
        var values = new LinkedHashMap<String, String>();
        var problems = new ArrayList<String>();
        flatten("", parsed.get(), values, problems);
        return new Read(values, problems);
    }

    private static void flatten(String prefix, Json.Obj obj, Map<String, String> values, List<String> problems) {
        for (var e : obj.fields().entrySet()) {
            var key = prefix + e.getKey();
            var setting = SettingsCatalog.find(key);
            if (setting.isEmpty() && e.getValue() instanceof Json.Obj inner) {
                flatten(key + ".", inner, values, problems);
                continue;
            }
            if (setting.isEmpty()) {
                problems.add("Unknown setting " + key + ".");
                continue;
            }
            var raw = switch (e.getValue()) {
                case Json.Bool b -> String.valueOf(b.value());
                case Json.Num n -> n.text();
                case Json.Str s -> s.value();
                case Json.Arr a -> String.join(", ", a.items().stream()
                        .map(i -> i instanceof Json.Str s ? s.value() : "").filter(x -> !x.isEmpty()).toList());
                case Json.Obj o -> null;
                case Json.Null n -> setting.get().fallback();
            };
            var v = raw == null ? null : setting.get().control().normal(raw, null);
            if (v == null) {
                problems.add(key + " cannot be " + (raw == null ? "an object" : raw) + ".");
            } else {
                values.put(key, v);
            }
        }
    }

    /** {@code text} with its comments and trailing commas taken out, strings left as they are. */
    static String plain(String text) {
        var out = new StringBuilder(text.length());
        boolean string = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (string) {
                out.append(c);
                if (c == '\\' && i + 1 < text.length()) {
                    out.append(text.charAt(++i));
                } else if (c == '"') {
                    string = false;
                }
            } else if (c == '"') {
                string = true;
                out.append(c);
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                while (i < text.length() && text.charAt(i) != '\n') {
                    i++;
                }
                out.append('\n');
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                i = end < 0 ? text.length() : end + 1;
                out.append(' ');
            } else if (c == ',') {
                int j = i + 1;
                while (j < text.length() && Character.isWhitespace(text.charAt(j))) {
                    j++;
                }
                if (j < text.length() && (text.charAt(j) == '}' || text.charAt(j) == ']')) {
                    continue;
                }
                out.append(c);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** {@code p} with every setting {@code r} has at its value, and every other setting at its default. */
    static Prefs apply(Prefs p, Read r) {
        var next = p;
        for (var s : SettingsCatalog.ALL) {
            next = s.set(next, r.values().getOrDefault(s.key(), s.fallback()));
        }
        return next;
    }

    /** The user's file, in {@code home}'s {@code .lotuspad}. */
    static Path user(Path home) {
        return home.resolve(".lotuspad").resolve(NAME);
    }

    /** The project's file, in {@code root}'s {@code .lotuspad}. */
    static Path project(Path root) {
        return root.resolve(".lotuspad").resolve(NAME);
    }

    /** The project's values from {@code r}: only those kept in {@link Options}; the rest are the user's to set. */
    static Map<String, String> projectValues(Read r) {
        var out = new LinkedHashMap<String, String>();
        r.values().forEach((k, v) -> SettingsCatalog.find(k).filter(s -> !s.typed()).ifPresent(s -> out.put(k, v)));
        return out;
    }

    // ---- opening the files ------------------------------------------------------------------------

    /** Messages of the settings files. */
    sealed interface Msg extends Pad.Msg {
    }

    /** Open the user's settings file in an editor, written first when there is none. */
    record EditUser() implements Msg {
    }

    /** Open the project's settings file in an editor, made first when there is none. */
    record EditProject() implements Msg {
    }

    /** Open the defaults, written out again. */
    record ShowDefaults() implements Msg {
    }

    /** A file is ready to open, or could not be written. */
    record Ready(Result<Path> file) implements Msg {
    }

    /**
     * The project's settings file was read at {@code root}: {@code text}, or empty when there is none, with the user's
     * {@link Trust} record as it was then.
     */
    record ProjectRead(Path root, Result<String> text, Trust trust) implements Msg {
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var home = Path.of(System.getProperty("user.home"));
        return switch (msg) {
            case EditUser() -> {
                var file = user(home);
                var text = print(m.prefs());
                yield Next.of(m, Cmd.perform(() -> {
                    java.nio.file.Files.createDirectories(file.getParent());
                    if (!java.nio.file.Files.exists(file)) {
                        lotus.agent.AtomicFile.writeString(file, text);
                    }
                    return file;
                }, Ready::new));
            }
            case EditProject() when m.welcome() -> Toasts.show(m, lotus.kit.Kit.Tone.INFO, "Open a folder first",
                    "A project's settings belong to its folder: choose one with Open Folder.");
            case EditProject() -> {
                var file = project(m.root());
                yield Next.of(m, Cmd.perform(() -> {
                    java.nio.file.Files.createDirectories(file.getParent());
                    if (!java.nio.file.Files.exists(file)) {
                        java.nio.file.Files.writeString(file, "// Settings for this project, over your own. Only the"
                                + " settings Lotuspad keeps per project apply here.\n{\n}\n");
                    }
                    return file;
                }, Ready::new));
            }
            case ShowDefaults() -> {
                var file = home.resolve(".lotuspad").resolve("default-settings.json");
                var text = defaults();
                yield Next.of(m, Cmd.perform(() -> {
                    java.nio.file.Files.createDirectories(file.getParent());
                    lotus.agent.AtomicFile.writeString(file, text);
                    return file;
                }, Ready::new));
            }
            case Ready(var file) -> file.fold(f -> Pad.update(m.harness(m.harness().dialog(java.util.Optional.empty())),
                    new Pad.Open(f, true), env), e -> Toasts.show(m, lotus.kit.Kit.Tone.ERROR,
                    "Could not open the settings file", e));
            case ProjectRead(var root, var text, var trust) -> !root.equals(m.root()) ? Next.of(m)
                    : projectRead(m, project(root), text.fold(t -> t, e -> ""), trust);
        };
    }

    /**
     * {@code m} with the project settings {@code text} of {@code file} in use: those that run a program only while
     * {@code trust} trusts the file as it is ({@link Trust#settings}); when it does not and they name one, the user is
     * asked ({@link Trusting#ask}).
     */
    static Next<Pad.Model, Pad.Msg> projectRead(Pad.Model m, Path file, String text, Trust trust) {
        var values = projectValues(read(text));
        var source = Trust.Source.of(file, text);
        var applied = m.prefs(m.prefs().options(m.prefs().options().project(trust.settings(values, source))));
        var programs = Trust.programs(values);
        return programs.isEmpty() || trust.trusts(source) ? Next.of(applied)
                : Trusting.ask(applied, new Trust.Question(source, programs));
    }

    /** Reads {@code root}'s project settings and the user's {@link Trust} record, for when a folder opens or the file is saved. */
    static Cmd<Pad.Msg> readProject(Path root) {
        var file = project(root);
        var home = Path.of(System.getProperty("user.home"));
        return Cmd.perform(() -> {
            var text = java.nio.file.Files.exists(file) ? java.nio.file.Files.readString(file) : "";
            return Map.entry(text, TrustFile.read(home));
        }, r -> r.fold(read -> new ProjectRead(root, Result.ok(read.getKey()), read.getValue()),
                e -> new ProjectRead(root, Result.err(e), Trust.NONE)));
    }

    /**
     * After a save of {@code file} with {@code text}: the user's settings file sets every setting (one it leaves out
     * goes back to its default) and the settings are kept; a project's sets its project values at once but those that
     * run a program, which wait for the file to be read again with the user's {@link Trust} record. Other files: nothing.
     */
    static Next<Pad.Model, Pad.Msg> saved(Next<Pad.Model, Pad.Msg> next, Path file, CharSequence text, Pad.Env env) {
        var m = next.state();
        var path = file.toAbsolutePath().normalize();
        var home = Path.of(System.getProperty("user.home"));
        boolean mine = path.equals(user(home).toAbsolutePath().normalize());
        boolean project = path.equals(project(m.root()).toAbsolutePath().normalize());
        if (!mine && !project) {
            return next;
        }
        var r = read(text.toString());
        var prefs = mine ? apply(m.prefs(), r)
                : m.prefs().options(m.prefs().options().project(Trust.NONE.settings(projectValues(r),
                Trust.Source.of(file, text.toString()))));
        var kept = mine ? Next.<Pad.Model, Pad.Msg>of(m.prefs(prefs), Cmd.perform(() -> {
            env.savePrefs().accept(prefs);
            return "";
        }, Settings.Saved::new)) : Next.<Pad.Model, Pad.Msg>of(m.prefs(prefs), readProject(m.root()));
        var shown = r.problems().isEmpty()
                ? Toasts.show(kept.state(), lotus.kit.Kit.Tone.SUCCESS, "Settings applied", mine
                        ? "Your settings.json is in use." : "This project's settings are in use.")
                : Toasts.show(kept.state(), lotus.kit.Kit.Tone.WARNING, r.problems().size() == 1 ? "1 problem in the settings"
                        : r.problems().size() + " problems in the settings", String.join("\n", r.problems()));
        return Next.of(shown.state(), next.cmd().combine(kept.cmd()).combine(shown.cmd()));
    }
}
