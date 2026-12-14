package lotus.studio.domain.agent;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Each session's {@link FilePreview}, by session id (ADR 0140): what one session has open beside
 * its chat is its own, so showing another session shows that one's files. Value type.
 *
 * <p>Laws ({@code FilePreviewLawsTest}): changing one session's preview leaves every other
 * session's as it was; a session nothing was opened in has {@link FilePreview#EMPTY}; forgetting a
 * session gives it {@link FilePreview#EMPTY} again; an empty preview is not kept.
 *
 * @param bySession the sessions' previews, by id, without the empty ones
 */
public record FilePreviews(Map<String, FilePreview> bySession) {

  /** No session has a file open. */
  public static final FilePreviews EMPTY = new FilePreviews(Map.of());

  public FilePreviews {
    bySession = Map.copyOf(bySession);
  }

  /** What session {@code id} has open. */
  public FilePreview of(String id) {
    return bySession.getOrDefault(id, FilePreview.EMPTY);
  }

  /** With {@code p} as what session {@code id} has open; this when it already is. */
  public FilePreviews with(String id, FilePreview p) {
    Objects.requireNonNull(p, "p");
    if (p.equals(of(id))) {
      return this;
    }
    var map = new HashMap<>(bySession);
    if (p.tabs().isEmpty()) {
      map.remove(id);
    } else {
      map.put(id, p);
    }
    return new FilePreviews(map);
  }

  /** Without what session {@code id} had open. */
  public FilePreviews forgotten(String id) {
    return bySession.containsKey(id) ? with(id, FilePreview.EMPTY) : this;
  }
}
