package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.studio.domain.Message;

/**
 * What git says, unasked or answering: the status of the open folder, the open files' bases and
 * marks, their blame, and Compare with HEAD. Value types.
 */
public sealed interface ChangesMessage extends Message {

  /** Something in the repository's git folders changed (a commit, a checkout, staging). */
  record Touched() implements ChangesMessage {}

  /** Things stayed quiet: time to read the status. */
  record StatusDue() implements ChangesMessage {}

  /** {@code git status} of {@code folder} ended: its repository, or nothing outside one. */
  record StatusRead(Path folder, Result<Optional<Repo>> result) implements ChangesMessage {}

  /** The git folders followed now. */
  record Watched(Result<Set<Path>> folders) implements ChangesMessage {}

  /** What git said of {@code file}'s base, asked when its text was {@code text}. */
  record BaseRead(Path file, Rope text, Result<Base.Answer> answer) implements ChangesMessage {}

  /** Typing paused on {@code text} of {@code file}: time to make its marks exact. */
  record Settled(Path file, Rope text) implements ChangesMessage {}

  /** The exact marks of {@code text}. */
  record Compared(Path file, Rope text, List<Gutter.Mark> marks) implements ChangesMessage {
    public Compared {
      marks = List.copyOf(marks);
    }
  }

  /** {@code file}'s text rested on {@code text}: ask for its blame, if nothing changed since. */
  record BlameDue(Path file, Rope text) implements ChangesMessage {}

  /** Git's blame of {@code text}, asked at {@code head}. */
  record BlameRead(Path file, Rope text, String head, Result<Blamed.Read> lines)
      implements ChangesMessage {}

  /** The caret stayed on {@code line} of {@code file} for the blame's delay. */
  record Rested(Path file, int line) implements ChangesMessage {}

  /** The fetch timer {@code chain} is due. */
  record FetchDue(int chain) implements ChangesMessage {}

  /** The fetch that ran by itself on timer {@code chain} ended. */
  record AutoFetched(int chain, Result<Boolean> result) implements ChangesMessage {}

  /** Open the shown file's buffer against its text in HEAD. */
  record CompareWithHead() implements ChangesMessage {}

  /** The shown file's buffer against HEAD, diffed: {@code path} in the repository. */
  record HeadDiffed(String path, Result<Patch> patch) implements ChangesMessage {}

  /** Close the diff dialog. */
  record CloseDiff() implements ChangesMessage {}
}
