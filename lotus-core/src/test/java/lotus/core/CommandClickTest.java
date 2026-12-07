package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Command-click in an editor: the platform's command key held alone, a click on a character reports
 * its index, the character under the pointer is reported as a link, and an editor that did not ask
 * is unchanged.
 */
class CommandClickTest {

  private static final Ui<Object> UI = Ui.of();
  private static final float CHAR = 7f;
  private static final java.time.Duration SLOW =
      java.time.Duration.ofSeconds(1); // so clicks are not a double click

  /**
   * What the program remembers: every message, and the link it shows (the last index it was told,
   * as one character).
   */
  private static Headless<List<Object>, Object> editor(
      String text, Platform platform, boolean asked) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) -> {
              var ed = UI.editor(text, t -> "edit:" + t).lineNumbers(false).autofocus(true);
              if (asked) {
                ed =
                    ed.onCommandClick((i, a) -> "click:" + i)
                        .onCommandOver((i, a) -> "over:" + i)
                        .link(shown(log), Style.empty());
              }
              return UI.column(ed.grow(1), UI.row().height(40)).onContextMenu(a -> "menu").grow(1);
            },
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(400, 200), Trees.TEXT, platform).settle();
  }

  private static Optional<TextRange> shown(List<Object> log) {
    for (int i = log.size() - 1; i >= 0; i--) {
      if (log.get(i) instanceof String s && s.startsWith("over:")) {
        int at = Integer.parseInt(s.substring(5));
        return at < 0 ? Optional.empty() : Optional.of(new TextRange(at, at + 1));
      }
    }
    return Optional.empty();
  }

  private static float left(Headless<?, ?> app) {
    return app.overlay().editors().values().iterator().next().left();
  }

  private static List<String> said(Headless<List<Object>, Object> app, String prefix) {
    return app.state().stream()
        .filter(m -> m instanceof String s && s.startsWith(prefix))
        .map(Object::toString)
        .toList();
  }

  private static Interaction.Area area(Headless<?, ?> app) {
    return app.interaction().areas().values().iterator().next();
  }

  /** The x of the middle of character {@code column} of a line. */
  private static float at(Headless<?, ?> app, int column) {
    return left(app) + column * CHAR + CHAR / 2;
  }

  @Example
  void aCommandClickReportsTheCharacterAndPlacesTheCaretWithoutSelecting() {
    var app = editor("one two three", Platform.MAC, true);
    app.holdCommand().click(at(app, 5) + 2, 8).frame(); // the right half of the "w"
    assertThat(said(app, "click:")).containsExactly("click:5");
    assertThat(area(app).edit().caret())
        .as("the caret goes where a plain click puts it")
        .isEqualTo(6);
    assertThat(area(app).edit().hasSelection()).isFalse();
    assertThat(app.state()).doesNotContain("edit:one two three");
  }

  @Example
  void theMessageComesAfterTheCaretMovedAndCarriesTheLinesPlace() {
    var log = new ArrayList<String>();
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (state, ui) ->
                UI.column(
                        UI.editor("a\nbcd", t -> "edit")
                            .lineNumbers(false)
                            .autofocus(true)
                            .onCaret(p -> "caret:" + p.line() + ":" + p.column())
                            .onCommandClick((i, a) ->
                                "click:"
                                    + i
                                    + (a.spanY() > 0 && a.y() == a.spanY()
                                        ? "@second"
                                        : "@elsewhere"))
                            .grow(1))
                    .grow(1),
            (state, msg) -> {
              log.add(msg.toString());
              return Next.of(state);
            });
    var app = Headless.start(program, Size.of(400, 200), Trees.TEXT, Platform.MAC).settle();
    float x = left(app) + 1 * CHAR + 2;
    app.holdCommand().click(x, 28).frame(); // on the second line
    assertThat(log.indexOf("caret:2:2")).isLessThan(log.indexOf("click:3@second"));
  }

  @Example
  void withoutTheKeyAClickIsAPlainClick() {
    var app = editor("one two three", Platform.MAC, true);
    app.click(at(app, 5), 8).frame();
    assertThat(said(app, "click:")).isEmpty();
    assertThat(area(app).edit().caret()).isEqualTo(5);
  }

  @Example
  void aDragWithTheKeyHeldStillSelects() {
    var app = editor("one two three", Platform.MAC, true);
    app.holdCommand().feedDrag(at(app, 1), 8, at(app, 6), 8).frame();
    assertThat(said(app, "click:")).isEmpty();
    assertThat(area(app).edit().hasSelection()).isTrue();
    assertThat(area(app).edit().selectionStart()).isEqualTo(1);
    assertThat(area(app).edit().selectionEnd()).isEqualTo(6);
  }

  @Example
  void doubleAndTripleClicksWithTheKeyHeldSelectAsWithout() {
    var app = editor("one two three\nnext", Platform.MAC, true);
    app.holdCommand().doubleClick(at(app, 5), 8).frame();
    assertThat(said(app, "click:"))
        .as("the first click of the pair is a click, the second is not")
        .hasSize(1);
    assertThat(area(app).edit().selectionStart()).isEqualTo(4);
    assertThat(area(app).edit().selectionEnd()).isEqualTo(7);
    app.click(at(app, 5), 8).frame();
    assertThat(said(app, "click:")).hasSize(1);
    assertThat(area(app).edit().selectionEnd()).isEqualTo(14); // the whole line
  }

  @Example
  void controlClickOnAMacIsTheContextMenuNotANavigation() {
    var app = editor("one two three", Platform.MAC, true);
    app.hold(Modifier.CONTROL)
        .rightClick(at(app, 5), 8)
        .frame(); // what the host turns Control-click into
    assertThat(app.state()).contains("menu");
    assertThat(said(app, "click:")).isEmpty();
    app.click(at(app, 5), 8).frame();
    assertThat(said(app, "click:")).as("Control alone is not the command key on a Mac").isEmpty();
    assertThat(area(app).edit().caret()).isEqualTo(5);
  }

  @Example
  void commandClickOnAMacNeedsCommandAloneAndOnOtherSystemsControlAlone() {
    var mac = editor("one two three", Platform.MAC, true);
    mac.hold(Modifier.META, Modifier.SHIFT).advance(SLOW).click(at(mac, 5), 8).frame();
    mac.hold(Modifier.META, Modifier.CONTROL).advance(SLOW).click(at(mac, 5), 8).frame();
    assertThat(said(mac, "click:")).isEmpty();
    mac.hold(Modifier.META).advance(SLOW).click(at(mac, 5), 8).frame();
    assertThat(said(mac, "click:")).containsExactly("click:5");

    for (var platform : List.of(Platform.WINDOWS, Platform.LINUX)) {
      var app = editor("one two three", platform, true);
      app.hold(Modifier.META).advance(SLOW).click(at(app, 5), 8).frame();
      app.hold(Modifier.CONTROL, Modifier.ALT).advance(SLOW).click(at(app, 5), 8).frame();
      assertThat(said(app, "click:")).as(platform.name()).isEmpty();
      app.hold(Modifier.CONTROL).advance(SLOW).click(at(app, 5), 8).frame();
      assertThat(said(app, "click:")).as(platform.name()).containsExactly("click:5");
      app.hold(Modifier.CONTROL).rightClick(at(app, 5), 8).frame();
      assertThat(app.state()).as("a right click is still the menu").contains("menu");
    }
  }

  @Example
  void onlyACharacterCanBeClicked() {
    var app = editor("one  two\n\nlast", Platform.MAC, true);
    app.holdCommand();
    app.click(left(app) + 20 * CHAR, 8).frame(); // past the end of the line
    app.click(at(app, 2), 28).frame(); // an empty line
    app.click(at(app, 2), 150).frame(); // below the last line
    app.click(left(app) - 3, 8).frame(); // left of the text
    assertThat(said(app, "click:")).isEmpty();
    assertThat(area(app).edit().caret()).as("each was a plain click").isEqualTo(0);
    app.click(at(app, 3), 8).frame(); // a space is a character: the program decides what it is
    assertThat(said(app, "click:")).containsExactly("click:3");
    app.click(at(app, 7), 8).frame(); // the last character of the line
    assertThat(said(app, "click:")).containsExactly("click:3", "click:7");
  }

  @Example
  void theMinimapAndTheGutterAreNotText() {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, ui) ->
                UI.column(
                        UI.editor("one two three", t -> "edit")
                            .lineNumbers(true)
                            .minimap(true)
                            .autofocus(true)
                            .onCommandClick((i, a) -> "click:" + i)
                            .grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    var app = Headless.start(program, Size.of(800, 200), Trees.TEXT, Platform.MAC).settle();
    app.holdCommand().click(8, 8).click(790, 8).frame();
    assertThat(said(app, "click:")).isEmpty();
    app.click(left(app) + 2, 8).frame();
    assertThat(said(app, "click:")).containsExactly("click:0");
  }

  @Example
  void theCommandKeyOverATextIsReportedAsTheCharacterChangesAndWhenItEnds() {
    var app = editor("one two three", Platform.MAC, true);
    app.hover(at(app, 5), 8).frame();
    assertThat(said(app, "over:")).as("no key: nothing").isEmpty();
    app.holdCommand().frame();
    assertThat(said(app, "over:"))
        .as("the key goes down with the pointer on the text")
        .containsExactly("over:5");
    app.hover(at(app, 5) + 1, 9).frame();
    assertThat(said(app, "over:")).as("the same character").hasSize(1);
    app.hover(at(app, 6), 8).frame();
    assertThat(said(app, "over:")).containsExactly("over:5", "over:6");
    app.release().frame();
    assertThat(said(app, "over:"))
        .as("the key comes up: off, once")
        .containsExactly("over:5", "over:6", "over:-1");
    app.hover(at(app, 7), 8).frame();
    assertThat(said(app, "over:")).hasSize(3);
    app.holdCommand().hover(at(app, 8), 190).frame(); // onto the footer
    assertThat(said(app, "over:"))
        .containsExactly("over:5", "over:6", "over:-1", "over:7", "over:-1");
    app.hover(at(app, 8), 8).frame();
    app.hover(left(app) + 30 * CHAR, 8).frame(); // past the line's end
    assertThat(said(app, "over:").getLast()).isEqualTo("over:-1");
    assertThat(said(app, "over:").stream().filter("over:-1"::equals).count()).isEqualTo(3);
  }

  @Example
  void otherModifiersAndOtherEditorsReportNothing() {
    var app = editor("one two three", Platform.MAC, true);
    app.hover(at(app, 5), 8).hold(Modifier.CONTROL).frame();
    app.hold(Modifier.META, Modifier.SHIFT).frame();
    assertThat(said(app, "over:")).isEmpty();

    var plain = editor("one two three", Platform.MAC, false);
    plain.hover(at(plain, 5), 8).holdCommand().click(at(plain, 5), 8).frame();
    assertThat(plain.state()).isEmpty();
    assertThat(area(plain).edit().caret()).isEqualTo(5);
    assertThat(plain.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
  }

  @Example
  void theLinkIsUnderlinedAndThePointerIsAHandWhileTheKeyIsHeldOverIt() {
    var app = editor("one two three", Platform.MAC, true);
    app.hover(at(app, 5), 8).frame();
    assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
    assertThat(app.overlay().editors().values().iterator().next().links()).isEmpty();
    app.holdCommand()
        .frame(); // the key reports the character, the program shows it, the next frame draws it
    var links = app.overlay().editors().values().iterator().next().links();
    assertThat(links).hasSize(1);
    assertThat(links.getFirst().x()).isEqualTo(left(app) + 5 * CHAR);
    assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
    app.hover(at(app, 6), 8).frame();
    assertThat(app.overlay().editors().values().iterator().next().links().getFirst().x())
        .as("it follows the pointer")
        .isEqualTo(left(app) + 6 * CHAR);
    assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
    app.release().frame();
    assertThat(app.overlay().editors().values().iterator().next().links()).isEmpty();
    assertThat(app.cursor()).as("the I-beam is back").isEqualTo(lotus.api.Cursor.TEXT);
  }

  @Example
  void theHandGivesWayWhenThePointerLeavesTheLink() {
    var app = editor("one two three", Platform.MAC, true);
    app.holdCommand().hover(at(app, 5), 8).frame();
    assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
    app.hover(at(app, 5), 190).frame();
    assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.ARROW);
  }

  // ---- laws ---------------------------------------------------------------------------------

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of("a", "b", " ", "\t", "\n", "(", "ệ", "😀", ".")
        .list()
        .ofMaxSize(60)
        .map(cs -> String.join("", cs));
  }

  /**
   * Whatever the text and wherever the click, a command-click reports an index inside the text or
   * nothing, and edits nothing.
   */
  @Property(tries = 300)
  void aCommandClickReportsAnIndexInsideTheTextOrNothingAndNeverEdits(
      @ForAll("texts") String text,
      @ForAll @IntRange(min = -20, max = 420) int x,
      @ForAll @IntRange(min = -20, max = 220) int y) {
    var app = editor(text, Platform.MAC, true);
    app.holdCommand().click(x, y).frame();
    for (var m : said(app, "click:")) {
      int index = Integer.parseInt(m.substring(6));
      assertThat(index).isBetween(0, Math.max(0, text.length() - 1));
      assertThat(text).isNotEmpty();
    }
    assertThat(said(app, "click:").size()).isLessThanOrEqualTo(1);
    assertThat(said(app, "edit:")).isEmpty();
    assertThat(area(app).edit().text().toString()).isEqualTo(text);
  }

  /** The same for the pointer resting over the text with the key held. */
  @Property(tries = 200)
  void aPointerOverTheTextIsReportedOnlyAsACharacter(
      @ForAll("texts") String text,
      @ForAll @IntRange(min = -20, max = 420) int x,
      @ForAll @IntRange(min = -20, max = 220) int y) {
    var app = editor(text, Platform.MAC, true);
    app.hover(x, y).holdCommand().frame();
    for (var m : said(app, "over:")) {
      int index = Integer.parseInt(m.substring(5));
      assertThat(index).isBetween(0, Math.max(0, text.length() - 1));
    }
  }
}
