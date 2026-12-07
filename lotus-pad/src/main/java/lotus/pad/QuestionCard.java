package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The card on which the user answers an agent's questions ({@link Questions}): what they picked so
 * far and the row the arrow keys are on. Value type: immutable; {@link #step} is pure.
 *
 * <p>The rows run through every question in order: its options, then its own-words row ({@link
 * Questions.Question#other}). Laws ({@code QuestionCardLawsTest}): the row stays on a row; a step
 * never picks more than one option of a single choice; moving down then up comes back. The row is
 * the composer's cursor ({@link #composerKeys}); on the card itself the focused row is the cursor:
 * Space and Return press it, and 1 to 9 choose that option of its question.
 *
 * @param picks what the user picked, by question ({@link Questions#pick} reads a missing one as
 *     nothing)
 * @param row the row the keys are on
 */
record QuestionCard(List<Questions.Pick> picks, int row) {

  /** Nothing picked, the first row. */
  static final QuestionCard NONE = new QuestionCard(List.of(), 0);

  QuestionCard {
    picks = List.copyOf(picks);
  }

  /** What the user does on the card. */
  sealed interface Step {}

  /** Option {@code option} of question {@code question} pressed (its own-words row too). */
  record Toggle(int question, int option) implements Step {}

  /** The own-words field of question {@code question} now holds {@code text}. */
  record Typed(int question, String text) implements Step {
    Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The row moves by {@code by}, stopping at the first and the last. */
  record Move(int by) implements Step {}

  /** Return in the composer: the highlighted row's option. */
  record Here() implements Step {}

  /** How many rows {@code q} has: each question's options and its own-words row. */
  static int rows(Questions q) {
    return q.questions().stream().mapToInt(x -> x.options().size() + 1).sum();
  }

  /** The question and option row {@code row} stands for. */
  static int[] at(Questions q, int row) {
    int left = row;
    for (int i = 0; i < q.questions().size(); i++) {
      int n = q.questions().get(i).options().size() + 1;
      if (left < n) {
        return new int[] {i, left};
      }
      left -= n;
    }
    var last = q.questions().size() - 1;
    return new int[] {last, q.questions().get(last).other()};
  }

  /** The row of option {@code option} of question {@code question}. */
  static int row(Questions q, int question, int option) {
    int r = 0;
    for (int i = 0; i < question; i++) {
      r += q.questions().get(i).options().size() + 1;
    }
    return r + option;
  }

  /** The card after {@code step} on {@code q}'s questions. */
  static QuestionCard step(QuestionCard c, Questions q, Step step) {
    return switch (step) {
      case Toggle(var i, var o) ->
          i < 0 || i >= q.questions().size() || o < 0 || o > q.questions().get(i).other()
              ? c
              : c.toggled(q, i, o).at(row(q, i, o), q);
      case Typed(var i, var text) ->
          i < 0 || i >= q.questions().size()
              ? c
              : c.with(i, Questions.pick(c.picks, i).typed(text, q.questions().get(i)))
                  .at(row(q, i, q.questions().get(i).other()), q);
      case Move(var by) -> c.at(c.row + by, q);
      case Here() -> {
        var here = at(q, c.row);
        yield step(c, q, new Toggle(here[0], here[1]));
      }
    };
  }

  /**
   * Option {@code o} of question {@code i} flipped; the own-words row is chosen by typing, so empty
   * it stays off.
   */
  private QuestionCard toggled(Questions q, int i, int o) {
    var question = q.questions().get(i);
    var pick = Questions.pick(picks, i);
    if (o == question.other() && !pick.chosen().contains(o) && pick.other().isBlank()) {
      return this;
    }
    return with(i, pick.toggle(o, question.multi()));
  }

  private QuestionCard with(int i, Questions.Pick pick) {
    var list = new ArrayList<>(picks);
    while (list.size() <= i) {
      list.add(Questions.Pick.NONE);
    }
    list.set(i, pick);
    return new QuestionCard(list, row);
  }

  private QuestionCard at(int r, Questions q) {
    return new QuestionCard(picks, Math.clamp(r, 0, rows(q) - 1));
  }

  /** The asking calls of {@code s} that are questions the card can show, with the questions. */
  static List<Asked> asked(Session s) {
    var out = new ArrayList<Asked>();
    for (var t : s.asking()) {
      if (t.name().equals(Questions.TOOL)) {
        Questions.parse(t.input()).ifPresent(q -> out.add(new Asked(s.id(), t, q)));
      }
    }
    return out;
  }

  /** A call of session {@code session} that asks, and its questions. */
  record Asked(String session, Session.Tool tool, Questions questions) {

    /** What the user picked on it so far. */
    QuestionCard card(Chat chat) {
      return chat.ask(session, tool.call());
    }
  }

  /** The input each asked call runs with: its questions answered with what the user picked. */
  static java.util.Map<String, String> inputs(List<Asked> asked, Chat chat) {
    var out = new java.util.HashMap<String, String>();
    for (var a : asked) {
      out.put(a.tool().call(), a.questions().answered(a.tool().input(), a.card(chat).picks()));
    }
    return out;
  }

  /** Whether the user answered every question of every asked call. */
  static boolean complete(List<Asked> asked, Chat chat) {
    return asked.stream().allMatch(a -> a.questions().complete(a.card(chat).picks()));
  }

  /**
   * The keys an empty composer hands the card: the arrows, Return for the row's option and the
   * command key with Return. None of them types, so what the user types still goes into the
   * composer.
   */
  static java.util.Map<String, Pad.Msg> composerKeys(String call) {
    return java.util.Map.of(
        "up",
        new Harness.ComposerKey("up", new Harness.Asking(call, new Move(-1))),
        "down",
        new Harness.ComposerKey("down", new Harness.Asking(call, new Move(1))),
        "enter",
        new Harness.ComposerKey("enter", new Harness.Asking(call, new Here())),
        "mod-enter",
        new Harness.ComposerKey("mod-enter", new Harness.Answer(true)));
  }

  /**
   * What an answer reads as while the user has not given it, once they dismissed it, and once the
   * run ended.
   */
  static final String WAITING = "Waiting for your answer",
      SKIPPED = "Skipped",
      NOT_ANSWERED = "Not answered";

  /**
   * What the transcript shows for one question: its {@code text}, and whether that is the user's
   * answer or a status.
   */
  record Shown(String text, boolean given) {}

  /**
   * What the transcript says {@code tool} was answered to {@code q}: the answer once the call
   * carries one; else {@link #WAITING} while it runs, {@link #SKIPPED} when the user dismissed it,
   * {@link #NOT_ANSWERED} when the run stopped or failed first.
   */
  static Shown shown(Session.Tool tool, Questions.Question q) {
    var answer = Questions.answers(tool.input()).getOrDefault(q.text(), "");
    if (!answer.isEmpty()) {
      return new Shown(answer, true);
    }
    return new Shown(
        switch (tool.state()) {
          case RUNNING, ASKING -> WAITING;
          case DENIED -> tool.output().contains(Questions.SKIPPED) ? SKIPPED : NOT_ANSWERED;
          case DONE, FAILED -> NOT_ANSWERED;
        },
        false);
  }

  /** What the card's Submit and Skip buttons say. */
  static final String SUBMIT = "Submit", SKIP = "Skip";

  /** The hint at the card's foot. */
  static final String HINT = "↑↓ move · ↩ choose · ⌘↩ submit";

  /**
   * The card: per question its header as a chip and its text, the options as rows (a round mark for
   * a single choice, a square one for several) with each label and description, and a field for the
   * user's own words; then Submit, which waits until every question has an answer, and Skip. With
   * {@code cursor} (the composer hands the card its keys) the composer's row is outlined in the
   * primary colour, apart from the pointer's hover.
   */
  static Node<Pad.Msg> view(List<Asked> asked, Chat chat, boolean cursor, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var blocks = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var a : asked) {
      var call = a.tool().call();
      var card = a.card(chat);
      for (int i = 0; i < a.questions().questions().size(); i++) {
        blocks.add(question(a, i, card, cursor, k).key(call + ":" + i));
      }
    }
    boolean done = complete(asked, chat);
    var submit =
        done
            ? k.button(SUBMIT, new Harness.Answer(true))
            : k.button(SUBMIT, new Harness.Answer(true), Kit.Variant.OUTLINE).opacity(0.5f);
    var buttons =
        ui.row(
                List.of(
                    submit.key("submit"),
                    k.button(SKIP, new Harness.Answer(false), Kit.Variant.GHOST).key("skip"),
                    ui.spacer().key("gap"),
                    k.text(HINT, Type.XS).color(t.mutedForeground()).maxLines(1).key("hint")))
            .gap(t.space(2))
            .align(Align.CENTER);
    int n = asked.stream().mapToInt(a -> a.questions().questions().size()).sum();
    var box =
        ui.column(
                ui.row(
                        k.icon(Icons.MESSAGE_SQUARE, 15).color(t.info()),
                        k.text(
                                n == 1
                                    ? "The agent asks you:"
                                    : "The agent asks you " + n + " questions:",
                                Type.SM)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground()))
                    .gap(t.space(2))
                    .align(Align.CENTER),
                ui.column(blocks).gap(t.space(4)),
                buttons)
            .gap(t.space(3))
            .padding(Insets.all(t.space(4)))
            .radius(t.radiusLg())
            .border(1, t.info())
            .background(t.info().withAlpha(0.06));
    return box;
  }

  private static Node.Box<Pad.Msg> question(
      Asked a, int i, QuestionCard card, boolean cursor, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var q = a.questions().questions().get(i);
    var call = a.tool().call();
    var pick = Questions.pick(card.picks(), i);
    var head = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (!q.header().isBlank()) {
      head.add(k.badge(q.header(), Kit.Variant.SECONDARY).key("header"));
    }
    head.add(
        k.text(q.text(), Type.SM)
            .fontWeight(FontWeight.MEDIUM)
            .color(t.foreground())
            .grow(1)
            .key("text"));
    if (q.multi()) {
      head.add(k.text("Choose any", Type.XS).color(t.mutedForeground()).noWrap().key("multi"));
    }
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int o = 0; o < q.options().size(); o++) {
      var option = q.options().get(o);
      var words = new ArrayList<Node.Keyed<Pad.Msg>>();
      words.add(k.text(option.label(), Type.SM).color(t.foreground()).key("label"));
      if (!option.description().isBlank()) {
        words.add(
            k.text(option.description(), Type.XS).color(t.mutedForeground()).key("description"));
      }
      var named =
          option.description().isBlank()
              ? option.label()
              : option.label() + ", " + option.description();
      rows.add(
          option(
                  q.multi(),
                  pick.chosen().contains(o),
                  cursor && card.row() == row(a.questions(), i, o),
                  ui.column(words).gap(t.space(0.5f)).grow(1),
                  o + 1,
                  named,
                  new Harness.Asking(call, new Toggle(i, o)),
                  k)
              .key(o));
    }
    var other =
        k.input(
                pick.other(),
                "Other…",
                text -> new Harness.Asking(call, new Typed(i, text)),
                Kit.Size.SM,
                q.text())
            .grow(1);
    rows.add(
        option(
                q.multi(),
                pick.chosen().contains(q.other()),
                cursor && card.row() == row(a.questions(), i, q.other()),
                other,
                0,
                "Other",
                new Harness.Asking(call, new Toggle(i, q.other())),
                k)
            .key("other"));
    var block =
        ui.column(
                ui.row(head).gap(t.space(2)).align(Align.CENTER),
                ui.column(rows).gap(t.space(0.5f)))
            .gap(t.space(2));
    for (int o = 0; o < Math.min(q.options().size(), 9); o++) {
      block = block.onKey(Integer.toString(o + 1), new Harness.Asking(call, new Toggle(i, o)));
    }
    return block;
  }

  private static Node.Box<Pad.Msg> option(
      boolean multi,
      boolean on,
      boolean here,
      Node<Pad.Msg> body,
      int number,
      String name,
      Pad.Msg press,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var size = t.space(4);
    var mark =
        multi
            ? ui.row(
                    ui.spacer(),
                    on ? k.icon(Icons.CHECK, 12).color(t.primaryForeground()) : ui.row(),
                    ui.spacer())
                .align(Align.CENTER)
                .width(size)
                .height(size)
                .radius(t.radiusSm())
                .border(1, on ? t.primary() : t.border())
                .background(on ? t.primary() : t.background())
            : ui.row(ui.spacer(), on ? k.dot(t.space(2), t.primary()) : ui.row(), ui.spacer())
                .align(Align.CENTER)
                .width(size)
                .height(size)
                .radius(t.radiusPill())
                .border(1, on ? t.primary() : t.border())
                .background(t.background());
    var cells = new ArrayList<Node.Keyed<Pad.Msg>>();
    cells.add(mark.key("mark"));
    cells.add(ui.row(body).grow(1).key("body"));
    if (number > 0 && number <= 9) {
      cells.add(k.kbd(Integer.toString(number)).key("number"));
    }
    var row =
        ui.row(cells)
            .gap(t.space(3))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
            .radius(t.radiusMd())
            .hover(Style.empty().background(k.hover()))
            .active(Style.empty().background(k.pressed()))
            .transition(Kit.COLORS)
            .onPress(press)
            .access(
                lotus.api.Access.of(multi ? lotus.api.Role.CHECKBOX : lotus.api.Role.RADIO)
                    .label(name)
                    .checked(on));
    return row.border(1, here ? t.primary().withAlpha(0.6) : lotus.api.Color.TRANSPARENT);
  }

  /**
   * A question call in the transcript: each question and what the user answered ({@link #shown});
   * nothing while it asks, since the card shows it then.
   */
  static Optional<Node<Pad.Msg>> record(Session.Tool tool, Kit<Pad.Msg> k) {
    if (tool.state() == Session.ToolState.ASKING) {
      return Optional.empty();
    }
    var q = Questions.parse(tool.input());
    if (q.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var question : q.get().questions()) {
      var shown = shown(tool, question);
      var answer = shown.text();
      boolean given = shown.given();
      lines.add(
          ui.row(
                  k.text(question.text(), Type.SM).color(t.mutedForeground()).giveUp(1),
                  k.icon(Icons.ARROW_RIGHT, 12).color(t.mutedForeground()),
                  k.text(answer, Type.SM)
                      .fontWeight(given ? FontWeight.MEDIUM : FontWeight.REGULAR)
                      .color(given ? t.foreground() : t.mutedForeground()))
              .gap(t.space(2))
              .align(Align.CENTER)
              .key(question.text()));
    }
    return Optional.of(
        ui.row(
                k.icon(Icons.MESSAGE_SQUARE, 14).color(t.mutedForeground()),
                ui.column(lines).gap(t.space(1)).grow(1))
            .gap(t.space(2))
            .align(Align.START)
            .padding(Insets.symmetric(t.space(2), t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card()));
  }
}
