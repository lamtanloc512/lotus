package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.text.Memo;

/**
 * The Agent view's Trajectory tab (ADR 0124): the shown session's whole run as rows ({@link
 * Trajectory}), under a strip of three lanes (Input, Model, Tools) along the run whose marks scroll
 * to their row, the chips Turns, Calls and Sub-calls that show or hide their rows, and a search
 * over the rows' text. Pressing a row asks the conversation to show its item ({@link Open}).
 *
 * <p>The session records no time for its items, so the strip lays the run out in recorded order,
 * one column for a power of two rows ({@link Trajectory#strip}). The rows are one keyed {@code
 * ui.split} in a windowed column: a streamed word draws only its own row, and only the rows near
 * the view are placed.
 */
final class TrajectoryView {

  private TrajectoryView() {}

  /**
   * The tab's state.
   *
   * @param shown the kinds of rows the chips leave on
   * @param query the search
   * @param reveal the row a strip mark asked to show, until it was scrolled to ({@link Revealed})
   * @param token counts the marks pressed, so pressing the same one again scrolls to it again
   */
  record State(Set<Trajectory.Kind> shown, String query, Optional<String> reveal, int token) {

    static final State EMPTY =
        new State(EnumSet.allOf(Trajectory.Kind.class), "", Optional.empty(), 0);

    State {
      shown = shown.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(shown));
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(reveal, "reveal");
    }

