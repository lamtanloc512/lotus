package lotus.studio.application.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.api.Cells;
import lotus.api.Cmd;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.vt.Screen;
import lotus.core.vt.Terminal;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Example;

/**
 * The terminal's settings in its handler: the shell, its folder, its variables and the Python
 * environment a new terminal is asked with, the panel's first height, copying a selection, copying
 * as the button comes up, ⌘-click on a link, and the bell.
 */
class TerminalSettingsHandlerTest {

  private static final Path ROOT = Path.of("/p");

  private final TerminalHandler handler = new TerminalHandler();

  private static Studio opened(String... settings) {
    var p = Settings.DEFAULT;
    for (int i = 0; i < settings.length; i += 2) {
      p = p.option(settings[i], settings[i + 1]);
    }
    return Studio.initial(p, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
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

  @Example
  void aNewShellIsAskedAsTheSettingsSay() {
    var s =
        opened(
            "terminal.shell", "/bin/sh -i",
            "terminal.env", "FOO=bar, BAD",
            "terminal.detect_venv", "on",
            "terminal.working_directory", "current_file_directory",
            "terminal.default_height", "300");
    var file = ROOT.resolve("src/A.java");
    s =
        s.editors(
            EditorRules.opened(s.editors(), file, new Contents.Text(Rope.of(""), "\n", "UTF-8")));
    var next = handler.update(s, new TerminalMessage.NewShell());
    var run = (RunTerminal) asked(next).getFirst();
    assertThat(run.folder()).contains(ROOT.resolve("src"));
    assertThat(run.setup())
        .isEqualTo(new RunTerminal.Setup("/bin/sh -i", Map.of("FOO", "bar"), true));
    assertThat(next.state().terminals().height()).isEqualTo(300);
    var home =
        handler.update(
            opened("terminal.working_directory", "always_home"), new TerminalMessage.NewShell());
    assertThat(((RunTerminal) asked(home).getFirst()).folder()).isEmpty();
  }

  private static Studio printed(Studio s, String text) {
    var started = handler().update(s, new TerminalMessage.NewShell()).state();
    var t = started.terminals().shown().orElseThrow();
    var screen = Terminal.of(Screen.blank(80, 24, 100)).feed(text.getBytes(StandardCharsets.UTF_8));
    return started.terminals(started.terminals().with(t.term(screen)));
  }

  private static TerminalHandler handler() {
    return new TerminalHandler();
  }

  @Example
  void copyingKeepsTheSelectionUnlessTold() {
    var s = printed(opened(), "hello world");
    int id = s.terminals().active();
    var pressed =
        handler.update(s, new TerminalMessage.Mouse(id, new Cells.Mouse.Press(0, 2, 2, Set.of())));
    var selected = pressed.state();
    assertThat(selected.terminals().shown().orElseThrow().selection()).isPresent();
    var copied = handler.update(selected, new TerminalMessage.Copy(id));
    assertThat(asked(copied)).containsExactly(new CopyText("hello"));
    assertThat(copied.state().terminals().shown().orElseThrow().selection()).isPresent();
    var dropped =
        handler.update(
            selected.settings(
                selected.settings().option("terminal.keep_selection_on_copy", "false")),
            new TerminalMessage.Copy(id));
    assertThat(dropped.state().terminals().shown().orElseThrow().selection()).isEmpty();
  }

  @Example
  void aSelectionIsCopiedAsTheButtonComesUpWhenAsked() {
    var s = printed(opened(), "hello world");
    int id = s.terminals().active();
    var selected =
        handler
            .update(s, new TerminalMessage.Mouse(id, new Cells.Mouse.Press(0, 0, 2, Set.of())))
            .state();
    var off =
        handler.update(selected, new TerminalMessage.Mouse(id, new Cells.Mouse.Release(0, 0)));
    assertThat(asked(off)).isEmpty();
    var on = selected.settings(selected.settings().option("terminal.copy_on_select", "true"));
    var copied = handler.update(on, new TerminalMessage.Mouse(id, new Cells.Mouse.Release(0, 0)));
    assertThat(asked(copied)).containsExactly(new CopyText("hello"));
  }

  @Example
  void commandClickOnALinkOpensIt() {
    var s = printed(opened(), "see https://example.com now");
    int id = s.terminals().active();
    var next =
        handler.update(
            s,
            new TerminalMessage.Mouse(id, new Cells.Mouse.Press(0, 8, 1, Set.of(Modifier.META))));
    assertThat(sent(next)).containsExactly(new LspMessage.OpenLink("https://example.com"));
  }

  @Example
  void theBellSoundsOnlyWhenAsked() {
    var s = printed(opened(), "");
    int id = s.terminals().active();
    var tab = s.terminals().shown().orElseThrow();
    var rung = tab.term().feed("\u0007".getBytes(StandardCharsets.UTF_8));
    assertThat(asked(handler.update(s, new TerminalMessage.Shown(id, rung, "")))).isEmpty();
    var on = s.settings(s.settings().option("terminal.bell", "system"));
    assertThat(asked(handler.update(on, new TerminalMessage.Shown(id, rung, ""))))
        .containsExactly(new Beep());
  }
}
