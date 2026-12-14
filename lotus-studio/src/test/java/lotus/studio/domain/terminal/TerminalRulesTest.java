package lotus.studio.domain.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Drag;
import lotus.api.Keystroke;
import lotus.api.Platform;
import lotus.core.vt.Screen;
import lotus.core.vt.TermCells;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.studio.domain.commands.StudioCommands;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The terminal panel's laws: whatever the user does with tabs and the panel's edge, ids stay
 * distinct, the shown tab is a tab, an empty panel is closed and the height stays in its bounds; a
 * tab scrolled back stays on its rows while output goes on; the scrollback stays bounded; keys the
 * app binds are left to the app.
 */
class TerminalRulesTest {

  /** One thing done to the panel. */
  sealed interface Op {}

  record Start() implements Op {}

  record Close(int index) implements Op {}

  record Pick(int index) implements Op {}

  record End(int index, boolean success, boolean shell) implements Op {}

  record DragBy(float dy, boolean end) implements Op {}

  record Dock(int index) implements Op {}

  record Undock(int index, int onto) implements Op {}

  record Move(int index, int onto) implements Op {}

  @Provide
  Arbitrary<List<Op>> ops() {
    Arbitrary<Op> one =
        Arbitraries.oneOf(
            Arbitraries.just(new Start()),
            Arbitraries.integers().between(0, 6).map(Close::new),
            Arbitraries.integers().between(0, 6).map(Pick::new),
            Combinators.combine(
                    Arbitraries.integers().between(0, 6),
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false))
                .as(End::new),
            Combinators.combine(
                    Arbitraries.floats().between(-2000, 2000), Arbitraries.of(true, false))
                .as(DragBy::new),
            Arbitraries.integers().between(0, 6).map(Dock::new),
            Combinators.combine(
                    Arbitraries.integers().between(0, 6), Arbitraries.integers().between(-1, 6))
                .as(Undock::new),
            Combinators.combine(
                    Arbitraries.integers().between(0, 6), Arbitraries.integers().between(-1, 6))
                .as(Move::new));
    return one.list().ofMaxSize(40);
  }

  private static Terminals apply(Terminals s, Op op) {
    return switch (op) {
      case Start() -> TerminalRules.started(s, "t", Optional.empty(), Optional.empty());
      case Close(var i) ->
          s.tabs().isEmpty() ? s : TerminalRules.without(s, s.tabs().get(i % s.tabs().size()).id());
      case Pick(var i) ->
          s.tabs().isEmpty() ? s : TerminalRules.picked(s, s.tabs().get(i % s.tabs().size()).id());
      case End(var i, var ok, var shell) -> {
        if (s.tabs().isEmpty()) {
          yield s;
        }
        var tab = s.tabs().get(i % s.tabs().size());
        var as =
            shell
                ? tab
                : new TermTab(
                    tab.id(),
                    tab.title(),
                    tab.folder(),
                    Optional.of("make"),
                    tab.term(),
                    0,
                    0,
                    tab.status(),
                    "",
                    false,
                    tab.asked(),
                    "",
                    false,
                    true);
        yield TerminalRules.ended(s.with(as), as, ok ? new Exit.Exited(0) : new Exit.Exited(1));
      }
      case Dock(var i) ->
          s.tabs().isEmpty() ? s : TerminalRules.docked(s, s.tabs().get(i % s.tabs().size()).id());
      case Undock(var i, var onto) ->
          s.tabs().isEmpty()
              ? s
              : TerminalRules.undocked(s, s.tabs().get(i % s.tabs().size()).id(), onto(s, onto));
      case Move(var i, var onto) ->
          s.tabs().isEmpty()
              ? s
              : TerminalRules.moved(s, s.tabs().get(i % s.tabs().size()).id(), onto(s, onto));
      case DragBy(var dy, var end) ->
          TerminalRules.dragged(
              s,
              new Drag(
                  end ? Drag.Phase.END : Drag.Phase.MOVE,
                  0,
                  dy,
                  0,
                  0,
                  new Drag.Room(0, 0, 1000, 900)));
    };
  }

  @Property
  void everyStepKeepsThePanelsLaws(@ForAll("ops") List<Op> ops) {
    var s = Terminals.NONE;
    for (var op : ops) {
      s = apply(s, op);
      var ids = new HashSet<Integer>();
      for (var t : s.tabs()) {
        assertThat(ids.add(t.id())).as("ids are distinct").isTrue();
        assertThat(t.id()).isLessThan(s.nextId());
      }
      if (s.panel().isEmpty()) {
        assertThat(s.open()).as("a panel with no tab of its own is closed").isFalse();
      } else {
        assertThat(s.tab(s.active())).as("the shown tab is a tab").isPresent();
        assertThat(s.docked()).as("the panel shows one of its own").doesNotContain(s.active());
      }
      if (s.tabs().isEmpty()) {
        assertThat(s.active()).isEqualTo(-1);
      }
      for (var id : s.docked()) {
        assertThat(s.tab(id)).as("only a tab is docked").isPresent();
      }
      assertThat(s.height()).isBetween(Terminals.MIN, Terminals.MAX);
    }
  }

  private static Optional<Integer> onto(Terminals s, int at) {
    return at < 0 ? Optional.empty() : Optional.of(s.tabs().get(at % s.tabs().size()).id());
  }

  @Property
  void movingATabKeepsTheTabs(@ForAll("ops") List<Op> ops, @ForAll int at, @ForAll int onto) {
    var s = Terminals.NONE;
    for (var op : ops) {
      s = apply(s, op);
    }
    if (s.tabs().isEmpty()) {
      return;
    }
    var id = s.tabs().get(Math.floorMod(at, s.tabs().size())).id();
    var moved = TerminalRules.moved(s, id, onto(s, Math.floorMod(onto, s.tabs().size() + 1) - 1));
    assertThat(moved.tabs()).containsExactlyInAnyOrderElementsOf(s.tabs());
  }

  @Property
  void dockingThenUndockingShowsTheTabInThePanelAgain(@ForAll("ops") List<Op> ops, @ForAll int at) {
    var s = TerminalRules.started(Terminals.NONE, "t", Optional.empty(), Optional.empty());
    for (var op : ops) {
      s = apply(s, op);
    }
    if (s.tabs().isEmpty()) {
      return;
    }
    var id = s.tabs().get(Math.floorMod(at, s.tabs().size())).id();
    var docked = TerminalRules.docked(s, id);
    assertThat(docked.docked()).contains(id);
    assertThat(docked.panel()).extracting(TermTab::id).doesNotContain(id);
    var back = TerminalRules.undocked(docked, id, Optional.empty());
    assertThat(back.docked()).doesNotContain(id);
    assertThat(back.active()).isEqualTo(id);
    assertThat(back.open()).isTrue();
    assertThat(back.tabs()).containsExactlyInAnyOrderElementsOf(s.tabs());
  }

  @Property
  void aShellEndedWellClosesItsTabAnyOtherEndKeepsIt(@ForAll boolean shell, @ForAll boolean ok) {
    var s = TerminalRules.started(Terminals.NONE, "t", Optional.empty(), line(shell));
    var tab = s.tabs().getFirst();
    var after = TerminalRules.ended(s, tab, ok ? new Exit.Exited(0) : new Exit.Exited(2));
    if (shell && ok) {
      assertThat(after.tabs()).isEmpty();
    } else {
      assertThat(after.tab(tab.id()).orElseThrow().running()).isFalse();
    }
  }

  private static Optional<String> line(boolean shell) {
    return shell ? Optional.empty() : Optional.of("make");
  }

  private static Terminal printed(Terminal t, int lines) {
    var out = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      out.append("line ").append(i).append("\r\n");
    }
    return t.feed(out.toString().getBytes(StandardCharsets.UTF_8));
  }

  @Property
  void aTabScrolledBackStaysOnItsRowsWhileOutputGoesOn(
      @ForAll @IntRange(min = 30, max = 200) int before,
      @ForAll @IntRange(min = 1, max = 20) int back,
      @ForAll @IntRange(min = 0, max = 100) int more) {
    var blank = Terminal.of(Screen.blank(40, 10, 10_000));
    var tab =
        TermTab.started(1, "t", Optional.empty(), Optional.empty(), blank)
            .term(printed(blank, before));
    var scrolled = tab.scrolled(back, 0);
    var topBefore = TermCells.absolute(scrolled.term().screen(), scrolled.scroll(), 0);
    var after = TerminalRules.shown(scrolled, printed(scrolled.term(), more), true);
    var topAfter = TermCells.absolute(after.term().screen(), after.scroll(), 0);
    assertThat(topAfter).isEqualTo(topBefore);
  }

  @Property
  void aScreenAfterTheEndTakesTheSizeTheGridAskedFor(
      @ForAll @IntRange(min = 2, max = 200) int columns,
      @ForAll @IntRange(min = 2, max = 60) int rows,
      @ForAll @IntRange(min = 0, max = 50) int lines) {
    var blank = Terminal.of(Screen.blank(80, 24, 1000));
    var ended =
        TermTab.started(1, "t", Optional.empty(), Optional.of("make"), blank)
            .asked(new TermSize(columns, rows))
            .status(new TermStatus.Ended(new Exit.Exited(0)));
    var after = TerminalRules.shown(ended, printed(blank, lines), true);
    assertThat(after.term().screen().cols()).isEqualTo(columns);
    assertThat(after.term().screen().rows()).isEqualTo(rows);

    var running = ended.status(new TermStatus.Running());
    assertThat(TerminalRules.shown(running, printed(blank, lines), true).term().screen().cols())
        .isEqualTo(80);
  }

  @Property
  void theScrollbackStaysBoundedAndScrollWithinIt(
      @ForAll @IntRange(min = 0, max = 3000) int lines, @ForAll int scroll) {
    var blank = Terminal.of(Screen.blank(20, 5, 100));
    var tab =
        TermTab.started(1, "t", Optional.empty(), Optional.empty(), blank)
            .term(printed(blank, lines))
            .scrolled(scroll, 0);
    assertThat(tab.term().screen().scrollbackSize()).isLessThanOrEqualTo(100);
    assertThat(tab.scroll()).isBetween(0, TermCells.maxScroll(tab.term().screen()));
  }

  @Property
  void theWheelScrollsBackWithinTheScrollback(
      @ForAll @IntRange(min = 0, max = 200) int lines, @ForAll("wheel") List<Float> turns) {
    var blank = Terminal.of(Screen.blank(20, 5, 1000));
    var tab =
        TermTab.started(1, "t", Optional.empty(), Optional.empty(), blank)
            .term(printed(blank, lines));
    for (var turn : turns) {
      var moused = TermMouse.DEFAULT.apply(tab, new Cells.Mouse.Wheel(0, 0, turn), Platform.MAC);
      assertThat(moused.send()).isEmpty();
      tab = moused.tab();
      assertThat(tab.scroll()).isBetween(0, TermCells.maxScroll(tab.term().screen()));
    }
  }

  @Provide
  Arbitrary<List<Float>> wheel() {
    return Arbitraries.floats().between(-30, 30).list().ofMaxSize(20);
  }

  @Example
  void keysTheAppBindsAreLeftToTheApp() {
    var tab = TermTab.started(1, "t", Optional.empty(), Optional.empty(), Terminal.of(20, 5));
    for (var platform : Platform.values()) {
      var keymap = StudioCommands.keys(platform);
      for (var key : List.of("ctrl-backquote", "mod-shift-p", "mod-p", "mod-k")) {
        assertThat(TerminalRules.key(tab, Keystroke.parse(key, platform), platform, keymap))
            .as(key + " on " + platform)
            .isEmpty();
      }
      assertThat(TerminalRules.key(tab, Keystroke.parse("enter", platform), platform, keymap))
          .contains(new TerminalMessage.Input(1, "\r"));
    }
  }

  @Example
  void aTasksScreenSaysWhereWhatAndHowItEnded() {
    assertThat(TerminalRules.header(Path.of("/home/me/p"), "make", "/home/me"))
        .contains("~/p")
        .contains("$ make");
    assertThat(TerminalRules.footer(new Exit.Exited(0)))
        .contains("Process finished with exit code 0");
    assertThat(TerminalRules.ended(new Exit.Exited(3))).isEqualTo("Exited with code 3");
  }
}
