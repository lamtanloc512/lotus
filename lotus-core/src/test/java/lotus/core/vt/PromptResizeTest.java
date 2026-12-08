package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A zsh prompt (powerlevel10k, two lines, the first filled to the width with a right part) redrawn
 * at each resize, recorded from a pty (see {@code src/test/resources/vt/p10k-*.bin}): the bytes zsh
 * wrote after each SIGWINCH, the shell marking its prompt with OSC 133. The shell moves up by the
 * rows it drew and erases from there, so the terminal must leave it that many blank rows.
 */
class PromptResizeTest {

  private static final String FIRST = " ~/Workspace/secretary  on main !1 ?1";

  /** The screen after each recorded step, resized to its size before its bytes. */
  private static List<Screen> play(String name, int[][] sizes) {
    var out = new ArrayList<Screen>();
    var t = Terminal.of(sizes[0][0], sizes[0][1]);
    for (int i = 0; i < sizes.length; i++) {
      t = t.resize(sizes[i][0], sizes[i][1]).feed(Vt.resource(name + "-" + i + ".bin"));
      out.add(t.screen());
    }
    return out;
  }

  private static List<String> rows(Screen s) {
    var out = new ArrayList<String>();
    for (int r = 0; r < s.rows(); r++) {
      out.add(s.line(r).text());
    }
    while (!out.isEmpty() && out.getLast().isEmpty()) {
      out.removeLast();
    }
    return out;
  }

  @Test
  void aPromptRedrawnAtEachResizeLeavesNoCopyOfItself() {
    int[][] sizes = {{100, 12}, {70, 12}, {100, 12}, {60, 12}, {90, 12}, {40, 12}, {100, 12}};
    var screens = play("p10k", sizes);
    for (int i = 0; i < screens.size(); i++) {
      var s = screens.get(i);
      var rows = rows(s);
      assertThat(rows).as("step %d at %d columns", i, s.cols()).hasSize(2);
      assertThat(rows.get(0)).startsWith(FIRST);
      assertThat(rows.get(1)).isEqualTo(">");
      assertThat(s.line(0).wrapped()).isFalse();
      assertThat(s.cursor().row()).isEqualTo(1);
    }
    assertThat(rows(screens.getLast()).get(0)).contains("-".repeat(48) + " at 08:21:01");
  }

  @Test
  void theRowsOfAPromptAreBlankedAndKeepTheirCount() {
    var t = Vt.feed(10, 5, "out\r\n\\e]133;A\u0007abcdefghij\r\n> ").resize(6, 5).screen();
    assertThat(t.line(0).text()).isEqualTo("out");
    assertThat(t.line(1).text()).isEmpty();
    assertThat(t.line(2).text()).isEmpty();
    assertThat(t.cursor().row()).isEqualTo(2);
  }

  @Test
  void aCommandsOutputIsWrappedAgainNotBlanked() {
    var t =
        Vt.feed(10, 5, "\\e]133;A\u0007> \\e]133;B\u0007ls\r\n\\e]133;C\u0007abcdefghij\r\n")
            .resize(6, 5)
            .screen();
    assertThat(t.text()).isEqualTo("> ls\nabcdefghij");
  }

  @Test
  void aPromptThatAsksNotToBeRedrawnIsWrappedAgain() {
    var t = Vt.feed(10, 5, "\\e]133;A;redraw=0\u0007abcdefghij\r\n> ").resize(6, 5).screen();
    assertThat(t.text()).isEqualTo("abcdefghij\n>");
  }

  @Test
  void aPromptRedrawnOnlyOnItsLastRowKeepsTheRowsAbove() {
    var t = Vt.feed(10, 5, "\\e]133;A;redraw=last\u0007abcdefghij\r\n> ").resize(6, 5).screen();
    assertThat(t.text()).isEqualTo("abcdefghij");
    assertThat(t.cursor().row()).isEqualTo(2);
  }

  @Test
  void clearingTheScreenAtAPromptMovesItsStartToTheCursor() {
    var t =
        Vt.feed(10, 5, "a\r\nb\r\n\\e]133;A\u0007top\r\n> \\e[H\\e[2Jtop\r\n> ")
            .resize(6, 5)
            .screen();
    assertThat(t.text()).isEmpty();
    assertThat(t.cursor().row()).isEqualTo(1);
  }

  @Test
  void aCommandsOutputStaysAndOnlyThePromptIsRedrawn() {
    int[][] sizes = {{100, 12}, {100, 12}, {70, 12}, {100, 10}, {50, 10}, {50, 10}, {100, 12}};
    var screens = play("p10k-cmd", sizes);
    var last = screens.getLast();
    var all = new ArrayList<String>();
    for (int i = 0; i < last.scrollbackSize(); i++) {
      all.add(last.scrollbackLine(i).text());
    }
    all.addAll(rows(last));
    assertThat(all.subList(0, 18))
        .containsExactly(
            "> seq 1 15",
            "1",
            "2",
            "3",
            "4",
            "5",
            "6",
            "7",
            "8",
            "9",
            "10",
            "11",
            "12",
            "13",
            "14",
            "15",
            "> echo hi",
            "hi");
    assertThat(all).hasSize(21);
    assertThat(all.get(18)).isEmpty();
    assertThat(all.get(19)).startsWith(FIRST).contains("-".repeat(48) + " at 08:26:57");
    assertThat(all.get(20)).isEqualTo(">");
  }
}
