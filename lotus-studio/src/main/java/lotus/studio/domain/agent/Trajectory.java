package lotus.studio.domain.agent;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;

/**
 * A session's whole run as the Trajectory tab lists it (ADR 0124): one {@link Row} per recorded
 * item, oldest first, a sub-agent's own items after the row that started it, each row with its tag,
 * one line of text, the turn and the step it belongs to. Pure functions on values; nothing here
 * draws.
 *
 * <p>A turn begins at a request ({@link Session.User}); items before the first request are turn 0.
 * A step is one call to the model as the transcript shows it: what the model thought and said and
 * the calls it asked for, up to their results. Thinking or a reply after a call begins the next
 * step, and a run of calls with nothing between them is one step; the request itself is step 0. A
 * steer, a notice, the plan and a summary stay in the step they arrive in.
 *
 * <p>What the session does not record is empty, never estimated (ADR 0031): a row's {@link Row#at}
 * is its item's time ({@link Session.Stamp}, ADR 0125), empty in a session saved before times were
 * kept; a call's {@link Row#duration} is from its start to its result when both were recorded, a
 * sub-agent's the seconds it worked. A model call ({@link Session.Call}) is a {@link Tag#MODEL} row
 * of the step it belongs to: its line is the tokens its backend reported, its duration from the
 * request to the last token when both were recorded. Each row also has a {@link Span} on the
 * strip's lanes, a model call's from its start, or its first token, to its last token.
 *
 * <p>Laws ({@code TrajectoryLawsTest}): rows are in recorded order and every item but a checkpoint
 * appears exactly once (a sub-agent's items right after its own row); the turns never decrease and
 * the steps never decrease within a turn; {@link #filter} returns a subsequence of its rows, and
 * the empty filter returns the rows themselves; {@link #of} on a list that grew or changed at its
 * end gives what deriving it from nothing gives, and the rows before the change are the same
 * instances; a row's time is its item's stamp, and a span never ends before it starts.
 */
public final class Trajectory {

  private Trajectory() {}

  /** What a row is, as its tag says it. */
  public enum Tag {
    USER(Lane.INPUT),
    ASSISTANT(Lane.MODEL),
    THINKING(Lane.MODEL),
    MODEL(Lane.MODEL),
    TOOL(Lane.TOOLS),
    SYSTEM(null);

    private final Optional<Lane> lane;

    Tag(Lane lane) {
      this.lane = Optional.ofNullable(lane);
    }

    /** The strip's lane a row of this tag marks, if any. */
    public Optional<Lane> lane() {
      return lane;
    }
  }

  /** Which filter chip a row answers to: exactly one. */
  public enum Kind {
    /** The agent's own requests, replies, thinking and notes. */
    TURN,
    /** The agent's own tool calls, and the sub-agents it started. */
    CALL,
    /** Everything a sub-agent did. */
    SUBCALL
  }

  /** A lane of the strip over the rows. */
  public enum Lane {
    INPUT,
    MODEL,
    TOOLS
  }

  /**
   * A recorded item as one row.
   *
   * @param key the row's identity: the item's index, and a sub-agent's item's index after its own
   *     ({@code "7/2"})
   * @param tag what it is
   * @param kind which filter it answers to
   * @param name a tool's name, or {@code ""}
   * @param text its line: the text, or a call's input, first line only, cut to {@link #LINE}
   * @param result a call's first line of output, or {@code ""}
   * @param turn the turn it is in, from 1 (0 before the first request)
   * @param step the step in its turn, from 1 (0 for the request and what comes before a model item)
   * @param item the index in the session's items of the item it is, or of the sub-agent it is in:
   *     where the conversation opens it
   * @param opens whether it is the request that begins its turn
   * @param at when it began, in milliseconds since 1970, where recorded
   * @param duration how long it took, where recorded (a call's start to its result, a sub-agent's
   *     seconds)
   * @param agent the sub-agent it belongs to, by its label
   * @param failed whether it is a call that failed or was denied
   */
  public record Row(
      String key,
      Tag tag,
      Kind kind,
      String name,
      String text,
      String result,
      int turn,
      int step,
      int item,
      boolean opens,
      Optional<Long> at,
      Optional<Duration> duration,
      Optional<String> agent,
      boolean failed) {

    public Row {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(tag, "tag");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(result, "result");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(duration, "duration");
      Objects.requireNonNull(agent, "agent");
    }

    /** Whether {@code query} is in its name, text, result or agent, ignoring case. */
    public boolean matches(String query) {
      return query.isEmpty()
          || holds(name, query)
          || holds(text, query)
          || holds(result, query)
          || agent.map(a -> holds(a, query)).orElse(false);
    }
  }

