package lotus.studio.application.review;

import jakarta.inject.Singleton;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import lotus.agent.FileChange;
import lotus.api.Next;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.AgentHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.review.Review;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.review.ReviewPrompts;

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

  /** What is said when the model is asked about a session whose changes are all gone. */
  public static final String NOTHING_TO_READ =
      "The session's changes are gone: there is nothing to read.";

  /** What is said when the model's answer is empty. */
  public static final String WROTE_NOTHING = "The model wrote nothing.";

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
        ReviewRequest.CommitFiles.class,
        ReviewRequest.AskModel.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ReviewMessage msg) {
    var opened = s.review();
    return switch (msg) {
      case ReviewMessage.Open(var session) -> open(s, session);
      case ReviewMessage.OpenGit(var path) -> openGit(s, path);
      case ReviewMessage.SendComments() ->
          opened.isEmpty() ? Next.of(s) : sendComments(s, opened.get());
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
      case ReviewMessage.AskReview() -> opened.isEmpty() ? Next.of(s) : askReview(s, opened.get());
      case ReviewMessage.Reviewed(var outcome) ->
          opened.isEmpty() ? Next.of(s) : reviewed(s, opened.get(), outcome);
      case ReviewMessage.DismissReview() ->
          opened.isEmpty()
              ? Next.of(s)
              : keep(s, opened.get(), opened.get().assist(opened.get().assist().dismissed()));
      case ReviewMessage.SendReview() ->
          opened.isEmpty() ? Next.of(s) : sendReview(s, opened.get());
      case ReviewMessage.Suggest() -> opened.isEmpty() ? Next.of(s) : suggest(s, opened.get());
      case ReviewMessage.Suggested(var outcome) ->
          opened.isEmpty() ? Next.of(s) : suggested(s, opened.get(), outcome);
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
   * The review of what git says is changed in the open folder's repository, for the session shown,
   * at {@code path}: the diff dialog closed, the files still changed asked for as for a session.
   */
  private static Next<Studio, Message> openGit(Studio s, String path) {
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var repo = s.git().repo();
    if (repo.isEmpty()) {
      return Next.of(s.notice("Not a git repository: there is nothing to review."));
    }
    var top = repo.get().top();
    var paths = new ArrayList<String>();
    String wanted = null;
    for (var e : repo.get().status().entries()) {
      if (e instanceof Git.Ignored) {
        continue;
      }
      var p = GitRules.pathOf(e);
      if (p.endsWith("/")) {
        continue;
      }
      var file = top.resolve(p).normalize();
      if (file.startsWith(root.get())) {
        var named = root.get().relativize(file).toString().replace('\\', '/');
        paths.add(named);
        if (p.equals(path)) {
          wanted = named;
        }
      }
    }
    if (paths.isEmpty()) {
      return Next.of(s.notice("No changes: the working tree matches HEAD"));
    }
    var review = Review.of(s.agent().session().id(), paths);
    var shown = review.show(wanted != null ? wanted : paths.getFirst());
    return Next.of(
        s.review(Optional.of(shown)),
        Requests.send(new ChangesMessage.CloseDiff())
            .combine(
                Requests.ask(
                    new ReviewRequest.ListChanged(root.get(), paths), ReviewMessage.Listed::new)));
  }

  /**
   * The comments handed to the review's session's agent, else the session shown: the review closed,
   * the session shown beside the code, and the comments in its draft to read and send.
   */
  private static Next<Studio, Message> sendComments(Studio s, Review review) {
    if (review.comments().isEmpty()) {
      return Next.of(s);
    }
    var session =
        s.agent().find(review.session()).isPresent() ? review.session() : s.agent().session().id();
    return Next.of(
        s.review(Optional.empty()),
        Requests.send(new AgentMessage.Select(session))
            .combine(Requests.send(new AgentMessage.Show(true)))
            .combine(
                Requests.send(new AgentMessage.Draft(ReviewPrompts.comments(review.comments())))));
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

  /** The model asked for its review of the files still listed, unless it is writing one already. */
  private static Next<Studio, Message> askReview(Studio s, Review review) {
    if (review.assist().reviewing()) {
      return Next.of(s);
    }
    return asked(s, review, ReviewPrompts::review)
        .map(p ->
            Next.<Studio, Message>of(
                s.review(Optional.of(review.assist(review.assist().reviewing(true)))),
                Requests.ask(p, ReviewMessage.Reviewed::new)))
        .orElseGet(() -> Next.of(s.review(Optional.of(review.said(cannotAsk(s, review))))));
  }

  /** The review the model wrote shown above the diff, or what kept it from writing one. */
  private static Next<Studio, Message> reviewed(Studio s, Review review, Result<String> outcome) {
    var done = review.assist().reviewing(false);
    return outcome.fold(
        text -> {
          var cleaned = ReviewPrompts.cleaned(text);
          return cleaned.isEmpty()
              ? Next.of(s.review(Optional.of(review.assist(done).said(WROTE_NOTHING))))
              : Next.of(s.review(Optional.of(review.assist(done.wrote(cleaned)))));
        },
        why -> Next.of(s.review(Optional.of(review.assist(done).said(why)))));
  }

  /**
   * The review handed to the session's agent: the panel closed, the session shown beside the code,
   * and the review in its draft, for the user to read and send.
   */
  private static Next<Studio, Message> sendReview(Studio s, Review review) {
    var text = review.assist().review();
    if (text.isEmpty() || s.agent().find(review.session()).isEmpty()) {
      return Next.of(s);
    }
    return Next.of(
        s.review(Optional.empty()),
        Requests.send(new AgentMessage.Select(review.session()))
            .combine(Requests.send(new AgentMessage.Show(true)))
            .combine(Requests.send(new AgentMessage.Draft(ReviewPrompts.fix(text.get())))));
  }

  /** The model asked for a commit message, unless it is writing one already. */
  private static Next<Studio, Message> suggest(Studio s, Review review) {
    if (review.assist().suggesting()) {
      return Next.of(s);
    }
    return asked(s, review, ReviewPrompts::message)
        .map(p ->
            Next.<Studio, Message>of(
                s.review(Optional.of(review.assist(review.assist().suggesting(true)))),
                Requests.ask(p, ReviewMessage.Suggested::new)))
        .orElseGet(() -> Next.of(s.review(Optional.of(review.said(cannotAsk(s, review))))));
  }

  /** The message the model wrote, in place of what was typed, or what kept it from writing one. */
  private static Next<Studio, Message> suggested(Studio s, Review review, Result<String> outcome) {
    var done = review.assist(review.assist().suggesting(false));
    return outcome.fold(
        text -> {
          var cleaned = ReviewPrompts.cleaned(text);
          return Next.of(
              s.review(
                  Optional.of(cleaned.isEmpty() ? done.said(WROTE_NOTHING) : done.typed(cleaned))));
        },
        why -> Next.of(s.review(Optional.of(done.said(why)))));
  }

  /**
   * What the model is asked about the files of {@code review} the session changed and git still
   * lists, as {@code prompt} makes it from the session's title and changes; empty with no folder,
   * no model, no session or no file.
   */
  private static Optional<ReviewRequest.AskModel> asked(
      Studio s, Review review, BiFunction<String, Collection<FileChange>, String> prompt) {
    var root = s.folder().root();
    var session = s.agent().find(review.session());
    if (root.isEmpty() || !s.agent().ready() || session.isEmpty() || review.files().isEmpty()) {
      return Optional.empty();
    }
    var changes =
        session.get().changes().values().stream()
            .filter(c -> review.files().contains(c.path()))
            .toList();
    if (changes.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new ReviewRequest.AskModel(root.get(), prompt.apply(session.get().title(), changes)));
  }

  /** Why {@link #asked} has nothing to ask. */
  private static String cannotAsk(Studio s, Review review) {
    if (s.folder().root().isEmpty()) {
      return NO_FOLDER;
    }
    if (!s.agent().ready()) {
      return AgentHandler.NO_MODEL;
    }
    if (s.agent().find(review.session()).isEmpty()) {
      return NO_SESSION;
    }
    return NOTHING_TO_READ;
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
