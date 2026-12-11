package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * The miniature a frame draws is the one a walk from nothing draws: the rows a frame remembers
 * change what it costs, never the picture. A new map (an edit, a fold, a resize) or another file
 * draws anew, and the rows kept stay within their bound.
 */
class MinimapCacheLawsTest {

  private static final Ui<Object> UI = Ui.of();

  private static final Style WORD = Style.empty().color(Color.hex(0x0000FF));

  /** Colours every word of four letters or more, so a miniature has colours to keep. */
  private static final Highlighter WORDS =
      (line, state) -> {
        var tokens = new ArrayList<Highlighter.Token>();
        int i = 0;
        while (i < line.length()) {
          while (i < line.length() && !Character.isLetter(line.charAt(i))) {
            i++;
          }
          int start = i;
          while (i < line.length() && Character.isLetter(line.charAt(i))) {
            i++;
          }
          if (i - start >= 4) {
            tokens.add(new Highlighter.Token(start, i, WORD));
          }
        }
        return new Highlighter.Line(tokens, state);
      };

  private static String file(int lines) {
    var text = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      text.append("value").append(i).append(" = other ").append(i).append("; // a comment\n");
    }
    return text.toString();
  }

  private static Headless<List<Object>, Object> editor(String text) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.column(UI.editor(text, (Object t) -> t).minimap(true).highlight(WORDS).grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
  }

  /** The miniature of the editor on screen, worked out as a frame works it out. */
  private static Interaction.Minimap mini(Headless<List<Object>, Object> app) {
    return Interaction.overlay(app.interaction(), app.measured(), Trees.TEXT, Platform.MAC)
        .editors()
        .values()
        .iterator()
        .next()
        .minimap()
        .orElseThrow();
  }

  @Property(tries = 12)
  void rememberedRowsDrawTheMiniatureAFreshWalkDraws(
      @ForAll @IntRange(min = 1, max = 200) int lines,
      @ForAll @IntRange(min = 0, max = 6) int steps) {
    var app = editor(file(lines));
    app.scroll(300, 150, steps * 60f);
    var remembered = mini(app);
    Editors.forgetMinis();
    var fresh = mini(app);
    assertThat(fresh).isEqualTo(remembered);
  }

  @Property(tries = 8)
  void aScrollThatMovesTheWindowDrawsWhatAFreshWalkDraws(
      @ForAll @IntRange(min = 600, max = 900) int lines) {
    var app = editor(file(lines));
    var before = mini(app);
    app.scroll(300, 150, 2000f);
    var after = mini(app);
    Editors.forgetMinis();
    assertThat(mini(app)).isEqualTo(after);
    assertThat(after.blocks()).isNotEqualTo(before.blocks());
  }

  @Property(tries = 8)
  void anotherFileIsNotDrawnFromTheOneRemembered(@ForAll @IntRange(min = 1, max = 120) int lines) {
    var first = editor(file(lines));
    mini(first);
    var second = editor(file(lines + 3));
    var cached = mini(second);
    Editors.forgetMinis();
    assertThat(mini(second)).isEqualTo(cached);
  }

  /**
   * A key typed at the end of a long file colours the miniature from the edited line down, not from
   * the top: the line states above an edit are kept for the editor, not for the miniature the edit
   * replaced.
   */
  @Property(tries = 3)
  void aKeyTypedFarDownALongFileColoursTheLinesAroundIt(
      @ForAll @IntRange(min = 3000, max = 6000) int lines) {
    int[] lexed = {0};
    Highlighter counting =
        (line, state) -> {
          lexed[0]++;
          return WORDS.line(line, state);
        };
    Program<String, String> program =
        Program.of(
            file(lines),
            Cmd.none(),
            (text, ui) ->
                Ui.<String>of()
                    .column(
                        Ui.<String>of()
                            .editor(text, t -> t)
                            .autofocus(true)
                            .minimap(true)
                            .highlight(counting)
                            .grow(1))
                    .grow(1),
            (text, msg) -> Next.of(msg));
    var app = Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
    app.key("mod-down").key("up").settle();
    Interaction.overlay(app.interaction(), app.measured(), Trees.TEXT, Platform.MAC);
    lexed[0] = 0;
    app.type("x").settle();
    var typed = Interaction.overlay(app.interaction(), app.measured(), Trees.TEXT, Platform.MAC);
    assertThat(lexed[0]).as("lines lexed for one key").isLessThan(lines / 4);
    Editors.forgetMinis();
    var fresh = Interaction.overlay(app.interaction(), app.measured(), Trees.TEXT, Platform.MAC);
    assertThat(fresh.editors().values().iterator().next().minimap())
        .isEqualTo(typed.editors().values().iterator().next().minimap());
  }

  @Property(tries = 4)
  void theMiniaturesRememberedStayWithinTheirBound(@ForAll @IntRange(min = 40, max = 60) int many) {
    for (int i = 0; i < many; i++) {
      mini(editor(file(20 + i % 5)));
    }
    assertThat(Editors.rememberedMinis()).isLessThanOrEqualTo(Editors.MINI_EDITORS);
  }
}