  private record Look(List<Row> rows, String key, Optional<Row> found) {}

  private static volatile Look lastLook = new Look(List.of(), "", Optional.empty());

  /**
   * The row of {@code rows} keyed {@code key}, if any; the last answer is kept for the same list
   * and key, so asking every frame costs nothing while neither changes.
   */
  public static Optional<Row> find(List<Row> rows, String key) {
    var last = lastLook;
    if (last.rows() == rows && last.key().equals(key)) {
      return last.found();
    }
    Optional<Row> found = Optional.empty();
    for (int i = rows.size() - 1; i >= 0; i--) {
      if (rows.get(i).key().equals(key)) {
        found = Optional.of(rows.get(i));
        break;
      }
    }
    lastLook = new Look(rows, key, found);
    return found;
  }

  /** The longest line a row keeps: the view cuts it to its width anyway. */
  public static final int LINE = 240;

  /**
   * Where an item stands: its turn, its step, and whether a call's result came last (so the next
   * model item begins a step).
   */
  public record Place(int turn, int step, boolean after) {

    /** Before any item. */
    public static final Place START = new Place(0, 0, false);

    /** Where {@code item} stands when it comes after this place. */
    public Place next(Session.Item item) {
      return switch (item) {
        case Session.User _ -> new Place(turn + 1, 0, false);
        case Session.Reply _, Session.Thought _ ->
            step == 0 || after ? new Place(turn, step + 1, false) : this;
        case Session.Tool _, Session.SubAgent _ -> new Place(turn, step == 0 ? 1 : step, true);
        case Session.Steer _,
            Session.Notice _,
            Session.Plan _,
            Session.Summary _,
            Session.Checkpoint _,
            Session.Call _ ->
            this;
      };
    }
  }

  /**
   * A mark on the strip: what lane it is in, the row it scrolls to, and when it began and ended
   * (milliseconds since 1970; an instant ends when it begins).
   */
  public record Span(Lane lane, String key, long start, long end, boolean failed) {
    public Span {
      Objects.requireNonNull(lane, "lane");
      Objects.requireNonNull(key, "key");
      end = Math.max(start, end);
    }
  }

  /**
   * A list of items timed by {@code times}, and its rows: where each item's rows begin ({@code
   * starts}, one more than the items, the last the row count) and its spans ({@code marks},
   * likewise), and the place before each item ({@code places}). Its first {@code kept} spans are
   * those of {@code base}, the spans of the list it was derived from, as the same instances.
   */
  public record Derived(
      List<Session.Item> items,
      List<Session.Stamp> times,
      List<Row> rows,
      List<Span> spans,
      int[] starts,
      int[] marks,
      Place[] places,
      List<Span> base,
      int kept) {}

  /** The lists derived lately, newest first: the session shown and a few others. */
  private static final ArrayDeque<Derived> KEPT = new ArrayDeque<>();

  private static final int KEPT_LISTS = 4;

  /**
   * {@code items} as rows. The rows of a list derived lately are kept: a list that grew or changed
   * at its end is derived again from its first changed item, and the rows before it are the same
   * instances, so a long session costs only its end.
   */
  public static List<Row> of(List<Session.Item> items) {
    return derived(items, List.of()).rows();
  }

  /** {@code s}'s items as rows, with their times. */
  public static List<Row> of(Session s) {
    return derived(s).rows();
  }

  /** {@code s}'s rows and the spans of its strip, kept as {@link #of} keeps them. */
  public static Derived derived(Session s) {
    return derived(s.items(), s.times());
  }

  /**
   * {@code items}, timed by {@code times} (at the same index; shorter: the rest untimed), as rows
   * and spans. A list that grew or changed at its end is derived again from its first changed item;
   * an item and its stamp that are the same instances as before are taken as they were.
   */
  public static synchronized Derived derived(List<Session.Item> items, List<Session.Stamp> times) {
    return derive(items, times);
  }

