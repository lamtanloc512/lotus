package lotus.agent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lotus.api.Result;

/**
 * Turns a {@link SavedSession} into text and back: the file a session is kept in. Pure functions;
 * format version {@value #VERSION}.
 *
 * <p>The text is lines of fields separated by tabs. Inside a field a backslash, a tab, a line
 * break, any other control character and any unpaired surrogate is written as {@code \\}, {@code
 * \t}, {@code \n}, {@code \r} or {@code \}{@code uXXXX}, so a field never holds a tab or a line
 * break and every string survives. Layout:
 *
 * <pre>
 * lotus-session  9
 * id  title  root  saved  phase  reply  mode  backend  usage(context, cached, output, window; version 3, before it context, output; spent: version 8)  items(n)  changes(n)   one line each, key first
 * item  user|reply|thought|tool|notice|checkpoint|summary|plan|subagent|steer  fields...  (checkpoint, summary,
 *       plan: version 2; subagent: version 4, its fields, its session's id, title, phase, reply, mode, usage and
 *       counts, its session's backend (version 7) and what it spent (version 8) and then its session's own item and change lines, nested no
 *       deeper than 32; steer: version 5, its id and text, a request the model read inside a running turn;
 *       call: version 9, a model call's id, context, cached, output (-1: not reported), began, first, last)
 * at  began  ended   (version 9) when the item on the next line began and ended, in milliseconds since 1970
 *       (0: not recorded); an item with no line before it has no time
 * change  key  path  before  after  accepted   (accepted: version 2; before it, the same as before) n lines
 * end  saved  title  items  changes   (version 6; before it, end alone)
 * </pre>
 *
 * <p>The {@code backend} line (version 7) is the conversation's name and id at the backend that
 * runs it, as {@link Session.Backend} has them and {@link AgentEvent.Backend} reports them, so a
 * backend that keeps conversations between launches carries a session on from it instead of being
 * told the conversation again.
 *
 * <p>From version 6 a file's texts (a checkpoint's text, a change's before, after and accepted) are
 * lines of their own, {@code text n base content}, each before the first line that names it by its
 * number {@code n}. A text is written once however many lines name it; with a {@code base} it is a
 * {@link TextDelta} patch from that earlier text, the last version written of the same file, else
 * it is whole.
 *
 * <p>Version 6 files may go on after their end with blocks, each what a later save changed ({@link
 * #append}):
 *
 * <pre>
 * block  from  items(n)  changes(m)     the items from index from on are replaced by the n - from that follow
 * head  title  root  phase  reply  mode  context  cached  output  window  backend  id  spent   (backend, id: version 7; spent: version 8)
 * item ... and text ... lines, then m change lines (every change)
 * end  saved  title  items  changes
 * </pre>
 *
 * A block that does not read to its end, as a write cut short leaves it, is passed over with all
 * after it, and the file reads as it was before it. So the last line of a file names its title,
 * time and counts as of its last block.
 *
 * <p>From version 9 an item's times ({@link Session.Stamp}) are an {@code at} line just before the
 * item's own line, in the file's first part and in every block alike, and a model call's figures
 * ({@link Session.Call}) are an item of their own (ADR 0125). A file of an older format reads with
 * no times and no calls.
 *
 * <p>A steer the model has not read yet is not written: it is the user's words in flight, like the
 * queue, and a session read back is {@linkplain Session#interrupted() interrupted}, which drops it
 * anyway.
 *
 * <p>Laws ({@code SessionCodecLawsTest}), for every saved session {@code s}:
 *
 * <ul>
 *   <li>round trip: {@code decode(encode(s))} is {@code s} with its session {@linkplain
 *       Session#interrupted() interrupted}: the same when it was idle, idle with a notice when it
 *       was working or waiting
 *   <li>blocks: {@code decode(write(a).text() + append(write(a).written(), b).text())} is {@code
 *       decode(encode(b))}, and the same block cut short anywhere reads as {@code
 *       decode(write(a).text())}
 *   <li>{@code summary(encode(s))} is {@code s.summary()}, reading only the lines before the first
 *       item; with the file's last line, {@code summary(head, last)} is the summary as of its last
 *       block
 *   <li>decoding never throws: text that is cut, edited or from a newer version gives an error
 *       naming the line or the version
 * </ul>
 */
public final class SessionCodec {

