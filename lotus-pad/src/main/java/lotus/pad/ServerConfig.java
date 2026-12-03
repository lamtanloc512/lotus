package lotus.pad;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * How the language servers are set up, by language: the command that starts one, whether it is off, the
 * settings it is sent ({@code workspace/configuration} and {@code workspace/didChangeConfiguration}) and its
 * initialization options. Read from the user's {@code ~/.lotuspad/servers.json}, then the project's
 * {@code .lotuspad/servers.json}, which wins field by field:
 *
 * <pre>{@code
 * {"languageServers": {
 *   "python": {"command": ["basedpyright-langserver", "--stdio"],
 *              "settings": {"basedpyright": {"analysis": {"typeCheckingMode": "strict"}}}},
 *   "java": {"disabled": true}}}
 * }</pre>
 *
 * Value type; pure (settings are kept as compact JSON text).
 *
 * <p>Laws ({@code ServerConfigLawsTest}): {@code parse(render(c))} is {@code c} with no problems;
 * {@link #then} is associative with {@link #EMPTY} its unit on both sides; a field the later file sets wins.
 *
 * @param entries each language's entry, by the protocol's language id
 */
record ServerConfig(Map<String, Entry> entries) {

    /** Nothing set: every server as Lotuspad finds it. */
    static final ServerConfig EMPTY = new ServerConfig(Map.of());

    /** The file's name, in {@code ~/.lotuspad} and in a project's {@code .lotuspad}. */
    static final String FILE = "servers.json";

    private static final Gson GSON = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();

    ServerConfig {
        var copy = new TreeMap<String, Entry>();
        entries.forEach((k, v) -> {
            if (!v.equals(Entry.NONE)) {
                copy.put(Objects.requireNonNull(k), v);
            }
        });
        entries = java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * One language's setup; an empty field leaves it as an earlier file or Lotuspad has it.
     *
     * @param command  the program and its arguments, found on the search path unless it is a path
     * @param disabled whether no server runs for the language
     * @param settings the settings, as a JSON object's text
     * @param init     the initialization options, as JSON text
     */
    record Entry(Optional<List<String>> command, Optional<Boolean> disabled, Optional<String> settings,
                 Optional<String> init) {

        /** Sets nothing. */
        static final Entry NONE = new Entry(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        Entry {
            command = command.map(List::copyOf).filter(c -> !c.isEmpty());
            Objects.requireNonNull(disabled, "disabled");
            Objects.requireNonNull(settings, "settings");
            Objects.requireNonNull(init, "init");
        }

        /** This entry with what {@code later} sets on top. */
        Entry then(Entry later) {
            return new Entry(later.command.or(() -> command), later.disabled.or(() -> disabled),
                    later.settings.or(() -> settings), later.init.or(() -> init));
        }

        boolean off() {
            return disabled.orElse(false);
        }
    }

    /** What a file says, and what could not be read. */
    record Read(ServerConfig config, List<String> problems) {
        Read {
            Objects.requireNonNull(config, "config");
            problems = List.copyOf(problems);
        }
    }

    /** {@code language}'s entry, {@link Entry#NONE} if none. */
    Entry of(String language) {
        return entries.getOrDefault(language, Entry.NONE);
    }

    /** This configuration with {@code later}'s on top, field by field. */
    ServerConfig then(ServerConfig later) {
        var out = new LinkedHashMap<>(entries);
        later.entries.forEach((k, v) -> out.merge(k, v, Entry::then));
        return new ServerConfig(out);
    }

    /** The configuration {@code json} describes; a blank text is {@link #EMPTY}. */
    static Read parse(String json) {
        if (json.isBlank()) {
            return new Read(EMPTY, List.of());
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            return new Read(EMPTY, List.of("not JSON: " + e.getMessage()));
        }
        if (!root.isJsonObject()) {
            return new Read(EMPTY, List.of("not a JSON object"));
        }
        var servers = root.getAsJsonObject().get("languageServers");
        if (servers == null) {
            return new Read(EMPTY, List.of("no \"languageServers\" object"));
        }
        if (!servers.isJsonObject()) {
            return new Read(EMPTY, List.of("\"languageServers\" is not an object"));
        }
        var out = new LinkedHashMap<String, Entry>();
        var problems = new ArrayList<String>();
        for (var e : servers.getAsJsonObject().entrySet()) {
            var name = e.getKey();
            if (!e.getValue().isJsonObject()) {
                problems.add(name + ": not an object");
                continue;
            }
            var o = e.getValue().getAsJsonObject();
            Optional<List<String>> command = Optional.empty();
            if (o.has("command")) {
                command = strings(o.get("command"));
                if (command.isEmpty()) {
                    problems.add(name + ": \"command\" is not a list of words");
                }
            }
            Optional<Boolean> disabled = Optional.empty();
            if (o.has("disabled")) {
                var d = o.get("disabled");
                if (d.isJsonPrimitive() && d.getAsJsonPrimitive().isBoolean()) {
                    disabled = Optional.of(d.getAsBoolean());
                } else {
                    problems.add(name + ": \"disabled\" is not true or false");
                }
            }
            var settings = Optional.ofNullable(o.get("settings")).map(GSON::toJson);
            var init = Optional.ofNullable(o.get("initializationOptions")).map(GSON::toJson);
            out.put(name, new Entry(command, disabled, settings, init));
        }
        return new Read(new ServerConfig(out), problems);
    }

    private static Optional<List<String>> strings(JsonElement e) {
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && !e.getAsString().isBlank()) {
            return Optional.of(List.of(e.getAsString().strip().split("\\s+")));
        }
        if (!e.isJsonArray() || e.getAsJsonArray().isEmpty()) {
            return Optional.empty();
        }
        var out = new ArrayList<String>();
        for (var w : e.getAsJsonArray()) {
            if (!w.isJsonPrimitive() || !w.getAsJsonPrimitive().isString()) {
                return Optional.empty();
            }
            out.add(w.getAsString());
        }
        return Optional.of(out);
    }

    /** This configuration as a file {@link #parse} reads. */
    String render() {
        var servers = new JsonObject();
        entries.forEach((name, e) -> {
            var o = new JsonObject();
            e.command().ifPresent(c -> o.add("command", GSON.toJsonTree(c)));
            e.disabled().ifPresent(d -> o.addProperty("disabled", d));
            e.settings().ifPresent(s -> o.add("settings", JsonParser.parseString(s)));
            e.init().ifPresent(s -> o.add("initializationOptions", JsonParser.parseString(s)));
            servers.add(name, o);
        });
        var root = new JsonObject();
        root.add("languageServers", servers);
        return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root);
    }

    /**
     * The value at {@code section} ({@code "python.analysis"}, dots between keys) of {@code language}'s settings, as
     * a server asks for it with {@code workspace/configuration}; the whole settings for an empty section; empty when
     * it is not there.
     */
    Optional<JsonElement> section(String language, String section) {
        var settings = of(language).settings();
        if (settings.isEmpty()) {
            return Optional.empty();
        }
        JsonElement at = JsonParser.parseString(settings.get());
        if (section == null || section.isEmpty()) {
            return Optional.of(at);
        }
        for (var key : section.split("\\.")) {
            if (!at.isJsonObject() || !at.getAsJsonObject().has(key)) {
                return Optional.empty();
            }
            at = at.getAsJsonObject().get(key);
        }
        return Optional.of(at);
    }
}
