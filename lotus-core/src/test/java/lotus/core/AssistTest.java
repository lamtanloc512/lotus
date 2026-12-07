package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Anchor;
import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Squiggle;
import lotus.api.TextRange;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What a code editor offers a language's tools: squiggles, the caret's place, hovers, captured
 * keys.
 */
class AssistTest {

  private static final Ui<Object> UI = Ui.of();

  /** The editor under test logs every message it gets; its text follows its edits. */
  private static Headless<List<Object>, Object> editor(String text, boolean capture) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) -> {
              var ed =
                  UI.editor(text, t -> "edit:" + t)
                      .lineNumbers(false)
                      .autofocus(true)
                      .onCaretAt(a -> a)
                      .onHover((i, a) -> "hover:" + i)
                      .onHoverMove((i, a) -> "move:" + i)
                      .squiggles(List.of(new Squiggle(new TextRange(4, 9), Color.rgb(255, 0, 0))));
              if (capture) {
                ed = ed.captures(Map.of("down", "next", "escape", "close"));
              }
              return UI.column(ed.grow(1), UI.row().height(40))
                  .grow(1); // a footer under the editor
            },
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(400, 200), Trees.TEXT, Platform.MAC).settle();
  }

  @Example
  void squigglesAreDrawnUnderTheirRange() {
    var app = editor("one two three", false);
    var view = app.overlay().editors().values().iterator().next();
    assertThat(view.squiggles()).hasSize(1);
    var wave = view.squiggles().getFirst();
    assertThat(wave.color()).isEqualTo(Color.rgb(255, 0, 0));
    assertThat(wave.span().width()).isPositive();
    assertThat(wave.span().x()).isGreaterThan(view.left());
  }

  @Example
  void theCaretsPlaceIsSentAsItMoves() {
    var app = editor("one\ntwo", false);
    app.key("down").frame();
    var anchors =
        app.state().stream().filter(m -> m instanceof Anchor).map(m -> (Anchor) m).toList();
    assertThat(anchors).isNotEmpty();
    var last = anchors.getLast();
    assertThat(last.spanY()).isPositive(); // one line high, so a list opens under the line
    assertThat(last.y()).isEqualTo(last.spanY()); // on the second line
    assertThat(last.width()).isEqualTo(400);
  }

  /**
   * The focused editor's caret is told again, once, when the layout moves the editor (a panel
   * beside it opens), though the caret itself did not move; a frame that moves nothing tells
   * nothing.
   */
  @Property(tries = 30)
  void aCaretTheLayoutMovesIsToldAgainOnce(
      @ForAll @IntRange(min = 0, max = 200) int from,
      @ForAll @IntRange(min = 0, max = 200) int to) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) -> {
              int side =
                  log.stream()
                      .filter(m -> m instanceof Integer)
                      .map(m -> (Integer) m)
                      .reduce(from, (a, b) -> b);
              var ed =
                  UI.editor("one two", t -> "edit:" + t)
                      .lineNumbers(false)
                      .autofocus(true)
                      .onCaretAt(a -> a);
              return UI.row(UI.row().width(side).key("side"), ed.grow(1).key("editor")).grow(1);
            },
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    var app = Headless.start(program, Size.of(600, 200), Trees.TEXT, Platform.MAC).settle();
    var first = anchors(app);
    assertThat(first).isNotEmpty();
    float x = first.getLast().x();
    app.send(to).settle().frame().settle();
    var after = anchors(app);
    assertThat(after.getLast().x())
        .isCloseTo(x + (to - from), org.assertj.core.data.Offset.offset(0.01f));
    assertThat(after).hasSize(first.size() + (to == from ? 0 : 1));
    app.frame().settle();
    assertThat(anchors(app)).hasSameSizeAs(after);
  }

  private static List<Anchor> anchors(Headless<List<Object>, Object> app) {
    return app.state().stream().filter(m -> m instanceof Anchor).map(m -> (Anchor) m).toList();
  }

  /**
   * Resting the pointer half a second over text reports a hover once; moving starts the wait again.
   */
  @Property(tries = 50)
  void aRestingPointerHoversOnce(@ForAll @IntRange(min = 0, max = 12) int column) {
    var app = editor("one two three", false);
    float x = app.overlay().editors().values().iterator().next().left() + column * 8 + 2;
    app.hover(x, 8).advance(Duration.ofMillis(200)).frame();
    assertThat(hovers(app)).isEmpty();
    app.advance(Duration.ofMillis(400)).frame();
    assertThat(hovers(app)).hasSize(1);
    app.advance(Duration.ofSeconds(2)).frame();
    assertThat(hovers(app)).hasSize(1); // once per rest
    app.hover(x, 9).frame(); // still the same character: nothing new to say
    assertThat(hovers(app)).hasSize(1);
    app.hover(x, 190).frame(); // off the editor: the hover ends
    assertThat(hovers(app)).hasSize(2).last().isEqualTo("hover:-1");
    app.hover(x, 8).advance(Duration.ofSeconds(1)).frame();
    assertThat(hovers(app)).hasSize(3); // resting again reports again
  }

  /**
   * While a hover is open, moving to another character reports it as a move; leaving the text ends
   * it, once.
   */
  @Example
  void anOpenHoverFollowsThePointerAlongTheTextAndEndsWhenItLeaves() {
    var app = editor("one two three", false);
    float left = app.overlay().editors().values().iterator().next().left();
    app.hover(left + 2, 8).frame();
    assertThat(moves(app)).isEmpty(); // no hover open yet: moves are not reported
    app.advance(Duration.ofMillis(600)).frame();
    assertThat(hovers(app)).containsExactly("hover:0");
    app.hover(left + 3, 8).frame();
    assertThat(moves(app)).isEmpty(); // the same character
    app.hover(left + 9, 8).frame();
    assertThat(moves(app)).containsExactly("move:1");
    app.hover(left + 30, 8).frame();
    assertThat(moves(app)).containsExactly("move:1", "move:4");
    app.hover(left + 30, 190).frame();
    assertThat(hovers(app)).containsExactly("hover:0", "hover:-1");
    app.hover(left + 31, 190).frame();
    app.hover(left + 32, 8).frame();
    assertThat(hovers(app)).hasSize(2); // already ended: not said twice
    assertThat(moves(app)).hasSize(2);
  }

  @Example
  void aPressEndsAnOpenHoverAtOnce() {
    var app = editor("one two three", false);
    float left = app.overlay().editors().values().iterator().next().left();
    app.hover(left + 2, 8).advance(Duration.ofMillis(600)).frame();
    app.click(left + 30, 8).frame();
    assertThat(hovers(app)).containsExactly("hover:0", "hover:-2");
  }

  @Example
  void scrollingTheEditorUnderAnOpenHoverEndsIt() {
    var text = new StringBuilder();
    for (int i = 0; i < 100; i++) {
      text.append("line ").append(i).append('\n');
    }
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) ->
                UI.column(
                        UI.editor(text.toString(), t -> t)
                            .lineNumbers(false)
                            .onHover((i, a) -> "hover:" + i)
                            .grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    var app = Headless.start(program, Size.of(400, 200), Trees.TEXT, Platform.MAC).settle();
    app.hover(20, 8).advance(Duration.ofMillis(600)).frame();
    assertThat(hovers(app)).containsExactly("hover:2");
    app.scroll(20, 8, 40).frame();
    assertThat(hovers(app)).containsExactly("hover:2", "hover:-2");
    app.advance(Duration.ofSeconds(2)).frame();
    assertThat(hovers(app)).hasSize(2); // quiet until the pointer moves
    app.scroll(20, 8, 40).frame();
    assertThat(hovers(app)).hasSize(2);
  }

  private static List<Object> moves(Headless<List<Object>, Object> app) {
    return app.state().stream()
        .filter(m -> m instanceof String s && s.startsWith("move:"))
        .toList();
  }

  private static List<Object> hovers(Headless<List<Object>, Object> app) {
    return app.state().stream()
        .filter(m -> m instanceof String s && s.startsWith("hover:"))
        .toList();
  }

  @Example
  void capturedKeysGoToTheProgram() {
    var app = editor("one\ntwo", true);
    app.key("down").key("escape").frame();
    assertThat(app.state()).contains("next", "close");
    assertThat(app.overlay().editors().values().iterator().next().caret()).isPresent();
    var plain = editor("one\ntwo", false);
    plain.key("down").frame();
    assertThat(plain.state()).doesNotContain("next");
  }

  /**
   * The minimap draws each run of characters, marks what shows, and a click there scrolls the
   * editor.
   */
  @Example
  void theMinimapShowsTheFileAndAClickScrolls() {
    var text = new StringBuilder();
    for (int i = 0; i < 400; i++) {
      text.append("line ").append(i).append(" of text\n");
    }
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) ->
                UI.column(UI.editor(text.toString(), t -> t).minimap(true).grow(1)).grow(1),
            (log, msg) -> Next.of(log));
    var app = Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
    var view = app.overlay().editors().values().iterator().next();
    var mini = view.minimap().orElseThrow();
    assertThat(mini.area().x()).isEqualTo(600 - 96f);
    assertThat(mini.blocks()).isNotEmpty();
    assertThat(mini.viewport().y()).isEqualTo(0f);
    app.click(mini.area().x() + 20, 290).frame();
    var after = app.overlay().editors().values().iterator().next();
    assertThat(after.rows().getFirst().number()).isGreaterThan(50); // scrolled far down
    assertThat(after.minimap().orElseThrow().viewport().y()).isGreaterThan(0f);
  }
}
