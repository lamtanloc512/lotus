package lotus.studio.application.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.diagnostics.DiagnosticsHandler;
import lotus.studio.application.diagnostics.OpenLog;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.UserKeys;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * Open Key Map makes the key map file from its template, Open Default Key Bindings writes every
 * default rule, either file then opens in a tab; Open Log asks for the log and says why it could
 * not.
 */
class KeysAndLogTest {

  private final CommandsHandler commands = new CommandsHandler();
  private final DiagnosticsHandler diagnostics = new DiagnosticsHandler();

  private static final Studio S = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  @Example
  void openKeyMapAsksForTheFileFromTheTemplate() {
    assertThat(asked(commands.update(S, new CommandsMessage.EditKeys())))
        .containsExactly(new OpenKeymap(UserKeys.TEMPLATE));
  }

  @Example
  void theDefaultBindingsListEveryDefaultRule() {
    var asked = asked(commands.update(S, new CommandsMessage.ShowDefaultKeys()));
    assertThat(asked).hasSize(1);
    var text = ((WriteDefaultKeys) asked.getFirst()).text();
    assertThat(text).contains("[app]").contains("mod-shift-p = view.command-palette");
    assertThat(text).contains("ctrl-g = go.line");
  }

  @Example
  void aReadyFileOpensInATabAndAFailureIsSaid() {
    var file = Path.of("/home/keymap");
    assertThat(sent(commands.update(S, new CommandsMessage.KeysFile(Result.ok(file)))))
        .containsExactly(new EditorMessage.Open(file));
    assertThat(
            commands
                .update(S, new CommandsMessage.KeysFile(Result.err("read-only")))
                .state()
                .notice())
        .isEqualTo("Could not make the key map file: read-only");
  }

  @Example
  void openLogAsksForTheLogAndSaysWhyNot() {
    assertThat(asked(diagnostics.update(S, new DiagnosticsMessage.OpenLog())))
        .containsExactly(new OpenLog());
    assertThat(
            diagnostics
                .update(S, new DiagnosticsMessage.Opened(Result.err("there is no log")))
                .state()
                .toasts()
                .shown()
                .getLast()
                .title())
        .isEqualTo("Could not open the log");
  }
}
