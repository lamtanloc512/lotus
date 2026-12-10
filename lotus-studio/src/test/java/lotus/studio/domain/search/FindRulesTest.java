package lotus.studio.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The find bar's rules over a file shown in the editor; the editor is played by selecting each
 * range the rules reveal, as the real one reports its caret after selecting.
 */
class FindRulesTest {

  private static final Path FILE = Path.of("/p/notes.txt");

  static Studio with(String text) {
    var e = EditorRules.opened(Editors.NONE, FILE, new Contents.Text(Rope.of(text), "\n", "UTF-8"));
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).editors(e);
  }

  /** {@code s} after the editor selected what the rules revealed, as the editor reports it. */
  static Studio selected(Studio s) {
    return s.find()
        .reveal()
        .map(r -> {
          var at = new Position(1, 1, r.range().end(), r.range().end() - r.range().start());
          return s.editors(EditorRules.caret(s.editors(), r.file(), at));
        })
        .orElse(s);
  }

  private static TextRange revealed(Studio s) {
    return s.find().reveal().orElseThrow().range();
  }

  private static List<TextRange> all(Studio s) {
    var r =
        Search.all(FindRules.doc(s).orElseThrow().text(), s.find().bar().find(), FindRules.COUNTED);
    return ((Result.Ok<List<TextRange>>) r).value();
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \n").ofMinLength(1).ofMaxLength(40);
  }

  /** Law: next from a match selects the following match, the first after the last. */
  @Property
  void nextWalksTheMatchesInOrderAndWraps(@ForAll("texts") String body) {
    var s = selected(FindRules.typed(FindRules.show(with(body + " ab"), false), "ab"));
    var matches = all(s);
    assertThat(matches).isNotEmpty();
    int at = matches.indexOf(revealed(s));
    for (int i = 1; i <= matches.size(); i++) {
      s = selected(FindRules.next(s));
      assertThat(revealed(s)).isEqualTo(matches.get((at + i) % matches.size()));
    }
  }

  /** Law: previous after next selects the match selected before. */
  @Property
  void previousUndoesNext(@ForAll("texts") String body) {
    var s = selected(FindRules.typed(FindRules.show(with(body + " ab"), false), "ab"));
    var before = revealed(s);
    s = selected(FindRules.previous(selected(FindRules.next(s))));
    assertThat(revealed(s)).isEqualTo(before);
  }

  /** Law: replace all by a text holding no match leaves none, and says how many it replaced. */
  @Property
  void replaceAllLeavesNoMatch(@ForAll("texts") String body) {
    var s = FindRules.typed(FindRules.show(with(body), true), "ab");
    int count = all(s).size();
    s = FindRules.replaceAll(FindRules.replaceTyped(s, "c"));
    assertThat(all(s)).isEmpty();
    assertThat(s.notice()).isEqualTo("Replaced " + count + (count == 1 ? " match" : " matches"));
    assertThat(FindRules.doc(s).orElseThrow().dirty()).isEqualTo(count > 0);
  }

  /** Law: closing keeps the find text and its options for the next opening. */
  @Property
  void closingKeepsTheFind(@ForAll("texts") String body) {
    var s =
        FindRules.toggle(
            FindRules.typed(FindRules.show(with(body), false), "ab"), Search.Option.MATCH_CASE);
    var find = s.find().bar().find();
    s = FindRules.show(FindRules.close(s), false);
    assertThat(s.find().bar().open()).isTrue();
    assertThat(s.find().bar().find()).isEqualTo(find);
  }

  /** Law: closing forgets the match the bar asked editors to select, and never reuses its token. */
  @Property
  void closingForgetsTheReveal(@ForAll("texts") String body) {
    var s = FindRules.typed(FindRules.show(with(body), false), "ab");
    int tokens = s.find().tokens();
    var closed = FindRules.close(s);
    assertThat(closed.find().reveal()).isEmpty();
    assertThat(closed.find().tokens()).isEqualTo(tokens);
  }

  /**
   * Law: searching in a selection finds only matches inside it, and switching it twice searches the
   * whole file again.
   */
  @Property
  void inSelectionFindsOnlyInsideAndTwiceIsTheWholeFile(
      @ForAll("texts") String body, @ForAll int a, @ForAll int b) {
    var shown = FindRules.show(with(body), false);
    var bar = shown.find().bar();
    var s = shown.find(shown.find().bar(bar.find(bar.find().text("a"))));
    int from = Math.floorMod(a, body.length());
    int to = from + 1 + Math.floorMod(b, body.length() - from);
    s = s.editors(EditorRules.caret(s.editors(), FILE, new Position(1, 1, to, to - from, from)));
    var on = FindRules.inSelection(s);
    var span = new TextRange(from, to);
    assertThat(on.find().bar().find().options().within()).contains(span);
    assertThat(all(on)).allMatch(r -> r.start() >= from && r.end() <= to);
    var off = FindRules.inSelection(selected(on));
    assertThat(off.find().bar().find().options().within()).isEmpty();
    assertThat(all(off)).isEqualTo(all(s));
  }

  @Example
  void inSelectionWithNothingSelectedSaysSo() {
    var s = FindRules.inSelection(FindRules.typed(with("abc"), "a"));
    assertThat(s.find().bar().open()).isTrue();
    assertThat(s.find().bar().find().options().within()).isEmpty();
    assertThat(s.notice()).isEqualTo("Select some text first to search in it");
  }

  @Example
  void aSelectionOnOneLineSeedsTheFind() {
    var s = with("hello world\nhello again");
    var sel = new Position(1, 12, 11, 5, 6);
    s = s.editors(EditorRules.caret(s.editors(), FILE, sel));
    s = FindRules.show(s, false);
    assertThat(s.find().bar().find().text()).isEqualTo("world");
    assertThat(revealed(s)).isEqualTo(new TextRange(6, 11));
  }

  @Example
  void replaceOneReplacesTheSelectedMatchAndSelectsTheNext() {
    var s = selected(FindRules.typed(FindRules.show(with("ab ab ab"), true), "ab"));
    s = FindRules.replaceTyped(s, "xyz");
    s = selected(FindRules.replaceOne(s));
    assertThat(FindRules.doc(s).orElseThrow().text().toString()).isEqualTo("xyz ab ab");
    assertThat(revealed(s)).isEqualTo(new TextRange(4, 6));
  }

  @Example
  void noMatchSaysSo() {
    var s = FindRules.next(FindRules.typed(FindRules.show(with("abc"), false), "zz"));
    assertThat(s.notice()).isEqualTo("No match");
    assertThat(s.find().reveal()).isEmpty();
  }
}
