package lotus.studio.domain.agent;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lotus.agent.Session;

/**
 * A session's figures as the Statistics tab shows them (ADR 0124): one {@link Turn} per request,
 * each with its {@link Step}s (the steps {@link Trajectory.Place} counts), the calls they made and
 * the figures the session recorded for them. Pure functions on values; nothing here draws.
 *
 * <p>A figure the session did not record is empty, never estimated (ADR 0031). The session keeps no
 * time for an item and its token counts only for its last call: so a step's context and cache are
 * known only for the last step of an idle session, its output, first token and model time never,
 * and its tool time only when every call in it is a sub-agent (which counts its seconds).
 *
 * <p>Laws ({@code StatisticsLawsTest}): {@link Span} and {@link Tally} are monoids; a turn's tally
 * and tool time are the sums of its steps'; a tally's tool counts add up to its calls; the cache
 * hit is in [0, 1]; {@link #of} on a list that grew gives what deriving it from nothing gives.
 */
public final class Statistics {

  private Statistics() {}

  /**
   * A time made of parts: none at all, all recorded (their sum), or some not recorded. A monoid:
   * {@link #NONE} is the identity, {@link #UNKNOWN} absorbs, known times add.
   */
  public sealed interface Span {

    /** No part: nothing to time. */
    Span NONE = new None();

    /** A part was not recorded. */
    Span UNKNOWN = new Unknown();

    /** A part that took {@code d}. */
    public static Span of(Duration d) {
      return new Known(d);
    }

    /** {@code d} as a part: unknown when empty. */
    public static Span of(Optional<Duration> d) {
      return d.<Span>map(Known::new).orElse(UNKNOWN);
    }

    /** The two parts together. */
    default Span plus(Span other) {
      return switch (this) {
        case None _ -> other;
        case Unknown _ -> this;
        case Known(var a) ->
            switch (other) {
              case None _ -> this;
              case Unknown _ -> other;
              case Known(var b) -> new Known(a.plus(b));
            };
      };
    }

    /** The time, when every part was recorded and there is one. */
    default Optional<Duration> known() {
      return this instanceof Known(var d) ? Optional.of(d) : Optional.empty();
    }

    /** No part. */
    record None() implements Span {}

    /** A part not recorded. */
    record Unknown() implements Span {}

    /** Parts that took {@code duration} together. */
    record Known(Duration duration) implements Span {
      public Known {
        Objects.requireNonNull(duration, "duration");
      }
    }
  }

  /** A tool and how many times it was called. */
  public record Count(String name, int count) {}

  /**
   * The calls of a step or a turn: how many, how many failed (or were denied), the characters their
   * output kept ({@code OutputCap} keeps at most 64K of each), and each tool's count, most called
   * first. A monoid under {@link #plus}, {@link #NONE} its identity.
   */
  public record Tally(int calls, int failed, long chars, List<Count> tools) {

    public static final Tally NONE = new Tally(0, 0, 0, List.of());

    public Tally {
      tools = List.copyOf(tools);
    }

    /** One call of {@code name}. */
    public static Tally call(String name, boolean failed, long chars) {
      return new Tally(1, failed ? 1 : 0, chars, List.of(new Count(name, 1)));
    }

    /** Both tallies' calls together. */
    public Tally plus(Tally other) {
      if (other.calls == 0 && other.tools.isEmpty()) {
        return this;
      }
      if (calls == 0 && tools.isEmpty()) {
        return other;
      }
      var counts = new LinkedHashMap<String, Integer>();
      for (var c : tools) {
        counts.merge(c.name(), c.count(), Integer::sum);
      }
      for (var c : other.tools) {
        counts.merge(c.name(), c.count(), Integer::sum);
      }
      var list = new ArrayList<Count>(counts.size());
      counts.forEach((n, c) -> list.add(new Count(n, c)));
      list.sort(Comparator.comparingInt(Count::count).reversed().thenComparing(Count::name));
      return new Tally(calls + other.calls, failed + other.failed, chars + other.chars, list);
    }
  }

