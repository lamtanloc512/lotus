package lotus.pad;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * The project configuration files the user trusts to start programs, each by its path and the SHA-256 of the text the
 * user trusted: a file that changed since is not trusted until the user is asked again. Kept in
 * {@code ~/.lotuspad/trusted.json} ({@link TrustFile}).
 *
 * <p>A project's configuration is used in two parts. What only tunes Lotuspad or a server (a server's settings and
 * initialization options, turning it off, where it comes from; the editor's settings) applies at once. What names a
 * program to run (a language server's {@code command}; the terminal's shell, environment and the activation of the
 * project's Python environment) applies only while its file is trusted; until then the user's own configuration and
 * the built-in defaults stand in. Value type; pure.
 *
 * <p>Laws ({@code TrustLawsTest}): {@code parse(render(t))} is {@code t}; an untrusted project file never contributes a
 * command, and always contributes its safe parts; a trusted one is laid over the user's as it is; no project file leaves
 * the user's configuration as it is; a file trusted and then changed is untrusted; trusting one file trusts no other;
 * an untrusted project's settings never set a key that runs a program, and a trusted one's are kept whole.
 *
 * @param grants the hash of the trusted text, by the file's absolute, normalised path
 */
record Trust(Map<Path, String> grants) {

    /** Nothing trusted. */
    static final Trust NONE = new Trust(Map.of());

    /** The record's file name, in {@code ~/.lotuspad}. */
    static final String FILE = "trusted.json";

    /** The project settings ({@code .lotuspad/settings.json}) that start a program or run a script in the terminal. */
    static final Set<String> RUNS = Set.of(TerminalSettings.SHELL, TerminalSettings.ENV, TerminalSettings.DETECT_VENV);

    Trust {
        var copy = new TreeMap<Path, String>();
        grants.forEach((file, hash) -> copy.put(normal(file), Objects.requireNonNull(hash, "hash")));
        grants = java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * A configuration file as it was read: its absolute, normalised path and the SHA-256 of its text.
     *
     * @param file the file
     * @param hash the hash of its text, lower-case hex
     */
    record Source(Path file, String hash) {
        Source {
            file = normal(file);
            Objects.requireNonNull(hash, "hash");
        }

        /** {@code file} holding {@code text}. */
        static Source of(Path file, String text) {
            return new Source(file, Trust.hash(text));
        }
    }

    /**
     * A program a project's configuration would run.
     *
     * @param where what sets it: {@code "java server"}, {@code "terminal.shell"}
     * @param what  the command or value, as the file has it
     */
    record Program(String where, String what) {
        Program {
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(what, "what");
        }
    }

    /**
     * What to ask the user: whether to trust {@code source}, which would run {@code programs}.
     *
     * @param source   the file as read
     * @param programs what it would run; never empty
     */
    record Question(Source source, List<Program> programs) {
        Question {
            Objects.requireNonNull(source, "source");
            programs = List.copyOf(programs);
            if (programs.isEmpty()) {
                throw new IllegalArgumentException("nothing to ask about " + source.file());
            }
        }
    }

    /** The SHA-256 of {@code text}'s UTF-8 bytes, lower-case hex. */
    static String hash(String text) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }

    private static Path normal(Path file) {
        return file.toAbsolutePath().normalize();
    }

    /** Whether the user trusted {@code source}'s file with this very text. */
    boolean trusts(Source source) {
        return source.hash().equals(grants.get(source.file()));
    }

    /** This record with {@code source} trusted, in place of any earlier text of its file. */
    Trust grant(Source source) {
        var out = new LinkedHashMap<>(grants);
        out.put(source.file(), source.hash());
        return new Trust(out);
    }

    /**
     * The servers' configuration for a project: the user's {@code user}, then the project file {@code source}'s
     * {@code project} on top, whole when the file is trusted, else without its commands ({@link ServerConfig#safe}).
     */
    ServerConfig servers(ServerConfig user, ServerConfig project, Source source) {
        return user.then(trusts(source) ? project : project.safe());
    }

    /** The project settings {@code values} of the file {@code source} that apply: all when it is trusted, else those not in {@link #RUNS}. */
    Map<String, String> settings(Map<String, String> values, Source source) {
        if (trusts(source)) {
            return values;
        }
        var out = new LinkedHashMap<>(values);
        out.keySet().removeAll(RUNS);
        return out;
    }

    /** The programs a project's settings {@code values} would run: a shell, an environment, Python's activation. */
    static List<Program> programs(Map<String, String> values) {
        var out = new ArrayList<Program>();
        for (var key : List.of(TerminalSettings.SHELL, TerminalSettings.ENV)) {
            var v = values.getOrDefault(key, "");
            if (!v.isBlank()) {
                out.add(new Program(key, v.strip()));
            }
        }
        if (values.getOrDefault(TerminalSettings.DETECT_VENV, "off").equals("on")) {
            out.add(new Program(TerminalSettings.DETECT_VENV, "on: new terminals run the project's activate script"));
        }
        return out;
    }

    /** The record {@code json} describes; what cannot be read is left out, and a text that is no record is {@link #NONE}. */
    static Trust parse(String json) {
        try {
            var root = JsonParser.parseString(json);
            if (!root.isJsonObject() || !root.getAsJsonObject().has("trusted")
                    || !root.getAsJsonObject().get("trusted").isJsonArray()) {
                return NONE;
            }
            var out = new LinkedHashMap<Path, String>();
            for (var e : root.getAsJsonObject().getAsJsonArray("trusted")) {
                if (!e.isJsonObject()) {
                    continue;
                }
                var o = e.getAsJsonObject();
                var file = o.get("file");
                var hash = o.get("sha256");
                if (file == null || hash == null || !file.isJsonPrimitive() || !hash.isJsonPrimitive()) {
                    continue;
                }
                try {
                    out.put(Path.of(file.getAsString()), hash.getAsString());
                } catch (java.nio.file.InvalidPathException bad) {
                    continue;
                }
            }
            return new Trust(out);
        } catch (RuntimeException notJson) {
            return NONE;
        }
    }

    /** This record as a file {@link #parse} reads. */
    String render() {
        var list = new JsonArray();
        grants.forEach((file, hash) -> {
            var o = new JsonObject();
            o.addProperty("file", file.toString());
            o.addProperty("sha256", hash);
            list.add(o);
        });
        var root = new JsonObject();
        root.addProperty("about", "Project configuration files you trusted to run programs, by the SHA-256 of the"
                + " text you trusted. A file that changed is asked about again.");
        root.add("trusted", list);
        return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root);
    }
}
