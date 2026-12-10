package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.Peek;

/**
 * Look one level into {@code folder}, whose entries are {@code entries}: its own build file, which
 * subfolders are modules, and when {@code compacts} (it is in a source root) the listings down each
 * subfolder's chain of single folders (ADR 0091). Value type.
 */
public record PeekFolder(Path folder, List<Entry> entries, boolean compacts)
    implements Request<Peek> {
  public PeekFolder {
    Objects.requireNonNull(folder, "folder");
    entries = List.copyOf(entries);
  }
}