  private SessionCodec() {}

  /** The format this code writes and the newest it reads. */
  public static final int VERSION = 9;

  private static final String MAGIC = "lotus-session";
  private static final String END = "end";

  /**
   * What a list of sessions shows, which is all the file's first lines say.
   *
   * @param id the session's id
   * @param title its title
   * @param root the folder it works in
   * @param saved when it was saved, in milliseconds since 1970
   * @param items lines in the transcript
   * @param changes files it changed
   */
  public record Summary(String id, String title, String root, long saved, int items, int changes) {
    public Summary {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(root, "root");
    }
  }

  /**
   * What a file holds once written, for the next {@link #append}: the session as written, each text
   * the file names with its number, and the last text written for each path, which the next version
   * of that file is a patch from. Value type.
   *
   * @param session the session as written
   * @param texts each text the file holds, by its number (from 0, in the order written)
   * @param last the last text written per path
   */
  public record Written(Session session, Map<String, Integer> texts, Map<String, String> last) {
    public Written {
      Objects.requireNonNull(session, "session");
      texts = Map.copyOf(texts);
      last = Map.copyOf(last);
    }
  }

  /**
   * Text to write and what the file then holds.
   *
   * @param text the lines to write: a whole file from {@link #write}, a block to add at its end
   *     from {@link #append}
   * @param written what the file holds after them
   */
  public record Encoded(String text, Written written) {
    public Encoded {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(written, "written");
    }
  }

  /** The text of {@code saved}, ending in a line break. */
  public static String encode(SavedSession saved) {
    return write(saved).text();
  }

  /** The whole file of {@code saved}, ending in a line break, and what it holds. */
  public static Encoded write(SavedSession saved) {
    Objects.requireNonNull(saved, "saved");
    var s = saved.session();
    var out = new StringBuilder();
    var pool = new Pool(Map.of(), Map.of());
    row(out, MAGIC, String.valueOf(VERSION));
    row(out, "id", s.id());
    row(out, "title", s.title());
    row(out, "root", saved.root());
    row(out, "saved", String.valueOf(saved.saved()));
    row(out, "phase", s.phase().name());
    row(out, "reply", s.reply());
    row(out, "mode", s.mode().name());
    row(out, "backend", s.backend().name(), s.backend().id());
    row(
        out,
        "usage",
        String.valueOf(s.usage().context()),
        String.valueOf(s.usage().cached()),
        String.valueOf(s.usage().output()),
        String.valueOf(s.usage().window()),
        String.valueOf(s.usage().spent()));
    row(out, "items", String.valueOf(kept(s.items())));
    row(out, "changes", String.valueOf(s.changes().size()));
    body(out, s, pool);
    end(out, saved);
    return new Encoded(out.toString(), pool.written(s));
  }

  /**
   * A block to add at the end of a file that holds {@code before}, after which the file reads as
   * {@code saved}: the session's fields, the items from the first that is not the same instance as
   * the one written there, every change (naming texts already written by number), and the texts
   * that are new, each a patch from the last version of its file when that is shorter. Ends in a
   * line break.
   */
  public static Encoded append(Written before, SavedSession saved) {
    Objects.requireNonNull(before, "before");
    Objects.requireNonNull(saved, "saved");
    var s = saved.session();
    var old = before.session();
    var was = keptItems(old.items());
    var now = keptItems(s.items());
    int from = 0;
    while (from < was.size()
        && from < now.size()
        && was.get(from) == now.get(from)
        && old.stamp(from) == s.stamp(from)) {
      from++;
    }
    var out = new StringBuilder();
    var pool = new Pool(before.texts(), before.last());
    row(
        out,
        "block",
        String.valueOf(from),
        String.valueOf(now.size()),
        String.valueOf(s.changes().size()));
    var u = s.usage();
    row(
        out,
        "head",
        s.title(),
        saved.root(),
        s.phase().name(),
        s.reply(),
        s.mode().name(),
        String.valueOf(u.context()),
        String.valueOf(u.cached()),
        String.valueOf(u.output()),
        String.valueOf(u.window()),
        s.backend().name(),
        s.backend().id(),
        String.valueOf(u.spent()));
    items(out, now.subList(from, now.size()), s.times().subList(from, now.size()), pool);
    changes(out, s, pool);
    end(out, saved);
    return new Encoded(out.toString(), pool.written(s));
  }

