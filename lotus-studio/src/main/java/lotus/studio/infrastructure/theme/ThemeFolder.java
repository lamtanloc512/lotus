package lotus.studio.infrastructure.theme;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import lotus.studio.application.Performer;
import lotus.studio.application.theme.ListThemes;
import lotus.studio.domain.theme.Shelf;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.infrastructure.StudioHome;

/**
 * The themes folder: every {@code .json} file in it that reads as a VS Code theme, in name order;
 * performs {@link ListThemes}. A file that is not a theme is left out.
 *
 * <p>Engine (OOP shell): reads the disk.
 */
@Singleton
public final class ThemeFolder implements Performer<ListThemes> {

  private final Path folder;

  @Inject
  public ThemeFolder(StudioHome home) {
    this.folder = home.themes();
  }

  @Override
  public Class<ListThemes> performs() {
    return ListThemes.class;
  }

  @Override
  public Shelf perform(ListThemes request) throws IOException {
    if (!Files.isDirectory(folder)) {
      return Shelf.EMPTY;
    }
    var offers = new ArrayList<Shelf.Offer>();
    try (var files = Files.list(folder)) {
      for (var f : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
        try {
          var file = f.toAbsolutePath().normalize();
          offers.add(new Shelf.Offer(new ThemeChoice.Imported(file), ThemeFiles.read(file)));
        } catch (IOException notATheme) {
          continue;
        }
      }
    }
    return new Shelf(offers);
  }
}
