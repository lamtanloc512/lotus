package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import lotus.api.Result;

/**
 * Turns a {@link SavedSession} into text and back: the file a session is kept in. Pure functions; format
 * version {@value #VERSION}.
 *
 * <p>The text is lines of fields separated by tabs. Inside a field a backslash, a tab, a line break, any other
 * control character and any unpaired surrogate is written as {@code \\}, {@code \t}, {@code \n}, {@code \r} or
 * {@code \}{@code uXXXX}, so a field never holds a tab or a line break and every string survives. Layout:
 *
 * <pre>
 * lotus-session  1
 * id  title  root  saved  phase  reply  mode  usage(context, cached, output, window; version 3, before it context, output)  items(n)  changes(n)   one line each, key first
 * item  user|reply|thought|tool|notice|checkpoint|summary|plan|subagent|steer  fields...  (checkpoint, summary,
 *       plan: version 2; subagent: version 4, its fields, its session's id, title, phase, reply, mode, usage and
 *       counts, followed by its session's own item and change lines, nested no deeper than 32; steer: version 5,
 *       its id and text, a request the model read inside a running turn)
 * change  key  path  before  after  accepted   (accepted: version 2; before it, the same as before) n lines
 * end
 * </pre>
 *
 * <p>A steer the model has not read yet is not written: it is the user's words in flight, like the queue, and a
 * session read back is {@linkplain Session#interrupted() interrupted}, which drops it anyway.
 *
 * <p>Laws ({@code SessionCodecLawsTest}), for every saved session {@code s}:
 * <ul>
 *   <li>round trip: {@code decode(encode(s))} is {@code s} with its session {@linkplain Session#interrupted()
 *       interrupted}: the same when it was idle, idle with a notice when it was working or waiting</li>
 *   <li>{@code summary(encode(s))} is {@code s.summary()}, reading only the lines before the first item</li>
 *   <li>decoding never throws: text that is cut, edited or from a newer version gives an error naming the line
 *       or the version</li>
 * </ul>
 */
public final class SessionCodec {

    private SessionCodec() {
    }

    /** The format this code writes and the newest it reads. */
    public static final int VERSION = 5;

    private static final String MAGIC = "lotus-session";
    private static final String END = "end";

    /**
     * What a list of sessions shows, which is all the file's first lines say.
     *
     * @param id      the session's id
     * @param title   its title
     * @param root    the folder it works in
     * @param saved   when it was saved, in milliseconds since 1970
     * @param items   lines in the transcript
     * @param changes files it changed
     */
    public record Summary(String id, String title, String root, long saved, int items, int changes) {
        public Summary {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(root, "root");
        }
    }

    /** The text of {@code saved}, ending in a line break. */
    public static String encode(SavedSession saved) {
        Objects.requireNonNull(saved, "saved");
        var s = saved.session();
        var out = new StringBuilder();
        row(out, MAGIC, String.valueOf(VERSION));
        row(out, "id", s.id());
        row(out, "title", s.title());
        row(out, "root", saved.root());
        row(out, "saved", String.valueOf(saved.saved()));
        row(out, "phase", s.phase().name());
        row(out, "reply", s.reply());
        row(out, "mode", s.mode().name());
        row(out, "usage", String.valueOf(s.usage().context()), String.valueOf(s.usage().cached()),
                String.valueOf(s.usage().output()), String.valueOf(s.usage().window()));
        row(out, "items", String.valueOf(kept(s.items())));
        row(out, "changes", String.valueOf(s.changes().size()));
        body(out, s);
        row(out, END);
        return out.toString();
    }

    /** How many of {@code items} are written: all but the steers still waiting. */
    private static int kept(List<Session.Item> items) {
        return (int) items.stream().filter(i -> !(i instanceof Session.Steer st && !st.delivered())).count();
    }