  /**
   * {@code items} as rows, derived from nothing and keeping nothing: what {@link #of} must give.
   */
  public static List<Row> fresh(List<Session.Item> items) {
    return from(items, List.of(), null, 0).rows();
  }

  /** {@code s} derived from nothing and keeping nothing: what {@link #derived} must give. */
  public static Derived fresh(Session s) {
    return from(s.items(), s.times(), null, 0);
  }

  private static Derived derive(List<Session.Item> items, List<Session.Stamp> times) {
    Derived best = null;
    int same = -1;
    for (var d : KEPT) {
      if (d.items() == items && d.times() == times) {
        return d;
      }
      int n = Math.min(items.size(), d.items().size());
      int i = 0;
      while (i < n && items.get(i) == d.items().get(i) && stamp(times, i) == stamp(d.times(), i)) {
        i++;
      }
      if (i > same) {
        best = d;
        same = i;
      }
    }
    var d = from(items, times, best, Math.max(0, same));
    if (best != null && same >= best.items().size() - 1) {
      KEPT.remove(best);
    }
    KEPT.addFirst(d);
    while (KEPT.size() > KEPT_LISTS) {
      KEPT.removeLast();
    }
    return d;
  }

  /** {@code items}' rows, taking those of {@code last}'s first {@code same} items as they are. */
  private static Derived from(
      List<Session.Item> items, List<Session.Stamp> times, Derived last, int same) {
    int n = items.size();
    var starts = new int[n + 1];
    var marks = new int[n + 1];
    var places = new Place[n + 1];
    var rows = new ArrayList<Row>(Math.max(16, last == null ? n : last.rows().size() + 4));
    var spans = new ArrayList<Span>(Math.max(16, last == null ? n : last.spans().size() + 4));
    var place = Place.START;
    int from = 0;
    List<Span> base = List.of();
    int kept = 0;
    if (last != null && same > 0) {
      base = last.spans();
      kept = last.marks()[same];
      System.arraycopy(last.starts(), 0, starts, 0, same + 1);
      System.arraycopy(last.marks(), 0, marks, 0, same + 1);
      System.arraycopy(last.places(), 0, places, 0, same + 1);
      rows.addAll(last.rows().subList(0, last.starts()[same]));
      spans.addAll(last.spans().subList(0, last.marks()[same]));
      place = last.places()[same];
      from = same;
    }
    for (int i = from; i < n; i++) {
      starts[i] = rows.size();
      marks[i] = spans.size();
      places[i] = place;
      var item = items.get(i);
      place = place.next(item);
      rows(item, stamp(times, i), String.valueOf(i), i, place, Optional.empty(), rows, spans);
    }
    starts[n] = rows.size();
    marks[n] = spans.size();
    places[n] = place;
    return new Derived(
        items,
        times,
        Collections.unmodifiableList(rows),
        Collections.unmodifiableList(spans),
        starts,
        marks,
        places,
        base,
        kept);
  }

  static Session.Stamp stamp(List<Session.Stamp> times, int i) {
    return i < times.size() ? times.get(i) : Session.Stamp.NONE;
  }

  /** The span of a row begun at {@code at} that ended at {@code end}, if it began when recorded. */
  private static void span(
      List<Span> spans, Tag tag, String key, long at, long end, boolean failed) {
    if (at > 0 && tag.lane.isPresent()) {
      spans.add(new Span(tag.lane.get(), key, at, end, failed));
    }
  }

