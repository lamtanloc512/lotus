package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FormatLines;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link FormatLines}: the file's server's range formatting; nothing for a file no server
 * serves.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class LineFormatter implements Performer<FormatLines> {

  private final LanguagePort port;

  @Inject
  public LineFormatter(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FormatLines> performs() {
    return FormatLines.class;
  }

  @Override
  public List<Lsp.Edit> perform(FormatLines r) throws Exception {
    return port.language(r.file()).isEmpty()
        ? List.of()
        : port.formatRange(r.file(), r.range(), r.tabSize(), r.spaces());
  }
}
