package lotus.studio.application.review;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.agent.FileChange;
import lotus.api.Next;
import lotus.api.Result;
import lotus.git.Patch;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.review.Review;
import lotus.studio.domain.review.ReviewMessage;

/**
 * The review of a session's changes: opening it on the files the agent changed, showing one file's
 * diff read from disk, picking a hunk or a line, choosing the files the commit takes, and
 * committing them with its message, and the comments written on lines, which the commit carries.
 * What reads and commits is another feature's: this asks {@link ReviewRequest.ListChanged}, {@link
 * ReviewRequest.ReadDiff} and {@link ReviewRequest.CommitFiles}.
 *
 * <p>Only one request is out at a time: the review says it is loading until the answer comes, and
 * asks nothing else meanwhile.
 */
@Singleton
public final class ReviewHandler implements Handler<ReviewMessage> {

  /** What is said when the review is opened with no folder. */
  public static final String NO_FOLDER = "Open a folder first: a review commits in one.";

  /** What is said when the session whose review is asked for is gone. */
  public static final String NO_SESSION = "That session is closed, so there is nothing to review.";

  /** What is said when a commit is asked with no file chosen. */
  public static final String NOTHING_SELECTED = "Pick at least one file to commit.";

  /** What is said when a commit is asked with an empty message. */
  public static final String NO_MESSAGE = "Write the commit message first.";

  @Override
  public Class<ReviewMessage> owns() {
    return ReviewMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ReviewRequest.ListChanged.class,
        ReviewRequest.ReadDiff.class,
        ReviewRequest.CommitFiles.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ReviewMessage msg) {
    var opened = s.review();
    return switch (msg) {
      case ReviewMessage.Open(var session) -> open(s, session);
      case ReviewMessage.Close() -> Next.of(s.review(Optional.empty()));
      case ReviewMessage.Listed(var outcome) ->
          opened.isEmpty() ? Next.of(s) : listed(s, opened.get(), outcome);
      case ReviewMessage.Read(var outcome) ->
          opened.isEmpty() ? Next.of(s) : read(s, opened.get(), outcome);
      case ReviewMessage.Committed(var outcome) ->
          opened.isEmpty() ? Next.of(s) : committed(s, opened.get(), outcome);
      case ReviewMessage.Pick(var path) ->
          opened.isEmpty() ? Next.of(s) : pick(s, opened.get(), path);
      case ReviewMessage.ChooseSpot(var hunk, var line) ->
          opened.isEmpty() ? Next.of(s) : spot(s, opened.get(), hunk, line);
      case ReviewMessage.Toggle(var path) ->
          opened.isEmpty() ? Next.of(s) : keep(s, opened.get(), opened.get().toggle(path));
      case ReviewMessage.ToggleAll() ->
          opened.isEmpty() ? Next.of(s) : keep(s, opened.get(), opened.get().toggleAll());
      case ReviewMessage.CommentTyped(var text) ->
          opened.isEmpty() ? Next.of(s) : keep(s, opened.get(), opened.get().comment(text));
      case ReviewMessage.Typed(var text) ->
          opened.isEmpty() ? Next.of(s) : keep(s, opened.get(), opened.get().typed(text));
      case ReviewMessage.Commit() -> opened.isEmpty() ? Next.of(s) : commit(s, opened.get());
    };
  }

  /**
   * The review of {@code session} open on the files the agent changed, as the session lists them,
   * the first of them shown with its diff still to come, and the files still changed on disk asked
   * for: one the session put back is not reviewed.
   */
  private static Next<Studio, Message> open(Studio s, String session) {
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var found = s.agent().find(session);
    if (found.isEmpty()) {
      return Next.of(s.notice(NO_SESSION));
    }
    var paths = found.get().changes().values().stream().map(FileChange::path).toList();
    var review = Review.of(session, paths);
    var opened = s.review(Optional.of(paths.isEmpty() ? review : review.show(paths.getFirst())));
    return paths.isEmpty()
        ? Next.of(opened)
        : Next.of(
            opened,
            Requests.ask(
                new ReviewRequest.ListChanged(root.get(), paths), ReviewMessage.Listed::new));
  }

  /**
   * The files git still lists: the review keeps the one shown, read again, or the new first one.
   */
  private static Next<Studio, Message> listed(
      Studio s, Review review, Result<List<String>> outcome) {
    return outcome.fold(
        files -> {
          var listed = review.listed(files);
          return show(s, listed, listed.shown());
        },
        why -> Next.of(s.review(Optional.of(review.failed(why)))));
  }

  /** The shown file's diff to draw, or what kept it from being read. */
  private static Next<Studio, Message> read(Studio s, Review review, Result<Patch> outcome) {
    return outcome.fold(
        patch -> Next.of(s.review(Optional.of(review.read(patch)))),
        why -> Next.of(s.review(Optional.of(review.failed(why)))));
  }

  /** {@code path} shown, and its diff asked for. */
  private static Next<Studio, Message> pick(Studio s, Review review, String path) {
    var shown = review.show(path);
    return shown == review ? Next.of(s) : show(s, shown, shown.shown());
  }

  /** Hunk {@code hunk} of the shown diff, or its line {@code line}, picked. */
  private static Next<Studio, Message> spot(Studio s, Review review, int hunk, int line) {
    var picked = review.spot(new Review.Spot(hunk, line));
    return picked == review ? Next.of(s) : Next.of(s.review(Optional.of(picked)));
  }

  /**
   * The commit, once a file is chosen and the message says something; otherwise the panel says what
   * is missing, next to the button that was pressed.
   */
  private static Next<Studio, Message> commit(Studio s, Review review) {
    if (review.loading()) {
      return Next.of(s);
    }
    if (!review.committable()) {
      var why = review.selected().isEmpty() ? NOTHING_SELECTED : NO_MESSAGE;
      return Next.of(s.review(Optional.of(review.failed(why))));
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.review(Optional.of(review.failed(NO_FOLDER))));
    }
    var asked = review.sent();
    return Next.of(
        s.review(Optional.of(asked)),
        Requests.ask(
            new ReviewRequest.CommitFiles(root.get(), asked.committing(), asked.commitMessage()),
            ReviewMessage.Committed::new));
  }

  /**
   * The commit made: the review closes and the folder's status is asked for again, since the
   * working tree moved. A commit that failed says why and leaves the review open.
   */
  private static Next<Studio, Message> committed(Studio s, Review review, Result<String> outcome) {
    return outcome.fold(
        oid ->
            Next.of(
                s.review(Optional.empty())
                    .notice(
                        "Committed "
                            + GitRules.shortId(oid)
                            + ": "
                            + GitRules.summary(review.commitMessage())),
                Requests.send(new ChangesMessage.Touched())),
        why -> Next.of(s.review(Optional.of(review.failed(why)))));
  }

  /** {@code review} kept as it is when nothing changed, and its shown file's diff asked for. */
  private static Next<Studio, Message> show(Studio s, Review review, Optional<String> shown) {
    var kept = s.review(Optional.of(review));
    if (shown.isEmpty() || !review.loading()) {
      return Next.of(kept);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.review(Optional.empty()));
    }
    return Next.of(
        kept,
        Requests.ask(new ReviewRequest.ReadDiff(root.get(), shown.get()), ReviewMessage.Read::new));
  }

  /** {@code next} kept in place of {@code before}; nothing at all when it is the same value. */
  private static Next<Studio, Message> keep(Studio s, Review before, Review next) {
    return next == before ? Next.of(s) : Next.of(s.review(Optional.of(next)));
  }
}
