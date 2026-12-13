package lotus.studio.ui.agent;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Inspect;
import lotus.studio.domain.agent.Statistics;
import lotus.studio.ui.agent.Ids.Hashed;

/**
 * The Agent view's Statistics tab (ADR 0124, 0134): the shown session's figures as one table, a row
 * per turn and, while it is open, a row per step under it ({@link Statistics}). Its columns: turn
 * or step, what set it off (the request, or when the step began), what it did (its tools with their
 * counts, else its answer), context, output, cache hit, first token, model time, output speed, tool
 * time, and its total time as a bar beside the time. A turn's row folds its steps; a step's row
 * shows its item in the chat. Over the table, its options: a Total row, each context's growth since
 * the row before, the context as the latest call's or summed over the steps, and Expand or Collapse
 * all. A figure the session did not record shows as "—" (ADR 0031).
 *
 * <p>The rows are one keyed {@code ui.split} in a lazy column (ADR 0126): only the rows near the
 * view are drawn and placed, and a turn or step that did not change is the same instance, so a
 * streamed word draws only the newest turn's rows. Pure view.
 */
public final class StatisticsView {

  private StatisticsView() {}

  /** What a figure the session did not record shows. */
  public static final String NONE = "—";

  /** The most tools a row names before "n more". */
  static final int TOOLS = 3;

  /** The width of the first column. */
  private static final float FIRST = 196;

  /** The width of a figure's column. */
  private static final float FIGURE = 92;

  /** The width of the total time's column. */
  private static final float TOTAL = 230;