  /**
   * What the session recorded of a step or a turn. Token counts are as the backend reported them;
   * times are {@link Span}s.
   *
   * @param context the tokens in the model's window after the call
   * @param cached the part of {@code context} served from the provider's cache
   * @param output the tokens the model wrote
   * @param firstToken how long until the model's first token
   * @param model how long the model took
   * @param tools how long the calls took
   * @param total how long it took in all
   */
  public record Figures(
      Optional<Integer> context,
      Optional<Integer> cached,
      Optional<Integer> output,
      Optional<Duration> firstToken,
      Optional<Duration> model,
      Span tools,
      Span total) {

    /** Nothing recorded. */
    public static final Figures NONE =
        new Figures(
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Span.NONE,
            Span.UNKNOWN);

    public Figures {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(cached, "cached");
      Objects.requireNonNull(output, "output");
      Objects.requireNonNull(firstToken, "firstToken");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(tools, "tools");
      Objects.requireNonNull(total, "total");
    }

    /** The share of the context served from the cache, in [0, 1], when both are known. */
    public Optional<Double> cacheHit() {
      if (context.isEmpty() || cached.isEmpty() || context.get() <= 0) {
        return Optional.empty();
      }
      return Optional.of(Math.clamp((double) cached.get() / context.get(), 0, 1));
    }

    /** Output tokens per second of model time, when both are known. */
    public Optional<Double> speed() {
      if (output.isEmpty() || model.isEmpty() || model.get().isZero()) {
        return Optional.empty();
      }
      return Optional.of(output.get() / (model.get().toNanos() / 1e9));
    }

    public Figures tokens(int context, int cached) {
      return new Figures(
          Optional.of(context), Optional.of(cached), output, firstToken, model, tools, total);
    }

    public Figures total(Span t) {
      return new Figures(context, cached, output, firstToken, model, tools, t);
    }
  }

  /**
   * One step: a call to the model and the calls it asked for.
   *
   * @param turn its turn
   * @param number its number in the turn, from 1
   * @param first the index of its first item in the session
   * @param last the index of its last item
   * @param label what it did, on one line: its tools' names, else its answer's first line
   * @param tally its calls
   * @param figures what was recorded of it
   * @param cacheMiss whether its cache hit fell below half the step's before it, both known
   * @param upTo the tally of its turn's steps up to and with it
   * @param toolsUpTo the tool time of its turn's steps up to and with it
   */
  public record Step(
      int turn,
      int number,
      int first,
      int last,
      String label,
      Tally tally,
      Figures figures,
      boolean cacheMiss,
      Tally upTo,
      Span toolsUpTo) {

    /** Its key among the cards: its turn and number. */
    public String key() {
      return "t" + turn + "s" + number;
    }
  }

  /**
   * One turn: a request and the steps that answered it.
   *
   * @param number its number, from 1 (0 for what came before the first request)
   * @param first the index of its first item (its request)
   * @param last the index of its last item
   * @param request the request's first line
   * @param steps its steps, in order
   * @param tally its calls: the sum of its steps'
   * @param figures what was recorded of it
   */
  public record Turn(
      int number,
      int first,
      int last,
      String request,
      List<Step> steps,
      Tally tally,
      Figures figures) {

    public Turn {
      steps = List.copyOf(steps);
    }

    /** Its key among the cards. */
    public String key() {
      return "t" + number;
    }
  }

  /** A list of items and its turns, before the session's last counts are added. */
  private record Derived(List<Session.Item> items, List<Turn> turns) {}

  private static final ArrayDeque<Derived> KEPT = new ArrayDeque<>();

  private static final int KEPT_LISTS = 4;

  /** The turns of {@code s} as {@link #of} gave them last, by the session's identity. */
  private record Shown(Session session, List<Turn> turns) {}

  private static Shown lastShown = new Shown(null, List.of());

  /**
   * {@code s}'s turns, oldest first, with its last call's counts on its last step when it is idle.
   * Kept by the session's identity; a session whose items grew is derived again from the turn and
   * step its first changed item is in, and the turns and steps before are the same instances.
   */
  public static synchronized List<Turn> of(Session s) {
    var shown = lastShown;
    if (shown.session() == s) {
      return shown.turns();
    }
    var turns = counted(derive(s.items()).turns(), s);
    lastShown = new Shown(s, turns);
    return turns;
  }

  /** {@code s}'s turns derived from nothing and keeping nothing: what {@link #of} must give. */
  public static List<Turn> fresh(Session s) {
    return counted(scan(s.items(), List.of(), 0), s);
  }

  /**
   * {@code turns} with {@code total} as the time of the newest, when known: the turn the view knows
   * the time of, which the session does not keep.
   */
  public static List<Turn> timed(List<Turn> turns, Optional<Duration> total) {
    if (turns.isEmpty() || total.isEmpty()) {
      return turns;
    }
    var list = new ArrayList<>(turns);
    var t = list.getLast();
    list.set(
        list.size() - 1,
        new Turn(
            t.number(),
            t.first(),
            t.last(),
            t.request(),
            t.steps(),
            t.tally(),
            t.figures().total(Span.of(total.get()))));
    return List.copyOf(list);
  }