  /**
   * Adds {@code item}'s rows to {@code rows}: its own, then a sub-agent's items, at {@code place}
   * in the agent's turn.
   */
  private static void rows(
      Session.Item item,
      Session.Stamp stamp,
      String key,
      int index,
      Place place,
      Optional<String> agent,
      List<Row> rows,
      List<Span> spans) {
    var kind = agent.isPresent() ? Kind.SUBCALL : Kind.TURN;
    boolean top = agent.isEmpty();
    var at = stamp.start();
    int before = rows.size();
    switch (item) {
      case Session.User(var text) ->
          rows.add(row(key, Tag.USER, kind, "", text, "", place, index, top, at, agent));
      case Session.Steer steer ->
          rows.add(row(key, Tag.USER, kind, "", steer.text(), "", place, index, false, at, agent));
      case Session.Reply(var _, var text) ->
          rows.add(row(key, Tag.ASSISTANT, kind, "", text, "", place, index, false, at, agent));
      case Session.Thought(var _, var text) ->
          rows.add(row(key, Tag.THINKING, kind, "", text, "", place, index, false, at, agent));
      case Session.Notice(var text, var _) ->
          rows.add(row(key, Tag.SYSTEM, kind, "", text, "", place, index, false, at, agent));
      case Session.Summary(var text) ->
          rows.add(
              row(
                  key,
                  Tag.SYSTEM,
                  kind,
                  "",
                  "Summary: " + text,
                  "",
                  place,
                  index,
                  false,
                  at,
                  agent));
      case Session.Plan plan -> {
        long done = plan.todos().stream().filter(t -> t.state() == Todo.State.DONE).count();
        rows.add(
            row(
                key,
                Tag.SYSTEM,
                kind,
                "",
                "Plan: " + done + " of " + plan.todos().size() + " done",
                "",
                place,
                index,
                false,
                at,
                agent));
      }
      case Session.Tool tool -> {
        int mark = tool.name().indexOf('›');
        var by = mark < 0 ? agent : Optional.of(tool.name().substring(0, mark).strip());
        var name = mark < 0 ? tool.name() : tool.name().substring(mark + 1).strip();
        boolean failed =
            tool.state() == Session.ToolState.FAILED || tool.state() == Session.ToolState.DENIED;
        rows.add(
            new Row(
                key,
                Tag.TOOL,
                by.isPresent() ? Kind.SUBCALL : Kind.CALL,
                name,
                line(tool.input()),
                line(tool.output()),
                place.turn(),
                place.step(),
                index,
                false,
                at,
                took(stamp),
                by,
                failed));
        span(spans, Tag.TOOL, key, stamp.began(), stamp.ended(), failed);
      }
      case Session.SubAgent a -> {
        var task = a.task().isBlank() ? a.label() : a.label() + " · " + a.task();
        boolean failed = a.state() == Session.AgentState.FAILED;
        rows.add(
            new Row(
                key,
                Tag.TOOL,
                top ? Kind.CALL : Kind.SUBCALL,
                "subagent",
                line(task),
                a.state().name().toLowerCase(Locale.ROOT),
                place.turn(),
                place.step(),
                index,
                false,
                at,
                Optional.of(Duration.ofSeconds(a.seconds())),
                agent,
                failed));
        span(spans, Tag.TOOL, key, stamp.began(), stamp.ended(), failed);
        var inner = a.session().items();
        var times = a.session().times();
        var by = Optional.of(a.label());
        for (int j = 0; j < inner.size(); j++) {
          rows(inner.get(j), stamp(times, j), key + "/" + j, index, place, by, rows, spans);
        }
      }
      case Session.Call(var call) -> {
        rows.add(
            new Row(
                key,
                Tag.MODEL,
                kind,
                "model",
                figures(call),
                "",
                place.turn(),
                place.step(),
                index,
                false,
                at,
                call.began() > 0 && call.last() >= call.began()
                    ? Optional.of(Duration.ofMillis(call.last() - call.began()))
                    : Optional.empty(),
                agent,
                false));
        long start = call.began() > 0 ? call.began() : call.first();
        if (start > 0) {
          spans.add(new Span(Lane.MODEL, key, start, Math.max(start, call.last()), false));
        }
      }
      case Session.Checkpoint _ -> {}
    }
    if (rows.size() > before) {
      var r = rows.get(before);
      if (r.tag() != Tag.TOOL && r.tag() != Tag.MODEL) {
        span(spans, r.tag(), key, stamp.began(), stamp.began(), false);
      }
    }
  }

  /**
   * What a model call's backend reported, on one line: the context, its cached share, the output,
   * the first token and the time it wrote, each only when reported.
   */
  static String figures(AgentEvent.Call call) {
    var parts = new ArrayList<String>(5);
    if (call.context() >= 0) {
      parts.add(ContextUse.tokens(call.context()) + " context");
    }
    if (call.context() > 0 && call.cached() >= 0) {
      double share = Math.clamp((double) call.cached() / call.context(), 0, 1);
      parts.add(String.format(Locale.ROOT, "%.0f%% cached", share * 100));
    }
    if (call.output() >= 0) {
      parts.add(ContextUse.tokens(call.output()) + " output");
    }
    if (call.began() > 0 && call.first() >= call.began()) {
      parts.add("first token " + millis(call.first() - call.began()));
    }
    if (call.first() > 0 && call.last() >= call.first()) {
      parts.add("wrote in " + millis(call.last() - call.first()));
    }
    return parts.isEmpty() ? "nothing reported" : String.join(" · ", parts);
  }

