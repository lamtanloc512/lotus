package lotus.studio.ui.merges;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.git.Conflicts;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * What merge conflicts add to the editor: a file with conflicts shows each region tinted with its
 * buttons, ours and theirs apart; a read-only file shows the tints without buttons; a file without
 * conflicts shows nothing.
 */
class MergeMarksTest {

  static final String TEXT =
      """
      class Shop {
      <<<<<<< HEAD
        int total = 1;
      =======
        int total = 2;
      >>>>>>> feature
        void pay() {}
      <<<<<<< HEAD
        String name = "cart";
      ||||||| base
        String name = "basket";
      =======
        String name = "bag";
        int size = 3;
      >>>>>>> feature
      }
      """;

  private static final Path ROOT = Path.of("/p");
  private static final Theme THEME = Theme.light();

  private static Tab.Doc doc(Path file, String text) {
    return Tab.Doc.read(file, Rope.of(text), "\n", "UTF-8");
  }

  private static Studio showing(Tab.Doc d) {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC)
        .folder(FolderRules.opened(ROOT))
        .editors(new Editors(List.of(d), Optional.of(d.file()), Optional.empty()));
  }

  private static Node.Editor<Message> decorated(Tab.Doc d) {
    var editor =
        Kit.<Message>of(THEME).ui().editor(d.text(), c -> (Message) new MergesMessage.Go(true));
    return MergeMarks.decorate(editor, showing(d), d, THEME);
  }

  @Example
  void aFileWithConflictsShowsThemTintedWithTheirButtons() {
    var file = ROOT.resolve("Shop.java");
    var inline = decorated(doc(file, TEXT)).assist().inline();
    assertThat(inline.blocks()).extracting(InlineBlock::line).containsExactly(1, 7);
    for (var block : inline.blocks()) {
      assertThat(block.lines()).isEmpty();
      assertThat(block.actions())
          .extracting(InlineBlock.Action::label)
          .containsExactly("Accept Current", "Accept Incoming", "Accept Both", "Compare");
    }
    assertThat(inline.blocks().getLast().actions())
        .extracting(InlineBlock.Action::message)
        .containsExactly(
            new MergesMessage.Accept(file, 7, Conflicts.Choice.OURS),
            new MergesMessage.Accept(file, 7, Conflicts.Choice.THEIRS),
            new MergesMessage.Accept(file, 7, Conflicts.Choice.BOTH),
            new MergesMessage.Compare(file, 7));
    var tints = inline.lineTints();
    assertThat(tints).isNotEmpty();
    assertThat(tints.getFirst())
        .isEqualTo(new LineTint(1, 2, THEME.success().withAlpha(MergeMarks.MARKER)));
    assertThat(tints)
        .contains(new LineTint(2, 3, THEME.success().withAlpha(MergeMarks.VEIL)))
        .contains(new LineTint(4, 5, THEME.info().withAlpha(MergeMarks.VEIL)))
        .contains(new LineTint(5, 6, THEME.info().withAlpha(MergeMarks.MARKER)));
    assertThat(THEME.success()).isNotEqualTo(THEME.info());
  }

  @Example
  void aReadOnlyFileShowsTheTintsWithoutButtons() {
    var kept = Path.of("/home/me/.lotus-studio/sources/jdt/shop.jar/ab12/Shop.java");
    var inline = decorated(doc(kept, TEXT)).assist().inline();
    assertThat(inline.blocks()).isEmpty();
    assertThat(inline.lineTints()).isNotEmpty();
  }

  @Example
  void aFileWithoutConflictsShowsNothing() {
    var inline = decorated(doc(ROOT.resolve("Plain.java"), "class Plain {}\n")).assist().inline();
    assertThat(inline.blocks()).isEmpty();
    assertThat(inline.lineTints()).isEmpty();
  }
}
