package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.files.Entry;

/** List what {@code folder} holds, folders first. Value type. */
public record ListFolder(Path folder) implements Request<List<Entry>> {
  public ListFolder {
    Objects.requireNonNull(folder, "folder");
  }
}
