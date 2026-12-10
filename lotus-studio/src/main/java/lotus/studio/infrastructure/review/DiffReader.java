package lotus.studio.infrastructure.review;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.application.Performer;
import lotus.studio.application.review.ReviewRequest;
import lotus.studio.domain.git.LineDiff;
import lotus.studio.infrastructure.git.Gits;

/**
 * Performs {@link ReviewRequest.ReadDiff}: {@code path}'s text in HEAD, asked of git, against the
 * file on disk, diffed here with {@link LineDiff}. Reading both sides is what shows a file the
 * session created (no text in HEAD) or deleted (none on disk); {@code git diff} alone leaves both
 * out.
 *
 * <p>A file whose two sides come to more than {@link #MAX_LINES} lines is not diffed: it says so
 * instead, so one generated file cannot hold the review.
 *
 * <p>Engine (OOP shell): runs git and reads the file on the command's thread.
 */
@Singleton
public final class DiffReader implements Performer<ReviewRequest.ReadDiff> {

  /** How many lines of both sides together a review diffs. */
  static final int MAX_LINES = 20_000;

  /** How many unchanged lines a hunk shows around its changes. */
  static final int CONTEXT = 3;

  private final Gits gits;

  @Inject
  public DiffReader(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReviewRequest.ReadDiff> performs() {
    return ReviewRequest.ReadDiff.class;
  }

  @Override
  public Patch perform(ReviewRequest.ReadDiff request) throws IOException {
    var git = gits.port();
    var folder = request.folder();
    var before = "";
    var top = git.root(folder);
    if (top.isPresent()) {
      before =
          git.show(top.get(), Git.Rev.HEAD, Relative.at(top.get(), folder, request.path()))
              .orElse("");
    }
    var after = text(folder.resolve(request.path()));
    var total = lines(before) + lines(after);
    if (total > MAX_LINES) {
      throw new IOException(
          request.path()
              + " has "
              + total
              + " lines before and after this session, more than a review draws ("
              + MAX_LINES
              + ").");
    }
    return Patch.of(LineDiff.lines(before, after), CONTEXT);
  }

  /** What {@code file} holds, as UTF-8; nothing when it is not there any more. */
  private static String text(Path file) throws IOException {
    return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
  }

  /** How many lines {@code text} has, counting a last one with no line break. */
  static int lines(String text) {
    if (text.isEmpty()) {
      return 0;
    }
    int count = 1;
    for (int i = 0; i < text.length(); i++) {
      if (text.charAt(i) == '\n') {
        count++;
      }
    }
    return count;
  }
}
