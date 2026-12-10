package lotus.studio.infrastructure.theme;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.kit.Look;
import lotus.studio.application.Performer;
import lotus.studio.application.theme.ListThemes;
import lotus.studio.domain.theme.Shelf;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.extensions.ExtensionStore;

/**
 * The themes folder: every {@code .json} file in it that reads as a VS Code theme, in name order,
 * then the colour themes of the installed extensions that are on, each named by its label; performs
 * {@link ListThemes}. A file that is not a theme is left out.
 *
 * <p>Engine (OOP shell): reads the disk.
 */
@Singleton
public final class ThemeFolder implements Performer<ListThemes> {

  private final Path folder;
  private final ExtensionStore extensions;

  @Inject
  public ThemeFolder(StudioHome home, ExtensionStore extensions) {
    this.folder = home.themes();
    this.extensions = extensions;
  }

  @Override
  public Class<ListThemes> performs() {
    return ListThemes.class;
  }

  @Override
  public Shelf perform(ListThemes request) throws IOException {
    var offers = new ArrayList<Shelf.Offer>();
    if (Files.isDirectory(folder)) {
      offers.addAll(files());
    }
    for (var t : extensions.themes()) {
      try {
        var file = t.file().toAbsolutePath().normalize();
        var look = ThemeFiles.read(file);
        offers.add(
            new Shelf.Offer(
                new ThemeChoice.Imported(file),
                new Look(look.id(), t.label(), look.theme(), look.syntax(), look.terminal()),
                t.extension()));
      } catch (IOException notATheme) {
        continue;
      }
    }
    return new Shelf(offers);
  }

  private List<Shelf.Offer> files() throws IOException {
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
    return offers;
  }
}
