package lotus.studio.application.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.terminal.TermStatus;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.StringLength;

/**
 * The terminal panel's handler: toggling with no tab starts a shell in the open folder, a task runs
 * its line, a screen arriving is shown, input is written one batch at a time, a new size is told
 * only once it rests, closing a running tab stops its program, and a shell ended well closes its
 * tab.
 */
class TerminalHandlerTest {

  private static final Path ROOT = Path.of("/p");

  private final TerminalHandler handler = new TerminalHandler();

  private static Studio opened() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private Studio after(Studio s, TerminalMessage... msgs) {
    for (var m : msgs) {
      s = handler.update(s, m).state();
    }
    return s;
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

  @Example
  void restoreStartsAShellInEachFolderShowingTheOneLeftShown() {
    var home = Optional.<Path>empty();
    var sub = Optional.of(ROOT.resolve("sub"));
    var next = handler.update(opened(), new TerminalMessage.Restore(List.of(sub, home), 1, false));
    var p = next.state().terminals();
    assertThat(p.tabs()).extracting(TermTab::folder).containsExactly(sub, home);
    assertThat(p.tabs()).allMatch(TermTab::shell);
    assertThat(p.active()).isEqualTo(p.tabs().get(1).id());
    assertThat(p.open()).isFalse();
    assertThat(asked(next))
        .containsExactly(
            new RunTerminal(1, sub, Optional.empty(), 80, 24, TerminalRules.SCROLLBACK),
            new RunTerminal(2, home, Optional.empty(), 80, 24, TerminalRules.SCROLLBACK));
    var again = handler.update(next.state(), new TerminalMessage.Restore(List.of(sub), 0, true));
    assertThat(again.state()).isEqualTo(next.state());
    assertThat(asked(again)).isEmpty();
  }

  @Example
  void clearEmptiesTheScreenAndClearsWhereARunningProgramsOutputIsParsed() {
    var started = handler.update(opened(), new TerminalMessage.Toggle()).state();
    int id = started.terminals().shown().orElseThrow().id();
    var running = handler.update(started, new TerminalMessage.Started(id, "zsh")).state();
    var next = handler.update(running, new TerminalMessage.Clear(id));
    var tab = next.state().terminals().shown().orElseThrow();
    assertThat(tab.term().screen()).isEqualTo(tab.term().screen().cleared());
    assertThat(asked(next)).containsExactly(new ClearTerminal(id));
    assertThat(handler.update(running, new TerminalMessage.Clear(99)).state()).isSameAs(running);
  }

  @Example
  void toggleWithNoTabStartsAShellInTheOpenFolder() {
    var next = handler.update(opened(), new TerminalMessage.Toggle());
    var p = next.state().terminals();
    assertThat(p.open()).isTrue();
    assertThat(p.tabs()).hasSize(1);
    assertThat(p.shown().orElseThrow().shell()).isTrue();
    assertThat(asked(next))
        .containsExactly(
            new RunTerminal(
                1, Optional.of(ROOT), Optional.empty(), 80, 24, TerminalRules.SCROLLBACK));
    var hidden = handler.update(next.state(), new TerminalMessage.Toggle());
    assertThat(hidden.state().terminals().open()).isFalse();
    assertThat(asked(hidden)).isEmpty();
    var again = handler.update(hidden.state(), new TerminalMessage.Toggle());
    assertThat(again.state().terminals().open()).isTrue();
    assertThat(again.state().terminals().tabs()).hasSize(1);
    assertThat(asked(again)).isEmpty();
  }

  @Example
  void aTaskRunsItsLineInANewTab() {
    var s = after(opened(), new TerminalMessage.NewShell());
    var next = handler.update(s, new TerminalMessage.Run("make: all", "make all"));
    var tab = next.state().terminals().shown().orElseThrow();
    assertThat(tab.title()).isEqualTo("make: all");
    assertThat(tab.id()).isEqualTo(2);
    assertThat(asked(next))
        .containsExactly(
            new RunTerminal(
                2, Optional.of(ROOT), Optional.of("make all"), 80, 24, TerminalRules.SCROLLBACK));
  }

  @Example
  void theStartNamesAShellAndTellsTheSizeAsked() {
    var s = after(opened(), new TerminalMessage.Toggle());
    var started = handler.update(s, new TerminalMessage.Started(1, "/bin/zsh"));
    assertThat(started.state().terminals().tab(1).orElseThrow().title()).isEqualTo("zsh");
    assertThat(asked(started)).containsExactly(new ResizeTerminal(1, 80, 24));
  }

  @Example
  void aScreenArrivingIsShownAndItsRepliesWritten() {
    var s = after(opened(), new TerminalMessage.Toggle());
    var term = Terminal.of(80, 24).feed("hello\r\n".getBytes(StandardCharsets.UTF_8));
    var next = handler.update(s, new TerminalMessage.Shown(1, term, "\u001b[0n"));
    assertThat(next.state().terminals().tab(1).orElseThrow().term().screen().text())
        .startsWith("hello");
    assertThat(asked(next)).containsExactly(new WriteTerminal(1, "\u001b[0n"));
  }

  @Property
  void inputIsWrittenOneBatchAtATimeInOrder(
      @ForAll @StringLength(min = 1, max = 5) String a,
      @ForAll @StringLength(min = 1, max = 5) String b,
      @ForAll @StringLength(min = 1, max = 5) String c) {
    var s = after(opened(), new TerminalMessage.Toggle());
    var first = handler.update(s, new TerminalMessage.Typed(1, a));
    assertThat(asked(first)).containsExactly(new WriteTerminal(1, a));
    var second = handler.update(first.state(), new TerminalMessage.Typed(1, b));
    assertThat(asked(second)).isEmpty();
    var third = handler.update(second.state(), new TerminalMessage.Input(1, c));
    assertThat(asked(third)).isEmpty();
    var wrote = handler.update(third.state(), new TerminalMessage.Wrote(1, Result.ok(true)));
    assertThat(asked(wrote)).containsExactly(new WriteTerminal(1, b + c));
    var done = handler.update(wrote.state(), new TerminalMessage.Wrote(1, Result.ok(true)));
    assertThat(asked(done)).isEmpty();
    assertThat(done.state().terminals().tab(1).orElseThrow().writing()).isFalse();
  }

  @Example
  void aNewSizeIsToldOnlyOnceItRests() {
    var s = after(opened(), new TerminalMessage.Toggle());
    var sized = handler.update(s, new TerminalMessage.Sized(1, 100, 30));
    assertThat(asked(sized)).isEmpty();
    assertThat(sized.cmd().leaves()).hasSize(1);
    var resized = after(sized.state(), new TerminalMessage.Sized(1, 120, 30));
    var stale = handler.update(resized, new TerminalMessage.SizeRested(1, 100, 30));
    assertThat(asked(stale)).isEmpty();
    var rested = handler.update(resized, new TerminalMessage.SizeRested(1, 120, 30));
    assertThat(asked(rested)).containsExactly(new ResizeTerminal(1, 120, 30));
  }

  @Example
  void closingARunningTabStopsItsProgram() {
    var s = after(opened(), new TerminalMessage.Toggle(), new TerminalMessage.NewShell());
    var closed = handler.update(s, new TerminalMessage.Close(2));
    assertThat(closed.state().terminals().tabs()).hasSize(1);
    assertThat(closed.state().terminals().active()).isEqualTo(1);
    assertThat(asked(closed)).containsExactly(new StopTerminal(2));
  }

  @Example
  void aShellEndedWellClosesItsTabAndATaskKeepsHowItEnded() {
    var s =
        after(
            opened(),
            new TerminalMessage.Toggle(),
            new TerminalMessage.Run("make", "make"),
            new TerminalMessage.Ended(1, Result.ok(new Exit.Exited(0))),
            new TerminalMessage.Ended(2, Result.ok(new Exit.Exited(2))));
    assertThat(s.terminals().tabs()).hasSize(1);
    assertThat(s.terminals().tab(2).orElseThrow().status())
        .isEqualTo(new TermStatus.Ended(new Exit.Exited(2)));
    var failed =
        after(
            opened(),
            new TerminalMessage.Toggle(),
            new TerminalMessage.Ended(1, Result.err("no pty")));
    assertThat(failed.terminals().tab(1).orElseThrow().status())
        .isEqualTo(new TermStatus.Ended(new Exit.NotStarted("no pty")));
  }

  @Example
  void messagesForATabThatIsGoneChangeNothing() {
    var s = opened();
    for (var m :
        List.<TerminalMessage>of(
            new TerminalMessage.Typed(9, "x"),
            new TerminalMessage.Shown(9, Terminal.of(2, 2), ""),
            new TerminalMessage.Ended(9, Result.ok(new Exit.Exited(0))),
            new TerminalMessage.Close(9),
            new TerminalMessage.Sized(9, 10, 10))) {
      var next = handler.update(s, m);
      assertThat(next.state()).isSameAs(s);
      assertThat(asked(next)).isEmpty();
    }
  }
}
