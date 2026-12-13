package lotus.studio.domain.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.FileChange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The review prompts' laws: a prompt holds the request's title and, while the diff fits, every
 * file's path; the diff never passes {@link ReviewPrompts#DIFF} characters but for the mark that
 * says it was cut; cleaning an answer takes off a fence and quotes, and cleaning twice is cleaning
 * once.
 */
class ReviewPromptsLawsTest {

  @Provide
  Arbitrary<List<FileChange>> changes() {
    var path = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).map(p -> p + ".java");
    var text =
        Arbitraries.strings()
            .withChars("ab \n")
            .ofMaxLength(400)
            .map(t -> t.repeat(Arbitraries.integers().between(1, 80).sample()));
    return Combinators.combine(path, text, text)
        .as(FileChange::new)
        .list()
        .ofMinSize(1)
        .ofMaxSize(5)
        .uniqueElements(FileChange::path);
  }

  @Property(tries = 200)
  void aPromptHoldsTheTitleAndEveryPathWhileItFits(
      @ForAll("changes") List<FileChange> changes, @ForAll("titles") String title) {
    var diff = ReviewPrompts.diff(changes, ReviewPrompts.DIFF);
    for (var prompt :
        List.of(ReviewPrompts.review(title, changes), ReviewPrompts.message(title, changes))) {
      assertThat(prompt).contains(title).endsWith(diff);
    }
    if (!diff.endsWith("… (cut)")) {
      for (var c : changes) {
        assertThat(diff).contains("--- a/" + c.path());
      }
    }
  }

  @Property(tries = 200)
  void theDiffNeverPassesTheLimit(
      @ForAll("changes") List<FileChange> changes, @ForAll("limits") int limit) {
    var diff = ReviewPrompts.diff(changes, limit);
    assertThat(diff.length()).isLessThanOrEqualTo(limit + "\n… (cut)".length());
  }

  @Property
  void cleaningTakesOffFencesAndQuotesAndIsIdempotent(@ForAll("answers") String answer) {
    var once = ReviewPrompts.cleaned(answer);
    assertThat(ReviewPrompts.cleaned("```text\n" + once + "\n```")).isEqualTo(once.strip());
    assertThat(once).doesNotStartWith("```");
  }

  @Provide
  Arbitrary<String> titles() {
    return Arbitraries.of("Fix the parser", "Add tests", "Rename x to y");
  }

  @Provide
  Arbitrary<Integer> limits() {
    return Arbitraries.integers().between(10, 2_000);
  }

  @Provide
  Arbitrary<String> answers() {
    return Arbitraries.strings().withChars("ab \n-*").ofMaxLength(40);
  }

  @net.jqwik.api.Property
  void theCommentsDraftNamesEachCommentsFilePlaceAndText(
      @net.jqwik.api.ForAll
          @net.jqwik.api.constraints.AlphaChars
          @net.jqwik.api.constraints.StringLength(min = 1, max = 8)
          String file,
      @net.jqwik.api.ForAll
          @net.jqwik.api.constraints.AlphaChars
          @net.jqwik.api.constraints.StringLength(min = 1, max = 20)
          String said) {
    var c = new Review.Comment(file + ".java", new Review.Spot(0, 1), said, "line 7: x();");
    var text = ReviewPrompts.comments(java.util.List.of(c));
    org.assertj.core.api.Assertions.assertThat(text)
        .contains(file + ".java, line 7: x();")
        .contains(said);
  }

  @net.jqwik.api.Example
  void aCommentsPlaceIsItsLineInTheNewFileOrTheOldForARemovedOne() {
    var patch =
        new lotus.git.Patch(
            java.util.List.of(
                new lotus.git.Patch.Hunk(
                    10,
                    10,
                    java.util.List.of(
                        new lotus.git.Patch.Line(lotus.git.Patch.Kind.SAME, "keep", true),
                        new lotus.git.Patch.Line(lotus.git.Patch.Kind.REMOVED, "old", true),
                        new lotus.git.Patch.Line(lotus.git.Patch.Kind.ADDED, "new", true)))),
            false);
    org.assertj.core.api.Assertions.assertThat(Review.Comment.place(patch, new Review.Spot(0, 1)))
        .isEqualTo("removed line 11: old");
    org.assertj.core.api.Assertions.assertThat(Review.Comment.place(patch, new Review.Spot(0, 2)))
        .isEqualTo("line 11: new");
    org.assertj.core.api.Assertions.assertThat(Review.Comment.place(patch, Review.Spot.hunk(0)))
        .isEqualTo("lines 10–11");
  }
}