    /** {@code s}'s items, each sub-agent followed by its own, then its changes. */
    private static void body(StringBuilder out, Session s) {
        for (var item : s.items()) {
            switch (item) {
                case Session.User(var text) -> row(out, "item", "user", text);
                case Session.Steer(var id, var text, var delivered) -> {
                    if (delivered) {
                        row(out, "item", "steer", id, text);
                    }
                }
                case Session.Reply(var block, var text) -> row(out, "item", "reply", block, text);
                case Session.Thought(var block, var text) -> row(out, "item", "thought", block, text);
                case Session.Tool(var call, var name, var input, var path, var state, var output) ->
                        row(out, "item", "tool", call, name, input, path, state.name(), output);
                case Session.Notice(var text, var error) -> row(out, "item", "notice", text, String.valueOf(error));
                case Session.Checkpoint(var path, var before) -> row(out, "item", "checkpoint", path, before);
                case Session.Summary(var text) -> row(out, "item", "summary", text);
                case Session.Plan(var todos) -> row(out, "item", "plan", Todo.render(todos));
                case Session.SubAgent a -> {
                    var c = a.session();
                    var u = c.usage();
                    row(out, "item", "subagent", a.id(), a.name(), a.role(), a.task(), a.model(), a.state().name(),
                            String.valueOf(a.seconds()), c.id(), c.title(), c.phase().name(), c.reply(), c.mode().name(),
                            String.valueOf(u.context()), String.valueOf(u.cached()), String.valueOf(u.output()),
                            String.valueOf(u.window()), String.valueOf(kept(c.items())), String.valueOf(c.changes().size()));
                    body(out, c);
                }
            }
        }
        s.changes().forEach((key, c) -> row(out, "change", key, c.path(), c.before(), c.after(), c.accepted()));
    }

    /**
     * The saved session in {@code text}, with its session {@linkplain Session#interrupted() interrupted}. An
     * error names what is wrong: a newer version, an unknown record, or the line where the text stops making
     * sense.
     */
    public static Result<SavedSession> decode(String text) {
        Objects.requireNonNull(text, "text");
        var in = new Reader(text);
        var head = in.header();
        var items = in.items(head.items(), 0);
        var changes = in.changes(head.changes());
        in.fields(END, 0);
        in.finish();
        if (!in.ok()) {
            return Result.err(in.error());
        }
        var session = new Session(head.summary().id(), head.summary().title(), items, head.phase(), head.reply(),
                changes, head.mode(), head.usage());
        return Result.ok(new SavedSession(session.interrupted(), head.summary().root(), head.summary().saved()));
    }

    /** What the file's first lines say, without reading its transcript. */
    public static Result<Summary> summary(String text) {
        Objects.requireNonNull(text, "text");
        var in = new Reader(text, false); // the head alone: its counts are of lines the caller did not read
        var head = in.header();
        return in.ok() ? Result.ok(head.summary()) : Result.err(in.error());
    }

    private record Header(Summary summary, Session.Phase phase, String reply, Session.Mode mode, Session.Usage usage,
                          int items, int changes) {
    }

    /**
     * Reads lines. Local mutation, never seen from outside: after the first fault every read returns an
     * empty value and the fault stays, so the readers above need no checks between reads.
     */
    private static final class Reader {
        private final String[] lines;
        private int at;
        private String error;
        private int version;

        int version() {
            return version;
        }

        /** Whether {@code text} is the whole file, so a count of lines must fit in it. */
        private final boolean whole;

        Reader(String text) {
            this(text, true);
        }

        Reader(String text, boolean whole) {
            lines = text.split("\n", -1);
            this.whole = whole;
        }

        boolean ok() {
            return error == null;
        }

        String error() {
            return error;
        }

        private void fail(String why) {
            if (error == null) {
                error = "line " + Math.max(1, at) + ": " + why;
            }
        }

        /** The next line's fields (unescaped), and the line's key is checked against {@code key}. */
        String[] fields(String key, int count) {
            var cols = next();
            if (cols.length == 0) {
                return blank(count);
            }
            if (!cols[0].equals(key)) {
                fail("expected " + key + ", found " + shown(cols[0]));
            } else if (cols.length - 1 != count) {
                fail(key + " has " + (cols.length - 1) + " fields, expected " + count);
            }
            return ok() ? java.util.Arrays.copyOfRange(cols, 1, cols.length) : blank(count);
        }