  private static String millis(long ms) {
    return ms < 1000 ? ms + " ms" : String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
  }

  /** How long a call took, from its start to its result, when both were recorded. */
  private static Optional<Duration> took(Session.Stamp stamp) {
    return stamp.began() > 0 && stamp.ended() >= stamp.began()
        ? Optional.of(Duration.ofMillis(stamp.ended() - stamp.began()))
        : Optional.empty();
  }

  private static Row row(
      String key,
      Tag tag,
      Kind kind,
      String name,
      String text,
      String result,
      Place place,
      int index,
      boolean opens,
      Optional<Long> at,
      Optional<String> agent) {
    return new Row(
        key,
        tag,
        kind,
        name,
        line(text),
        result,
        place.turn(),
        place.step(),
        index,
        opens,
        at,
        Optional.empty(),
        agent,
        false);
  }

  /** {@code text}'s first line that is not blank, stripped and cut to {@link #LINE}. */
  public static String line(String text) {
    int i = 0;
    int n = text.length();
    while (i < n) {
      int end = text.indexOf('\n', i);
      if (end < 0) {
        end = n;
      }
      int a = i;
      int b = end;
      while (a < b && Character.isWhitespace(text.charAt(a))) {
        a++;
      }
      while (b > a && Character.isWhitespace(text.charAt(b - 1))) {
        b--;
      }
      if (a < b) {
        return b - a > LINE ? text.substring(a, a + LINE - 1) + "…" : text.substring(a, b);
      }
      i = end + 1;
    }
    return "";
  }

