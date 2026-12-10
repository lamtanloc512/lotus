package lotus.studio.domain.git;

import java.util.List;
import java.util.Objects;
import lotus.api.Rope;
import lotus.git.Gutter;

/** What is known of one open file's diff against HEAD, for its gutter marks. Value types. */
public sealed interface Base {

  /** Its text in HEAD was asked for. */
  record Asked() implements Base {}

  /**
   * Its text in HEAD, and where the buffer differs. The marks follow each edit at once and are
   * exact again after a pause.
   */
  record Based(Rope base, List<Gutter.Mark> marks) implements Base {
    public Based {
      Objects.requireNonNull(base, "base");
      marks = List.copyOf(marks);
    }
  }

  /** HEAD has no such file: it is new to git. Whether to mark it depends on the status. */
  record New() implements Base {}

  /** No marks: no repository, git failed, or a file that is binary or too large. */
  record Skipped() implements Base {}

  /** What reading a file's base found. */
  sealed interface Answer {}

  /** The base text, and the exact marks of the text it was asked with. */
  record Found(Rope base, List<Gutter.Mark> marks) implements Answer {
    public Found {
      Objects.requireNonNull(base, "base");
      marks = List.copyOf(marks);
    }
  }

  /** Not in HEAD. */
  record Absent() implements Answer {}

  /** Outside any repository, binary or too large. */
  record Unfit() implements Answer {}
}
