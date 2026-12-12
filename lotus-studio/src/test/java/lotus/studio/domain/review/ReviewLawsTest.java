package lotus.studio.domain.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.git.Patch;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws the review keeps: a file once, the shown one among them and empty with none; the
 * selection inside the list; the patch the shown file's, and there exactly when it was read; the
 * spot inside the patch; showing and toggling a file that is not listed change nothing; typing
 * changes only the message; a commit is possible exactly with something selected, a message that
 * says something, and nothing loading.
 */
class ReviewLawsTest {

  @Provide
  Arbitrary<List<String>> files() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).list().ofMaxSize(5);
  }

  /** A file that may be in a list, or one that is not. */
  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("a", "b", "c", "d", "zz");
  }

  @Provide
  Arbitrary<Patch> patches() {
    return lines()
        .list()
        .ofMinSize(1)
        .ofMaxSize(6)
        .map(ReviewLawsTest::patch)
        .filter(p -> !p.hunks().isEmpty());
  }

  private static Arbitrary<Patch.Line> lines() {
    return Combinators.combine(
            Arbitraries.of(Patch.Kind.class), Arbitraries.strings().alpha().ofMaxLength(6))
        .as((kind, text) -> new Patch.Line(kind, text, true));
  }

  /** {@code lines} as one hunk, the first of them changed when they are all the same. */
  private static Patch patch(List<Patch.Line> lines) {
    var made = new ArrayList<>(lines);
    if (made.stream().allMatch(l -> l.kind() == Patch.Kind.SAME)) {
      made.set(0, new Patch.Line(Patch.Kind.ADDED, made.getFirst().text(), true));
    }
    int before = (int) made.stream().filter(l -> l.kind() != Patch.Kind.ADDED).count();
    int after = (int) made.stream().filter(l -> l.kind() != Patch.Kind.REMOVED).count();
    return new Patch(List.of(new Patch.Hunk(before > 0 ? 1 : 0, after > 0 ? 1 : 0, made)), false);
  }

  @Provide
  Arbitrary<Review> reviews() {
    return files()
        .flatMap(files -> {
          var shown =
              files.isEmpty()
                  ? Arbitraries.just(Optional.<String>empty())
                  : Arbitraries.integers()
                      .between(-1, files.size() - 1)
                      .map(i -> i < 0 ? Optional.<String>empty() : Optional.of(files.get(i)));
          var selected =
              Arbitraries.integers()
                  .between(0, 3)
                  .flatMap(pick ->
                      pick == 0
                          ? Arbitraries.just(Set.<String>of())
                          : pick == 1
                              ? Arbitraries.just(Set.copyOf(files))
                              : Arbitraries.subsetOf(List.copyOf(files)).map(Set::copyOf));
          return Combinators.combine(
                  shown,
                  patches().optional(),
                  selected,
                  Arbitraries.strings().ofMaxLength(8),
                  Arbitraries.of(true, false))
              .as((at, patch, chosen, message, loading) ->
                  new Review(
                      "session",
                      files,
                      at,
                      patch,
                      loading,
                      chosen,
                      message,
                      Optional.empty(),
                      List.of(),
                      Optional.empty(),
                      Assist.NONE));
        });
  }

  /** {@code review} put through every message the panel sends, in any order. */
  sealed interface Step {}

  record Show(String path) implements Step {}

  record Read(Patch patch) implements Step {}

  record Toggle(String path) implements Step {}

  record Typed(String text) implements Step {}

  record Choose(int hunk, int line) implements Step {}

  record Comment(String text) implements Step {}

  record Failed(String why) implements Step {}

  @Provide
  Arbitrary<List<Step>> steps() {
    var name = names();
    var show = name.map(p -> (Step) new Show(p));
    var read = patches().map(p -> (Step) new Read(p));
    var toggle = name.map(p -> (Step) new Toggle(p));
    var typed = Arbitraries.strings().ofMaxLength(10).map(t -> (Step) new Typed(t));
    var choose =
        Combinators.combine(
                Arbitraries.integers().between(-1, 3), Arbitraries.integers().between(-2, 5))
            .as((h, l) -> (Step) new Choose(h, l));
    var failed = Arbitraries.of("no", "why").map(w -> (Step) new Failed(w));
    var comment = Arbitraries.strings().ofMaxLength(10).map(t -> (Step) new Comment(t));
    return Arbitraries.oneOf(show, read, toggle, typed, choose, failed, comment)
        .list()
        .ofMaxSize(12);
  }

  private static Review run(Review start, List<Step> steps) {
    var r = start;
    for (var step : steps) {
      r =
          switch (step) {
            case Show(var path) -> r.show(path);
            case Read(var patch) -> r.read(patch);
            case Toggle(var path) -> r.toggle(path);
            case Typed(var text) -> r.typed(text);
            case Choose(var hunk, var line) ->
                hunk < 0 || line < -1 ? r : r.spot(new Review.Spot(hunk, line));
            case Failed(var why) -> r.failed(why);
            case Comment(var text) -> r.comment(text);
          };
    }
    return r;
  }

  @Property
  void everyFileIsListedOnceAndTheShownOneIsAmongThem(@ForAll("reviews") Review review) {
    assertThat(new HashSet<>(review.files())).hasSameSizeAs(review.files());
    if (review.files().isEmpty()) {
      assertThat(review.shown()).isEmpty();
    } else {
      assertThat(review.files()).contains(review.shown().orElseThrow());
    }
  }

  @Property
  void theSelectionNamesListedFiles(@ForAll("reviews") Review review) {
    assertThat(review.files()).containsAll(review.selected());
  }

  @Property
  void aPatchBelongsToTheShownFile(@ForAll("reviews") Review review) {
    if (review.patch().isPresent()) {
      assertThat(review.shown()).isPresent();
    }
  }

  @Property
  void theSpotLiesInsideThePatch(
      @ForAll("reviews") Review review,
      @ForAll("patches") Patch patch,
      @ForAll("names") String file) {
    var read = review.show(review.files().isEmpty() ? file : review.files().getFirst()).read(patch);
    for (int hunk = 0; hunk < patch.hunks().size() + 1; hunk++) {
      for (int line = -1; line <= total(patch); line++) {
        var picked = read.spot(new Review.Spot(hunk, line));
        if (picked.spot().isPresent()) {
          var at = picked.spot().get();
          assertThat(at.hunk()).isLessThan(patch.hunks().size());
          assertThat(at.line()).isLessThan(patch.hunks().get(at.hunk()).lines().size());
          assertThat(picked.patch()).isEqualTo(Optional.of(patch));
        }
      }
    }
  }

  private static int total(Patch patch) {
    return patch.hunks().isEmpty() ? 0 : patch.hunks().getFirst().lines().size();
  }

  @Property
  void showingAFileOfTheListReadsItsDiffAgain(
      @ForAll("reviews") Review review, @ForAll("patches") Patch patch) {
    if (review.files().isEmpty()) {
      return;
    }
    var file = review.files().getFirst();
    var shown = review.read(patch).show(file);
    assertThat(shown.shown()).contains(file);
    assertThat(shown.patch()).isEmpty();
    assertThat(shown.loading()).isTrue();
    assertThat(shown.selected()).isEqualTo(review.read(patch).selected());
    assertThat(shown.message()).isEqualTo(review.message());
    assertThat(shown.spot()).isEmpty();
  }

  @Property
  void showingAFileThatIsNotListedChangesNothing(
      @ForAll("reviews") Review review, @ForAll("names") String file) {
    if (!review.files().contains(file)) {
      assertThat(review.show(file)).isSameAs(review);
    }
  }

  @Property
  void togglingAFileThatIsNotListedChangesNothing(
      @ForAll("reviews") Review review, @ForAll("names") String file) {
    if (!review.files().contains(file)) {
      assertThat(review.toggle(file)).isSameAs(review);
    }
  }

  @Property
  void togglingAFileTwiceGivesItBack(@ForAll("reviews") Review review) {
    for (var file : review.files()) {
      var twice = review.toggle(file).toggle(file);
      assertThat(twice.selected()).isEqualTo(review.selected());
      assertThat(twice.committing()).isEqualTo(review.committing());
    }
  }

  @Property
  void aCommentIsWrittenOnThePickedLineOfTheShownFile(
      @ForAll("reviews") Review review, @ForAll("patches") Patch patch, @ForAll String text) {
    if (review.files().isEmpty() || patch.hunks().isEmpty()) {
      return;
    }
    var file = review.files().getFirst();
    var read = review.show(file).read(patch).spot(new Review.Spot(0, 0));
    var written = read.comment(text);
    if (text.isBlank()) {
      assertThat(written.comments()).isEmpty();
    } else {
      assertThat(written.comments()).hasSize(1);
      var comment = written.comments().getFirst();
      assertThat(comment.path()).isEqualTo(file);
      assertThat(comment.spot()).isEqualTo(new Review.Spot(0, 0));
      assertThat(written.commitMessage()).contains(comment.text());
      assertThat(written.commentAt(file, new Review.Spot(0, 0))).contains(comment);
    }
  }

  @Property
  void aCommentNeedsAPickedSpot(@ForAll("reviews") Review review, @ForAll String text) {
    var picked = review.spot(Review.Spot.hunk(0));
    var written = picked.comment(text);
    if (picked.spot().isEmpty()) {
      assertThat(written.comments()).isEmpty();
    } else {
      assertThat(written.comments()).hasSize(text.isBlank() ? 0 : 1);
    }
  }

  @Property
  void onePlaceKeepsOneCommentAndTheyAreOrdered(@ForAll("reviews") Review review) {
    for (var comment : review.comments()) {
      assertThat(review.comments().stream().filter(comment::at).count()).isEqualTo(1);
    }
    var ordered = new ArrayList<>(review.comments());
    ordered.sort(Review.Comment.ORDER);
    assertThat(review.comments()).containsExactlyElementsOf(ordered);
  }

  @Property
  void aCommitWithoutCommentsSaysOnlyTheMessage(
      @ForAll("reviews") Review review, @ForAll String message) {
    var typed = review.typed(message);
    if (review.comments().isEmpty()) {
      assertThat(typed.commitMessage()).isEqualTo(message);
    } else {
      assertThat(typed.commitMessage()).contains(message.strip());
    }
  }

  @Property
  void typingChangesOnlyTheMessage(@ForAll("reviews") Review review, @ForAll String text) {
    var typed = review.typed(text);
    assertThat(typed.message()).isEqualTo(text);
    assertThat(typed.session()).isEqualTo(review.session());
    assertThat(typed.files()).isEqualTo(review.files());
    assertThat(typed.shown()).isEqualTo(review.shown());
    assertThat(typed.patch()).isEqualTo(review.patch());
    assertThat(typed.loading()).isEqualTo(review.loading());
    assertThat(typed.selected()).isEqualTo(review.selected());
    assertThat(typed.spot()).isEqualTo(review.spot());
    assertThat(typed.error()).isEqualTo(review.error());
  }

  @Property
  void aCommitIsPossibleExactlyWithSomethingSelectedAMessageAndNothingLoading(
      @ForAll("reviews") Review review) {
    assertThat(review.committable())
        .isEqualTo(
            !review.loading() && !review.selected().isEmpty() && !review.message().isBlank());
    if (review.selected().isEmpty()) {
      assertThat(review.committing()).isEmpty();
    }
    assertThat(review.committing()).containsExactlyElementsOf(inOrder(review));
  }

  private static List<String> inOrder(Review review) {
    var out = new ArrayList<String>();
    for (var file : review.files()) {
      if (review.selected().contains(file)) {
        out.add(file);
      }
    }
    return out;
  }

  @Example
  void everythingTogglesFromAllToNoneAndBack() {
    var files = List.of("a", "b", "c");
    var all = Review.of("s", files);
    assertThat(all.allSelected()).isTrue();
    var none = all.toggleAll();
    assertThat(none.selected()).isEmpty();
    assertThat(none.allSelected()).isFalse();
    assertThat(none.toggleAll().selected()).isEqualTo(Set.copyOf(files));
  }

  @Property
  void aFailureSaysWhyAndStopsTheWait(@ForAll("reviews") Review review, @ForAll String why) {
    var failed = review.sent().failed(why);
    assertThat(failed.error()).contains(why);
    assertThat(failed.loading()).isFalse();
    assertThat(failed.patch()).isEqualTo(review.patch());
  }

  @Property
  void listingFewerFilesKeepsWhatTheListStillHolds(
      @ForAll("reviews") Review review, @ForAll("files") List<String> listed) {
    var next = review.listed(listed);
    assertThat(next.files()).containsExactlyElementsOf(distinct(listed));
    assertThat(next.files()).containsAll(next.selected());
    if (next.files().isEmpty()) {
      assertThat(next.shown()).isEmpty();
      assertThat(next.loading()).isFalse();
    }
  }

  private static List<String> distinct(List<String> files) {
    return List.copyOf(new LinkedHashSet<>(files));
  }

  @Property
  void everyStepKeepsTheLaws(@ForAll("reviews") Review review, @ForAll("steps") List<Step> steps) {
    var after = run(review, steps);
    assertThat(new HashSet<>(after.files())).hasSameSizeAs(after.files());
    assertThat(after.files()).containsAll(after.selected());
    if (after.files().isEmpty()) {
      assertThat(after.shown()).isEmpty();
    } else {
      assertThat(after.files()).contains(after.shown().orElseThrow());
    }
    if (after.patch().isEmpty()) {
      assertThat(after.spot()).isEmpty();
    }
    assertThat(places(after)).hasSameSizeAs(after.comments());
    for (var comment : after.comments()) {
      assertThat(after.files()).contains(comment.path());
      assertThat(comment.text()).isNotBlank();
    }
  }

  private static List<String> places(Review review) {
    var out = new ArrayList<String>();
    for (var comment : review.comments()) {
      out.add(comment.path() + "#" + comment.spot());
    }
    return out;
  }
}
