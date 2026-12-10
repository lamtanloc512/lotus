package lotus.studio.infrastructure.diagnostics;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.LocalDateTime;
import lotus.core.Report;
import lotus.core.Watchdog;
import lotus.studio.application.Performer;
import lotus.studio.application.diagnostics.CopyDiagnostics;
import lotus.studio.application.files.CopyText;
import lotus.studio.infrastructure.files.Clipboard;

/**
 * Performs {@link CopyDiagnostics}: the runtime, the memory used, where the UI thread's time went
 * and the newest hundred log lines, put on the clipboard through {@link Clipboard}.
 *
 * <p>Engine (OOP shell): reads the clock and the runtime; holds nothing of its own.
 */
@Singleton
public final class DiagnosticsCopier implements Performer<CopyDiagnostics> {

  /** The most log lines copied. */
  static final int LINES = 100;

  private final Clipboard clipboard;

  @Inject
  public DiagnosticsCopier(Clipboard clipboard) {
    this.clipboard = clipboard;
  }

  @Override
  public Class<CopyDiagnostics> performs() {
    return CopyDiagnostics.class;
  }

  @Override
  public Boolean perform(CopyDiagnostics request) throws Exception {
    return clipboard.perform(new CopyText(text()));
  }

  /** The diagnostics as they are now. */
  static String text() {
    var rt = Runtime.getRuntime();
    var out =
        new StringBuilder("Lotus Studio diagnostics, ")
            .append(LocalDateTime.now().withNano(0))
            .append("\nJava ")
            .append(Runtime.version())
            .append(" on ")
            .append(System.getProperty("os.name"))
            .append(' ')
            .append(System.getProperty("os.version"))
            .append(' ')
            .append(System.getProperty("os.arch"))
            .append("\nMemory: ")
            .append((rt.totalMemory() - rt.freeMemory()) >> 20)
            .append(" MB used of ")
            .append(rt.maxMemory() >> 20)
            .append(" MB\n\nWhere the UI thread's time went:\n")
            .append(Watchdog.summaryOfCurrent())
            .append("\nNewest log lines:\n");
    var lines = Report.recent();
    for (var line : lines.subList(Math.max(0, lines.size() - LINES), lines.size())) {
      out.append(line).append('\n');
    }
    return out.toString();
  }
}