  /** {@code turns} with the session's last call's counts on its last step, when it is idle. */
  private static List<Turn> counted(List<Turn> turns, Session s) {
    var usage = s.usage();
    if (s.busy() || usage.context() <= 0 || turns.isEmpty() || turns.getLast().steps().isEmpty()) {
      return turns;
    }
    var t = turns.getLast();
    var steps = new ArrayList<>(t.steps());
    var last = steps.getLast();
    var figures = last.figures().tokens(usage.context(), usage.cached());
    boolean miss = steps.size() > 1 && missed(steps.get(steps.size() - 2).figures(), figures);
    steps.set(
        steps.size() - 1,
        new Step(
            last.turn(),
            last.number(),
            last.first(),
            last.last(),
            last.label(),
            last.tally(),
            figures,
            miss,
            last.upTo(),
            last.toolsUpTo()));
    var list = new ArrayList<>(turns);
    list.set(list.size() - 1, turn(t.number(), t.first(), t.last(), t.request(), steps));
    return List.copyOf(list);
  }

  /** Whether the cache hit of {@code now} fell below half of {@code before}'s, both known. */
  public static boolean missed(Figures before, Figures now) {
    var a = before.cacheHit();
    var b = now.cacheHit();
    return a.isPresent() && b.isPresent() && b.get() < a.get() / 2;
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
    var turns = best == null ? scan(items, List.of(), 0) : scan(items, best.turns(), same);
    var d = new Derived(items, turns);
    if (best != null && same >= best.items().size() - 1) {
      KEPT.remove(best);
    }
    KEPT.addFirst(d);
    while (KEPT.size() > KEPT_LISTS) {
      KEPT.removeLast();
    }
    return d;
  }

  /**
   * The turns of {@code items}, keeping of {@code last} (derived from a list whose first {@code
   * same} items are these) every turn and step whose next one begins at an unchanged item.
   */
  private static List<Turn> scan(List<Session.Item> items, List<Turn> last, int same) {
    var turns = new ArrayList<Turn>();
    int t = 0;
    while (t + 1 < last.size() && last.get(t + 1).first() < same) {
      turns.add(last.get(t));
      t++;
    }
    var scanner = new Scanner(items, turns);
    if (t < last.size() && last.get(t).first() < same) {
      var open = last.get(t);
      var kept = new ArrayList<Step>();
      while (kept.size() + 1 < open.steps().size()
          && open.steps().get(kept.size() + 1).first() < same) {
        kept.add(open.steps().get(kept.size()));
      }
      if (kept.isEmpty()) {
        scanner.from(open.first(), before(open.number()));
      } else {
        scanner.within(open, kept);
      }
    } else if (t < last.size()) {
      scanner.from(last.get(t).first(), before(last.get(t).number()));
    } else {
      scanner.from(0, Trajectory.Place.START);
    }
    scanner.run();
    return List.copyOf(turns);
  }

  /** A place before turn {@code number}'s request. */
  private static Trajectory.Place before(int number) {
    return number == 0 ? Trajectory.Place.START : new Trajectory.Place(number - 1, 0, false);
  }

  /** Walks items from a place, closing steps and turns as they end. */
  private static final class Scanner {
    private final List<Session.Item> items;
    private final List<Turn> turns;
    private List<Step> steps = new ArrayList<>();
    private int at;
    private Trajectory.Place place = Trajectory.Place.START;
    private boolean inTurn;
    private int turnFirst;
    private String request = "";
    private int stepFirst = -1;
    private int stepLast;
    private Tally tally = Tally.NONE;
    private Span tools = Span.NONE;
    private final List<String> names = new ArrayList<>();
    private String answer = "";

    Scanner(List<Session.Item> items, List<Turn> turns) {
      this.items = items;
      this.turns = turns;
    }

    /** Starts at item {@code from}, which begins a turn, from {@code before}. */
    void from(int from, Trajectory.Place before) {
      at = from;
      place = before;
      inTurn = false;
    }

    /** Starts inside {@code open}, after its {@code kept} steps, at the step that follows them. */
    void within(Turn open, List<Step> kept) {
      steps = new ArrayList<>(kept);
      at = open.steps().get(kept.size()).first();
      place = new Trajectory.Place(open.number(), kept.size(), true);
      inTurn = true;
      turnFirst = open.first();
      request = open.request();
    }

