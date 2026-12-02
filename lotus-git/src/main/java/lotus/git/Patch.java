package lotus.git;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One file's changes, as a value: hunks in order, none overlapping another on either side, or a binary file (no
 * hunks). Reads and prints unified diffs as git does, applies to a text, and is built from a full-file line diff.
 * Pure.
 *
 * <p>Laws ({@code PatchLawsTest}): {@code parse(p.render(path)) == p}; {@link #of} gives hunks that are ordered,
 * never overlap, stay inside both texts and carry every change, so {@code of(script, c).apply(old) == new} for any
 * context {@code c}, where {@code old} and {@code new} are the script's two texts; {@link #NONE} applies as the
 * identity.
 */
public record Patch(List<Hunk> hunks, boolean binary) {

    /** No changes. */
    public static final Patch NONE = new Patch(List.of(), false);

    public Patch {
        hunks = List.copyOf(hunks);
        if (binary && !hunks.isEmpty()) {
            throw new IllegalArgumentException("a binary patch has no hunks");
        }
        for (int i = 1; i < hunks.size(); i++) {
            var a = hunks.get(i - 1);
            var b = hunks.get(i);
            if (b.oldFrom() <= a.oldFrom() + a.oldCount() || b.newFrom() <= a.newFrom() + a.newCount()) {
                throw new IllegalArgumentException("hunks out of order or overlapping: " + a + ", " + b);
            }
        }
    }

    /** What a line of a diff is. */
    public enum Kind {
        /** In both versions. */
        SAME,
        /** Only in the old one. */
        REMOVED,
        /** Only in the new one. */
        ADDED
    }

    /**
     * A line of a diff.
     *
     * @param text    the line, without its line break
     * @param newline whether a line break ends it: only the last line of a file can lack one
     */
    public record Line(Kind kind, String text, boolean newline) {
        public Line {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(text, "text");
            if (text.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("a line has no line break inside: \"" + text + "\"");
            }
        }

        /** {@code text} in both versions, ending in a line break. */
        public static Line same(String text) {
            return new Line(Kind.SAME, text, true);
        }

        /** {@code text} only in the old version, ending in a line break. */
        public static Line removed(String text) {
            return new Line(Kind.REMOVED, text, true);
        }

        /** {@code text} only in the new version, ending in a line break. */
        public static Line added(String text) {
            return new Line(Kind.ADDED, text, true);
        }

        boolean old() {
            return kind != Kind.ADDED;
        }

        boolean fresh() {
            return kind != Kind.REMOVED;
        }
    }

    /**
     * A run of changed lines and the unchanged lines around them, numbered as {@code @@ -oldStart,oldCount
     * +newStart,newCount @@} numbers them: from 1, and for a side with no lines, the line just before (0 at the
     * top). The counts come from the lines, so they always agree.
     */
    public record Hunk(int oldStart, int newStart, List<Line> lines) {
        public Hunk {
            lines = List.copyOf(lines);
            if (lines.stream().allMatch(l -> l.kind() == Kind.SAME)) {
                throw new IllegalArgumentException("a hunk changes something: " + lines);
            }
            int oldCount = count(lines, true);
            int newCount = count(lines, false);
            if (oldStart < (oldCount > 0 ? 1 : 0) || newStart < (newCount > 0 ? 1 : 0)) {
                throw new IllegalArgumentException("@@ -" + oldStart + "," + oldCount + " +" + newStart + ","
                        + newCount + " @@ starts before the file");
            }
            unbrokenBeforeLast(lines, true);
            unbrokenBeforeLast(lines, false);
        }

        /** Lines it covers in the old version. */
        public int oldCount() {
            return count(lines, true);
        }

        /** Lines it covers in the new version. */
        public int newCount() {
            return count(lines, false);
        }

        /** Its first old line as an index from 0, or for no old lines, the index of the gap the change sits in. */
        int oldFrom() {
            return oldCount() > 0 ? oldStart - 1 : oldStart;
        }

        int newFrom() {
            return newCount() > 0 ? newStart - 1 : newStart;
        }

        private static int count(List<Line> lines, boolean old) {
            int n = 0;
            for (var l : lines) {
                if (old ? l.old() : l.fresh()) {
                    n++;
                }
            }
            return n;
        }

        private static void unbrokenBeforeLast(List<Line> lines, boolean old) {
            boolean seenEnd = false;
            for (var l : lines) {
                if (old ? l.old() : l.fresh()) {
                    if (seenEnd) {
                        throw new IllegalArgumentException("a line without a line break must be the file's last: "
                                + lines);
                    }
                    seenEnd = !l.newline();
                }
            }
        }
    }

    /**
     * Reads one file's unified diff, as {@link Git.Args#diff} or {@code git diff --no-index} print it: the header lines
     * before the first {@code @@} are skipped, {@code Binary files ... differ} makes a binary patch, and
     * {@code \ No newline at end of file} marks the line before it. Empty output is no changes.
     *
     * @throws IllegalArgumentException when a hunk is cut short or its header is not {@code @@ -a,b +c,d @@}
     */
    public static Patch parse(String diff) {
        var lines = diff.split("\n", -1);
        var hunks = new ArrayList<Hunk>();
        boolean binary = false;
        int i = 0;
        while (i < lines.length) {
            var line = lines[i++];
            if (line.startsWith("Binary files ") || line.equals("GIT binary patch")) {
                binary = true;
            }
            if (!line.startsWith("@@ ")) {
                continue;
            }
            var header = line.split(" ", 4);
            if (header.length < 4 || !header[1].startsWith("-") || !header[2].startsWith("+")
                    || !header[3].startsWith("@@")) {
                throw new IllegalArgumentException("not a hunk header: \"" + line + "\"");
            }
            int[] old = range(header[1], line);
            int[] fresh = range(header[2], line);
            int oldLeft = old[1];
            int newLeft = fresh[1];
            var body = new ArrayList<Line>();
            while (oldLeft > 0 || newLeft > 0) {
                if (i >= lines.length) {
                    throw new IllegalArgumentException("hunk cut short: \"" + header[0] + " " + header[1] + " "
                            + header[2] + " @@\"");
                }
                var l = lines[i++];
                var kind = l.isEmpty() || l.charAt(0) == ' ' ? Kind.SAME
                        : l.charAt(0) == '-' ? Kind.REMOVED
                        : l.charAt(0) == '+' ? Kind.ADDED : null;
                if (kind == null) {
                    throw new IllegalArgumentException("not a diff line in \"" + line + "\": \"" + l + "\"");
                }
                if (kind != Kind.ADDED) {
                    oldLeft--;
                }
                if (kind != Kind.REMOVED) {
                    newLeft--;
                }
                if (oldLeft < 0 || newLeft < 0) {
                    throw new IllegalArgumentException("more lines than \"" + line + "\" counts");
                }
                boolean newline = !(i < lines.length && lines[i].startsWith("\\"));
                if (!newline) {
                    i++;
                }
                body.add(new Line(kind, l.isEmpty() ? "" : l.substring(1), newline));
            }
            hunks.add(new Hunk(old[0], fresh[0], body));
        }
        return new Patch(hunks, binary);
    }

    private static int[] range(String field, String line) {
        try {
            var p = field.substring(1).split(",", 2);
            return new int[]{Integer.parseInt(p[0]), p.length > 1 ? Integer.parseInt(p[1]) : 1};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a hunk header: \"" + line + "\"", e);
        }
    }

    /**
     * This patch as git prints the diff of {@code path}, which {@code git apply} takes ({@code --cached} to
     * stage it, {@code -R} to take it back). Paths git would quote are quoted.
     */
    public String render(String path) {
        Git.requirePath(path, "path");
        var a = quote("a/" + path);
        var b = quote("b/" + path);
        var out = new StringBuilder();
        out.append("diff --git ").append(a).append(' ').append(b).append('\n');
        if (binary) {
            return out.append("Binary files ").append(a).append(" and ").append(b).append(" differ\n").toString();
        }
        if (hunks.isEmpty()) {
            return "";
        }
        out.append("--- ").append(a).append('\n').append("+++ ").append(b).append('\n');
        for (var h : hunks) {
            out.append("@@ -").append(h.oldStart());
            if (h.oldCount() != 1) {
                out.append(',').append(h.oldCount());
            }
            out.append(" +").append(h.newStart());
            if (h.newCount() != 1) {
                out.append(',').append(h.newCount());
            }
            out.append(" @@\n");
            for (var l : h.lines()) {
                out.append(switch (l.kind()) {
                    case SAME -> ' ';
                    case REMOVED -> '-';
                    case ADDED -> '+';
                }).append(l.text()).append('\n');
                if (!l.newline()) {
                    out.append("\\ No newline at end of file\n");
                }
            }
        }
        return out.toString();
    }

    /** {@code name} as git writes it in a patch header: in C quotes when it holds a quote, backslash or control. */
    static String quote(String name) {
        boolean plain = true;
        for (int k = 0; k < name.length() && plain; k++) {
            char c = name.charAt(k);
            plain = c >= 0x20 && c != 0x7f && c != '"' && c != '\\';
        }
        if (plain) {
            return name;
        }
        var out = new StringBuilder("\"");
        for (byte x : name.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 0xff;
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                default -> {
                    if (c < 0x20 || c >= 0x7f) {
                        out.append('\\').append(String.format("%03o", c));
                    } else {
                        out.append((char) c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /**
     * {@code text} with this patch applied, or nothing when it does not apply: a kept or removed line is not
     * where the hunk says. Hunks must name the exact lines (no fuzz, no offset), as a diff of {@code text} does.
     *
     * @throws IllegalArgumentException for a binary patch
     */
    public Optional<String> apply(String text) {
        if (binary) {
            throw new IllegalArgumentException("a binary patch has no lines to apply");
        }
        var lines = lines(text);
        var out = new ArrayList<Line>();
        int at = 0;
        for (var h : hunks) {
            int from = h.oldFrom();
            if (from < at || from > lines.size()) {
                return Optional.empty();
            }
            out.addAll(lines.subList(at, from));
            at = from;
            for (var l : h.lines()) {
                if (l.old()) {
                    if (at >= lines.size() || !lines.get(at).text().equals(l.text())
                            || lines.get(at).newline() != l.newline()) {
                        return Optional.empty();
                    }
                    at++;
                }
                if (l.fresh()) {
                    out.add(new Line(Kind.SAME, l.text(), l.newline()));
                }
            }
        }
        out.addAll(lines.subList(at, lines.size()));
        var result = new StringBuilder();
        for (int k = 0; k < out.size(); k++) {
            var l = out.get(k);
            if (!l.newline() && k + 1 < out.size()) {
                return Optional.empty();
            }
            result.append(l.text()).append(l.newline() ? "\n" : "");
        }
        return Optional.of(result.toString());
    }

    /**
     * The lines of {@code text} as a diff counts them, all {@link Kind#SAME}: no lines for {@code ""}, and a final
     * line without a break when the text does not end in one.
     */
    public static List<Line> lines(String text) {
        var out = new ArrayList<Line>();
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                out.add(new Line(Kind.SAME, text.substring(start), false));
                break;
            }
            out.add(Line.same(text.substring(start, end)));
            start = end + 1;
        }
        return List.copyOf(out);
    }

    /**
     * The hunks of a full-file line diff: {@code script} holds every line of both versions in order (kept lines
     * once), as a line diff such as Myers' produces it. Each hunk has up to {@code context} kept lines on each side
     * of its changes; changes closer than {@code 2 * context + 1} kept lines share a hunk, as in git.
     */
    public static Patch of(List<Line> script, int context) {
        if (context < 0) {
            throw new IllegalArgumentException("context is never negative: " + context);
        }
        var out = new ArrayList<Hunk>();
        int n = script.size();
        int[] oldBefore = new int[n + 1];
        int[] newBefore = new int[n + 1];
        for (int k = 0; k < n; k++) {
            oldBefore[k + 1] = oldBefore[k] + (script.get(k).old() ? 1 : 0);
            newBefore[k + 1] = newBefore[k] + (script.get(k).fresh() ? 1 : 0);
        }
        int k = 0;
        while (k < n) {
            if (script.get(k).kind() == Kind.SAME) {
                k++;
                continue;
            }
            int start = Math.max(0, k - context);
            int end = k;
            while (true) {
                while (end < n && script.get(end).kind() != Kind.SAME) {
                    end++;
                }
                int next = end;
                while (next < n && script.get(next).kind() == Kind.SAME) {
                    next++;
                }
                if (next < n && next - end <= 2 * context) {
                    end = next;
                } else {
                    end = Math.min(n, end + context);
                    break;
                }
            }
            var lines = script.subList(start, end);
            int oldCount = oldBefore[end] - oldBefore[start];
            int newCount = newBefore[end] - newBefore[start];
            out.add(new Hunk(oldCount > 0 ? oldBefore[start] + 1 : oldBefore[start],
                    newCount > 0 ? newBefore[start] + 1 : newBefore[start], lines));
            k = end;
        }
        return new Patch(out, false);
    }
}
