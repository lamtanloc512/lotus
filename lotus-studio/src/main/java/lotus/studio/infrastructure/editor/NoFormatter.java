package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.FormatText;

/**
 * What formats a file on save while no language server runs: nothing, so the save goes on with the
 * text as it is. Performs {@link FormatText}; the language servers replace it.
 *
 * <p>Engine (OOP shell): holds nothing.
 */
@Singleton
public final class NoFormatter implements Performer<FormatText> {

  @Override
  public Class<FormatText> performs() {
    return FormatText.class;
  }

  @Override
  public Optional<Rope> perform(FormatText request) {
    return Optional.empty();
  }
}
