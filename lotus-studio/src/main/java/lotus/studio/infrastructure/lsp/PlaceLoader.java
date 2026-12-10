package lotus.studio.infrastructure.lsp;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.LoadPlaces;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.lsp.References;
import lotus.studio.infrastructure.editor.TextFiles;

/**
 * Performs {@link LoadPlaces}: reads each file's lines (an open file as it is edited, else from
 * disk; one that cannot be read shows its places with no lines) through {@link References#loaded}.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class PlaceLoader implements Performer<LoadPlaces> {

  @Override
  public Class<LoadPlaces> performs() {
    return LoadPlaces.class;
  }

  @Override
  public References.Loaded perform(LoadPlaces r) {
    return load(r.hits(), r.query(), r.root(), r.open());
  }

  /** {@link References#loaded} with the files read as open or on disk. */
  static References.Loaded load(
      List<References.Hit> hits, References.Query q, Path root, Map<Path, String> open) {
    return References.loaded(
        hits, q, root, file -> Optional.ofNullable(open.get(file)).or(() -> disk(file)));
  }

  private static Optional<String> disk(Path file) {
    try {
      if (!Files.isRegularFile(file)) {
        return Optional.empty();
      }
      return TextFiles.read(file, Optional.empty()) instanceof Contents.Text t
          ? Optional.of(t.text().toString())
          : Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }
}
