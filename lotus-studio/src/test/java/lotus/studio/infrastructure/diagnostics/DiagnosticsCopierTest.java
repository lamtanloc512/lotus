package lotus.studio.infrastructure.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import net.jqwik.api.Example;

/** The diagnostics name the log they come from. */
class DiagnosticsCopierTest {

  @Example
  void theDiagnosticsNameTheLog() {
    var log = Path.of("/tmp/studio-home/studio.log");
    assertThat(DiagnosticsCopier.text(log)).contains("\nLog: " + log + "\n");
  }
}
