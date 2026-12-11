package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import lotus.agent.SessionCodec;
import lotus.api.Result;

/**
 * A session kept for the open folder, as a list of them shows it without reading its transcript:
 * its id, the name of the file it is kept in, and what that file's first lines say of it, or why
 * they cannot be read. Value type.
 *
 * @param id the session's id, which names its file
 * @param summary what the file says of it, or why it cannot be read
 */
public record SessionFile(String id, Result<SessionCodec.Summary> summary) {

  public SessionFile {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(summary, "summary");
  }

  /** When it was kept, in milliseconds since 1970; 0 when the file cannot say. */
  public long saved() {
    return summary.fold(SessionCodec.Summary::saved, why -> 0L);
  }

  /**
   * {@code files} newest first; a tie keeps their ids' order, so a list read twice never
   * reshuffles. A file that cannot be read is the oldest.
   */
  public static List<SessionFile> newestFirst(List<SessionFile> files) {
    var out = new ArrayList<>(files);
    out.sort(
        Comparator.comparingLong(SessionFile::saved).reversed().thenComparing(SessionFile::id));
    return List.copyOf(out);
  }
}
