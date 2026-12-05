package lotus.agent.codex;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What Codex's {@code workspace-write} sandbox lets it write beside the folder, read from and written to the text of
 * its {@code config.toml}: the {@code writable_roots} of its {@code [sandbox_workspace_write]} table. The sandbox keeps
 * a repository's {@code .git} read-only, so a branch, a worktree or a commit fails until that folder is one of them
 * ({@link lotus.agent.SandboxWrites}). Pure functions on text.
 *
 * <p>Laws: {@code roots(allow(t, r))} is {@code roots(t)} with {@code r} added at the end when it was not there;
 * {@code allow} is idempotent; every line of {@code t} outside the {@code writable_roots} entry is kept, in order.
 */
public final class CodexSandbox {

    /** The table Codex reads its {@code workspace-write} settings from. */
    public static final String TABLE = "sandbox_workspace_write";

    private static final Pattern HEADER = Pattern.compile("^\\s*\\[\\s*([^\\]]+?)\\s*]\\s*(#.*)?$");
    private static final Pattern KEY = Pattern.compile("^\\s*writable_roots\\s*=");
    private static final Pattern DOTTED = Pattern.compile("^\\s*" + TABLE + "\\s*\\.\\s*writable_roots\\s*=");
    private static final Pattern INLINE = Pattern.compile("^\\s*" + TABLE + "\\s*=");

    private CodexSandbox() {
    }

    /** The folders {@code toml} lets the {@code workspace-write} sandbox write besides the workspace, in order. */
    public static List<String> roots(String toml) {
        return entry(lines(toml)).map(e -> strings(e.value())).orElse(List.of());
    }

    /**
     * {@code toml} letting the sandbox write {@code root} too: the entry rewritten on one line, or a new
     * {@code [sandbox_workspace_write]} table (or an entry in the one there is) when it has none. Empty when the table
     * is an inline table, which only a person should rewrite.
     */
    public static Optional<String> allow(String toml, String root) {
        Objects.requireNonNull(root, "root");
        var lines = lines(toml);
        if (lines.stream().anyMatch(l -> INLINE.matcher(l).find())) {
            return Optional.empty();
        }
        var found = entry(lines);
        if (found.isPresent()) {
            var e = found.get();
            var roots = strings(e.value());
            if (roots.contains(root)) {
                return Optional.of(toml);
            }
            var all = new ArrayList<>(roots);
            all.add(root);
            var out = new ArrayList<>(lines.subList(0, e.first()));
            out.add(e.key() + render(all));
            out.addAll(lines.subList(e.last() + 1, lines.size()));
            return Optional.of(join(out, toml));
        }
        var entry = "writable_roots = " + render(List.of(root));
        var out = new ArrayList<>(lines);
        int table = header(lines);
        if (table >= 0) {
            out.add(table + 1, entry);
        } else {
            while (!out.isEmpty() && out.getLast().isBlank()) {
                out.removeLast();
            }
            if (!out.isEmpty()) {
                out.add("");
            }
            out.add("[" + TABLE + "]");
            out.add(entry);
        }
        return Optional.of(join(out, toml));
    }

    /** {@code roots} as a TOML array of basic strings. */
    static String render(List<String> roots) {
        var b = new StringBuilder("[");
        for (int i = 0; i < roots.size(); i++) {
            b.append(i == 0 ? "" : ", ").append('"');
            roots.get(i).codePoints().forEach(c -> {
                switch (c) {
                    case '"' -> b.append("\\\"");
                    case '\\' -> b.append("\\\\");
                    case '\n' -> b.append("\\n");
                    case '\r' -> b.append("\\r");
                    case '\t' -> b.append("\\t");
                    default -> {
                        if (c < 0x20 || c == 0x7f) {
                            b.append("\\u%04X".formatted(c));
                        } else {
                            b.appendCodePoint(c);
                        }
                    }
                }
            });
            b.append('"');
        }
        return b.append(']').toString();
    }

