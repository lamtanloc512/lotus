package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Open files following the disk ({@link EditorRules#reread}, {@link EditorRules#resolve}): a tab
 * without edits always takes the disk's text; a tab with edits never loses them without the user's
 * answer; a disk holding what the tab saved changes nothing.
 */
class DiskRulesTest {

  private static final Path FILE = Path.of("/p/a.txt");

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of("", "a", "b", "ab\n", "line one\nline two\n", "x\ny");
  }

  /** What the disk may hold after a change: some text, or nothing (gone). */
  @Provide
  Arbitrary<Optional<Contents>> disks() {
    return texts()
        .<Optional<Contents>>map(t -> Optional.of(text(t)))
        .injectNull(0.2)
        .map(o -> o == null ? Optional.<Contents>empty() : o);
  }

  /** A run of changes on the disk, one after another. */
  @Provide
  Arbitrary<List<Optional<Contents>>> changes() {
    return disks().list().ofMaxSize(5);
  }

  private static Contents text(String s) {
    return new Contents.Text(Rope.of(s), "\n", "UTF-8");
  }

  private static Tab.Doc doc(String saved) {
    return Tab.Doc.read(FILE, Rope.of(saved), "\n", "UTF-8");
  }

  /** Law: a tab without edits takes whatever text the disk holds, and has no edits after. */
  @Property
  void anUneditedTabTakesTheDisksText(@ForAll("texts") String saved, @ForAll("texts") String disk) {
    var after = EditorRules.reread(doc(saved), Optional.of(text(disk)));
    assertThat(after.text()).isEqualTo(Rope.of(disk));
    assertThat(after.dirty()).isFalse();
    assertThat(after.onDisk()).isEqualTo(OnDisk.SAME);
  }

  /**
   * Law: whatever the disk does, however many times, a tab with edits keeps them until the user
   * answers; Keep Mine keeps them too; only Reload takes the disk's text. (A disk holding the edits
   * themselves saves them: {@link #aDiskHoldingTheTabsTextLeavesNothingToAsk}.)
   */
  @Property
  void anEditedTabNeverLosesItsEditsWithoutTheUsersAnswer(
      @ForAll("texts") String saved,
      @ForAll("texts") String edited,
      @ForAll("changes") List<Optional<Contents>> changes) {
    Assume.that(!edited.equals(saved));
    var d = doc(saved).text(Rope.of(edited));
    for (var now : changes) {
      if (now.equals(Optional.of(text(edited)))) {
        continue;
      }
      d = EditorRules.reread(d, now);
      assertThat(d.text()).isEqualTo(Rope.of(edited));
    }
    var e = new Editors(List.of(d), Optional.of(FILE), Optional.empty());
    var kept = (Tab.Doc) EditorRules.resolve(e, FILE, EditorMessage.DiskChoice.KEEP).tabs().get(0);
    assertThat(kept.text()).isEqualTo(Rope.of(edited));
    var reloaded =
        (Tab.Doc) EditorRules.resolve(e, FILE, EditorMessage.DiskChoice.RELOAD).tabs().get(0);
    if (d.onDisk() instanceof OnDisk.Changed(var disk, var _)) {
      assertThat(reloaded.text()).isEqualTo(disk);
      assertThat(reloaded.dirty()).isFalse();
      assertThat(kept.saved()).isEqualTo(disk);
    } else {
      assertThat(reloaded).isEqualTo(d);
    }
  }

  /** Law: a disk holding the text the tab last read or wrote (its own save) changes nothing. */
  @Property
  void theTabsOwnSaveChangesNothing(@ForAll("texts") String saved, @ForAll("texts") String edited) {
    var d = doc(saved).text(Rope.of(edited));
    assertThat(EditorRules.reread(d, Optional.of(text(saved)))).isSameAs(d);
  }

  /** Law: a disk holding what the tab shows leaves it with nothing to save and nothing to ask. */
  @Property
  void aDiskHoldingTheTabsTextLeavesNothingToAsk(
      @ForAll("texts") String saved, @ForAll("texts") String edited) {
    var d = EditorRules.reread(doc(saved).text(Rope.of(edited)), Optional.of(text(edited)));
    assertThat(d.dirty()).isFalse();
    assertThat(d.onDisk()).isEqualTo(OnDisk.SAME);
  }

  @Example
  void aGoneFileKeepsItsTextAndComingBackAsSavedClearsIt() {
    var d = EditorRules.reread(doc("a").text(Rope.of("ab")), Optional.empty());
    assertThat(d.onDisk()).isInstanceOf(OnDisk.Gone.class);
    assertThat(d.text()).isEqualTo(Rope.of("ab"));
    assertThat(EditorRules.reread(d, Optional.of(text("a"))).onDisk()).isEqualTo(OnDisk.SAME);
  }

  @Example
  void anEditedTabAsksWhenTheDiskHoldsSomethingElse() {
    var d = EditorRules.reread(doc("a").text(Rope.of("ab")), Optional.of(text("z")));
    assertThat(d.onDisk()).isEqualTo(new OnDisk.Changed(Rope.of("z"), "\n"));
  }

  @Example
  void aFileThatNoLongerReadsAsTextLeavesTheTab() {
    var d = doc("a");
    assertThat(EditorRules.reread(d, Optional.of(new Contents.Unreadable("binary")))).isSameAs(d);
  }

  @Example
  void savingClearsWhatTheDiskSaid() {
    var d = EditorRules.reread(doc("a").text(Rope.of("ab")), Optional.of(text("z")));
    var e = new Editors(List.of(d), Optional.of(FILE), Optional.empty());
    var saved = (Tab.Doc) EditorRules.saved(e, FILE, Rope.of("ab")).tabs().get(0);
    assertThat(saved.onDisk()).isEqualTo(OnDisk.SAME);
    assertThat(saved.dirty()).isFalse();
  }
}
