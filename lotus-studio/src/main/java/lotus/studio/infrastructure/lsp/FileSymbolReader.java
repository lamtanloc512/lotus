package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FileSymbols;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link FileSymbols}; none when no server serves the file.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class FileSymbolReader implements Performer<FileSymbols> {

  private final LanguagePort port;

  @Inject
  public FileSymbolReader(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FileSymbols> performs() {
    return FileSymbols.class;
  }

  @Override
  public List<Lsp.Symbol> perform(FileSymbols request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.documentSymbols(request.file())
        : List.of();
  }
}
