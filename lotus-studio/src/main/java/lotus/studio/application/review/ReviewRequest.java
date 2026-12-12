package lotus.studio.application.review;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.git.Patch;
import lotus.studio.application.Request;

/**
 * Reads and writes a review of a session's changes, each answering what its type says. The files
 * are named relative to {@code folder}, the folder the session ran in, with {@code /}; a performer
 * finds the repository above it and the paths relative to that. Value types.
 *
 * @param <T> what it answers
 */
public sealed interface ReviewRequest<T> extends Request<T> {

  /** The folder the session ran in. */
  Path folder();

  /**
   * The model asked {@code prompt} once, with no tools, in a session of its own that is forgotten
   * after; its answer. {@code folder} is where it runs.
   */
  record AskModel(Path folder, String prompt) implements ReviewRequest<String> {
    public AskModel {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(prompt, "prompt");
    }

    @Override
    public String toString() {
      return "AskModel[folder=" + folder + ", prompt=" + prompt.length() + " characters]";
    }
  }

  /**
   * The files of the session that git still lists as changed, of {@code paths}, in their order: one
   * the session put back, or that is committed already, drops out.
   */
  record ListChanged(Path folder, List<String> paths) implements ReviewRequest<List<String>> {
    public ListChanged {
      Objects.requireNonNull(folder, "folder");
      paths = List.copyOf(paths);
    }
  }

  /**
   * {@code path}'s unified diff: its text in HEAD against the file on disk, with three lines of
   * context. Reading both sides is what shows a file the session created or deleted, which {@code
   * git diff} alone would leave out.
   */
  record ReadDiff(Path folder, String path) implements ReviewRequest<Patch> {
    public ReadDiff {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(path, "path");
    }
  }

  /**
   * {@code paths} added to the index and committed with {@code message}. Answers the new commit's
   * object id, or fails with git's own message.
   */
  record CommitFiles(Path folder, List<String> paths, String message)
      implements ReviewRequest<String> {
    public CommitFiles {
      Objects.requireNonNull(folder, "folder");
      paths = List.copyOf(paths);
      Objects.requireNonNull(message, "message");
    }
  }
}