  private static boolean holds(String text, String query) {
    int n = query.length();
    for (int i = 0, last = text.length() - n; i <= last; i++) {
      if (text.regionMatches(true, i, query, 0, n)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Which rows show: those of the kinds chosen, whose text holds the query.
   *
   * @param shown the kinds the chips leave on
   * @param query what the search field holds, stripped
   */
  public record Filter(Set<Kind> shown, String query) {

    /** Every row. */
    public static final Filter ALL = new Filter(EnumSet.allOf(Kind.class), "");

    public Filter {
      shown = shown.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(shown));
      query = query.strip();
    }

    /** Whether every row passes. */
    public boolean everything() {
      return query.isEmpty() && shown.size() == Kind.values().length;
    }

    public boolean passes(Row r) {
      return shown.contains(r.kind()) && r.matches(query);
    }
  }

  /** The rows {@link #filter} gave last, kept so a stream into a filtered list costs its end. */
  private record Filtered(List<Row> rows, Filter filter, List<Row> shown, int[] from) {}

  private static Filtered lastFiltered = new Filtered(List.of(), Filter.ALL, List.of(), new int[0]);

  /**
   * The rows of {@code rows} that pass {@code filter}, in order; {@code rows} itself when every row
   * passes. A list that shares its start with the one filtered last is filtered again from where
   * they part.
   */
  public static synchronized List<Row> filter(List<Row> rows, Filter filter) {
    if (filter.everything()) {
      return rows;
    }
    var last = lastFiltered;
    if (last.rows() == rows && last.filter().equals(filter)) {
      return last.shown();
    }
    int same = 0;
    if (last.filter().equals(filter)) {
      int n = Math.min(rows.size(), last.rows().size());
      while (same < n && rows.get(same) == last.rows().get(same)) {
        same++;
      }
    }
    var shown = new ArrayList<Row>();
    var from = new int[16];
    int kept = 0;
    if (same > 0) {
      while (kept < last.shown().size() && last.from()[kept] < same) {
        kept++;
      }
      shown.addAll(last.shown().subList(0, kept));
      from = Arrays.copyOf(last.from(), Math.max(16, kept * 2));
    }
    for (int i = same; i < rows.size(); i++) {
      var r = rows.get(i);
      if (filter.passes(r)) {
        if (shown.size() == from.length) {
          from = Arrays.copyOf(from, from.length * 2);
        }
        from[shown.size()] = i;
        shown.add(r);
      }
    }
    var result = List.copyOf(shown);
    lastFiltered = new Filtered(rows, filter, result, from);
    return result;
  }

  /**
   * The rows of {@code rows} that pass {@code filter}, from nothing: what {@link #filter} gives.
   */
  public static List<Row> plainFilter(List<Row> rows, Filter filter) {
    return filter.everything() ? rows : rows.stream().filter(filter::passes).toList();
  }

  /**
   * A column of the strip: the rows {@code [from, to)} of the run, and in each lane the key of the
   * first row that marks it there.
   *
   * @param failed whether a call in it failed
   */
  public record Bucket(
      int from,
      int to,
      Optional<String> input,
      Optional<String> model,
      Optional<String> tools,
      boolean failed) {}

  /** The most columns the strip has. */
  public static final int BUCKETS = 160;

  /** The strip {@link #strip} made last, so a column that did not change is the same instance. */
  private record Strip(List<Row> rows, List<Bucket> buckets) {}

  private static Strip lastStrip = new Strip(List.of(), List.of());

  /**
   * The strip over {@code rows}, in order: columns of a power of two rows each, as few as that
   * leaves at most {@link #BUCKETS}, so a column's rows stay its own while the run grows. A column
   * equal to the one the last strip had at its place is that instance.
   */
  public static synchronized List<Bucket> strip(List<Row> rows) {
    var last = lastStrip;
    if (last.rows() == rows) {
      return last.buckets();
    }
    int n = rows.size();
    int size = 1;
    while ((n + size - 1) / size > BUCKETS) {
      size *= 2;
    }
    var out = new ArrayList<Bucket>((n + size - 1) / size);
    int same = 0;
    var before = last.buckets();
    if (!before.isEmpty() && before.getFirst().to() - before.getFirst().from() == size) {
      int m = Math.min(n, last.rows().size());
      while (same < m && rows.get(same) == last.rows().get(same)) {
        same++;
      }
      for (var b : before) {
        if (b.to() > same || b.to() - b.from() < size) {
          break;
        }
        out.add(b);
      }
    }
    for (int from = out.size() * size; from < n; from += size) {
      int to = Math.min(n, from + size);
      String input = null;
      String model = null;
      String tools = null;
      boolean failed = false;
      for (int i = from; i < to; i++) {
        var r = rows.get(i);
        var lane = r.tag().lane;
        if (lane.isEmpty()) {
          continue;
        }
        switch (lane.get()) {
          case INPUT -> input = input == null ? r.key() : input;
          case MODEL -> model = model == null ? r.key() : model;
          case TOOLS -> tools = tools == null ? r.key() : tools;
        }
        failed |= r.failed();
      }
      var b =
          new Bucket(
              from,
              to,
              Optional.ofNullable(input),
              Optional.ofNullable(model),
              Optional.ofNullable(tools),
              failed);
      int at = out.size();
      out.add(at < before.size() && before.get(at).equals(b) ? before.get(at) : b);
    }
    var buckets = List.copyOf(out);
    lastStrip = new Strip(rows, buckets);
    return buckets;
  }

  /** The shortest time a column of the strip on real time covers, in milliseconds. */
  public static final long SLICE = 1000;

  /** The lanes a timed strip names a span in, and the one that marks a failed call. */
  private static final int LANES = 4;

  /**
   * The strip {@link #strip(Derived)} made last: its spans, each prefix's earliest start and latest
   * end ({@code lows}, {@code highs}, at least as long as the spans), and on real time its first
   * column's time, a column's length, the index plus one of the span that names each lane of each
   * column ({@code owners}, the fourth lane the first failed span), and its columns.
   */
  private record Timed(
      List<Span> spans,
      long[] lows,
      long[] highs,
      long t0,
      long size,
      int[][] owners,
      List<Bucket> buckets) {}

  private static Timed lastTimed =
      new Timed(List.of(), new long[0], new long[0], 0, 0, null, List.of());

  /**
   * The strip over {@code d}: on real time when two or more of its spans were timed and they cover
   * some time, else in recorded order ({@link #strip(List)}). On real time each column covers a
   * power of two times {@link #SLICE}, as few as leaves at most {@link #BUCKETS} columns from the
   * first span's start to the last span's end, and in each lane names the first span (in recorded
   * order) that touches it; a column equal to the one the last strip had at its place is that
   * instance.
   *
   * <p>Cost: when {@code d} was derived from the spans of the last strip, the spans it kept are not
   * read again; only those after them are, and the columns, at most {@link #BUCKETS}. Only a strip
   * whose first time or column length changed (its length doubles, so seldom) reads every span.
   */
  public static synchronized List<Bucket> strip(Derived d) {
    var spans = d.spans();
    var last = lastTimed;
    if (last.spans() == spans) {
      return last.owners() == null ? strip(d.rows()) : last.buckets();
    }
    int n = spans.size();
    int k = last.spans() == d.base() ? Math.min(d.kept(), last.spans().size()) : 0;
    var lows = last.lows();
    var highs = last.highs();
    if (k == 0) {
      lows = new long[Math.max(16, n)];
      highs = new long[lows.length];
    } else if (lows.length < n) {
      int room = Math.max(n, 2 * lows.length);
      lows = Arrays.copyOf(lows, room);
      highs = Arrays.copyOf(highs, room);
    }
    for (int i = k; i < n; i++) {
      var s = spans.get(i);
      lows[i] = i == 0 ? s.start() : Math.min(lows[i - 1], s.start());
      highs[i] = i == 0 ? s.end() : Math.max(highs[i - 1], s.end());
    }
    if (n < 2 || highs[n - 1] <= lows[n - 1]) {
      lastTimed = new Timed(spans, lows, highs, 0, 0, null, List.of());
      return strip(d.rows());
    }
    long t0 = lows[n - 1];
    long t1 = highs[n - 1];
    long size = SLICE;
    while ((t1 - t0) / size + 1 > BUCKETS) {
      size *= 2;
    }
    int columns = (int) ((t1 - t0) / size + 1);
    var owners = new int[LANES][];
    int from = 0;
    if (k > 0 && last.owners() != null && last.t0() == t0 && last.size() == size) {
      for (int lane = 0; lane < LANES; lane++) {
        owners[lane] = last.owners()[lane].clone();
        for (int c = 0; c < BUCKETS; c++) {
          if (owners[lane][c] > k) {
            owners[lane][c] = 0;
          }
        }
      }
      from = k;
    } else {
      for (int lane = 0; lane < LANES; lane++) {
        owners[lane] = new int[BUCKETS];
      }
    }
    for (int i = from; i < n; i++) {
      var s = spans.get(i);
      var named = owners[s.lane().ordinal()];
      int to = (int) ((s.end() - t0) / size);
      for (int c = (int) ((s.start() - t0) / size); c <= to; c++) {
        if (named[c] == 0) {
          named[c] = i + 1;
        }
        if (s.failed() && owners[LANES - 1][c] == 0) {
          owners[LANES - 1][c] = i + 1;
        }
      }
    }
    var before = last.buckets();
    var out = new ArrayList<Bucket>(columns);
    for (int c = 0; c < columns; c++) {
      var b =
          new Bucket(
              c,
              c + 1,
              key(spans, owners[Lane.INPUT.ordinal()][c]),
              key(spans, owners[Lane.MODEL.ordinal()][c]),
              key(spans, owners[Lane.TOOLS.ordinal()][c]),
              owners[LANES - 1][c] != 0);
      out.add(c < before.size() && before.get(c).equals(b) ? before.get(c) : b);
    }
    var buckets = List.copyOf(out);
    lastTimed = new Timed(spans, lows, highs, t0, size, owners, buckets);
    return buckets;
  }

  private static Optional<String> key(List<Span> spans, int owner) {
    return owner == 0 ? Optional.empty() : Optional.of(spans.get(owner - 1).key());
  }

  /** Whether {@code d}'s strip is laid out on real time ({@link #strip(Derived)}). */
  public static boolean timed(Derived d) {
    long t0 = Long.MAX_VALUE;
    long t1 = Long.MIN_VALUE;
    for (var s : d.spans()) {
      t0 = Math.min(t0, s.start());
      t1 = Math.max(t1, s.end());
    }
    return d.spans().size() >= 2 && t1 > t0;
  }

  /** How many turns {@code rows} has (requests that begin one). */
  public static int turns(List<Row> rows) {
    return rows.isEmpty() ? 0 : rows.getLast().turn();
  }
}
