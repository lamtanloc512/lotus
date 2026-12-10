package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FormatDoc;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link FormatDoc}: the edits the file's server would make to format it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class DocFormatter implements Performer<FormatDoc> {

  private final LanguagePort port;

  @Inject
  public DocFormatter(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FormatDoc> performs() {
    return FormatDoc.class;
  }

  @Override
  public List<Lsp.Edit> perform(FormatDoc request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.format(request.file(), request.tabSize(), request.spaces())
        : List.of();
  }
}
