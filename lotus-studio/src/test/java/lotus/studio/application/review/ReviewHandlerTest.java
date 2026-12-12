package lotus.studio.application.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.git.Patch;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.review.Review;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.review.ReviewPrompts;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * What the review asks and when: the session's files read from disk as the panel opens, the shown
 * file's diff read again when another is picked, nothing read twice while an answer is still
 * coming, the commit asked only with a file chosen and a message that says something, and what the
 * panel says when it cannot.
 */
class ReviewHandlerTest {

  private final ReviewHandler handler = new ReviewHandler();

  private static final Path ROOT = Path.of("/tmp/studio-review-test");

  /** A studio on a folder whose session changed {@code files}, with a review open on it. */
  private static Studio at(String... files) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var session = s.agent().session();
    for (var file : files) {
      session =
          Session.apply(session, new AgentEvent.FileChanged(file, "", "one " + file + "\ntwo\n"));
    }
    return s.folder(folder).agent(s.agent().with(session));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return switch (next.cmd()) {
      case Cmd.None<Message> n -> List.of();
      case Cmd.Leaf<Message> leaf -> List.of(leaf);
      case Cmd.Batch<Message>(var leaves) -> List.copyOf(leaves);
    };
  }

  private static Review open(Studio s) {
    return s.review().orElseThrow();
  }

  /** The requests the handler asked, as the command carries them. */
  private static List<Object> requests(Next<Studio, Message> next) {
    var out = new ArrayList<Object>();
    for (var leaf : asked(next)) {
      if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> ask) {
        out.add(ask.request());
      }
    }
    return out;
  }

  @Test
  void openingAsksForTheFilesTheSessionChanged() {
    var studio = at("src/A.java", "docs/B.md");
    var next = handler.update(studio, new ReviewMessage.Open(studio.agent().session().id()));

    assertThat(open(next.state()).files()).containsExactly("src/A.java", "docs/B.md");
    assertThat(open(next.state()).shown()).contains("src/A.java");
    assertThat(open(next.state()).selected()).containsExactlyInAnyOrder("src/A.java", "docs/B.md");
    assertThat(requests(next))
        .containsExactly(new ReviewRequest.ListChanged(ROOT, List.of("src/A.java", "docs/B.md")));
  }

  /** A review open on {@code files}, listed, with the model ready or not. */
  private static Studio reviewing(boolean ready, String... files) {
    var s = at(files);
    s = s.agent(s.agent().ready(ready));
    return s.review(Optional.of(Review.of(s.agent().session().id(), List.of(files))));
  }

  @Test
  void theModelsReviewIsAskedOnceAboutTheSessionsChangesAndShown() {
    var studio = reviewing(true, "src/A.java");
    var asking = handler.update(studio, new ReviewMessage.AskReview());

    var request = (ReviewRequest.AskModel) requests(asking).getFirst();
    assertThat(request.folder()).isEqualTo(ROOT);
    assertThat(request.prompt()).contains("src/A.java").contains("+one src/A.java");
    assertThat(open(asking.state()).assist().reviewing()).isTrue();
    assertThat(requests(handler.update(asking.state(), new ReviewMessage.AskReview()))).isEmpty();

    var wrote =
        handler.update(
            asking.state(), new ReviewMessage.Reviewed(Result.ok("```markdown\n- A bug\n```")));
    assertThat(open(wrote.state()).assist().reviewing()).isFalse();
    assertThat(open(wrote.state()).assist().review()).contains("- A bug");

    var failed =
        handler.update(asking.state(), new ReviewMessage.Reviewed(Result.err("no network")));
    assertThat(open(failed.state()).assist().review()).isEmpty();
    assertThat(open(failed.state()).error()).contains("no network");

    var dismissed = handler.update(wrote.state(), new ReviewMessage.DismissReview());
    assertThat(open(dismissed.state()).assist().review()).isEmpty();
  }

  @Test
  void theModelIsNotAskedWithoutAModel() {
    var next = handler.update(reviewing(false, "src/A.java"), new ReviewMessage.AskReview());

    assertThat(requests(next)).isEmpty();
    assertThat(open(next.state()).error())
        .contains(lotus.studio.application.agent.AgentHandler.NO_MODEL);
  }

  @Test
  void theReviewSentToTheAgentClosesThePanelAndFillsTheSessionsDraft() {
    var studio = reviewing(true, "src/A.java");
    var id = studio.agent().session().id();
    var wrote = handler.update(studio, new ReviewMessage.Reviewed(Result.ok("- A bug"))).state();

    var sent = handler.update(wrote, new ReviewMessage.SendReview());

    assertThat(sent.state().review()).isEmpty();
    var messages = new ArrayList<Message>();
    for (var leaf : asked(sent)) {
      if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Send send) {
        messages.add(send.message());
      }
    }
    assertThat(messages)
        .containsExactly(
            new AgentMessage.Select(id),
            new AgentMessage.Show(true),
            new AgentMessage.Draft(ReviewPrompts.fix("- A bug")));
  }

  @Test
  void aSuggestedMessageTakesThePlaceOfWhatWasTyped() {
    var studio = reviewing(true, "src/A.java");
    var asking = handler.update(studio, new ReviewMessage.Suggest());
    assertThat(requests(asking)).hasSize(1);
    assertThat(((ReviewRequest.AskModel) requests(asking).getFirst()).prompt())
        .contains("commit message");
    assertThat(open(asking.state()).assist().suggesting()).isTrue();

    var wrote =
        handler.update(
            asking.state(), new ReviewMessage.Suggested(Result.ok("\"Add the A class\"")));
    assertThat(open(wrote.state()).message()).isEqualTo("Add the A class");
    assertThat(open(wrote.state()).assist().suggesting()).isFalse();
    assertThat(open(wrote.state()).committable()).isTrue();
  }

  @Test
  void openingAsksNothingWithNoFolder() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var next = handler.update(s, new ReviewMessage.Open(s.agent().session().id()));

    assertThat(next.state().notice()).isEqualTo(ReviewHandler.NO_FOLDER);
    assertThat(next.state().review()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void openingASessionThatIsGoneSaysSo() {
    var next = handler.update(at("A.java"), new ReviewMessage.Open("s99"));

    assertThat(next.state().notice()).isEqualTo(ReviewHandler.NO_SESSION);
    assertThat(next.state().review()).isEmpty();
  }

  @Test
  void openingASessionThatChangedNothingAsksNothing() {
    var studio = at();
    var next = handler.update(studio, new ReviewMessage.Open(studio.agent().session().id()));

    assertThat(open(next.state()).files()).isEmpty();
    assertThat(open(next.state()).shown()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void listingKeepsTheShownFileAndAsksForItsDiff() {
    var studio = opened("A.java", "B.java");
    var next =
        handler.update(studio, new ReviewMessage.Listed(Result.ok(List.of("A.java", "B.java"))));

    assertThat(open(next.state()).shown()).contains("A.java");
    assertThat(open(next.state()).loading()).isTrue();
    assertThat(asked(next)).hasSize(1);
  }

  @Test
  void listingDropsTheFilesGitNoLongerSees() {
    var studio = opened("A.java", "B.java", "C.java");
    var next = handler.update(studio, new ReviewMessage.Listed(Result.ok(List.of("C.java"))));

    assertThat(open(next.state()).files()).containsExactly("C.java");
    assertThat(open(next.state()).shown()).contains("C.java");
    assertThat(open(next.state()).selected()).containsExactly("C.java");
  }

  @Test
  void listingNothingSaysSoAndAsksForNoDiff() {
    var studio = opened("A.java");
    var next = handler.update(studio, new ReviewMessage.Listed(Result.ok(List.of())));

    assertThat(open(next.state()).files()).isEmpty();
    assertThat(open(next.state()).shown()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aListingThatFailedSaysWhyAndStopsTheWait() {
    var studio = opened("A.java");
    var next = handler.update(studio, new ReviewMessage.Listed(Result.err("not a repository")));

    assertThat(open(next.state()).error()).contains("not a repository");
    assertThat(open(next.state()).loading()).isFalse();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void pickingAFileAsksForItsDiffAndDropsTheOneShown() {
    var studio = read("A.java", "B.java");
    var next = handler.update(studio, new ReviewMessage.Pick("B.java"));

    assertThat(open(next.state()).shown()).contains("B.java");
    assertThat(open(next.state()).patch()).isEmpty();
    assertThat(open(next.state()).loading()).isTrue();
    assertThat(asked(next)).hasSize(1);
  }

  @Test
  void pickingAFileThatIsNotListedChangesNothing() {
    var studio = read("A.java");
    var next = handler.update(studio, new ReviewMessage.Pick("elsewhere.txt"));

    assertThat(next.state()).isSameAs(studio);
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aDiffThatArrivedIsDrawn() {
    var studio = openedOne();
    var patch = new Patch(List.of(new Patch.Hunk(1, 1, List.of(Patch.Line.added("one")))), false);
    var next = handler.update(studio, new ReviewMessage.Read(Result.ok(patch)));

    assertThat(open(next.state()).patch()).contains(patch);
    assertThat(open(next.state()).loading()).isFalse();
  }

  @Test
  void aDiffThatCouldNotBeReadSaysWhy() {
    var studio = openedOne();
    var next = handler.update(studio, new ReviewMessage.Read(Result.err("too long")));

    assertThat(open(next.state()).error()).contains("too long");
    assertThat(open(next.state()).loading()).isFalse();
  }

  @Test
  void aCommitWithNothingChosenSaysWhatToDoAndAsksNothing() {
    var studio = read("A.java");
    var none = studio.review(Optional.of(open(studio).toggleAll().typed("Commit it")));
    var next = handler.update(none, new ReviewMessage.Commit());

    assertThat(open(next.state()).error()).contains(ReviewHandler.NOTHING_SELECTED);
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aCommitWithABlankMessageSaysWhatToDoAndAsksNothing() {
    var studio = read("A.java");
    var blank = handler.update(studio, new ReviewMessage.Typed("  ")).state();
    var next = handler.update(blank, new ReviewMessage.Commit());

    assertThat(open(next.state()).error()).contains(ReviewHandler.NO_MESSAGE);
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aCommitIsAskedWithTheChosenFilesInTheirOrder() {
    var studio = read("A.java", "B.java");
    var ready =
        studio.review(
            Optional.of(open(studio).toggle("A.java").typed("Fix the two files\n\nBecause.")));
    var next = handler.update(ready, new ReviewMessage.Commit());

    assertThat(requests(next))
        .containsExactly(
            new ReviewRequest.CommitFiles(
                ROOT, List.of("B.java"), "Fix the two files\n\nBecause."));
    assertThat(open(next.state()).loading()).isTrue();
  }

  @Test
  void aCommitAskedWhileOneRunsAsksNothingMore() {
    var studio = read("A.java");
    var ready = studio.review(Optional.of(open(studio).typed("Fix it").sent()));
    var next = handler.update(ready, new ReviewMessage.Commit());

    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aCommitMadeClosesTheReviewSaysTheCommitAndAsksForTheStatus() {
    var studio = read("A.java");
    var ready = studio.review(Optional.of(open(studio).typed("Fix it").sent()));
    var next = handler.update(ready, new ReviewMessage.Committed(Result.ok("abc1234567")));

    assertThat(next.state().review()).isEmpty();
    assertThat(next.state().notice()).contains("Committed abc1234").contains("Fix it");
    assertThat(asked(next)).hasSize(1);
  }

  @Test
  void aCommitThatFailedSaysWhyAndLeavesTheReviewOpen() {
    var studio = read("A.java");
    var next = handler.update(studio, new ReviewMessage.Committed(Result.err("nothing to commit")));

    assertThat(open(next.state()).error()).contains("nothing to commit");
    assertThat(open(next.state()).loading()).isFalse();
  }

  @Test
  void closingTheReviewEmptiesIt() {
    var next = handler.update(read("A.java"), new ReviewMessage.Close());

    assertThat(next.state().review()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void everyMessageOfAClosedReviewChangesNothing() {
    var studio = at("A.java");
    for (var msg :
        List.of(
            (ReviewMessage) new ReviewMessage.Pick("A.java"),
            new ReviewMessage.Typed("x"),
            new ReviewMessage.Toggle("A.java"),
            new ReviewMessage.ToggleAll(),
            new ReviewMessage.ChooseSpot(0, 0),
            new ReviewMessage.Commit(),
            new ReviewMessage.Listed(Result.ok(List.of("A.java"))),
            new ReviewMessage.Read(Result.ok(Patch.NONE)),
            new ReviewMessage.Committed(Result.err("no")))) {
      var next = handler.update(studio, msg);
      assertThat(next.state()).isSameAs(studio);
      assertThat(asked(next)).isEmpty();
    }
  }

  @Test
  void choosingAHunkOrLinePicksIt() {
    var studio = read("A.java");
    var next = handler.update(studio, new ReviewMessage.ChooseSpot(0, -1));

    assertThat(open(next.state()).spot()).contains(new Review.Spot(0, -1));
  }

  @Test
  void typingAndTogglingChangeOnlyWhatTheyName() {
    var studio = read("A.java", "B.java");
    var typed = handler.update(studio, new ReviewMessage.Typed("A message"));
    assertThat(open(typed.state()).message()).isEqualTo("A message");

    var toggled = handler.update(typed.state(), new ReviewMessage.Toggle("A.java"));
    assertThat(open(toggled.state()).selected()).containsExactly("B.java");

    var all = handler.update(toggled.state(), new ReviewMessage.ToggleAll());
    assertThat(open(all.state()).allSelected()).isTrue();
  }

  @Test
  void aCommentIsWrittenAtThePickedLineAndGoesWithTheCommit() {
    var studio = read("A.java");
    var picked = handler.update(studio, new ReviewMessage.ChooseSpot(0, 0)).state();
    var written = handler.update(picked, new ReviewMessage.CommentTyped("This repeats a line."));

    assertThat(open(written.state()).comments()).hasSize(1);
    assertThat(open(written.state()).comments().getFirst().path()).isEqualTo("A.java");
    assertThat(open(written.state()).commentAt("A.java", new Review.Spot(0, 0)))
        .hasValueSatisfying(c -> assertThat(c.text()).isEqualTo("This repeats a line."));

    var ready = handler.update(written.state(), new ReviewMessage.Typed("Fix it")).state();
    var next = handler.update(ready, new ReviewMessage.Commit());
    assertThat(requests(next))
        .containsExactly(
            new ReviewRequest.CommitFiles(
                ROOT,
                List.of("A.java"),
                "Fix it\n\nReviewed:\n\n- A.java:1.1 — This repeats a line.\n"));
  }

  @Test
  void aBlankCommentTakesTheOneWrittenAway() {
    var studio = read("A.java");
    var picked = handler.update(studio, new ReviewMessage.ChooseSpot(0, 0)).state();
    var written = handler.update(picked, new ReviewMessage.CommentTyped("Cut this.")).state();
    var blanked = handler.update(written, new ReviewMessage.CommentTyped(""));

    assertThat(open(blanked.state()).comments()).isEmpty();
  }

  @Test
  void aCommentWithNothingPickedWritesNothing() {
    var studio = read("A.java");
    var next = handler.update(studio, new ReviewMessage.CommentTyped("Nowhere."));

    assertThat(open(next.state()).comments()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void theHandlerAsksOnlyRequestsItDeclares() {
    assertThat(handler.asks())
        .containsExactlyInAnyOrder(
            ReviewRequest.ListChanged.class,
            ReviewRequest.ReadDiff.class,
            ReviewRequest.CommitFiles.class,
            ReviewRequest.AskModel.class);
  }

  /** A studio whose review is open, as {@code Open} leaves it. */
  private Studio opened(String... files) {
    var studio = at(files);
    return handler.update(studio, new ReviewMessage.Open(studio.agent().session().id())).state();
  }

  private Studio openedOne() {
    return opened("A.java");
  }

  /** A review whose shown file's diff has been read. */
  private Studio read(String... files) {
    var studio = opened(files);
    var shown = open(studio).shown();
    if (shown.isEmpty()) {
      return studio;
    }
    var patch = new Patch(List.of(new Patch.Hunk(1, 1, List.of(Patch.Line.added("one")))), false);
    return handler.update(studio, new ReviewMessage.Read(Result.ok(patch))).state();
  }
}
