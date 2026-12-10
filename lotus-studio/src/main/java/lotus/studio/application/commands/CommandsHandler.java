package lotus.studio.application.commands;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.CommandsRules;
import lotus.studio.domain.commands.UserKeys;
import lotus.studio.domain.editor.EditorMessage;

/**
 * The key map and the command palette: the strokes of a sequence waiting, the user's keys read, and
 * the palette's field, rows and choice ({@link CommandsRules}). Running a command closes the
 * palette and sends the command's own message ({@link Requests#send}), which its feature answers.
 */
@Singleton
public final class CommandsHandler implements Handler<CommandsMessage> {

  @Override
  public Class<CommandsMessage> owns() {
    return CommandsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(OpenKeymap.class, WriteDefaultKeys.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, CommandsMessage msg) {
    return switch (msg) {
      case CommandsMessage.Waiting(var typed) ->
          Next.of(
              typed.equals(s.commands().waiting()) ? s : s.commands(s.commands().waiting(typed)));
      case CommandsMessage.KeysRead(var file, var text) ->
          Next.of(
              text.fold(
                  t -> CommandsRules.keys(s, file, t),
                  e -> s.notice("Could not read the key map: " + e)));
      case CommandsMessage.Show() -> Next.of(CommandsRules.show(s));
      case CommandsMessage.Typed(var text) -> Next.of(CommandsRules.typed(s, text));
      case CommandsMessage.Move(var delta) -> Next.of(CommandsRules.move(s, delta));
      case CommandsMessage.Pick(var id) -> run(s, id);
      case CommandsMessage.Confirm() ->
          CommandsRules.chosen(s).map(id -> run(s, id)).orElseGet(() -> Next.of(s));
      case CommandsMessage.Close() -> Next.of(CommandsRules.close(s));
      case CommandsMessage.EditKeys() ->
          Next.of(
              s, Requests.ask(new OpenKeymap(UserKeys.TEMPLATE), CommandsMessage.KeysFile::new));
      case CommandsMessage.ShowDefaultKeys() ->
          Next.of(
              s,
              Requests.ask(
                  new WriteDefaultKeys(UserKeys.defaults(s.commands().platform())),
                  CommandsMessage.KeysFile::new));
      case CommandsMessage.KeysFile(var file) ->
          file.fold(
              f -> Next.of(s, Requests.send(new EditorMessage.Open(f))),
              err -> Next.of(s.notice("Could not make the key map file: " + err)));
    };
  }

  private static Next<Studio, Message> run(Studio s, Command.Id id) {
    return CommandsRules.run(s, id)
        .map(r -> Next.of(r.state(), Requests.send(r.message())))
        .orElseGet(() -> Next.of(s));
  }
}
