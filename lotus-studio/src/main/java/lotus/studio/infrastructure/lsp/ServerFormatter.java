package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.FormatText;
import lotus.studio.domain.lsp.Lsp;

/**
 * Formats a file on save with its language server: performs {@link FormatText} by asking the file's
 * server for the edits that format it, indented as the file is, and making them to the text.
 * Nothing when no server serves the file or it changes nothing, so the save goes on with the text
 * as it is.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ServerFormatter implements Performer<FormatText> {

  private final LanguagePort port;

  @Inject
  public ServerFormatter(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FormatText> performs() {
    return FormatText.class;
  }

  @Override
  public Optional<Rope> perform(FormatText request) throws Exception {
    var file = request.file();
    if (port.language(file).isEmpty()) {
      return Optional.empty();
    }
    var indent = request.indent();
    var edits = port.format(file, indent.columns(), !indent.tabs());
    if (edits.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(Rope.of(Lsp.apply(request.text().toString(), Lsp.forDocument(edits))));
  }
}
