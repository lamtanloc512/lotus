package lotus.studio.ui.agent;

import java.time.Duration;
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
import lotus.api.Icon;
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
 * The Agent view's Statistics tab (ADR 0124): one card per turn of the shown session, newest last
 * ({@link Statistics}): its request, chips of its failed calls, its tools with their counts and the
 * characters they returned, a bar of its calls by tool, the grid of what was recorded of it, and
 * its total time as a bar; under it, folded, a card per step, marked "cache miss" where the cached
 * share fell. The figures come from the session's model calls and times (ADR 0125); one the session
 * did not record shows as "—" (ADR 0031), as everything but the last step's context does in a
 * session saved before times were kept.
 *
 * <p>The cards are one keyed {@code ui.split} in a lazy column (ADR 0126): only the cards near the
 * view are drawn and placed, and a turn or a step that did not change is the same instance, so a
 * streamed word draws only the newest turn's card. Pure view.
 */
public final class StatisticsView {

  private StatisticsView() {}

  /** What a figure the session did not record shows. */
  public static final String NONE = "—";

  /** The most tools a turn's chips name before "n more". */
  static final int TOOLS = 3;

  /** A turn's card as listed: the turn, whether its steps show, and its time's share of the bar. */
  private record TurnCard(Statistics.Turn turn, boolean open, float share) {}

  /** A step's card as listed: the step and its time's share of the bar. */
  private record StepCard(Statistics.Step step, float share) {}

  /** The cards as listed: each turn, and after an open one its steps. */
  private record Listed(
      List<Statistics.Turn> turns, Inspect.Figures state, String session, List<Object> cards) {}

  private static Listed lastListed = new Listed(List.of(), Inspect.Figures.EMPTY, "", List.of());

  /**
   * The cards of {@code turns}: a card equal to one listed last (the same turn or step instance,
   * open alike, the same share) is that instance, so only what changed is drawn again.
   */
  private static synchronized List<Object> listed(
      List<Statistics.Turn> turns, Inspect.Figures state, String session) {
    var last = lastListed;
    if (last.turns() == turns && last.state() == state && last.session().equals(session)) {
      return last.cards();
    }
    long longest = 0;
    for (var t : turns) {
      longest = Math.max(longest, millis(t.figures()));
      if (state.open(session, t.key())) {
        for (var step : t.steps()) {
          longest = Math.max(longest, millis(step.figures()));
        }
      }
    }
    var before = new HashMap<String, Object>();
    if (last.session().equals(session)) {
      for (var c : last.cards()) {
        before.put(cardKey(c), c);
      }
    }
    var cards = new ArrayList<Object>(turns.size());
    for (var t : turns) {
      boolean open = state.open(session, t.key());
      var card = new TurnCard(t, open, share(t.figures(), longest));
      cards.add(
          before.get(t.key()) instanceof TurnCard old
                  && old.turn() == t
                  && old.open() == open
                  && old.share() == card.share()
              ? old
              : card);
      if (open) {
        for (var step : t.steps()) {
          var sc = new StepCard(step, share(step.figures(), longest));
          cards.add(
              before.get(step.key()) instanceof StepCard old
                      && old.step() == step
                      && old.share() == sc.share()
                  ? old
                  : sc);
        }
      }
    }
    var list = List.copyOf(cards);
    lastListed = new Listed(turns, state, session, list);
    return list;
  }

  private static long millis(Statistics.Figures f) {
    return f.total().known().map(Duration::toMillis).orElse(0L);
  }

  private static float share(Statistics.Figures f, long longest) {
    long ms = millis(f);
    return ms > 0 && longest > 0 ? Math.clamp(ms / (float) longest, 0.02f, 1f) : 0;
  }

  private static String cardKey(Object card) {
    return card instanceof TurnCard t ? t.turn().key() : ((StepCard) card).step().key();
  }

