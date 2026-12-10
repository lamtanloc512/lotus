package lotus.studio.application.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.Search;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * The find bar's handler: it opens only over a text file, asks for no I/O, finds as typed and
 * replaces in the tab, and each reveal asks the editor to select again.
 */
class FindHandlerTest {

  private static final Path FILE = Path.of("/p/a.txt");

  private final FindHandler handler = new FindHandler();

  private static Studio blank() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Studio withFile(String text) {
    var s = blank();
    return s.editors(
        EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of(text), "\n", "UTF-8")));
  }

  @Example
  void withNoFileShownTheBarStaysClosed() {
    var next = handler.update(blank(), new FindMessage.Show(false));
    assertThat(next.state()).isEqualTo(blank());
  }

  @Example
  void typingFindsAndReplaceAllEditsTheTabAndAsksNothing() {
    var s = handler.update(withFile("one two one"), new FindMessage.Show(true)).state();
    var typed = handler.update(s, new FindMessage.Typed("one"));
    assertThat(typed.cmd().leaves()).isEmpty();
    assertThat(typed.state().find().reveal().orElseThrow().range()).isEqualTo(new TextRange(0, 3));
    s = handler.update(typed.state(), new FindMessage.ReplaceTyped("1")).state();
    var all = handler.update(s, new FindMessage.ReplaceAll());
    assertThat(all.cmd().leaves()).isEmpty();
    assertThat(all.state().editors().tab(FILE).orElseThrow().dirty()).isTrue();
    assertThat(all.state().notice()).isEqualTo("Replaced 2 matches");
  }

  @Example
  void aSwitchOpensTheBar() {
    var s = handler.update(withFile("x"), new FindMessage.Toggle(Search.Option.REGEX)).state();
    assertThat(s.find().bar().open()).isTrue();
    assertThat(s.find().bar().find().options().regex()).isTrue();
    s = handler.update(s, new FindMessage.Close()).state();
    assertThat(s.find().bar().open()).isFalse();
  }

  @Example
  void inSelectionOpensTheBarAndAsksNothing() {
    var next = handler.update(withFile("x"), new FindMessage.InSelection());
    assertThat(next.cmd().leaves()).isEmpty();
    assertThat(next.state().find().bar().open()).isTrue();
    assertThat(next.state().notice()).isEqualTo("Select some text first to search in it");
  }

  /** Law: each reveal has a token greater than every one before, so it selects again. */
  @Property
  void eachRevealHasANewToken(@ForAll @IntRange(min = 1, max = 20) int times) {
    var s = blank();
    int last = 0;
    for (int i = 0; i < times; i++) {
      s = handler.update(s, new FindMessage.Reveal(FILE, new TextRange(0, 1))).state();
      int token = s.find().reveal().orElseThrow().token();
      assertThat(token).isGreaterThan(last);
      last = token;
    }
  }
}