        private static String[] blank(int n) {
            var out = new String[n];
            java.util.Arrays.fill(out, "");
            return out;
        }

        private String[] next() {
            if (!ok()) {
                return new String[0];
            }
            if (at >= lines.length) {
                at = lines.length;
                fail("the text ends too soon");
                return new String[0];
            }
            var parts = lines[at++].split("\t", -1);
            var cols = new String[parts.length];
            for (int i = 0; i < parts.length; i++) {
                cols[i] = unescape(parts[i]);
            }
            return cols;
        }

        /** Only an empty last line may follow the end. */
        void finish() {
            if (ok() && !(at == lines.length || at == lines.length - 1 && lines[at].isEmpty())) {
                at++;
                fail("text after end");
            }
        }

        Header header() {
            var magic = fields(MAGIC, 1);
            version = integer(magic[0]);
            if (ok() && version > VERSION) {
                error = "saved by a newer Lotuspad (format " + version + "; this one reads up to " + VERSION + ")";
            } else if (ok() && version < 1) {
                fail("not a session file: format " + version);
            }
            var id = fields("id", 1)[0];
            var title = fields("title", 1)[0];
            var root = fields("root", 1)[0];
            long saved = longValue(fields("saved", 1)[0]);
            var phase = choice(Session.Phase.class, fields("phase", 1)[0]);
            var reply = fields("reply", 1)[0];
            var mode = choice(Session.Mode.class, fields("mode", 1)[0]);
            var fields = fields("usage", version >= 3 ? 4 : 2);
            var usage = version >= 3
                    ? new Session.Usage(integer(fields[0]), integer(fields[1]), integer(fields[2]), integer(fields[3]))
                    : new Session.Usage(integer(fields[0]), 0, integer(fields[1]), 0);
            var items = count(fields("items", 1)[0]);
            var changes = count(fields("changes", 1)[0]);
            if (!ok()) {
                return new Header(new Summary("", "", "", 0, 0, 0), Session.Phase.IDLE, "", Session.Mode.ASK,
                        Session.Usage.NONE, 0, 0);
            }
            return new Header(new Summary(id, title, root, saved, items, changes), phase, reply, mode,
                    usage, items, changes);
        }

        /** The most sub-agents inside sub-agents a file may hold; deeper is an error, never a deep recursion. */
        private static final int DEEPEST = 32;

        List<Session.Item> items(int n, int depth) {
            var items = new ArrayList<Session.Item>();
            for (int i = 0; i < n && ok(); i++) {
                items.add(item(depth));
            }
            return items;
        }

        LinkedHashMap<String, FileChange> changes(int n) {
            var changes = new LinkedHashMap<String, FileChange>();
            for (int i = 0; i < n && ok(); i++) {
                if (version >= 2) {
                    var f = fields("change", 5);
                    changes.put(f[0], new FileChange(f[1], f[2], f[3], f[4]));
                } else {
                    var f = fields("change", 4);
                    changes.put(f[0], new FileChange(f[1], f[2], f[3]));
                }
            }
            return changes;
        }

        private Session.Item subAgent(String[] cols, int depth) {
            if (!sized(cols, 20)) {
                return bad();
            }
            if (depth >= DEEPEST) {
                fail("subagents nested deeper than " + DEEPEST);
                return bad();
            }
            var state = choice(Session.AgentState.class, cols[7]);
            int seconds = integer(cols[8]);
            var phase = choice(Session.Phase.class, cols[11]);
            var mode = choice(Session.Mode.class, cols[13]);
            var usage = new Session.Usage(integer(cols[14]), integer(cols[15]), integer(cols[16]), integer(cols[17]));
            int n = count(cols[18]);
            int m = count(cols[19]);
            var items = items(n, depth + 1);
            var changes = changes(m);
            return new Session.SubAgent(cols[2], cols[3], cols[4], cols[5], cols[6], state, seconds,
                    new Session(cols[9], cols[10], items, phase, cols[12], changes, mode, usage));
        }

