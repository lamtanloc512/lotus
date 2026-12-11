package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.agent.Questions;
import lotus.agent.Session;

/**
 * The card on which the user answers an agent's questions ({@link Questions}): what they picked so
 * far and the row the arrow keys are on. Value type: immutable; {@link #step} is pure.
 *
 * <p>The rows run through every question in order: its options, then its own-words row ({@link
 * Questions.Question#other}). Laws ({@code QuestionCardLawsTest}): the row stays on a row; a step
 * never picks more than one option of a single choice; moving down then up comes back; the
 * own-words row is never chosen while its text is blank.
 *
 * @param picks what the user picked, by question ({@link Questions#pick} reads a missing one as
 *     nothing)
 * @param row the row the keys are on
 */
public record QuestionCard(List<Questions.Pick> picks, int row) {

  /** Nothing picked, the first row. */
  public static final QuestionCard NONE = new QuestionCard(List.of(), 0);

  public QuestionCard {
    picks = List.copyOf(picks);
  }

  /** What the user does on the card. */
  public sealed interface Step {}

  /** Option {@code option} of question {@code question} pressed (its own-words row too). */
  public record Toggle(int question, int option) implements Step {}

  /** The own-words field of question {@code question} now holds {@code text}. */
  public record Typed(int question, String text) implements Step {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The row moves by {@code by}, stopping at the first and the last. */
  public record Move(int by) implements Step {}

  /** Return in the composer: the highlighted row's option. */
  public record Here() implements Step {}

  /** How many rows {@code q} has: each question's options and its own-words row. */
  public static int rows(Questions q) {
    return q.questions().stream().mapToInt(x -> x.options().size() + 1).sum();
  }

  /** The question and option row {@code row} stands for. */
  public static int[] at(Questions q, int row) {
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
  public static int row(Questions q, int question, int option) {
    int r = 0;
    for (int i = 0; i < question; i++) {
      r += q.questions().get(i).options().size() + 1;
    }
    return r + option;
  }

  /** The card after {@code step} on {@code q}'s questions. */
  public static QuestionCard step(QuestionCard c, Questions q, Step step) {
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

  /** A call that asks, and its questions. */
  public record Asked(Session.Tool tool, Questions questions) {

    /** The call's id. */
    public String call() {
      return tool.call();
    }
  }

  /** The asking calls of {@code s} that are questions the card can show, with the questions. */
  public static List<Asked> asked(Session s) {
    var out = new ArrayList<Asked>();
    for (var t : s.asking()) {
      if (t.name().equals(Questions.TOOL)) {
        Questions.parse(t.input()).ifPresent(q -> out.add(new Asked(t, q)));
      }
    }
    return out;
  }

  /** The input each asked call runs with: its questions answered with what {@code cards} hold. */
  public static Map<String, String> inputs(List<Asked> asked, Map<String, QuestionCard> cards) {
    var out = new HashMap<String, String>();
    for (var a : asked) {
      var card = cards.getOrDefault(a.call(), NONE);
      out.put(a.call(), a.questions().answered(a.tool().input(), card.picks()));
    }
    return out;
  }

  /** Whether {@code cards} answer every question of every asked call. */
  public static boolean complete(List<Asked> asked, Map<String, QuestionCard> cards) {
    return asked.stream()
        .allMatch(a -> a.questions().complete(cards.getOrDefault(a.call(), NONE).picks()));
  }
}
