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
 * {@code .lotuspad/servers.json}, which wins field by field (its commands only once the user trusts it, {@link Trust}).
 * {@code "source"} says where a server comes from:
 * {@code "auto"} (the one on the {@code PATH}, else the one Lotuspad manages), {@code "path"} or {@code "managed"} (the
 * one Lotuspad downloaded, see {@code ManagedServers}); {@code "autoInstall": false} stops Lotuspad fetching built-in
 * servers when a file opens.
 *
 * <pre>{@code
 * {"autoInstall": true,
 *  "languageServers": {
 *   "python": {"command": ["basedpyright-langserver", "--stdio"],
 *              "settings": {"basedpyright": {"analysis": {"typeCheckingMode": "strict"}}}},
 *   "java": {"source": "managed"},
 *   "go": {"disabled": true}}}
 * }</pre>
 *
 * Value type; pure (settings are kept as compact JSON text).
 *
 * <p>Laws ({@code ServerConfigLawsTest}): {@code parse(render(c))} is {@code c} with no problems;
 * {@link #then} is associative with {@link #EMPTY} its unit on both sides; a field the later file sets wins.
 *
 * @param entries     each language's entry, by the protocol's language id
 * @param autoInstall whether Lotuspad fetches a built-in server when a file opens and none is found; unset is yes
 */
record ServerConfig(Map<String, Entry> entries, Optional<Boolean> autoInstall) {

    /** Nothing set: every server as Lotuspad finds it. */
    static final ServerConfig EMPTY = new ServerConfig(Map.of(), Optional.empty());

    /** Where a language's server comes from. */
    enum Source {
        /** The one on the {@code PATH}, else the one Lotuspad manages. */
        AUTO,
        /** Only the one on the {@code PATH}. */
        PATH,
        /** Only the one Lotuspad downloaded. */
        MANAGED;

        /** The word the file uses. */
        String word() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        static Optional<Source> of(String word) {
            for (var s : values()) {
                if (s.word().equals(word)) {
                    return Optional.of(s);
                }
            }
            return Optional.empty();
        }
    }

    /** The file's name, in {@code ~/.lotuspad} and in a project's {@code .lotuspad}. */
    static final String FILE = "servers.json";

    private static final Gson GSON = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();

    /** Settings with no say on automatic installs. */
    ServerConfig(Map<String, Entry> entries) {
        this(entries, Optional.empty());
    }

    ServerConfig {
        Objects.requireNonNull(autoInstall, "autoInstall");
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
     * @param source   where the server comes from
     */
    record Entry(Optional<List<String>> command, Optional<Boolean> disabled, Optional<String> settings,
                 Optional<String> init, Optional<Source> source) {

        /** Sets nothing. */
        static final Entry NONE = new Entry(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        /** An entry that does not say where the server comes from. */
        Entry(Optional<List<String>> command, Optional<Boolean> disabled, Optional<String> settings,
              Optional<String> init) {
            this(command, disabled, settings, init, Optional.empty());
        }

        /** This entry with its source {@code s}. */
        Entry source(Source s) {
            return new Entry(command, disabled, settings, init, Optional.of(s));
        }

        /** Where the server comes from: {@link Source#AUTO} unless said. */
        Source origin() {
            return source.orElse(Source.AUTO);
        }

        Entry {
            Objects.requireNonNull(source, "source");
            command = command.map(List::copyOf).filter(c -> !c.isEmpty());
            Objects.requireNonNull(disabled, "disabled");
            Objects.requireNonNull(settings, "settings");
            Objects.requireNonNull(init, "init");
        }

        /** This entry with what {@code later} sets on top. */
        Entry then(Entry later) {
            return new Entry(later.command.or(() -> command), later.disabled.or(() -> disabled),
                    later.settings.or(() -> settings), later.init.or(() -> init), later.source.or(() -> source));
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

    /** Whether built-in servers are fetched when needed: yes unless the file says no. */
    boolean installsByItself() {
        return autoInstall.orElse(true);
    }

    /** This configuration with {@code language}'s source {@code s}. */
    ServerConfig withSource(String language, Source s) {
        var out = new LinkedHashMap<>(entries);
        out.put(language, of(language).source(s));
        return new ServerConfig(out, autoInstall);
    }

    /** This configuration with automatic installs on or off. */
    ServerConfig withAutoInstall(boolean on) {
        return new ServerConfig(entries, Optional.of(on));
    }

    /** {@code language}'s entry, {@link Entry#NONE} if none. */
    Entry of(String language) {
        return entries.getOrDefault(language, Entry.NONE);
    }

    /**
     * This configuration without the commands, the one part that names a program to run: what an untrusted project's
     * file may set ({@link Trust}). Laws: it names no program, and it is this configuration when that names none.
     */
    ServerConfig safe() {
        var out = new LinkedHashMap<String, Entry>();
        entries.forEach((k, e) -> out.put(k, new Entry(Optional.empty(), e.disabled(), e.settings(), e.init(),
                e.source())));
        return new ServerConfig(out, autoInstall);
    }

    /** The programs this configuration names, one per language that has a command, as {@code "java server"} and its words. */
    List<Trust.Program> programs() {
        var out = new ArrayList<Trust.Program>();
        entries.forEach((k, e) -> e.command().ifPresent(c -> out.add(new Trust.Program(k + " server",
                String.join(" ", c)))));
        return out;
    }

    /** This configuration with {@code later}'s on top, field by field. */
    ServerConfig then(ServerConfig later) {
        var out = new LinkedHashMap<>(entries);
        later.entries.forEach((k, v) -> out.merge(k, v, Entry::then));
        return new ServerConfig(out, later.autoInstall.or(() -> autoInstall));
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
        Optional<Boolean> auto = Optional.empty();
        var problemsOfRoot = new ArrayList<String>();
        var autoField = root.getAsJsonObject().get("autoInstall");
        if (autoField != null) {
            if (autoField.isJsonPrimitive() && autoField.getAsJsonPrimitive().isBoolean()) {
                auto = Optional.of(autoField.getAsBoolean());
            } else {
                problemsOfRoot.add("\"autoInstall\" is not true or false");
            }
        }
        var servers = root.getAsJsonObject().get("languageServers");
        if (servers == null && auto.isPresent()) {
            return new Read(new ServerConfig(Map.of(), auto), problemsOfRoot);
        }
        if (servers == null) {
            return new Read(EMPTY, List.of("no \"languageServers\" object"));
        }
        if (!servers.isJsonObject()) {
            return new Read(EMPTY, List.of("\"languageServers\" is not an object"));
        }
        var out = new LinkedHashMap<String, Entry>();
        var problems = new ArrayList<String>(problemsOfRoot);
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
            Optional<Source> source = Optional.empty();
            if (o.has("source")) {
                var word = o.get("source");
                source = word.isJsonPrimitive() && word.getAsJsonPrimitive().isString()
                        ? Source.of(word.getAsString()) : Optional.empty();
                if (source.isEmpty()) {
                    problems.add(name + ": \"source\" is not auto, path or managed");
                }
            }
            out.put(name, new Entry(command, disabled, settings, init, source));
        }
        return new Read(new ServerConfig(out, auto), problems);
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
            e.source().ifPresent(s -> o.addProperty("source", s.word()));
            servers.add(name, o);
        });
        var root = new JsonObject();
        autoInstall.ifPresent(a -> root.addProperty("autoInstall", a));
        root.add("languageServers", servers);
        return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root);
    }

    /**
     * Settings a server is given under the files' own, by language. Metals imports the build by itself: Lotuspad answers
     * no {@code window/showMessageRequest}, and Metals takes the empty answer to "Import build?" as a refusal, which
     * leaves every file without a build target.
     */
    static final Map<String, String> DEFAULT_SETTINGS = Map.of("scala", "{\"metals\":{\"autoImportBuilds\":\"all\"}}");

    /** {@code top} laid over {@code base}: objects merge key by key, anything else is {@code top}. */
    private static JsonElement under(JsonElement base, JsonElement top) {
        if (!base.isJsonObject() || !top.isJsonObject()) {
            return top;
        }
        var out = base.getAsJsonObject().deepCopy();
        top.getAsJsonObject().entrySet().forEach(e ->
                out.add(e.getKey(), out.has(e.getKey()) ? under(out.get(e.getKey()), e.getValue()) : e.getValue()));
        return out;
    }

    /**
     * The value at {@code section} ({@code "python.analysis"}, dots between keys) of {@code language}'s settings over
     * its {@link #DEFAULT_SETTINGS}, as a server asks for it with {@code workspace/configuration}; the whole settings for
     * an empty section; empty when it is not there.
     */
    Optional<JsonElement> section(String language, String section) {
        var given = of(language).settings().map(JsonParser::parseString);
        var fallback = Optional.ofNullable(DEFAULT_SETTINGS.get(language)).map(JsonParser::parseString);
        var settings = given.map(g -> fallback.map(d -> under(d, g)).orElse(g)).or(() -> fallback);
        if (settings.isEmpty()) {
            return Optional.empty();
        }
        JsonElement at = settings.get();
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