  private static void end(StringBuilder out, SavedSession saved) {
    var s = saved.session();
    row(
        out,
        END,
        String.valueOf(saved.saved()),
        s.title(),
        String.valueOf(kept(s.items())),
        String.valueOf(s.changes().size()));
  }

  /**
   * The texts written so far while encoding: local mutation inside one encode, never seen from
   * outside. A new text is written once, as a patch from its path's last text when that is shorter,
   * else whole.
   */
  private static final class Pool {
    private final HashMap<String, Integer> texts;
    private final HashMap<String, String> last;

    Pool(Map<String, Integer> texts, Map<String, String> last) {
      this.texts = new HashMap<>(texts);
      this.last = new HashMap<>(last);
    }

    String ref(StringBuilder out, String path, String text) {
      var id = texts.get(text);
      if (id == null) {
        id = texts.size();
        var base = last.get(path);
        var patch = base == null ? null : TextDelta.patch(base, text);
        if (patch == null) {
          row(out, "text", String.valueOf(id), "", text);
        } else {
          row(out, "text", String.valueOf(id), String.valueOf(texts.get(base)), patch);
        }
        texts.put(text, id);
      }
      last.put(path, text);
      return String.valueOf(id);
    }

    Written written(Session session) {
      return new Written(session, texts, last);
    }
  }

  /** How many of {@code items} are written: all but the steers still waiting. */
  private static int kept(List<Session.Item> items) {
    return keptItems(items).size();
  }

  private static List<Session.Item> keptItems(List<Session.Item> items) {
    var out = new ArrayList<Session.Item>(items.size());
    for (var i : items) {
      if (!(i instanceof Session.Steer st && !st.delivered())) {
        out.add(i);
      }
    }
    return out;
  }

  /** {@code s}'s items, each sub-agent followed by its own, then its changes. */
  private static void body(StringBuilder out, Session s, Pool pool) {
    items(out, s.items(), s.times(), pool);
    changes(out, s, pool);
  }

  private static void changes(StringBuilder out, Session s, Pool pool) {
    s.changes()
        .forEach((key, c) -> {
          var before = pool.ref(out, c.path(), c.before());
          var after = pool.ref(out, c.path(), c.after());
          var accepted = pool.ref(out, c.path(), c.accepted());
          row(out, "change", key, c.path(), before, after, accepted);
        });
  }