  /** A row's height. */
  private static final float ROW = 32;

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT);
  private static final DateTimeFormatter MOMENT =
      DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.ROOT);

  /**
   * A turn's row as listed: the turn, whether its steps show, its time's share of the bar, the
   * context it shows and what that grew by since the turn before.
   */
  private record TurnRow(
      Statistics.Turn turn,
      boolean open,
      float share,
      Optional<Integer> context,
      Optional<Integer> delta) {}

  /** A step's row as listed, as a turn's. */
  private record StepRow(
      Statistics.Step step, float share, Optional<Integer> context, Optional<Integer> delta) {}

  /** The Total row: the session's figures and counts. */
  private record TotalRow(
      Statistics.Figures figures, Optional<Integer> context, int turns, int steps, int calls) {}

  /** The rows as listed: each turn, after an open one its steps, then the Total row if asked. */
  private record Listed(
      List<Statistics.Turn> turns, Inspect.Figures state, String session, List<Object> rows) {}

  private static Listed lastListed = new Listed(List.of(), Inspect.Figures.EMPTY, "", List.of());

  /**
   * The rows of {@code turns}: a row equal to one listed last (the same turn or step instance, open
   * alike, the same share and context) is that instance, so only what changed is drawn again.
   */
  private static synchronized List<Object> listed(
      List<Statistics.Turn> turns, Inspect.Figures state, String session) {
    var last = lastListed;
    if (last.turns() == turns && last.state() == state && last.session().equals(session)) {
      return last.rows();
    }
    long longest = 0;
    for (var t : turns) {
      longest = Math.max(longest, millis(t.figures()));
    }
    var before = new HashMap<String, Object>();
    if (last.session().equals(session)) {
      for (var r : last.rows()) {
        before.put(rowKey(r), r);
      }
    }
    var rows = new ArrayList<Object>(turns.size() + 1);
    Optional<Integer> turnBefore = Optional.empty();
    Optional<Integer> stepBefore = Optional.empty();
    long all = 0;
    boolean allKnown = !turns.isEmpty();
    for (var t : turns) {
      boolean open = state.open(session, t.key());
      var context =
          state.cumulative()
              ? Statistics.cumulative(t.steps(), t.steps().size())
              : t.figures().context();
      if (context.isPresent()) {
        all += context.get();
      } else {
        allKnown = false;
      }
      var row =
          new TurnRow(
              t, open, share(t.figures(), longest), context, delta(context, turnBefore, state));
      rows.add(before.get(t.key()) instanceof TurnRow old && old.equals(row) ? old : row);
      if (context.isPresent()) {
        turnBefore = context;
      }
      for (int i = 0; i < t.steps().size(); i++) {
        var step = t.steps().get(i);
        var stepContext =
            state.cumulative() ? Statistics.cumulative(t.steps(), i + 1) : step.figures().context();
        if (open) {
          var sr =
              new StepRow(
                  step,
                  share(step.figures(), longest),
                  stepContext,
                  delta(stepContext, stepBefore, state));
          rows.add(before.get(step.key()) instanceof StepRow old && old.equals(sr) ? old : sr);
        }
        if (stepContext.isPresent()) {
          stepBefore = stepContext;
        }
      }
    }
    if (state.totals() && !turns.isEmpty()) {
      int steps = 0;
      int calls = 0;
      for (var t : turns) {
        steps += t.steps().size();
        calls += t.tally().calls();
      }
      var figures = Statistics.across(turns);
      var context =
          state.cumulative()
              ? (allKnown
                  ? Optional.of((int) Math.min(Integer.MAX_VALUE, all))
                  : Optional.<Integer>empty())
              : figures.context();
      var total = new TotalRow(figures, context, turns.size(), steps, calls);
      rows.add(before.get("total") instanceof TotalRow old && old.equals(total) ? old : total);
    }
    var list = List.copyOf(rows);
    lastListed = new Listed(turns, state, session, list);
    return list;
  }

  private static Optional<Integer> delta(
      Optional<Integer> now, Optional<Integer> before, Inspect.Figures state) {
    if (!state.delta() || now.isEmpty() || before.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(now.get() - before.get());
  }

  private static long millis(Statistics.Figures f) {
    return f.total().known().map(Duration::toMillis).orElse(0L);
  }

  private static float share(Statistics.Figures f, long longest) {
    long ms = millis(f);
    return ms > 0 && longest > 0 ? Math.clamp(ms / (float) longest, 0.02f, 1f) : 0;
  }

  private static String rowKey(Object row) {
    return switch (row) {
      case TurnRow t -> t.turn().key();
      case StepRow s -> s.step().key();
      default -> "total";
    };
  }

  /** What every row is drawn from besides itself. */
  private record Context(Hashed theme, String session, List<String> tools) {}

  /** The tools of {@code turns} in the order they were first called: their colours' order. */
  private record Palette(List<Statistics.Turn> turns, List<String> tools) {}

  private static Palette lastPalette = new Palette(List.of(), List.of());

  private static synchronized List<String> palette(List<Statistics.Turn> turns) {
    var last = lastPalette;
    if (last.turns() == turns) {
      return last.tools();
    }
    var seen = new LinkedHashSet<String>();
    for (var t : turns) {
      for (var step : t.steps()) {
        for (var c : step.tally().tools()) {
          seen.add(c.name());
        }
      }
    }
    var tools = List.copyOf(seen);
    lastPalette = new Palette(turns, last.tools().equals(tools) ? last.tools() : tools);
    return lastPalette.tools();
  }

  /** The tab for the shown session. */
  public static Node<Message> view(Studio studio, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var s = studio.agent().session();
    var state = studio.agent().inspect().statistics();
    var turns = Statistics.of(s);
    var rows = listed(turns, state, s.id());
    boolean all = state.all().contains(s.id());
    int steps = 0;
    int calls = 0;
    for (var turn : turns) {
      steps += turn.steps().size();
      calls += turn.tally().calls();
    }
    var bar =
        ui.row(
                k.text(
                        plural(turns.size(), "turn")
                            + " · "
                            + plural(steps, "step")
                            + " · "
                            + plural(calls, "call"),
                        Type.XS)
                    .color(look.muted())
                    .maxLines(1),
                ui.row().grow(1),
                option("Total row", state.totals(), HeaderMessage.Option.TOTALS, k),
                option("Context delta", state.delta(), HeaderMessage.Option.DELTA, k),
                k.text("Context", Type.XS).color(look.muted()).noWrap(),
                k.segmented(
                    k.segment(
                        "Latest",
                        !state.cumulative(),
                        new HeaderMessage.Table(HeaderMessage.Option.CUMULATIVE, false)),
                    k.segment(
                        "Cumulative",
                        state.cumulative(),
                        new HeaderMessage.Table(HeaderMessage.Option.CUMULATIVE, true))),
                k.button(
                    all ? "Collapse all" : "Expand all",
                    new HeaderMessage.ExpandAll(s.id(), !all),
                    Kit.Variant.GHOST,
                    Kit.Size.SM))
            .gap(t.space(3))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(2), t.space(6)));
    Node<Message> list;
    if (turns.isEmpty()) {
      list =
          ui.column(k.text("Nothing has run yet.", Type.SM).color(look.muted()))
              .padding(Insets.symmetric(t.space(8), t.space(6)))
              .grow(1);
    } else {
      var context = new Context(new Hashed(t), s.id(), palette(turns));
      var split =
          ui.split(
              rows,
              StatisticsView::rowKey,
              context,
              r -> false,
              (r, x) ->
                  switch (r) {
                    case TurnRow turn -> turnRow(turn, x, k);
                    case StepRow step -> stepRow(step, x, k);
                    default -> totalRow((TotalRow) r, k);
                  });
      list =
          ui.column(
                  new Node.Box<Message>(Axis.COLUMN, List.of(split), Style.empty(), List.of())
                      .padding(Insets.of(0, t.space(4), t.space(30), t.space(4)))
                      .lazy())
              .grow(1)
              .scrollY(ScrollAnchor.END)
              .key("statistics-" + s.id());
    }
    return ui.column(
            bar.key("bar"),
            ui.row().height(AgentView.HAIRLINE).background(look.hairline()),
            head(k).key("head"),
            ui.row().height(AgentView.HAIRLINE).background(look.hairline()),
            list)
        .grow(1)
        .background(look.page());
  }

  private static Node<Message> option(
      String label, boolean on, HeaderMessage.Option option, Kit<Message> k) {
    var t = k.theme();
    return k.ui()
        .row(
            k.text(label, Type.XS).color(ChatLook.of(t).muted()).noWrap(),
            k.toggle(on, new HeaderMessage.Table(option, !on), label))
        .gap(t.space(1.5f))
        .align(Align.CENTER)
        .onPress(new HeaderMessage.Table(option, !on));
  }

  /** The columns' names, in the muted ink. */
  private static Node<Message> head(Kit<Message> k) {
    var t = k.theme();
    var muted = ChatLook.of(t).muted();
    var cells = new ArrayList<Node<Message>>(12);
    for (var name :
        List.of(
            "Turn / step",
            "Trigger",
            "Execution",
            "Context",
            "Output",
            "Cache hit",
            "First token",
            "Model time",
            "Output speed",
            "Tool time",
            "Total time")) {
      cells.add(k.text(name, Type.XS).color(muted).maxLines(1));
    }
    return columns(cells, k).height(28).padding(Insets.symmetric(0, t.space(8)));
  }

  /**
   * {@code cells} in the table's columns: the first fixed, the trigger and the execution sharing
   * what is left, each figure fixed, the total time fixed.
   */
  private static Node.Box<Message> columns(List<Node<Message>> cells, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Message>>(cells.size());
    for (int i = 0; i < cells.size(); i++) {
      var cell = ui.row(cells.get(i)).align(Align.CENTER).clip();
      var sized =
          i == 0
              ? cell.width(FIRST).shrinkTo(120)
              : i <= 2
                  ? cell.grow(1).width(120).shrinkTo(60)
                  : i == cells.size() - 1
                      ? cell.width(TOTAL).shrinkTo(120)
                      : cell.width(FIGURE).shrinkTo(64);
      out.add(sized.padding(Insets.symmetric(0, t.space(1))).key(i));
    }
    return ui.row(out).align(Align.CENTER);
  }

  private static Node.Box<Message> turnRow(TurnRow row, Context c, Kit<Message> k) {
    var turn = row.turn();
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var f = turn.figures();
    var when =
        turn.steps().isEmpty() || turn.steps().getFirst().began() <= 0
            ? ""
            : DAY.format(
                Instant.ofEpochMilli(turn.steps().getFirst().began())
                    .atZone(ZoneId.systemDefault()));
    var chevron =
        turn.steps().isEmpty()
            ? ui.row().width(14)
            : ui.row(
                    k.icon(row.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                        .color(look.muted()))
                .width(14);
    var first =
        ui.row(
                chevron,
                k.text(turn.number() == 0 ? "Before" : "Turn " + turn.number(), Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(look.ink())
                    .noWrap(),
                k.text(when.isEmpty() ? "" : "· " + when, Type.XS).color(look.muted()).maxLines(1))
            .gap(t.space(1))
            .align(Align.CENTER);
    var cells = new ArrayList<Node<Message>>(11);
    cells.add(first);
    cells.add(k.text(turn.request(), Type.SM).color(look.ink()).maxLines(1).giveUp(1));
    cells.add(execution(turn.tally(), lastLabel(turn), c.tools(), k));
    figures(cells, f, row.context(), row.delta(), true, k);
    cells.add(total(f, row.share(), 6, true, k));
    var box =
        columns(cells, k)
            .height(ROW)
            .radius(6)
            .padding(Insets.symmetric(0, t.space(4)))
            .background(t.muted());
    return turn.steps().isEmpty()
        ? box
        : k.quiet(box)
            .onPress(new HeaderMessage.Fold(c.session(), turn.key()))
            .tooltip(row.open() ? "Fold its steps" : "Show its steps");
  }

  private static String lastLabel(Statistics.Turn turn) {
    return turn.steps().isEmpty() ? "" : turn.steps().getLast().label();
  }

  private static Node.Box<Message> stepRow(StepRow row, Context c, Kit<Message> k) {
    var step = row.step();
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var head = new ArrayList<Node<Message>>(3);
    head.add(ui.row().width(14 + t.space(3)));
    head.add(k.text("Step " + step.number(), Type.SM).color(look.secondary()).noWrap());
    if (step.cacheMiss()) {
      head.add(k.text("cache miss", Type.XS).color(t.warning()).noWrap());
    }
    var when =
        step.began() <= 0
            ? NONE
            : MOMENT.format(Instant.ofEpochMilli(step.began()).atZone(ZoneId.systemDefault()));
    var cells = new ArrayList<Node<Message>>(11);
    cells.add(
        new Node.Box<Message>(Axis.ROW, head, Style.empty(), List.of())
            .gap(t.space(1.5f))
            .align(Align.CENTER));
    cells.add(k.text(when, Type.XS).fontFamily(t.fonts().mono()).color(look.muted()).maxLines(1));
    cells.add(execution(step.tally(), step.label(), c.tools(), k));
    figures(cells, step.figures(), row.context(), row.delta(), false, k);
    cells.add(total(step.figures(), row.share(), 3, false, k));
    return k.quiet(columns(cells, k).height(ROW).radius(6).padding(Insets.symmetric(0, t.space(4))))
        .onPress(new HeaderMessage.Open(c.session(), step.first()))
        .tooltip("Show in Chat");
  }

  private static Node.Box<Message> totalRow(TotalRow row, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var cells = new ArrayList<Node<Message>>(11);
    cells.add(
        ui.row(
                ui.row().width(14),
                k.text("Total", Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(look.ink())
                    .noWrap())
            .gap(t.space(1))
            .align(Align.CENTER));
    cells.add(
        k.text(plural(row.turns(), "turn") + " · " + plural(row.steps(), "step"), Type.SM)
            .color(look.muted())
            .maxLines(1));
    cells.add(k.text(plural(row.calls(), "call"), Type.SM).color(look.muted()).maxLines(1));
    figures(cells, row.figures(), row.context(), Optional.empty(), true, k);
    cells.add(total(row.figures(), row.figures().total().known().isPresent() ? 1 : 0, 6, true, k));
    return ui.column(
        ui.row().height(AgentView.HAIRLINE).background(look.hairline()),
        columns(cells, k).height(ROW + 4).padding(Insets.symmetric(0, t.space(4))));
  }

  /** What a row did: its tools with their counts and failures, else its answer's first line. */
  private static Node<Message> execution(
      Statistics.Tally tally, String label, List<String> palette, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    if (tally.calls() == 0) {
      var answer = label.startsWith("answer") ? label : label.isEmpty() ? "no answer" : label;
      int dot = answer.indexOf(" · ");
      if (dot > 0) {
        return ui.row(
                k.text(answer.substring(0, dot), Type.SM).color(look.ink()).noWrap(),
                k.text(answer.substring(dot), Type.SM).color(look.muted()).maxLines(1).giveUp(1))
            .align(Align.CENTER);
      }
      return k.text(answer, Type.SM).color(look.muted()).maxLines(1).giveUp(1);
    }
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (tally.failed() > 0) {
      parts.add(
          k.text(tally.failed() + " failed", Type.XS)
              .fontWeight(FontWeight.MEDIUM)
              .color(t.destructive())
              .noWrap()
              .key("failed"));
    }
    var tools = tally.tools();
    for (int i = 0; i < Math.min(TOOLS, tools.size()); i++) {
      var c = tools.get(i);
      parts.add(
          ui.row(
                  k.dot(6, hue(c.name(), palette, k)),
                  k.text(c.name() + " ×" + c.count(), Type.XS).color(look.secondary()).noWrap())
              .gap(t.space(1))
              .align(Align.CENTER)
              .key("tool-" + c.name()));
    }
    if (tools.size() > TOOLS) {
      parts.add(
          k.text("+" + (tools.size() - TOOLS), Type.XS).color(look.muted()).noWrap().key("more"));
    }
    return ui.row(parts).gap(t.space(2)).align(Align.CENTER).clip();
  }

  /** The figures' cells: context (and its growth), output, cache hit, first token, times, speed. */
  private static void figures(
      List<Node<Message>> cells,
      Statistics.Figures f,
      Optional<Integer> context,
      Optional<Integer> delta,
      boolean strong,
      Kit<Message> k) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var shown = figure(context.map(ContextUse::tokens), strong, k);
    cells.add(
        delta
            .<Node<Message>>map(d ->
                k.ui()
                    .row(
                        shown,
                        k.text((d >= 0 ? "+" : "−") + ContextUse.tokens(Math.abs(d)), Type.XS)
                            .color(d > 0 ? t.warning() : look.muted())
                            .noWrap())
                    .gap(t.space(1))
                    .align(Align.CENTER))
            .orElse(shown));
    cells.add(figure(f.output().map(ContextUse::tokens), strong, k));
    cells.add(figure(f.cacheHit().map(StatisticsView::share), strong, k));
    cells.add(figure(f.firstToken().map(StatisticsView::time), strong, k));
    cells.add(figure(f.model().map(StatisticsView::time), strong, k));
    cells.add(figure(f.speed().map(v -> String.format(Locale.ROOT, "%.1f tok/s", v)), strong, k));
    cells.add(figure(f.tools().known().map(StatisticsView::time), strong, k));
  }

  private static Node<Message> figure(Optional<String> value, boolean strong, Kit<Message> k) {
    var look = ChatLook.of(k.theme());
    return k.text(value.orElse(NONE), Type.SM)
        .fontWeight(strong && value.isPresent() ? FontWeight.MEDIUM : FontWeight.REGULAR)
        .color(value.isPresent() ? look.ink() : look.muted())
        .maxLines(1);
  }

  /**
   * The colour a tool is drawn in: the hues in the order the session first called its tools, so the
   * first tools differ, and a tool keeps its colour wherever it shows.
   */
  static Color hue(String tool, List<String> palette, Kit<Message> k) {
    var hues = k.hues();
    int at = palette.indexOf(tool);
    return hues.get(Math.floorMod(at < 0 ? tool.hashCode() : at, hues.size()));
  }

  /** Total time: a bar as long as its share of the longest turn's, and the time. */
  private static Node<Message> total(
      Statistics.Figures f, float share, float thick, boolean strong, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var known = f.total().known();
    var fill = strong ? t.info() : t.info().withAlpha(0.7);
    var track =
        share > 0
            ? ui.row(
                    ui.row().grow(share).width(0).height(thick).radius(thick / 2).background(fill),
                    ui.row().grow(1 - share).width(0))
                .grow(1)
                .width(0)
                .height(thick)
                .radius(thick / 2)
                .background(look.hairline())
            : ui.row().grow(1).width(0).height(thick).radius(thick / 2).background(look.hairline());
    return ui.row(
            track,
            ui.row(
                    k.text(known.map(StatisticsView::time).orElse(NONE), Type.SM)
                        .fontWeight(
                            strong && known.isPresent() ? FontWeight.MEDIUM : FontWeight.REGULAR)
                        .color(known.isPresent() ? look.ink() : look.muted())
                        .noWrap())
                .width(62))
        .gap(t.space(2))
        .align(Align.CENTER)
        .grow(1);
  }

  /**
   * {@code d} as a person reads it: {@code 90 ms}, {@code 39.65 s}, {@code 2.7 min}, {@code 1.2 h}.
   */
  public static String time(Duration d) {
    long ms = d.toMillis();
    if (ms < 1000) {
      return ms + " ms";
    }
    if (ms < 60_000) {
      return trim(String.format(Locale.ROOT, "%.2f", ms / 1000.0)) + " s";
    }
    if (ms < 3_600_000) {
      return trim(String.format(Locale.ROOT, "%.1f", ms / 60_000.0)) + " min";
    }
    return trim(String.format(Locale.ROOT, "%.1f", ms / 3_600_000.0)) + " h";
  }

  /** A share in [0, 1] as a percentage with two decimals: {@code 95.57%}. */
  public static String share(double v) {
    return String.format(Locale.ROOT, "%.2f%%", v * 100);
  }

  private static String trim(String number) {
    return number.contains(".") ? number.replaceAll("0+$", "").replaceAll("\\.$", "") : number;
  }

  private static String plural(int n, String word) {
    return n + " " + word + (n == 1 ? "" : "s");
  }
}
