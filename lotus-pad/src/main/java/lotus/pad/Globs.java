package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A list of globs that leaves files and folders out ({@code file_scan_exclusions}), matched against a path relative to
 * the open folder with {@code /} between its names. A glob with no slash matches a name at any depth ({@code *.log});
 * one with a slash matches from the folder's top, {@code **} standing for any number of folders, none included
 * ({@code **}{@code /.git} is {@code .git} anywhere). {@code *} and {@code ?} stay within a name; {@code [abc]},
 * {@code [!abc]} and {@code {a,b}} are as usual. A path is left out when it or a folder it is in matches. Value type.
 *
 * <p>Laws ({@code GlobsLawsTest}): what a folder's exclusion leaves out includes everything in it; no globs leave
 * nothing out; a glob of a plain name leaves that name out at any depth.
 *
 * @param patterns each glob as a regular expression over a whole relative path
 */
record Globs(List<Pattern> patterns) {

    static final Globs NONE = new Globs(List.of());

    Globs {
        patterns = List.copyOf(patterns);
    }

    /** The globs of {@code list}, items split by the commas outside braces; blank items are dropped. */
    static Globs of(String list) {
        var out = new ArrayList<Pattern>();
        for (var item : items(list)) {
            out.add(Pattern.compile(regex(item)));
        }
        return new Globs(out);
    }

    private static List<String> items(String list) {
        var out = new ArrayList<String>();
        int depth = 0;
        int from = 0;
        for (int i = 0; i <= list.length(); i++) {
            char c = i < list.length() ? list.charAt(i) : ',';
            if (c == '{') {
                depth++;
            } else if (c == '}' && depth > 0) {
                depth--;
            } else if (c == ',' && (depth == 0 || i == list.length())) {
                var item = list.substring(from, i).strip();
                if (!item.isEmpty()) {
                    out.add(item);
                }
                from = i + 1;
                depth = 0;
            }
        }
        return out;
    }

    /** Whether {@code relative} ({@code src/a/B.java}), or a folder it is in, matches one of the globs. */
    boolean excludes(String relative) {
        if (patterns.isEmpty()) {
            return false;
        }
        var path = relative.replace('\\', '/');
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.isEmpty()) {
            return false;
        }
        for (int end = path.indexOf('/'); ; end = path.indexOf('/', end + 1)) {
            var prefix = end < 0 ? path : path.substring(0, end);
            for (var p : patterns) {
                if (p.matcher(prefix).matches()) {
                    return true;
                }
            }
            if (end < 0) {
                return false;
            }
        }
    }

    private static String regex(String glob) {
        var g = glob.replace('\\', '/');
        if (g.endsWith("/")) {
            g = g.substring(0, g.length() - 1);
        }
        boolean anywhere = g.indexOf('/') < 0;
        if (g.startsWith("/")) {
            g = g.substring(1);
        }
        var out = new StringBuilder(anywhere ? "(?:.*/)?" : "");
        int braces = 0;
        for (int i = 0; i < g.length(); i++) {
            char c = g.charAt(i);
            switch (c) {
                case '*' -> {
                    if (i + 1 < g.length() && g.charAt(i + 1) == '*') {
                        boolean slashAfter = i + 2 < g.length() && g.charAt(i + 2) == '/';
                        boolean atStart = i == 0 || g.charAt(i - 1) == '/';
                        if (atStart && slashAfter) {
                            out.append("(?:.*/)?");
                            i += 2;
                        } else {
                            out.append(".*");
                            i += 1;
                        }
                    } else {
                        out.append("[^/]*");
                    }
                }
                case '?' -> out.append("[^/]");
                case '[' -> {
                    int close = g.indexOf(']', i + 2);
                    if (close < 0) {
                        out.append("\\[");
                    } else {
                        var set = g.substring(i + 1, close);
                        if (set.startsWith("!")) {
                            set = "^" + set.substring(1);
                        }
                        out.append('[').append(set.replace("\\", "\\\\").replace("[", "\\[")).append(']');
                        i = close;
                    }
                }
                case '{' -> {
                    braces++;
                    out.append("(?:");
                }
                case '}' -> {
                    if (braces > 0) {
                        braces--;
                        out.append(')');
                    } else {
                        out.append("\\}");
                    }
                }
                case ',' -> {
                    if (braces > 0) {
                        out.append('|');
                        while (i + 1 < g.length() && g.charAt(i + 1) == ' ') {
                            i++;
                        }
                    } else {
                        out.append(',');
                    }
                }
                default -> out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        out.append(")".repeat(braces));
        return out.toString();
    }
}
