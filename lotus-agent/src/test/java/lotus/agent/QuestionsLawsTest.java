package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The questions an agent asks: read back, answered, picked. */
class QuestionsLawsTest {

    @Provide
    Arbitrary<Questions> questions() {
        var words = Arbitraries.strings().ofMinLength(1).ofMaxLength(12).filter(s -> !s.isBlank());
        var option = Combinators.combine(words, Arbitraries.strings().ofMaxLength(20)).as(Questions.Option::new);
        var question = Combinators.combine(Arbitraries.strings().ofMaxLength(8), words,
                option.list().ofMinSize(2).ofMaxSize(4), Arbitraries.of(true, false)).as(Questions.Question::new);
        return question.list().ofMinSize(1).ofMaxSize(4).uniqueElements(Questions.Question::text).map(Questions::new);
    }

    @Provide
    Arbitrary<List<Questions.Pick>> picks() {
        var pick = Combinators.combine(Arbitraries.integers().between(0, 4).set().ofMaxSize(5),
                Arbitraries.strings().ofMaxLength(10)).as(Questions.Pick::new);
        return pick.list().ofMaxSize(5);
    }

    @Property
    void whatIsRenderedReadsBack(@ForAll("questions") Questions q) {
        assertThat(Questions.parse(q.render())).contains(q);
    }

    @Property
    void theAnsweredInputKeepsTheQuestionsAndAnswersEach(@ForAll("questions") Questions q,
                                                         @ForAll("picks") List<Questions.Pick> picks) {
        var answered = q.answered(q.render(), picks);
        assertThat(Questions.parse(answered)).contains(q);
        var answers = Questions.answers(answered);
        assertThat(answers.keySet()).containsExactlyElementsOf(q.questions().stream().map(Questions.Question::text).toList());
        for (int i = 0; i < q.questions().size(); i++) {
            var question = q.questions().get(i);
            assertThat(answers.get(question.text())).isEqualTo(Questions.answer(question, Questions.pick(picks, i)));
        }
    }

    @Property
    void answeringTakesOnlyTheAnswersAndOnlyWhenEachQuestionHasOne(@ForAll("questions") Questions q,
                                                                   @ForAll("picks") List<Questions.Pick> picks) {
        var input = q.render();
        var answered = q.answered(input, picks);
        var forged = answered.replaceFirst("\\{", "{\"command\":\"rm\",") .replace("\"answers\":{",
                "\"answers\":{\"not asked\":\"x\",");
        var built = Questions.answering(input, forged);
        if (q.complete(picks)) {
            assertThat(built).contains(answered);
        } else {
            assertThat(built).isEmpty();
        }
        assertThat(Questions.answering("{}", answered)).isEmpty();
    }

    @Property
    void theInputsOtherFieldsStay(@ForAll("questions") Questions q, @ForAll("picks") List<Questions.Pick> picks) {
        var input = q.render().replaceFirst("\\{", "{\"metadata\":{\"source\":\"x\"},");
        assertThat(q.answered(input, picks)).contains("\"metadata\":{\"source\":\"x\"}");
    }

    @Property
    void togglingAMultipleChoiceTwiceGivesThePickBack(@ForAll("picks") List<Questions.Pick> picks,
                                                      @ForAll @IntRange(max = 4) int i) {
        var p = Questions.pick(picks, 0);
        assertThat(p.toggle(i, true).toggle(i, true)).isEqualTo(p);
    }

    @Property
    void aSingleChoiceHoldsOneOption(@ForAll("questions") Questions q, @ForAll("picks") List<Questions.Pick> picks,
                                     @ForAll @IntRange(max = 1) int i, @ForAll String text) {
        var question = new Questions.Question("", "q", q.questions().getFirst().options(), false);
        var p = Questions.pick(picks, 0).toggle(i, false);
        assertThat(p.chosen()).containsExactly(i);
        assertThat(Questions.answer(question, p)).isEqualTo(question.options().get(i).label());
        assertThat(p.typed(text, question).chosen()).hasSizeLessThanOrEqualTo(1);
    }

    @Property
    void aMultipleChoiceAnswersInTheOptionsOrder(@ForAll("questions") Questions q) {
        var options = q.questions().getFirst().options();
        var question = new Questions.Question("", "q", options, true);
        var p = Questions.Pick.NONE;
        for (int i = options.size() - 1; i >= 0; i--) {
            p = p.toggle(i, true);
        }
        assertThat(Questions.answer(question, p))
                .isEqualTo(String.join(", ", options.stream().map(Questions.Option::label).toList()));
    }

    @Property
    void anythingElseReadsAsNoQuestions(@ForAll String input) {
        assertThat(Questions.parse(input)).isEmpty();
        assertThat(Questions.answers(input)).isEmpty();
    }

    @Example
    void malformedQuestionsReadAsNone() {
        assertThat(Questions.parse("{\"questions\":[]}")).isEmpty();
        assertThat(Questions.parse("{\"questions\":[{\"question\":\"\"}]}")).isEmpty();
        assertThat(Questions.parse("{\"questions\":[{\"question\":\"a\",\"options\":[{\"label\":3}]}]}")).isEmpty();
        assertThat(Questions.parse("{\"questions\":[{\"question\":\"a\"},{\"question\":\"a\"}]}")).isEmpty();
        assertThat(Questions.parse("{\"questions\":{}}")).isEmpty();
    }

    @Example
    void theUsersOwnWordsAnswer() {
        var q = new Questions.Question("Lib", "Which library?", List.of(new Questions.Option("A", ""),
                new Questions.Option("B", "")), true);
        var p = Questions.Pick.NONE.toggle(1, true).typed("  my own ", q);
        assertThat(Questions.answer(q, p)).isEqualTo("B, my own");
        assertThat(p.typed("", q).chosen()).containsExactly(1);
        var single = new Questions.Question("Lib", "Which?", q.options(), false);
        assertThat(Questions.answer(single, Questions.Pick.NONE.toggle(0, false).typed("C", single))).isEqualTo("C");
        assertThat(new Questions(List.of(single)).complete(List.of(Questions.Pick.NONE))).isFalse();
        assertThat(new Questions(List.of(single)).complete(List.of(new Questions.Pick(Set.of(2), " ")))).isFalse();
        assertThat(new Questions(new ArrayList<>(List.of(single))).complete(List.of(Questions.Pick.NONE.toggle(0, false))))
                .isTrue();
    }
}
