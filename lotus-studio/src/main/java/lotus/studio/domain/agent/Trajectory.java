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
 * <p>What the session does not record is empty, never estimated (ADR 0031): no item carries a time,
 * so every row's {@link Row#at} is empty, and only a sub-agent's row has a {@link Row#duration},
 * the seconds it worked.
 *
 * <p>Laws ({@code TrajectoryLawsTest}): rows are in recorded order and every item but a checkpoint
 * appears exactly once (a sub-agent's items right after its own row); the turns never decrease and
 * the steps never decrease within a turn; {@link #filter} returns a subsequence of its rows, and
 * the empty filter returns the rows themselves; {@link #of} on a list that grew or changed at its
 * end gives what deriving it from nothing gives, and the rows before the change are the same
 * instances.
 */
public final class Trajectory {

  private Trajectory() {}

  /** What a row is, as its tag says it. */
  public enum Tag {
    USER(Lane.INPUT),
    ASSISTANT(Lane.MODEL),
    THINKING(Lane.MODEL),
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
   * @param at when it happened, in milliseconds since 1970: never recorded, so empty
   * @param duration how long it took, where recorded (a sub-agent's seconds)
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
            Session.Checkpoint _ ->
            this;
      };
    }
  }

  /**
   * A list of items and its rows: where each item's rows begin ({@code starts}, one more than the
   * items, the last the row count) and the place before each item ({@code places}).
   */
  public record Derived(List<Session.Item> items, List<Row> rows, int[] starts, Place[] places) {}

  /** The lists derived lately, newest first: the session shown and a few others. */
  private static final ArrayDeque<Derived> KEPT = new ArrayDeque<>();

  private static final int KEPT_LISTS = 4;

  /**
   * {@code items} as rows. The rows of a list derived lately are kept: a list that grew or changed
   * at its end is derived again from its first changed item, and the rows before it are the same
   * instances, so a long session costs only its end.
   */
  public static synchronized List<Row> of(List<Session.Item> items) {
    return derive(items).rows();
  }

  /**
   * {@code items} as rows, derived from nothing and keeping nothing: what {@link #of} must give.
   */
  public static List<Row> fresh(List<Session.Item> items) {
    return from(items, null, 0).rows();
  }

  private static Derived derive(List<Session.Item> items) {
    Derived best = null;
    int same = -1;
    for (var d : KEPT) {
      if (d.items() == items) {
        return d;
      }
      int n = Math.min(items.size(), d.items().size());
      int i = 0;
      while (i < n && items.get(i) == d.items().get(i)) {
        i++;
      }
      if (i > same) {
        best = d;
        same = i;
      }
    }
    var d = from(items, best, Math.max(0, same));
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
  private static Derived from(List<Session.Item> items, Derived last, int same) {
    int n = items.size();
    var starts = new int[n + 1];
    var places = new Place[n + 1];
    var rows = new ArrayList<Row>(Math.max(16, last == null ? n : last.rows().size() + 4));
    var place = Place.START;
    int from = 0;
    if (last != null && same > 0) {
      System.arraycopy(last.starts(), 0, starts, 0, same + 1);
      System.arraycopy(last.places(), 0, places, 0, same + 1);
      rows.addAll(last.rows().subList(0, last.starts()[same]));
      place = last.places()[same];
      from = same;
    }
    for (int i = from; i < n; i++) {
      starts[i] = rows.size();
      places[i] = place;
      var item = items.get(i);
      place = place.next(item);
      rows(item, String.valueOf(i), i, place, Optional.empty(), rows);
    }
    starts[n] = rows.size();
    places[n] = place;
    return new Derived(items, Collections.unmodifiableList(rows), starts, places);
  }

  /**
   * Adds {@code item}'s rows to {@code rows}: its own, then a sub-agent's items, at {@code place}
   * in the agent's turn.
   */
  private static void rows(
      Session.Item item,
      String key,
      int index,
      Place place,
      Optional<String> agent,
      List<Row> rows) {
    var kind = agent.isPresent() ? Kind.SUBCALL : Kind.TURN;
    boolean top = agent.isEmpty();
    switch (item) {
      case Session.User(var text) ->
          rows.add(row(key, Tag.USER, kind, "", text, "", place, index, top, agent));
      case Session.Steer steer ->
          rows.add(row(key, Tag.USER, kind, "", steer.text(), "", place, index, false, agent));
      case Session.Reply(var _, var text) ->
          rows.add(row(key, Tag.ASSISTANT, kind, "", text, "", place, index, false, agent));
      case Session.Thought(var _, var text) ->
          rows.add(row(key, Tag.THINKING, kind, "", text, "", place, index, false, agent));
      case Session.Notice(var text, var _) ->
          rows.add(row(key, Tag.SYSTEM, kind, "", text, "", place, index, false, agent));
      case Session.Summary(var text) ->
          rows.add(
              row(key, Tag.SYSTEM, kind, "", "Summary: " + text, "", place, index, false, agent));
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
                agent));
      }
      case Session.Tool tool -> {
        int mark = tool.name().indexOf('›');
        var by = mark < 0 ? agent : Optional.of(tool.name().substring(0, mark).strip());
        var name = mark < 0 ? tool.name() : tool.name().substring(mark + 1).strip();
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
                Optional.empty(),
                Optional.empty(),
                by,
                tool.state() == Session.ToolState.FAILED
                    || tool.state() == Session.ToolState.DENIED));
      }
      case Session.SubAgent a -> {
        var task = a.task().isBlank() ? a.label() : a.label() + " · " + a.task();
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
                Optional.empty(),
                Optional.of(Duration.ofSeconds(a.seconds())),
                agent,
                a.state() == Session.AgentState.FAILED));
        var inner = a.session().items();
        var by = Optional.of(a.label());
        for (int j = 0; j < inner.size(); j++) {
          rows(inner.get(j), key + "/" + j, index, place, by, rows);
        }
      }
      case Session.Checkpoint _ -> {}
    }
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
        Optional.empty(),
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

  /** How many turns {@code rows} has (requests that begin one). */
  public static int turns(List<Row> rows) {
    return rows.isEmpty() ? 0 : rows.getLast().turn();
  }
}
