package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.QuestionCard;

/**
 * The card on which the user answers the agent's questions, and what the transcript says they
 * answered. Pure view.
 */
public final class QuestionCardView {

  private QuestionCardView() {}

  /**
   * What an answer reads as while the user has not given it, once they dismissed it, and once the
   * run ended.
   */
  static final String WAITING = "Waiting for your answer",
      SKIPPED = "Skipped",
      NOT_ANSWERED = "Not answered";

  /** What the card's Submit and Skip buttons say. */
  static final String SUBMIT = "Submit", SKIP = "Skip";

  /** The hint at the card's foot. */
  static final String HINT = "↑↓ move · ↩ choose · ⌘↩ submit";

  /**
   * The keys an empty composer hands the card: the arrows, Return for the row's option and the
   * command key with Return. None of them types, so what the user types still goes into the
   * composer.
   */
  static Map<String, Message> composerKeys(String call) {
    return Map.of(
        "up", new AgentMessage.Asking(call, new QuestionCard.Move(-1)),
        "down", new AgentMessage.Asking(call, new QuestionCard.Move(1)),
        "enter", new AgentMessage.Asking(call, new QuestionCard.Here()),
        "mod-enter", new AgentMessage.Answer(true));
  }

  /**
   * The card: per question its header as a chip and its text, the options as rows (a round mark for
   * a single choice, a square one for several) with each label and description, and a field for the
   * user's own words; then Submit, which waits until every question has an answer, and Skip. With
   * {@code cursor} (the composer hands the card its keys) the composer's row is outlined in the
   * primary colour, apart from the pointer's hover.
   */
  static Node<Message> view(
      List<QuestionCard.Asked> asked,
      Map<String, QuestionCard> cards,
      boolean cursor,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var blocks = new ArrayList<Node.Keyed<Message>>();
    for (var a : asked) {
      var card = cards.getOrDefault(a.call(), QuestionCard.NONE);
      for (int i = 0; i < a.questions().questions().size(); i++) {
        blocks.add(question(a, i, card, cursor, k).key(a.call() + ":" + i));
      }
    }
    boolean done = QuestionCard.complete(asked, cards);
    var submit =
        done
            ? k.button(SUBMIT, (Message) new AgentMessage.Answer(true))
            : k.button(SUBMIT, (Message) new AgentMessage.Answer(true), Kit.Variant.OUTLINE)
                .opacity(0.5f);
    var buttons =
        ui.row(
                List.of(
                    submit.key("submit"),
                    k.button(SKIP, (Message) new AgentMessage.Answer(false), Kit.Variant.GHOST)
                        .key("skip"),
                    ui.spacer().key("gap"),
                    k.text(HINT, Type.XS).color(t.mutedForeground()).maxLines(1).key("hint")))
            .gap(t.space(2))
            .align(Align.CENTER);
    int n = asked.stream().mapToInt(a -> a.questions().questions().size()).sum();
    return ui.column(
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
  }

  private static Node.Box<Message> question(
      QuestionCard.Asked a, int i, QuestionCard card, boolean cursor, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var q = a.questions().questions().get(i);
    var call = a.call();
    var pick = Questions.pick(card.picks(), i);
    var head = new ArrayList<Node.Keyed<Message>>();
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
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (int o = 0; o < q.options().size(); o++) {
      var option = q.options().get(o);
      var words = new ArrayList<Node.Keyed<Message>>();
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
                  cursor && card.row() == QuestionCard.row(a.questions(), i, o),
                  ui.column(words).gap(t.space(0.5f)).grow(1),
                  o + 1,
                  named,
                  new AgentMessage.Asking(call, new QuestionCard.Toggle(i, o)),
                  k)
              .key(o));
    }
    var other =
        k.input(
                pick.other(),
                "Other…",
                text -> (Message) new AgentMessage.Asking(call, new QuestionCard.Typed(i, text)),
                Kit.Size.SM,
                q.text())
            .grow(1);
    rows.add(
        option(
                q.multi(),
                pick.chosen().contains(q.other()),
                cursor && card.row() == QuestionCard.row(a.questions(), i, q.other()),
                other,
                0,
                "Other",
                new AgentMessage.Asking(call, new QuestionCard.Toggle(i, q.other())),
                k)
            .key("other"));
    var block =
        ui.column(
                ui.row(head).gap(t.space(2)).align(Align.CENTER),
                ui.column(rows).gap(t.space(0.5f)))
            .gap(t.space(2));
    for (int o = 0; o < Math.min(q.options().size(), 9); o++) {
      block =
          block.onKey(
              Integer.toString(o + 1),
              new AgentMessage.Asking(call, new QuestionCard.Toggle(i, o)));
    }
    return block;
  }

  private static Node.Box<Message> option(
      boolean multi,
      boolean on,
      boolean here,
      Node<Message> body,
      int number,
      String name,
      Message press,
      Kit<Message> k) {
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
    var cells = new ArrayList<Node.Keyed<Message>>();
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
            .access(Access.of(multi ? Role.CHECKBOX : Role.RADIO).label(name).checked(on));
    return row.border(1, here ? t.primary().withAlpha(0.6) : Color.TRANSPARENT);
  }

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

  /**
   * A question call in the transcript: each question and what the user answered ({@link #shown});
   * empty while it asks, since the card shows it then, and for any other call.
   */
  static Optional<Node<Message>> record(Session.Tool tool, Kit<Message> k) {
    if (!Questions.TOOL.equals(tool.name()) || tool.state() == Session.ToolState.ASKING) {
      return Optional.empty();
    }
    var q = Questions.parse(tool.input());
    if (q.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var lines = new ArrayList<Node.Keyed<Message>>();
    for (var question : q.get().questions()) {
      var shown = shown(tool, question);
      lines.add(
          ui.row(
                  k.text(question.text(), Type.SM).color(t.mutedForeground()).giveUp(1),
                  k.icon(Icons.ARROW_RIGHT, 12).color(t.mutedForeground()),
                  k.text(shown.text(), Type.SM)
                      .fontWeight(shown.given() ? FontWeight.MEDIUM : FontWeight.REGULAR)
                      .color(shown.given() ? t.foreground() : t.mutedForeground()))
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
