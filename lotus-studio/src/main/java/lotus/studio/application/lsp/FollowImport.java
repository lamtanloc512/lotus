package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Followed;
import lotus.studio.domain.lsp.Lsp;

/**
 * Where the import path {@code path} at {@code at} of {@code file} leads: its definition, else the
 * address the server's document links give it. Value type.
 */
public record FollowImport(Path file, Lsp.Pos at, String path) implements Request<Followed> {
  public FollowImport {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
    Objects.requireNonNull(path, "path");
  }
}
