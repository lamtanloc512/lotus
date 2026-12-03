package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * {@code .editorconfig} files (task 5.11, <a href="https://spec.editorconfig.org">the specification</a>): parsed and
 * resolved for a file purely; {@link #lookup} reads the files from the file's folder up to the first that says
 * {@code root = true}.
 *
 * <p>Value: a parsed file is its sections in order, each a glob and its properties.
 */
record EditorConfig(boolean root, List<Section> sections) {

    EditorConfig {
        sections = List.copyOf(sections);
    }

    /** One {@code [glob]} and its properties, keys lower case. */
    record Section(String glob, Map<String, String> properties) {
        Section {
            Objects.requireNonNull(glob, "glob");
            properties = Map.copyOf(properties);
        }
    }

    /**
     * {@code text} as an {@code .editorconfig} file: comments ({@code #} or {@code ;} starting a line) and lines it
     * cannot read are skipped; keys are lower case, and so are the values of the properties the specification
     * names. Pure; never throws.
     */
    static EditorConfig parse(String text) {
        boolean root = false;
        var sections = new ArrayList<Section>();
        String glob = null;
        var props = new LinkedHashMap<String, String>();
        for (var raw : text.split("\r\n|\r|\n", -1)) {
            var line = raw.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                if (glob != null) {
                    sections.add(new Section(glob, props));
                }
                glob = line.substring(1, line.length() - 1);
                props = new LinkedHashMap<>();
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            var key = line.substring(0, eq).strip().toLowerCase(Locale.ROOT);
            var value = line.substring(eq + 1).strip();
            if (KNOWN.contains(key)) {
                value = value.toLowerCase(Locale.ROOT);
            }
            if (glob == null) {
                if (key.equals("root")) {
                    root = value.equalsIgnoreCase("true");
                }
            } else {
                props.put(key, value);
            }
        }
        if (glob != null) {
            sections.add(new Section(glob, props));
        }
        return new EditorConfig(root, sections);
    }

    private static final List<String> KNOWN = List.of("root", "indent_style", "indent_size", "tab_width",
            "end_of_line", "charset", "trim_trailing_whitespace", "insert_final_newline");

    /**
     * The properties for {@code relative}, the file's path from this file's folder with {@code /}: every section
     * that matches, later ones over earlier ones. Pure.
     */
    Map<String, String> properties(String relative) {
        var out = new LinkedHashMap<String, String>();
        for (var s : sections) {
            if (matches(s.glob(), relative)) {
                out.putAll(s.properties());
            }
        }
        return out;
    }

    /**
     * Whether {@code glob} matches {@code path} (relative, with {@code /}): a glob without {@code /} matches the
     * name in any folder; {@code *} is any run of characters but {@code /}, {@code **} any run, {@code ?} one
     * character but {@code /}, {@code [abc]} and {@code [!abc]} sets, {@code {a,b}} choices and {@code {1..9}} a
     * range of whole numbers. A glob it cannot read matches nothing.
     */
    static boolean matches(String glob, String path) {
        var g = glob;
        if (g.startsWith("/")) {
            g = g.substring(1);
        } else if (!g.contains("/")) {
            g = "**/" + g;
        }
        try {
            return Pattern.compile(regex(g)).matcher(path).matches();
        } catch (IllegalArgumentException e) { // PatternSyntaxException among them
            return false;
        }
    }

    private static String regex(String g) {
        var out = new StringBuilder();
        int braces = 0;
        for (int i = 0; i < g.length(); i++) {
            char c = g.charAt(i);
            switch (c) {
                case '\\' -> {
                    if (i + 1 < g.length()) {
                        out.append(Pattern.quote(String.valueOf(g.charAt(++i))));
                    }
                }
                case '*' -> {
                    if (i + 1 < g.length() && g.charAt(i + 1) == '*') {
                        i++;
                        if (i + 1 < g.length() && g.charAt(i + 1) == '/') { // **/ is zero or more folders
                            i++;
                            out.append("(?:.*/)?");
                        } else {
                            out.append(".*");
                        }
                    } else {
                        out.append("[^/]*");
                    }
                }
                case '?' -> out.append("[^/]");
                case '[' -> {
                    int end = g.indexOf(']', i + 1);
                    if (end < 0 || g.substring(i, end).contains("/")) {
                        out.append("\\[");
                    } else {
                        var set = g.substring(i + 1, end);
                        boolean not = set.startsWith("!");
                        if (not) {
                            set = set.substring(1);
                        }
                        out.append('[').append(not ? "^" : "").append(set.replace("\\", "\\\\").replace("[", "\\["))
                                .append(']');
                        i = end;
                    }
                }
                case '{' -> {
                    int end = g.indexOf('}', i + 1);
                    var inside = end < 0 ? "" : g.substring(i + 1, end);
                    var range = java.util.regex.Pattern.compile("([+-]?\\d+)\\.\\.([+-]?\\d+)").matcher(inside);
                    if (end > 0 && range.matches()) {
                        long a = Long.parseLong(range.group(1));
                        long b = Long.parseLong(range.group(2));
                        var nums = new ArrayList<String>();
                        for (long n = Math.min(a, b); n <= Math.max(a, b) && nums.size() < 10_000; n++) {
                            nums.add(Long.toString(n));
                        }
                        out.append("(?:").append(String.join("|", nums)).append(')');
                        i = end;
                    } else if (end > 0 && inside.contains(",")) {
                        braces++;
                        out.append("(?:");
                    } else {
                        out.append("\\{");
                    }
                }
                case ',' -> out.append(braces > 0 ? "|" : ",");
                case '}' -> {
                    if (braces > 0) {
                        braces--;
                        out.append(')');
                    } else {
                        out.append("\\}");
                    }
                }
                default -> out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (braces > 0) {
            throw new IllegalArgumentException("unclosed brace");
        }
        return out.toString();
    }

    /**
     * The properties for {@code file} from {@code configs}, each a folder and the file found there, nearest first:
     * nearer files over farther ones, none past the first that is a root. {@code unset} takes a property away.
     */
    static Map<String, String> resolve(Path file, List<Map.Entry<Path, EditorConfig>> configs) {
        var chain = new ArrayList<Map.Entry<Path, EditorConfig>>();
        for (var c : configs) {
            chain.add(c);
            if (c.getValue().root()) {
                break;
            }
        }
        var out = new HashMap<String, String>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            var dir = chain.get(i).getKey();
            if (!file.startsWith(dir)) {
                continue;
            }
            var relative = dir.relativize(file).toString().replace('\\', '/');
            out.putAll(chain.get(i).getValue().properties(relative));
        }
        out.values().removeIf("unset"::equals);
        return Map.copyOf(out);
    }

    /** The indent the properties ask for, when they say how to indent. */
    static Optional<lotus.api.Indent> indent(Map<String, String> p, lotus.api.Indent like) {
        var style = p.get("indent_style");
        var size = p.get("indent_size");
        if ("tab".equals(style)) {
            return Optional.of(like.unit(lotus.api.Indent.TABS));
        }
        int n = number(size).or(() -> number(p.get("tab_width"))).orElse(-1);
        if ("space".equals(style) || (style == null && n > 0)) {
            int columns = n > 0 ? n : like.tabs() ? lotus.api.Indent.TAB_COLUMNS : like.columns();
            return Optional.of(like.unit(lotus.api.Indent.spaces(Math.clamp(columns, 1, 8))));
        }
        return Optional.empty();
    }

    private static Optional<Integer> number(String s) {
        try {
            return s == null ? Optional.empty() : Optional.of(Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** The line end the properties ask for. */
    static Optional<Disk.Eol> eol(Map<String, String> p) {
        return switch (p.getOrDefault("end_of_line", "")) {
            case "lf" -> Optional.of(Disk.Eol.LF);
            case "crlf" -> Optional.of(Disk.Eol.CRLF);
            default -> Optional.empty();
        };
    }

    /**
     * The character set the properties ask for, as a Java charset name: {@code latin1}, {@code utf-8},
     * {@code utf-8-bom} (UTF-8; a mark the text holds is kept), {@code utf-16be} or {@code utf-16le}.
     */
    static Optional<String> charset(Map<String, String> p) {
        return switch (p.getOrDefault("charset", "")) {
            case "latin1" -> Optional.of("ISO-8859-1");
            case "utf-8", "utf-8-bom" -> Optional.of(Disk.UTF_8);
            case "utf-16be" -> Optional.of("UTF-16BE");
            case "utf-16le" -> Optional.of("UTF-16LE");
            default -> Optional.empty();
        };
    }

    /** A yes or no property: present only when it says {@code true} or {@code false}. */
    static Optional<Boolean> flag(Map<String, String> p, String key) {
        return switch (p.getOrDefault(key, "")) {
            case "true" -> Optional.of(true);
            case "false" -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    /**
     * Reads the {@code .editorconfig} files that apply to {@code file}: in its folder and each one above, nearest
     * first, until one is a root or the file system ends. A file it cannot read is left out.
     */
    static Map<String, String> lookup(Path file) {
        var configs = new ArrayList<Map.Entry<Path, EditorConfig>>();
        var abs = file.toAbsolutePath().normalize();
        for (var dir = abs.getParent(); dir != null; dir = dir.getParent()) {
            var f = dir.resolve(".editorconfig");
            if (Files.isRegularFile(f)) {
                try {
                    var c = parse(Files.readString(f));
                    configs.add(Map.entry(dir, c));
                    if (c.root()) {
                        break;
                    }
                } catch (IOException | java.io.UncheckedIOException e) {
                    // unreadable: as if it were not there
                }
            }
        }
        return resolve(abs, configs);
    }
}
