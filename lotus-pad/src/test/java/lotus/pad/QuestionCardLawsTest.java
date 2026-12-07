package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Questions;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The card of an agent's questions: its steps keep the row on a row and a single choice to one option. */
class QuestionCardLawsTest {

    @Provide
    Arbitrary<Questions> questions() {
        var words = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
        var option = Combinators.combine(words, Arbitraries.strings().ofMaxLength(10)).as(Questions.Option::new);
        var question = Combinators.combine(words, words, option.list().ofMinSize(2).ofMaxSize(4),
                Arbitraries.of(true, false)).as(Questions.Question::new);
        return question.list().ofMinSize(1).ofMaxSize(4).uniqueElements(Questions.Question::text).map(Questions::new);
    }

    @Provide
    Arbitrary<List<QuestionCard.Step>> steps() {
        var n = Arbitraries.integers().between(-1, 6);
        Arbitrary<QuestionCard.Step> step = Arbitraries.oneOf(
                Combinators.combine(n, n).as(QuestionCard.Toggle::new),
                Combinators.combine(n, Arbitraries.of("", " ", "mine")).as(QuestionCard.Typed::new),
                Arbitraries.integers().between(-3, 3).map(QuestionCard.Move::new),
                Arbitraries.integers().between(0, 10).map(QuestionCard.Number::new),
                Arbitraries.just(new QuestionCard.Here()));
        return step.list().ofMaxSize(20);
    }

    private static QuestionCard run(Questions q, List<QuestionCard.Step> steps) {
        var c = QuestionCard.NONE;
        for (var s : steps) {
            c = QuestionCard.step(c, q, s);
        }
        return c;
    }

    @Property
    void theRowStaysOnARowAndASingleChoiceHoldsOneOption(@ForAll("questions") Questions q,
                                                          @ForAll("steps") List<QuestionCard.Step> steps) {
        var c = run(q, steps);
        assertThat(c.row()).isBetween(0, QuestionCard.rows(q) - 1);
        for (int i = 0; i < q.questions().size(); i++) {
            if (!q.questions().get(i).multi()) {
                assertThat(Questions.pick(c.picks(), i).chosen()).hasSizeLessThanOrEqualTo(1);
            }
        }
    }

    @Property
    void aNumberPicksThatOptionOfTheRowsQuestion(@ForAll("questions") Questions q,
                                                 @ForAll("steps") List<QuestionCard.Step> steps) {
        var c = run(q, steps);
        int i = QuestionCard.at(q, c.row())[0];
        var question = q.questions().get(i);
        var before = Questions.pick(c.picks(), i);
        var after = Questions.pick(QuestionCard.step(c, q, new QuestionCard.Number(1)).picks(), i);
        assertThat(after.chosen().contains(0)).isEqualTo(!question.multi() || !before.chosen().contains(0));
    }

    @Property
    void movingDownThenUpComesBack(@ForAll("questions") Questions q, @ForAll("steps") List<QuestionCard.Step> steps) {
        var c = run(q, steps);
        var down = QuestionCard.step(c, q, new QuestionCard.Move(1));
        if (down.row() != c.row()) {
            assertThat(QuestionCard.step(down, q, new QuestionCard.Move(-1))).isEqualTo(c);
        }
    }

    @Property
    void rowsAndPlacesAgree(@ForAll("questions") Questions q) {
        for (int r = 0; r < QuestionCard.rows(q); r++) {
            var at = QuestionCard.at(q, r);
            assertThat(QuestionCard.row(q, at[0], at[1])).isEqualTo(r);
        }
    }
}