  /** What every card is drawn from besides itself. */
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
    var cards = listed(turns, state, s.id());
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
                    .noWrap(),
                ui.row().grow(1),
                k.button(
                    all ? "Collapse all" : "Expand all",
                    new HeaderMessage.ExpandAll(s.id(), !all),
                    Kit.Variant.GHOST,
                    Kit.Size.SM))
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
              cards,
              StatisticsView::cardKey,
              context,
              c -> false,
              (c, x) -> {
                if (c instanceof TurnCard turn) {
                  return turnCard(turn, x, k);
                }
                return stepCard((StepCard) c, x, k);
              });
      list =
          ui.column(
                  new Node.Box<Message>(Axis.COLUMN, List.of(split), Style.empty(), List.of())
                      .gap(t.space(3))
                      .maxWidth(AgentView.COLUMN + 2 * t.space(6))
                      .padding(Insets.symmetric(t.space(3), t.space(6)))
                      .lazy())
              .align(Align.CENTER)
              .grow(1)
              .scrollY(ScrollAnchor.END)
              .key("statistics-" + s.id());
    }
    return ui.column(
            bar.key("bar"), ui.row().height(AgentView.HAIRLINE).background(look.hairline()), list)
        .grow(1)
        .background(look.page());
  }

  private static Node.Box<Message> turnCard(TurnCard card, Context c, Kit<Message> k) {
    var turn = card.turn();
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Message>>();
    parts.add(
        ui.row(
                k.text(turn.number() == 0 ? "Before" : "Turn " + turn.number(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(look.ink())
                    .noWrap(),
                ui.row().grow(1),
                fold(card, c.session(), k))
            .align(Align.CENTER)
            .gap(t.space(2)));
    if (!turn.request().isEmpty()) {
      parts.add(k.text(turn.request(), Type.SM).color(look.ink()).maxLines(1));
    }
    chips(turn.tally(), c.tools(), k).ifPresent(parts::add);
    kinds(turn.tally(), c.tools(), k).ifPresent(parts::add);
    parts.add(grid(turn.figures(), k));
    parts.add(total(turn.figures(), card.share(), k));
    return AgentView.card(
        new Node.Box<Message>(Axis.COLUMN, parts, Style.empty(), List.of())
            .gap(t.space(2))
            .padding(Insets.symmetric(t.space(3), t.space(4))),
        k);
  }

  private static Node<Message> fold(TurnCard card, String session, Kit<Message> k) {
    var turn = card.turn();
    var ui = k.ui();
    var t = k.theme();
    var muted = ChatLook.of(t).muted();
    if (turn.steps().isEmpty()) {
      return ui.row();
    }
    Icon icon = card.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT;
    return k.quiet(
        ui.row(
                k.text(plural(turn.steps().size(), "step"), Type.XS).color(muted).noWrap(),
                k.icon(icon, 12).color(muted))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(24)
            .radius(4)
            .padding(Insets.symmetric(0, t.space(1.5f)))
            .onPress(new HeaderMessage.Fold(session, turn.key())));
  }

  private static Node<Message> stepCard(StepCard card, Context c, Kit<Message> k) {
    var step = card.step();
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var head = new ArrayList<Node<Message>>();
    head.add(
        k.text("Step " + step.number(), Type.SM)
            .fontWeight(FontWeight.MEDIUM)
            .color(look.secondary())
            .noWrap());
    if (step.cacheMiss()) {
      head.add(k.text("cache miss", Type.XS).color(t.warning()).noWrap());
    }
    var parts = new ArrayList<Node<Message>>();
    parts.add(
        new Node.Box<Message>(Axis.ROW, head, Style.empty(), List.of())
            .gap(t.space(2))
            .align(Align.CENTER));
    var chips = chips(step.tally(), c.tools(), k);
    if (chips.isPresent()) {
      parts.add(chips.get());
    } else {
      parts.add(k.text(step.label(), Type.SM).color(look.ink()).maxLines(1));
    }
    parts.add(grid(step.figures(), k));
    parts.add(total(step.figures(), card.share(), k));
    return ui.row(
        ui.row().width(t.space(4)),
        AgentView.card(
                new Node.Box<Message>(Axis.COLUMN, parts, Style.empty(), List.of())
                    .gap(t.space(2))
                    .padding(Insets.symmetric(t.space(2.5f), t.space(4))),
                k)
            .grow(1));
  }

  /** The chips of a tally: failed calls, its tools with their counts, "n more", the characters. */
  private static Optional<Node<Message>> chips(
      Statistics.Tally tally, List<String> palette, Kit<Message> k) {
    if (tally.calls() == 0) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var chips = new ArrayList<Node.Keyed<Message>>();
    if (tally.failed() > 0) {
      chips.add(k.badge(tally.failed() + " failed", Kit.Variant.DESTRUCTIVE).key("failed"));
    }
    var tools = tally.tools();
    for (int i = 0; i < Math.min(TOOLS, tools.size()); i++) {
      var c = tools.get(i);
      chips.add(
          chip(c.name() + " ×" + c.count(), Optional.of(hue(c.name(), palette, k)), k)
              .key("tool-" + c.name()));
    }
    if (tools.size() > TOOLS) {
      chips.add(chip((tools.size() - TOOLS) + " more", Optional.empty(), k).key("more"));
    }
    chips.add(
        chip(
                "→ "
                    + ContextUse.tokens((int) Math.min(Integer.MAX_VALUE, tally.chars()))
                    + " chars",
                Optional.empty(),
                k)
            .key("chars"));
    return Optional.of(ui.row(chips).wraps().gap(t.space(1.5f)).align(Align.CENTER));
  }

  private static Node<Message> chip(String label, Optional<Color> dot, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var text =
        k.text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(look.secondary()).noWrap();
    var inside =
        dot.<Node<Message>>map(
                d -> ui.row(k.dot(6, d), text).gap(t.space(1.5f)).align(Align.CENTER))
            .orElse(text);
    return ui.row(inside)
        .height(22)
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, t.space(2)))
        .radius(6)
        .border(AgentView.HAIRLINE, look.hairline());
  }

  /** A bar of the tally's calls by tool, each in its tool's colour. */
  private static Optional<Node<Message>> kinds(
      Statistics.Tally tally, List<String> palette, Kit<Message> k) {
    if (tally.calls() == 0) {
      return Optional.empty();
    }
    var ui = k.ui();
    var segments = new ArrayList<Node.Keyed<Message>>();
    for (var c : tally.tools()) {
      segments.add(
          ui.row()
              .grow(c.count())
              .width(0)
              .height(4)
              .background(hue(c.name(), palette, k))
              .key(c.name()));
    }
    return Optional.of(ui.row(segments).gap(1).radius(2).clip().tooltip("Calls by tool"));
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

  /** The grid: Context, Output, Cache hit, First token; Model time, Output speed, Tool time. */
  private static Node<Message> grid(Statistics.Figures f, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.row(
                cell("Context", f.context().map(ContextUse::tokens), k),
                cell("Output", f.output().map(ContextUse::tokens), k),
                cell("Cache hit", f.cacheHit().map(StatisticsView::share), k),
                cell("First token", f.firstToken().map(StatisticsView::time), k)),
            ui.row(
                cell("Model time", f.model().map(StatisticsView::time), k),
                cell(
                    "Output speed",
                    f.speed().map(v -> String.format(Locale.ROOT, "%.1f tok/s", v)),
                    k),
                cell("Tool time", f.tools().known().map(StatisticsView::time), k),
                ui.row().grow(1).width(0)))
        .gap(t.space(2));
  }

  private static Node<Message> cell(String label, Optional<String> value, Kit<Message> k) {
    var ui = k.ui();
    var look = ChatLook.of(k.theme());
    return ui.column(
            k.text(label, Type.XS).color(look.muted()).noWrap(),
            k.text(value.orElse(NONE), Type.SM)
                .fontWeight(FontWeight.MEDIUM)
                .color(value.isPresent() ? look.ink() : look.muted())
                .noWrap())
        .gap(2)
        .grow(1)
        .width(0);
  }

  /** Total time: a bar as long as its share of the longest time shown, and the time. */
  private static Node<Message> total(Statistics.Figures f, float share, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var known = f.total().known();
    var track =
        share > 0
            ? ui.row(
                    ui.row().grow(share).width(0).height(6).radius(3).background(t.info()),
                    ui.row().grow(1 - share).width(0))
                .grow(1)
                .width(0)
                .height(6)
                .radius(3)
                .background(look.hairline())
            : ui.row().grow(1).width(0).height(6).radius(3).background(look.hairline());
    return ui.row(
            k.text("Total time", Type.XS).color(look.muted()).noWrap(),
            track,
            k.text(known.map(StatisticsView::time).orElse(NONE), Type.SM)
                .fontWeight(FontWeight.MEDIUM)
                .color(known.isPresent() ? look.ink() : look.muted())
                .noWrap())
        .gap(t.space(3))
        .align(Align.CENTER);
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