        Session.Item item(int depth) {
            var cols = next();
            if (cols.length < 2) {
                fail("an item needs a kind");
                return new Session.Notice("", false);
            }
            if (!cols[0].equals("item")) {
                fail("expected item, found " + shown(cols[0]));
                return new Session.Notice("", false);
            }
            return switch (cols[1]) {
                case "user" -> sized(cols, 3) ? new Session.User(cols[2]) : bad();
                case "reply" -> sized(cols, 4) ? new Session.Reply(cols[2], cols[3]) : bad();
                case "thought" -> sized(cols, 4) ? new Session.Thought(cols[2], cols[3]) : bad();
                case "tool" -> sized(cols, 8) ? new Session.Tool(cols[2], cols[3], cols[4], cols[5],
                        choice(Session.ToolState.class, cols[6]), cols[7]) : bad();
                case "notice" -> sized(cols, 4) ? new Session.Notice(cols[2], bool(cols[3])) : bad();
                case "checkpoint" -> sized(cols, 4) ? new Session.Checkpoint(cols[2], cols[3]) : bad();
                case "summary" -> sized(cols, 3) ? new Session.Summary(cols[2]) : bad();
                case "plan" -> sized(cols, 3) ? new Session.Plan(Todo.parse(cols[2])) : bad();
                case "subagent" -> subAgent(cols, depth);
                case "steer" -> sized(cols, 4) ? new Session.Steer(cols[2], cols[3], true) : bad();
                default -> {
                    fail("unknown item " + shown(cols[1]));
                    yield bad();
                }
            };
        }

        private boolean sized(String[] cols, int n) {
            if (cols.length != n) {
                fail("item " + cols[1] + " has " + (cols.length - 2) + " fields, expected " + (n - 2));
            }
            return cols.length == n;
        }

        private Session.Item bad() {
            return new Session.Notice("", false);
        }

        private int integer(String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                fail("not a number: " + shown(s));
                return 0;
            }
        }

        private long longValue(String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException e) {
                fail("not a number: " + shown(s));
                return 0;
            }
        }

        private int count(String s) {
            int n = integer(s);
            if (n < 0 || whole && n > lines.length) {
                fail("a count of " + shown(s) + " does not fit the text");
                return 0;
            }
            return n;
        }

        private boolean bool(String s) {
            if (!s.equals("true") && !s.equals("false")) {
                fail("not true or false: " + shown(s));
            }
            return s.equals("true");
        }

        private <E extends Enum<E>> E choice(Class<E> type, String name) {
            for (var e : type.getEnumConstants()) {
                if (e.name().equals(name)) {
                    return e;
                }
            }
            fail("unknown " + type.getSimpleName().toLowerCase(java.util.Locale.ROOT) + " " + shown(name));
            return type.getEnumConstants()[0];
        }

        private static String shown(String s) {
            return "\"" + (s.length() > 24 ? s.substring(0, 24) + "…" : s) + "\"";
        }
    }

    private static void row(StringBuilder out, String key, String... fields) {
        out.append(key);
        for (var f : fields) {
            out.append('\t');
            escape(out, f);
        }
        out.append('\n');
    }

    private static void escape(StringBuilder out, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        out.append(c).append(s.charAt(++i));
                    } else if (c < 0x20 || c == 0x7f || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }

    /** Reads what {@link #escape} wrote; a malformed escape stays as typed, and the line is read on. */
    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        var out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                out.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case '\\' -> out.append('\\');
                case 't' -> out.append('\t');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 'u' -> {
                    int code = hex(s, i + 1);
                    if (code >= 0) {
                        out.append((char) code);
                        i += 4;
                    } else {
                        out.append("\\u");
                    }
                }
                default -> out.append('\\').append(n);
            }
        }
        return out.toString();
    }

    private static int hex(String s, int from) {
        if (from + 4 > s.length()) {
            return -1;
        }
        int v = 0;
        for (int i = from; i < from + 4; i++) {
            int d = Character.digit(s.charAt(i), 16);
            if (d < 0) {
                return -1;
            }
            v = v * 16 + d;
        }
        return v;
    }
}