    /** The {@code writable_roots} entry: its lines {@code first} to {@code last}, its key up to the value, its value. */
    private record Entry(int first, int last, String key, String value) {
    }

    private static Optional<Entry> entry(List<String> lines) {
        String table = "";
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var h = HEADER.matcher(line);
            if (h.matches()) {
                table = h.group(1).replaceAll("\\s", "");
                continue;
            }
            var at = table.equals(TABLE) ? KEY.matcher(line) : table.isEmpty() ? DOTTED.matcher(line) : null;
            if (at != null && at.find()) {
                var value = new StringBuilder(line.substring(at.end()));
                int last = i;
                while (!closed(value.toString()) && last + 1 < lines.size()) {
                    value.append('\n').append(lines.get(++last));
                }
                return Optional.of(new Entry(i, last, line.substring(0, at.end()).stripTrailing() + " ", value.toString()));
            }
        }
        return Optional.empty();
    }

    private static int header(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            var h = HEADER.matcher(lines.get(i));
            if (h.matches() && h.group(1).replaceAll("\\s", "").equals(TABLE)) {
                return i;
            }
        }
        return -1;
    }

    /** Whether {@code value} holds a whole array: its brackets closed outside strings and comments. */
    private static boolean closed(String value) {
        int depth = 0;
        boolean opened = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\'') {
                i = end(value, i);
            } else if (c == '#') {
                while (i + 1 < value.length() && value.charAt(i + 1) != '\n') {
                    i++;
                }
            } else if (c == '[') {
                depth++;
                opened = true;
            } else if (c == ']') {
                depth--;
            }
        }
        return opened ? depth <= 0 : !value.isBlank();
    }

    /** The strings in a TOML array's text, basic and literal, in order. */
    private static List<String> strings(String value) {
        var out = new ArrayList<String>();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '#') {
                while (i + 1 < value.length() && value.charAt(i + 1) != '\n') {
                    i++;
                }
            } else if (c == '"' || c == '\'') {
                int stop = end(value, i);
                var body = value.substring(i + 1, Math.min(stop, value.length()));
                out.add(c == '"' ? unescape(body) : body);
                i = stop;
            }
        }
        return List.copyOf(out);
    }

    /** Where the string that opens at {@code i} closes ({@code value.length()} when it never does). */
    private static int end(String value, int i) {
        char quote = value.charAt(i);
        for (int j = i + 1; j < value.length(); j++) {
            char c = value.charAt(j);
            if (quote == '"' && c == '\\') {
                j++;
            } else if (c == quote) {
                return j;
            }
        }
        return value.length();
    }

    private static String unescape(String body) {
        var b = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c != '\\' || i + 1 >= body.length()) {
                b.append(c);
                continue;
            }
            char e = body.charAt(++i);
            switch (e) {
                case 'n' -> b.append('\n');
                case 'r' -> b.append('\r');
                case 't' -> b.append('\t');
                case 'b' -> b.append('\b');
                case 'f' -> b.append('\f');
                case 'u', 'U' -> {
                    int n = e == 'u' ? 4 : 8;
                    var hex = i + n < body.length() ? body.substring(i + 1, i + 1 + n) : "";
                    if (hex.matches("[0-9A-Fa-f]+") && Character.isValidCodePoint(Integer.parseInt(hex, 16))) {
                        b.appendCodePoint(Integer.parseInt(hex, 16));
                        i += n;
                    } else {
                        b.append(e);
                    }
                }
                default -> b.append(e);
            }
        }
        return b.toString();
    }

    private static List<String> lines(String toml) {
        return toml.isEmpty() ? List.of() : List.of(toml.split("\r?\n", -1));
    }

    private static String join(List<String> lines, String like) {
        var text = String.join(like.contains("\r\n") ? "\r\n" : "\n", lines);
        return text.endsWith("\n") || text.isEmpty() ? text : text + "\n";
    }
}