    void run() {
      for (; at < items.size(); at++) {
        var item = items.get(at);
        var next = place.next(item);
        if (!inTurn || next.turn() != place.turn()) {
          if (inTurn) {
            closeTurn(at - 1);
          }
          inTurn = true;
          turnFirst = at;
          request = item instanceof Session.User(var text) ? Trajectory.line(text) : BEFORE;
        } else if (next.step() != place.step()) {
          closeStep();
        }
        place = next;
        if (place.step() > 0) {
          if (stepFirst < 0) {
            stepFirst = at;
          }
          stepLast = at;
          add(item);
        }
      }
      if (inTurn) {
        closeTurn(items.size() - 1);
      }
    }

    private void add(Session.Item item) {
      switch (item) {
        case Session.Tool tool -> {
          int mark = tool.name().indexOf('\u203a');
          var name = mark < 0 ? tool.name() : tool.name().substring(mark + 1).strip();
          tally =
              tally.plus(
                  Tally.call(
                      name,
                      tool.state() == Session.ToolState.FAILED
                          || tool.state() == Session.ToolState.DENIED,
                      tool.output().length()));
          tools = tools.plus(Span.UNKNOWN);
          names.add(name);
        }
        case Session.SubAgent a -> {
          tally = tally.plus(Tally.call("subagent", a.state() == Session.AgentState.FAILED, 0));
          tools = tools.plus(Span.of(Duration.ofSeconds(a.seconds())));
          names.add("subagent");
        }
        case Session.Reply(var _, var text) -> {
          if (answer.isEmpty()) {
            answer = Trajectory.line(text);
          }
        }
        default -> {}
      }
    }

    private void closeStep() {
      if (stepFirst < 0) {
        return;
      }
      var before = steps.isEmpty() ? null : steps.getLast();
      var upTo = before == null ? tally : before.upTo().plus(tally);
      var toolsUpTo = before == null ? tools : before.toolsUpTo().plus(tools);
      var figures =
          new Figures(
              Optional.empty(),
              Optional.empty(),
              Optional.empty(),
              Optional.empty(),
              Optional.empty(),
              tools,
              Span.UNKNOWN);
      steps.add(
          new Step(
              place.turn(),
              place.step(),
              stepFirst,
              stepLast,
              label(),
              tally,
              figures,
              false,
              upTo,
              toolsUpTo));
      stepFirst = -1;
      tally = Tally.NONE;
      tools = Span.NONE;
      names.clear();
      answer = "";
    }

    private String label() {
      if (names.isEmpty()) {
        return answer.isEmpty() ? "thinking" : "answer \u00b7 " + answer;
      }
      var distinct = names.stream().distinct().toList();
      var shown = String.join(", ", distinct.subList(0, Math.min(3, distinct.size())));
      return distinct.size() > 3 ? shown + ", " + (distinct.size() - 3) + " more" : shown;
    }

    private void closeTurn(int last) {
      closeStep();
      turns.add(turn(place.turn(), turnFirst, last, request, steps));
      steps = new ArrayList<>();
    }
  }

  /** What turn 0 says: it holds what came before the first request. */
  public static final String BEFORE = "Before the first request";

  private static Turn turn(int number, int first, int last, String request, List<Step> steps) {
    var tally = steps.isEmpty() ? Tally.NONE : steps.getLast().upTo();
    var tools = steps.isEmpty() ? Span.NONE : steps.getLast().toolsUpTo();
    var figures = Figures.NONE;
    if (!steps.isEmpty()) {
      var end = steps.getLast().figures();
      figures =
          new Figures(
              end.context(),
              end.cached(),
              sum(steps, s -> s.figures().output().map(Integer::longValue)).map(Long::intValue),
              steps.getFirst().figures().firstToken(),
              sum(steps, s -> s.figures().model().map(Duration::toMillis)).map(Duration::ofMillis),
              tools,
              Span.UNKNOWN);
    }
    return new Turn(number, first, last, request, steps, tally, figures);
  }

  /** The sum of {@code f} over {@code steps}, when every step has it. */
  private static Optional<Long> sum(List<Step> steps, Function<Step, Optional<Long>> f) {
    long total = 0;
    for (var s : steps) {
      var v = f.apply(s);
      if (v.isEmpty()) {
        return Optional.empty();
      }
      total += v.get();
    }
    return Optional.of(total);
  }
}