  private static void items(
      StringBuilder out, List<Session.Item> items, List<Session.Stamp> times, Pool pool) {
    for (int i = 0; i < items.size(); i++) {
      var item = items.get(i);
      var stamp = times.get(i);
      if (!stamp.equals(Session.Stamp.NONE)
          && !(item instanceof Session.Steer st && !st.delivered())) {
        row(out, "at", String.valueOf(stamp.began()), String.valueOf(stamp.ended()));
      }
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
        case Session.Notice(var text, var error) ->
            row(out, "item", "notice", text, String.valueOf(error));
        case Session.Checkpoint(var path, var before) ->
            row(out, "item", "checkpoint", path, pool.ref(out, path, before));
        case Session.Summary(var text) -> row(out, "item", "summary", text);
        case Session.Plan(var todos) -> row(out, "item", "plan", Todo.render(todos));
        case Session.Call(var c) ->
            row(
                out,
                "item",
                "call",
                c.id(),
                String.valueOf(c.context()),
                String.valueOf(c.cached()),
                String.valueOf(c.output()),
                String.valueOf(c.began()),
                String.valueOf(c.first()),
                String.valueOf(c.last()));
        case Session.SubAgent a -> {
          var c = a.session();
          var u = c.usage();
          row(
              out,
              "item",
              "subagent",
              a.id(),
              a.name(),
              a.role(),
              a.task(),
              a.model(),
              a.state().name(),
              String.valueOf(a.seconds()),
              c.id(),
              c.title(),
              c.phase().name(),
              c.reply(),
              c.mode().name(),
              String.valueOf(u.context()),
              String.valueOf(u.cached()),
              String.valueOf(u.output()),
              String.valueOf(u.window()),
              String.valueOf(kept(c.items())),
              String.valueOf(c.changes().size()),
              c.backend().name(),
              c.backend().id(),
              String.valueOf(u.spent()));
          body(out, c, pool);
        }
      }
    }
  }

  /**
   * The saved session in {@code text}, with its session {@linkplain Session#interrupted()
   * interrupted}. An error names what is wrong: a newer version, an unknown record, or the line
   * where the text stops making sense.
   */
  public static Result<SavedSession> decode(String text) {
    Objects.requireNonNull(text, "text");
    var in = new Reader(text);
    var head = in.header();
    var lines = in.items(head.items(), 0);
    var changes = in.changes(head.changes());
    var session =
        new Session(
            head.summary().id(),
            head.summary().title(),
            lines.items(),
            head.phase(),
            head.reply(),
            changes,
            head.mode(),
            head.usage(),
            head.backend(),
            lines.times());
    long saved = in.end(head.summary().saved(), session);
    if (!in.ok()) {
      return Result.err(in.error());
    }
    var at = new SavedSession(session, head.summary().root(), saved);
    if (in.version() >= 6) {
      while (in.more()) {
        var mark = in.mark();
        var next = in.block(at);
        if (!in.ok()) {
          in.drop(mark);
          break;
        }
        at = next;
      }
    }
    in.finish();
    if (!in.ok()) {
      return Result.err(in.error());
    }
    return Result.ok(new SavedSession(at.session().interrupted(), at.root(), at.saved()));
  }

  /**
   * What a list shows of a file from its first lines ({@code head}) and its last line ({@code
   * last}), which names the title, the time and the counts as of the block written last. A last
   * line that does not say them (a file of an older format, or one cut short) leaves what the head
   * says.
   */
  public static Result<Summary> summary(String head, String last) {
    Objects.requireNonNull(last, "last");
    return summary(head)
        .map(h -> {
          var cols = last.split("\t", -1);
          if (cols.length != 5 || !cols[0].equals(END)) {
            return h;
          }
          try {
            return new Summary(
                h.id(),
                unescape(cols[2]),
                h.root(),
                Long.parseLong(cols[1]),
                Integer.parseInt(cols[3]),
                Integer.parseInt(cols[4]));
          } catch (NumberFormatException e) {
            return h;
          }
        });
  }

  /** What the file's first lines say, without reading its transcript. */
  public static Result<Summary> summary(String text) {
    Objects.requireNonNull(text, "text");
    var in =
        new Reader(text, false); // the head alone: its counts are of lines the caller did not read
    var head = in.header();
    return in.ok() ? Result.ok(head.summary()) : Result.err(in.error());
  }

  private record Header(
      Summary summary,
      Session.Phase phase,
      String reply,
      Session.Mode mode,
      Session.Usage usage,
      int items,
      int changes,
      Session.Backend backend) {}

  /**
   * Reads lines. Local mutation, never seen from outside: after the first fault every read returns
   * an empty value and the fault stays, so the readers above need no checks between reads.
   */
  private static final class Reader {
    private final String[] lines;
    private final List<String> texts = new ArrayList<>();
    private int at;
    private String error;
    private int version;

    /** Where a block starts, to drop it and all after it when it does not read. */
    record Mark(int at, int texts) {}

    Mark mark() {
      return new Mark(at, texts.size());
    }

    /** Forgets the fault and everything read from {@code mark} on, and stops reading. */
    void drop(Mark mark) {
      error = null;
      texts.subList(mark.texts(), texts.size()).clear();
      at = lines.length;
    }

    /** Whether lines other than a last empty one are left. */
    boolean more() {
      return ok() && at < lines.length && !(at == lines.length - 1 && lines[at].isEmpty());
    }

    /**
     * The end line after {@code s}; from version 6 it names when the file was saved and repeats the
     * title and the counts, which must be {@code s}'s, else {@code saved} stands.
     */
    long end(long saved, Session s) {
      if (version < 6) {
        fields(END, 0);
        return saved;
      }
      var f = fields(END, 4);
      long at = longValue(f[0]);
      if (ok()
          && (!f[1].equals(s.title())
              || integer(f[2]) != s.items().size()
              || integer(f[3]) != s.changes().size())) {
        fail("the end does not match what it ends");
      }
      return at;
    }

    /** {@code before} with the next block read over it. */
    SavedSession block(SavedSession before) {
      var b = fields("block", 3);
      int from = count(b[0]);
      int n = count(b[1]);
      int m = count(b[2]);
      var h = fields("head", version >= 8 ? 12 : version >= 7 ? 11 : 9);
      var phase = choice(Session.Phase.class, h[2]);
      var mode = choice(Session.Mode.class, h[4]);
      var usage =
          new Session.Usage(
              integer(h[5]),
              integer(h[6]),
              integer(h[7]),
              integer(h[8]),
              version >= 8 ? dollars(h[11]) : 0);
      var backend = version >= 7 ? new Session.Backend(h[9], h[10]) : Session.Backend.NONE;
      var was = before.session();
      if (ok() && (from > was.items().size() || from > n)) {
        fail("a block starts past the items it follows");
      }
      if (!ok()) {
        return before;
      }
      var items = new ArrayList<>(was.items().subList(0, from));
      var times = new ArrayList<>(was.times().subList(0, from));
      var read = items(n - from, 0);
      items.addAll(read.items());
      times.addAll(read.times());
      var changes = changes(m);
      var session =
          new Session(was.id(), h[0], items, phase, h[3], changes, mode, usage, backend, times);
      return new SavedSession(session, h[1], end(before.saved(), session));
    }

    /** The text numbered {@code ref}, read earlier in the file. */
    private String text(String ref) {
      int n = integer(ref);
      if (ok() && (n < 0 || n >= texts.size())) {
        fail("no text " + shown(ref) + " before this line");
      }
      return ok() ? texts.get(n) : "";
    }

    /** The time read for the item on the next line ({@link Session.Stamp#NONE}: none). */
    private Session.Stamp stamp = Session.Stamp.NONE;

    /** Reads an {@code at} line: the time of the item that follows it. */
    private void atLine(String[] cols) {
      if (cols.length != 3) {
        fail("at has " + (cols.length - 1) + " fields, expected 2");
        return;
      }
      stamp = new Session.Stamp(longValue(cols[1]), longValue(cols[2]));
    }

    /** Reads a text line: a whole text, or a patch from one read before. */
    private void textLine(String[] cols) {
      if (cols.length != 4) {
        fail("text has " + (cols.length - 1) + " fields, expected 3");
        return;
      }
      if (integer(cols[1]) != texts.size()) {
        fail("text " + shown(cols[1]) + " is out of order");
        return;
      }
      if (cols[2].isEmpty()) {
        texts.add(cols[3]);
        return;
      }
      var base = text(cols[2]);
      var text = ok() ? TextDelta.apply(base, cols[3]) : null;
      if (text == null) {
        fail("text " + shown(cols[1]) + " does not fit the text it patches");
        return;
      }
      texts.add(text);
    }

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
      return ok() ? Arrays.copyOfRange(cols, 1, cols.length) : blank(count);
    }

    private static String[] blank(int n) {
      var out = new String[n];
      Arrays.fill(out, "");
      return out;
    }

    private String[] next() {
      while (ok()) {
        if (at >= lines.length) {
          at = lines.length;
          fail("the text ends too soon");
          break;
        }
        var parts = lines[at++].split("\t", -1);
        var cols = new String[parts.length];
        for (int i = 0; i < parts.length; i++) {
          cols[i] = unescape(parts[i]);
        }
        if (version >= 9 && cols[0].equals("at")) {
          atLine(cols);
          continue;
        }
        if (version < 6 || !cols[0].equals("text")) {
          return cols;
        }
        textLine(cols);
      }
      return new String[0];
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
        error =
            "saved by a newer Lotuspad (format "
                + version
                + "; this one reads up to "
                + VERSION
                + ")";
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
      var backend = Session.Backend.NONE;
      if (version >= 7) {
        var known = fields("backend", 2);
        backend = new Session.Backend(known[0], known[1]);
      }
      var fields = fields("usage", version >= 8 ? 5 : version >= 3 ? 4 : 2);
      var usage =
          version >= 3
              ? new Session.Usage(
                  integer(fields[0]),
                  integer(fields[1]),
                  integer(fields[2]),
                  integer(fields[3]),
                  version >= 8 ? dollars(fields[4]) : 0)
              : new Session.Usage(integer(fields[0]), 0, integer(fields[1]), 0);
      var items = count(fields("items", 1)[0]);
      var changes = count(fields("changes", 1)[0]);
      if (!ok()) {
        return new Header(
            new Summary("", "", "", 0, 0, 0),
            Session.Phase.IDLE,
            "",
            Session.Mode.ASK,
            Session.Usage.NONE,
            0,
            0,
            Session.Backend.NONE);
      }
      return new Header(
          new Summary(id, title, root, saved, items, changes),
          phase,
          reply,
          mode,
          usage,
          items,
          changes,
          backend);
    }

    /**
     * The most sub-agents inside sub-agents a file may hold; deeper is an error, never a deep
     * recursion.
     */
    private static final int DEEPEST = 32;

    /** Items read, and the time of each. */
    record Lines(List<Session.Item> items, List<Session.Stamp> times) {}

    Lines items(int n, int depth) {
      var items = new ArrayList<Session.Item>();
      var times = new ArrayList<Session.Stamp>();
      for (int i = 0; i < n && ok(); i++) {
        items.add(item(depth));
        times.add(stamp);
        stamp = Session.Stamp.NONE;
      }
      return new Lines(items, times);
    }

    LinkedHashMap<String, FileChange> changes(int n) {
      var changes = new LinkedHashMap<String, FileChange>();
      for (int i = 0; i < n && ok(); i++) {
        if (version >= 6) {
          var f = fields("change", 5);
          changes.put(f[0], new FileChange(f[1], text(f[2]), text(f[3]), text(f[4])));
        } else if (version >= 2) {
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
      if (!sized(cols, version >= 8 ? 23 : version >= 7 ? 22 : 20)) {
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
      var usage =
          new Session.Usage(
              integer(cols[14]),
              integer(cols[15]),
              integer(cols[16]),
              integer(cols[17]),
              version >= 8 ? dollars(cols[22]) : 0);
      var backend = version >= 7 ? new Session.Backend(cols[20], cols[21]) : Session.Backend.NONE;
      int n = count(cols[18]);
      int m = count(cols[19]);
      var own = stamp;
      stamp = Session.Stamp.NONE;
      var lines = items(n, depth + 1);
      stamp = own;
      var changes = changes(m);
      return new Session.SubAgent(
          cols[2],
          cols[3],
          cols[4],
          cols[5],
          cols[6],
          state,
          seconds,
          new Session(
              cols[9],
              cols[10],
              lines.items(),
              phase,
              cols[12],
              changes,
              mode,
              usage,
              backend,
              lines.times()));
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
        case "tool" ->
            sized(cols, 8)
                ? new Session.Tool(
                    cols[2],
                    cols[3],
                    cols[4],
                    cols[5],
                    choice(Session.ToolState.class, cols[6]),
                    cols[7])
                : bad();
        case "notice" -> sized(cols, 4) ? new Session.Notice(cols[2], bool(cols[3])) : bad();
        case "checkpoint" ->
            sized(cols, 4)
                ? new Session.Checkpoint(cols[2], version >= 6 ? text(cols[3]) : cols[3])
                : bad();
        case "summary" -> sized(cols, 3) ? new Session.Summary(cols[2]) : bad();
        case "plan" -> sized(cols, 3) ? new Session.Plan(Todo.parse(cols[2])) : bad();
        case "subagent" -> subAgent(cols, depth);
        case "steer" -> sized(cols, 4) ? new Session.Steer(cols[2], cols[3], true) : bad();
        case "call" ->
            version >= 9 && sized(cols, 9)
                ? new Session.Call(
                    new AgentEvent.Call(
                        cols[2],
                        integer(cols[3]),
                        integer(cols[4]),
                        integer(cols[5]),
                        longValue(cols[6]),
                        longValue(cols[7]),
                        longValue(cols[8])))
                : unknown(cols);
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

    private Session.Item unknown(String[] cols) {
      if (version < 9) {
        fail("unknown item " + shown(cols[1]));
      }
      return bad();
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

    private double dollars(String s) {
      try {
        return Double.parseDouble(s);
      } catch (NumberFormatException e) {
        fail("not an amount: " + shown(s));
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
      fail("unknown " + type.getSimpleName().toLowerCase(Locale.ROOT) + " " + shown(name));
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
          if (Character.isHighSurrogate(c)
              && i + 1 < s.length()
              && Character.isLowSurrogate(s.charAt(i + 1))) {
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

  /**
   * Reads what {@link #escape} wrote; a malformed escape stays as typed, and the line is read on.
   */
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
