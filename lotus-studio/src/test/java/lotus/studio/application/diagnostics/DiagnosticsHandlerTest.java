package lotus.studio.application.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Requests;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/** Copy Diagnostics: the palette's command asks for the copy, and its outcome is said. */
class DiagnosticsHandlerTest {

  private final DiagnosticsHandler handler = new DiagnosticsHandler();
  private final Studio s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  @Example
  void copyAsksForTheDiagnosticsAndSaysHowItWent() {
    var asked = handler.update(s, new DiagnosticsMessage.CopyAll());
    assertThat(asked.cmd().leaves())
        .anySatisfy(leaf ->
            assertThat(leaf)
                .isInstanceOfSatisfying(
                    Cmd.Perform.class,
                    p ->
                        assertThat(p.work()).isEqualTo(new Requests.Ask<>(new CopyDiagnostics()))));
    var copied = handler.update(s, new DiagnosticsMessage.Copied(Result.ok(true)));
    assertThat(copied.state().toasts().shown().getLast().tone()).isEqualTo(Kit.Tone.SUCCESS);
    var failed = handler.update(s, new DiagnosticsMessage.Copied(Result.err("no clipboard")));
    assertThat(failed.state().toasts().shown().getLast().title())
        .isEqualTo("Could not copy diagnostics");
  }

  @Example
  void thePaletteHoldsCopyDiagnostics() {
    var command = StudioCommands.REGISTRY.find(Command.Id.of("app.copy-diagnostics"));
    assertThat(command.flatMap(c -> c.message(s))).contains(new DiagnosticsMessage.CopyAll());
  }
}