    Trajectory.Filter filter() {
      return new Trajectory.Filter(shown, query);
    }
  }

  /** What the tab's controls send. */
  sealed interface Msg extends Pad.Msg permits Search, Toggle, Reveal, Revealed, Open {}

  /** The search field now holds {@code query}. */
  record Search(String query) implements Msg {}

  /** Show or hide the rows of {@code kind}. */
  record Toggle(Trajectory.Kind kind) implements Msg {}

  /** Scroll to the row keyed {@code key}, showing every row if a chip or the search hides it. */
  record Reveal(String key) implements Msg {}

  /**
   * The row asked for by press {@code token} has been scrolled to: it asks no more, so the list
   * goes back to placing only the rows near the view.
   */
  record Revealed(int token) implements Msg {}

  /** How long a row asks to be revealed: a frame or two. */
  static final Duration REVEALING = Duration.ofMillis(250);

  /**
   * Show item {@code item} of session {@code session} in the conversation: the Chat tab, at that
   * step. Kept as {@link Inspect#opened} for the tab row, which switches to Chat.
   */
  record Open(String session, int item) implements Msg {}

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
    var i = Inspect.of(m);
    var s = i.trajectory();
    if (msg instanceof Reveal(var key)) {
      var rows = Trajectory.of(m.harness().session().items());
      var hidden = Trajectory.filter(rows, s.filter()).stream().noneMatch(r -> r.key().equals(key));
      var next =
          hidden
              ? new State(State.EMPTY.shown(), "", Optional.of(key), s.token() + 1)
              : new State(s.shown(), s.query(), Optional.of(key), s.token() + 1);
      return Next.of(
          Inspect.with(m, i.trajectory(next)), Cmd.after(REVEALING, new Revealed(next.token())));
    }
    return Next.of(
        switch (msg) {
          case Search(var q) ->
              Inspect.with(m, i.trajectory(new State(s.shown(), q, s.reveal(), s.token())));
          case Toggle(var kind) -> {
            var shown = EnumSet.noneOf(Trajectory.Kind.class);
            shown.addAll(s.shown());
            if (!shown.remove(kind)) {
              shown.add(kind);
            }
            yield Inspect.with(m, i.trajectory(new State(shown, s.query(), s.reveal(), s.token())));
          }
          case Reveal _ -> m;
          case Revealed(var token) ->
              token == s.token()
                  ? Inspect.with(
                      m, i.trajectory(new State(s.shown(), s.query(), Optional.empty(), s.token())))
                  : m;
          case Open(var session, var item) ->
              Inspect.with(m, i.opened(Optional.of(new Inspect.Opened(session, item))));
        });
  }

  /** The counts the chips show. */
  private record Counts(int turns, int calls, int subcalls) {}

  private record Counted(List<Trajectory.Row> rows, Counts counts) {}

  private static Counted lastCounted = new Counted(List.of(), new Counts(0, 0, 0));

  private static synchronized Counts counts(List<Trajectory.Row> rows) {
    if (lastCounted.rows() == rows) {
      return lastCounted.counts();
    }
    int calls = 0;
    int sub = 0;
    for (var r : rows) {
      if (r.tag() == Trajectory.Tag.TOOL) {
        if (r.kind() == Trajectory.Kind.CALL) {
          calls++;
        } else if (r.kind() == Trajectory.Kind.SUBCALL) {
          sub++;
        }
      }
    }
    var c = new Counts(Trajectory.turns(rows), calls, sub);
    lastCounted = new Counted(rows, c);
    return c;
  }

  /** What every row is drawn from besides itself. */
  private record Context(HarnessView.Hashed theme, String session) {}

  /** A row as drawn: the row by identity, and what every row is drawn from. */
  private record Drawn(HarnessView.Same row, Context context) {}

  /**
   * The rows drawn lately, so the tab shown again draws none of them anew: as many as a long
   * session has rows, weighed by their text.
   */
  private static final Memo<Drawn, Node.Box<Pad.Msg>> ROWS =
      new Memo<>(
          16_384,
          16_384L * 160,
          d -> {
            var r = (Trajectory.Row) d.row().of();
            return 32 + r.text().length() + r.result().length();
          });

  /** The width of the column that holds "Turn n". */
  private static final float GUTTER = 56;

  /** The width of the column that holds the tag. */
  private static final float TAG = 92;

  /** A row's height. */
  static final float ROW = 30;

  /** The tab for the shown session. */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var s = m.harness().session();
    var state = Inspect.of(m).trajectory();
    var rows = Trajectory.of(s.items());
    var shown = Trajectory.filter(rows, state.filter());
    var counts = counts(rows);
    var bar =
        ui.row(
                chip(
                    "Turns",
                    counts.turns(),
                    state.shown().contains(Trajectory.Kind.TURN),
                    Trajectory.Kind.TURN,
                    k),
                chip(
                    "Calls",
                    counts.calls(),
                    state.shown().contains(Trajectory.Kind.CALL),
                    Trajectory.Kind.CALL,
                    k),
                chip(
                    "Sub-calls",
                    counts.subcalls(),
                    state.shown().contains(Trajectory.Kind.SUBCALL),
                    Trajectory.Kind.SUBCALL,
                    k),
                ui.row().grow(1),
                k.input(state.query(), "Search", Search::new, Kit.Size.SM).width(240))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(2), t.space(6)));
    var context = new Context(new HarnessView.Hashed(t), s.id());
    var reveal = state.reveal();
    var token = state.token();
    Node<Pad.Msg> list;
    if (shown.isEmpty()) {
      list =
          ui.column(
                  k.text(rows.isEmpty() ? "Nothing has run yet." : "No row matches.", Type.SM)
                      .color(look.muted()))
              .padding(Insets.symmetric(t.space(8), t.space(6)))
              .grow(1);
    } else {
      var split =
          ui.split(
              shown,
              r ->
                  reveal.isPresent() && reveal.get().equals(r.key())
                      ? r.key() + "@" + token
                      : r.key(),
              context,
              r -> false,
              (r, c) -> {
                var drawn =
                    ROWS.get(new Drawn(new HarnessView.Same(r), c), x -> row(r, c.session(), k));
                return reveal.isPresent() && reveal.get().equals(r.key())
                    ? drawn.revealed()
                    : drawn;
              });
      list =
          ui.column(
                  new Node.Box<Pad.Msg>(Axis.COLUMN, List.of(split), Style.empty(), List.of())
                      .padding(Insets.symmetric(t.space(2), t.space(4)))
                      .windowed())
              .grow(1)
              .scrollY(ScrollAnchor.END)
              .key("trajectory-" + s.id());
    }
    return ui.column(
            bar.key("bar"),
            strip(rows, k).key("strip"),
            ui.row().height(Math.max(0.5f, HarnessView.HAIRLINE)).background(look.hairline()),
            list)
        .grow(1)
        .background(look.page());
  }

  /** A filter chip: a hairline pill with a check while its rows show, its name and count. */
  private static Node<Pad.Msg> chip(
      String label, int count, boolean on, Trajectory.Kind kind, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var ink = on ? look.ink() : look.muted();
    return k.quiet(
        ui.row(
                on ? k.icon(Icons.CHECK, 12).color(ink) : ui.row().width(12),
                k.text(label, Type.SM).fontSize(13 * t.textScale()).color(ink).noWrap(),
                k.text(String.valueOf(count), Type.XS).color(look.muted()).noWrap())
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(26)
            .padding(Insets.symmetric(0, t.space(2.5f)))
            .radius(13)
            .border(HarnessView.HAIRLINE, look.hairline())
            .onPress(new Toggle(kind)));
  }

  /** The strip: three lanes along the run, a column per bucket of rows. */
  private static Node<Pad.Msg> strip(List<Trajectory.Row> rows, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var buckets = Trajectory.strip(rows);
    var labels =
        ui.column(lane("Input", k), lane("Model", k), lane("Tools", k))
            .gap(2)
            .width(GUTTER)
            .padding(Insets.of(0, t.space(2), 0, 0));
    var columns =
        new Node.Box<Pad.Msg>(
                Axis.ROW,
                List.of(
                    ui.split(
                        buckets,
                        b -> "b" + b.from() + "-" + b.to(),
                        new HarnessView.Hashed(t),
                        b -> false,
                        (b, c) -> bucket(b, k))),
                Style.empty(),
                List.of())
            .gap(1)
            .grow(1);
    return ui.row(labels, columns)
        .align(Align.START)
        .padding(Insets.of(t.space(1), t.space(6), t.space(2), t.space(6)))
        .background(look.page());
  }

  private static Node<Pad.Msg> lane(String name, Kit<Pad.Msg> k) {
    var t = k.theme();
    return k.ui()
        .row(
            k.text(name, Type.XS)
                .fontSize(10 * t.textScale())
                .color(ChatLook.of(t).muted())
                .noWrap())
        .height(LANE)
        .align(Align.CENTER);
  }

  /** A lane's height in the strip. */
  private static final float LANE = 12;

  private static Node<Pad.Msg> bucket(Trajectory.Bucket b, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var tools = b.failed() ? t.destructive() : t.warning();
    return ui.column(
            cell(b.input(), t.info(), k), cell(b.model(), model(k), k), cell(b.tools(), tools, k))
        .gap(2)
        .grow(1)
        .width(0);
  }

  private static Node<Pad.Msg> cell(Optional<String> key, Color tone, Kit<Pad.Msg> k) {
    var ui = k.ui();
    if (key.isEmpty()) {
      return ui.row().height(LANE);
    }
    var mark = ui.row().height(LANE - 4).grow(1).radius(1.5f).background(tone);
    return k.quiet(
        ui.row(mark)
            .height(LANE)
            .padding(Insets.symmetric(2, 0))
            .radius(2)
            .onPress(new Reveal(key.get())));
  }

  /** The tone of the model's lane and of an assistant's tag. */
  private static Color model(Kit<Pad.Msg> k) {
    return k.hues().get(1);
  }

  /** One row: "Turn n" where a turn begins, the tag, and one line. */
  static Node.Box<Pad.Msg> row(Trajectory.Row r, String session, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var gutter =
        ui.row(
                r.opens()
                    ? k.text("Turn " + r.turn(), Type.XS).color(look.muted()).noWrap()
                    : ui.row())
            .width(GUTTER)
            .align(Align.CENTER);
    var tag = ui.row(ui.row().grow(1), tag(r.tag(), k)).width(TAG).align(Align.CENTER);
    var line = ui.row(line(r, k)).grow(1).width(0).align(Align.CENTER).clip();
    var inset = r.agent().isPresent() ? t.space(4) : 0;
    return k.quiet(
        ui.row(gutter, tag, ui.row().width(t.space(3) + inset), line)
            .height(ROW)
            .align(Align.CENTER)
            .radius(6)
            .onPress(new Open(session, r.item())));
  }

  private static Node<Pad.Msg> tag(Trajectory.Tag tag, Kit<Pad.Msg> k) {
    var t = k.theme();
    var tone = tone(tag, k);
    return k.ui()
        .row(
            k.text(tag.name(), Type.XS)
                .fontSize(11 * t.textScale())
                .fontWeight(FontWeight.MEDIUM)
                .letterSpacing(0.4f)
                .color(tone)
                .noWrap())
        .padding(Insets.symmetric(1, t.space(1.5f)))
        .radius(4)
        .background(tone.withAlpha(t.darkMode() ? 0.16 : 0.1));
  }

  /** The colour of a tag. */
  static Color tone(Trajectory.Tag tag, Kit<Pad.Msg> k) {
    var t = k.theme();
    return switch (tag) {
      case USER -> t.info();
      case ASSISTANT -> model(k);
      case THINKING, SYSTEM -> ChatLook.of(t).muted();
      case TOOL -> t.warning();
    };
  }

  private static Node<Pad.Msg> line(Trajectory.Row r, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var mono = t.fonts().mono();
    float code = 13 * t.textScale();
    var parts = new ArrayList<Node<Pad.Msg>>(6);
    r.agent().ifPresent(a -> parts.add(k.text(a + " ›", Type.XS).color(look.muted()).noWrap()));
    if (r.tag() == Trajectory.Tag.TOOL) {
      var ink = r.failed() ? t.destructive() : look.ink();
      parts.add(
          k.text(r.name(), Type.SM)
              .fontFamily(mono)
              .fontSize(code)
              .fontWeight(FontWeight.MEDIUM)
              .color(ink)
              .noWrap());
      if (!r.text().isEmpty()) {
        parts.add(
            k.text(r.text(), Type.SM)
                .fontFamily(mono)
                .fontSize(code)
                .color(look.muted())
                .maxLines(1)
                .giveUp(2));
      }
      if (!r.result().isEmpty()) {
        parts.add(k.text("→", Type.SM).color(look.muted()).noWrap());
        parts.add(
            k.text(r.result(), Type.SM)
                .fontFamily(mono)
                .fontSize(code)
                .color(r.failed() ? t.destructive() : look.muted())
                .maxLines(1)
                .giveUp(1));
      }
      r.duration()
          .ifPresent(
              d -> parts.add(k.text(StatisticsView.time(d), Type.XS).color(look.muted()).noWrap()));
    } else {
      parts.add(
          k.text(r.text(), Type.SM)
              .color(r.tag() == Trajectory.Tag.THINKING ? look.muted() : look.ink())
              .maxLines(1)
              .giveUp(1));
    }
    return new Node.Box<Pad.Msg>(Axis.ROW, parts, Style.empty(), List.of())
        .gap(t.space(2))
        .align(Align.CENTER);
  }
}
