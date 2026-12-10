package lotus.studio.infrastructure.settings;

import jakarta.inject.Singleton;
import java.util.List;
import lotus.render.SkiaText;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.ListFonts;

/**
 * The font families installed on the machine, as the font manager lists them. Performs {@link
 * ListFonts}.
 *
 * <p>Engine (OOP shell): asks the font manager; holds nothing.
 */
@Singleton
public final class FontLister implements Performer<ListFonts> {

  @Override
  public Class<ListFonts> performs() {
    return ListFonts.class;
  }

  @Override
  public List<String> perform(ListFonts request) {
    return SkiaText.families();
  }
}
