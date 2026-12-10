package lotus.studio.application.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Keystroke;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.EditorHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.CommandsRules;
import lotus.studio.domain.commands.UserKeys;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.theme.ThemeMessage;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The palette's and key map's handler: it opens, filters, moves and closes the palette, runs a
 * command by sending its feature's message, keeps the strokes waiting, and reads the user's keys.
 */
class CommandsHandlerTest {

  private final CommandsHandler handler = new CommandsHandler();

  private static final Path KEYMAP = Path.of("/home/keymap");

  private Next<Studio, Message> send(Studio s, CommandsMessage msg) {
    return handler.update(s, msg);
  }

  private Studio after(Studio s, CommandsMessage... msgs) {
    for (var m : msgs) {
      s = send(s, m).state();
    }
    return s;
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static Studio start() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Studio withFile() {
    var file = Path.of("/p/notes.txt");
    var editor = new EditorHandler();
    var s = editor.update(start(), new EditorMessage.Open(file)).state();
    return editor
        .update(
            s,
            new EditorMessage.Read(
                file, Result.ok(new Contents.Text(Rope.of("hi"), "\n", "UTF-8"))))
        .state();
  }

  @Example
  void showOpensAnEmptyFieldOnceAndCloseClosesIt() {
    var open = after(start(), new CommandsMessage.Show());
    assertThat(open.commands().palette()).isPresent();
    assertThat(send(open, new CommandsMessage.Show()).state()).isSameAs(open);
    assertThat(after(open, new CommandsMessage.Close()).commands().palette()).isEmpty();
  }

  @Example
  void enterOnSelectColorThemeClosesThePaletteAndOpensThePicker() {
    var s = after(start(), new CommandsMessage.Show(), new CommandsMessage.Typed("color"));
    var ran = send(s, new CommandsMessage.Confirm());
    assertThat(ran.state().commands().palette()).isEmpty();
    assertThat(ran.state().commands().recent())
        .containsExactly(Command.Id.of("view.theme-selector"));
    assertThat(sent(ran)).containsExactly(new ThemeMessage.Show());
  }

  @Example
  void saveIsListedOnlyWithAFileOpen() {
    var none =
        send(
            after(start(), new CommandsMessage.Show(), new CommandsMessage.Typed("save")),
            new CommandsMessage.Confirm());
    assertThat(sent(none)).isEmpty();
    var some =
        send(
            after(withFile(), new CommandsMessage.Show(), new CommandsMessage.Typed("save")),
            new CommandsMessage.Confirm());
    assertThat(sent(some)).containsExactly(new EditorMessage.Save());
  }

  @Example
  void aClickedRowRunsItsCommand() {
    var s = after(start(), new CommandsMessage.Show());
    var ran = send(s, new CommandsMessage.Pick(Command.Id.of("file.open-folder")));
    assertThat(sent(ran)).containsExactly(new FilesMessage.Choose());
    assertThat(sent(send(start(), new CommandsMessage.Pick(Command.Id.of("file.open-folder")))))
        .isEmpty();
  }

  @Example
  void waitingStrokesAreKeptAndShown() {
    var k = Keystroke.parse("mod-k", Platform.MAC);
    var s = after(start(), new CommandsMessage.Waiting(List.of(k)));
    assertThat(s.commands().waitingLabel()).contains("⌘K …");
    assertThat(after(s, new CommandsMessage.Waiting(List.of())).commands().waitingLabel())
        .isEmpty();
  }

  @Example
  void theUsersKeysAreReadAndASavedKeymapAppliesAgain() {
    var s = after(start(), new CommandsMessage.KeysRead(KEYMAP, Result.ok("mod-t = file.save\n")));
    assertThat(s.commands().user().file()).contains(KEYMAP);
    assertThat(s.commands().user().keys().rules()).hasSize(1);
    var saved =
        new KeymapSaved()
            .react(
                s,
                new EditorMessage.Written(KEYMAP, Result.ok(Rope.of("mod-j = file.save\n")), false),
                Next.of(s));
    assertThat(saved.state().commands().user().keys())
        .isEqualTo(UserKeys.parse("mod-j = file.save\n").fold(k -> k, e -> null));
    var other = Next.<Studio, Message>of(s);
    assertThat(
            new KeymapSaved()
                .react(
                    s,
                    new EditorMessage.Written(
                        Path.of("/p/other"), Result.ok(Rope.of("mod-j = file.save\n")), false),
                    other))
        .isSameAs(other);
  }

  @Provide
  Arbitrary<List<CommandsMessage>> browsing() {
    Arbitrary<CommandsMessage> one =
        Arbitraries.oneOf(
            Arbitraries.integers().between(-4, 4).map(CommandsMessage.Move::new),
            Arbitraries.of("", "s", "save", "zz", "theme", "o").map(CommandsMessage.Typed::new));
    return one.list().ofMaxSize(8);
  }

  /** Law: while the palette is open, the chosen row is always one of the rows, or none are. */
  @Property
  void theChosenRowStaysInTheList(@ForAll("browsing") List<CommandsMessage> msgs) {
    var s = after(withFile(), new CommandsMessage.Show());
    for (var m : msgs) {
      s = send(s, m).state();
      var rows = CommandsRules.rows(s);
      int selected = s.commands().palette().orElseThrow().selected();
      assertThat(rows.isEmpty() ? 0 : selected).isBetween(0, Math.max(0, rows.size() - 1));
    }
  }

  /** Law: opening, browsing and closing changes nothing. */
  @Property
  void browsingThenClosingChangesNothing(@ForAll("browsing") List<CommandsMessage> msgs) {
    var start = withFile();
    var s = after(start, new CommandsMessage.Show());
    for (var m : msgs) {
      s = send(s, m).state();
    }
    assertThat(after(s, new CommandsMessage.Close())).isEqualTo(start);
  }
}
