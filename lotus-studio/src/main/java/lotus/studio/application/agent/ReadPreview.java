package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.agent.FilePreview;

/**
 * Read {@code file} for the panel beside the chat (ADR 0140): its text, a picture, that it is not
 * on disk, or why neither, and, given {@code before}, the text the session started it from, the
 * lines the session changed, worked out where it is read and never on the UI thread. Value type.
 *
 * @param file the file
 * @param before the text the session started the file from; empty when it did not change it
 */
public record ReadPreview(Path file, Optional<String> before) implements Request<FilePreview.Body> {
  public ReadPreview {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(before, "before");
  }

  @Override
  public String toString() {
    return "ReadPreview[file=" + file + ", before=" + before.map(String::length).orElse(-1) + "]";
  }
}
