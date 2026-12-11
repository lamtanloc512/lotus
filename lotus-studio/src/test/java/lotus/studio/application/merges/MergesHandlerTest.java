package lotus.studio.application.merges;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.git.Conflicts;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.merges.Merges;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * Merge conflicts in Studio: a button resolves its region as one edit and says so; Both and Current
 * resolve the diff3 region; accepting at the caret takes the region the caret is in; Next and
 * Previous Conflict go round; Compare shows the two sides; a read-only file refuses; the palette
 * offers the commands only for a file with conflicts.
 */
class MergesHandlerTest {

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
  private static final Path SHOP = ROOT.resolve("Shop.java");
  private static final Path PLAIN = ROOT.resolve("Plain.java");

  private final MergesHandler merges = new MergesHandler();

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static Optional<Message> command(Studio s, String id) {
    return StudioCommands.REGISTRY.find(Command.Id.of(id)).flatMap(c -> c.message(s));
  }

  /** {@code file} shown with {@code text}, its caret on line {@code line}, from 1. */
  private static Studio showing(Path file, String text, int line) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
    var rope = Rope.of(text);
    var d =
        Tab.Doc.read(file, rope, "\n", "UTF-8")
            .caret(new Position(line, 1, rope.lineStart(line - 1), 0));
    return s.editors(new Editors(List.of(d), Optional.of(file), Optional.empty()));
  }

  private static String text(Studio s, Path file) {
    return ((Tab.Doc) s.editors().tab(file).orElseThrow()).text().toString();
  }

  private static Lsp.Pos line(Message goTo) {
    return ((LspMessage.GoTo) goTo).place().span().start();
  }

  @Example
  void aButtonResolvesItsRegionAndSaysSo() {
    var s = showing(SHOP, TEXT, 1);
    var next = merges.update(s, new MergesMessage.Accept(SHOP, 1, Conflicts.Choice.THEIRS));
    assertThat(text(next.state(), SHOP))
        .startsWith("class Shop {\n  int total = 2;\n  void pay() {}\n<<<<<<< HEAD\n");
    assertThat(next.state().notice()).isEqualTo("Accepted the incoming change");
    var left = Merges.of((Tab.Doc) next.state().editors().tab(SHOP).orElseThrow());
    assertThat(left).hasSize(1);
    assertThat(left.getFirst().whole().from()).isEqualTo(3);
  }

  @Example
  void bothAndCurrentResolveTheDiff3Region() {
    var s = showing(SHOP, TEXT, 1);
    s = merges.update(s, new MergesMessage.Accept(SHOP, 7, Conflicts.Choice.BOTH)).state();
    assertThat(text(s, SHOP))
        .endsWith(
            "  void pay() {}\n"
                + "  String name = \"cart\";\n"
                + "  String name = \"bag\";\n"
                + "  int size = 3;\n"
                + "}\n");
    s = merges.update(s, new MergesMessage.Accept(SHOP, 1, Conflicts.Choice.OURS)).state();
    assertThat(text(s, SHOP)).startsWith("class Shop {\n  int total = 1;\n  void pay() {}\n");
    assertThat(Merges.of((Tab.Doc) s.editors().tab(SHOP).orElseThrow())).isEmpty();
    assertThat(command(s, "git.next-conflict")).isEmpty();
  }

  @Example
  void acceptAtTheCaretTakesTheRegionTheCaretIsIn() {
    var s = showing(SHOP, TEXT, 10);
    assertThat(command(s, "git.accept-incoming"))
        .contains(new MergesMessage.AcceptAtCaret(Conflicts.Choice.THEIRS));
    var after =
        merges.update(s, new MergesMessage.AcceptAtCaret(Conflicts.Choice.THEIRS)).state();
    assertThat(text(after, SHOP))
        .contains("  void pay() {}\n  String name = \"bag\";\n  int size = 3;\n}")
        .contains("<<<<<<< HEAD\n  int total = 1;");
    var outside = showing(SHOP, TEXT, 7);
    assertThat(command(outside, "git.accept-incoming")).isEmpty();
    assertThat(
            merges
                .update(outside, new MergesMessage.AcceptAtCaret(Conflicts.Choice.THEIRS))
                .state()
                .notice())
        .isEqualTo("No conflict at the caret");
  }

  @Example
  void nextAndPreviousConflictGoRound() {
    assertThat(command(showing(SHOP, TEXT, 1), "git.next-conflict"))
        .contains(new MergesMessage.Go(true));
    var first = sent(merges.update(showing(SHOP, TEXT, 1), new MergesMessage.Go(true)));
    assertThat(first).hasSize(1);
    assertThat(((LspMessage.GoTo) first.getFirst()).place().file()).isEqualTo(SHOP);
    assertThat(line(first.getFirst())).isEqualTo(new Lsp.Pos(1, 0));
    var second = sent(merges.update(showing(SHOP, TEXT, 2), new MergesMessage.Go(true)));
    assertThat(line(second.getFirst())).isEqualTo(new Lsp.Pos(7, 0));
    var round = sent(merges.update(showing(SHOP, TEXT, 8), new MergesMessage.Go(true)));
    assertThat(line(round.getFirst())).isEqualTo(new Lsp.Pos(1, 0));
    var back = sent(merges.update(showing(SHOP, TEXT, 2), new MergesMessage.Go(false)));
    assertThat(line(back.getFirst())).isEqualTo(new Lsp.Pos(7, 0));
  }

  @Example
  void compareShowsTheCurrentChangeAgainstTheIncomingOne() {
    var s = showing(SHOP, TEXT, 1);
    var shown = merges.update(s, new MergesMessage.Compare(SHOP, 7)).state();
    var view = shown.git().conflict().orElseThrow();
    assertThat(view.change().path()).isEqualTo("Shop.java");
    assertThat(view.change().before()).isEqualTo("  String name = \"cart\";\n");
    assertThat(view.change().after()).isEqualTo("  String name = \"bag\";\n  int size = 3;\n");
    assertThat(view.ours()).isEqualTo("HEAD");
    assertThat(view.theirs()).isEqualTo("feature");
    assertThat(text(shown, SHOP)).isEqualTo(TEXT);
    var closed = merges.update(shown, new MergesMessage.CloseCompare()).state();
    assertThat(closed.git().conflict()).isEmpty();
  }

  @Example
  void aFileWithoutConflictsOffersNothing() {
    var s = showing(PLAIN, "class Plain {}\n", 1);
    assertThat(command(s, "git.next-conflict")).isEmpty();
    assertThat(command(s, "git.previous-conflict")).isEmpty();
    assertThat(command(s, "git.accept-current")).isEmpty();
    assertThat(command(s, "git.accept-both")).isEmpty();
    var next = merges.update(s, new MergesMessage.Go(true));
    assertThat(sent(next)).isEmpty();
    assertThat(next.state().notice()).isEqualTo("No conflicts in this file");
  }

  @Example
  void aReadOnlyFileRefusesAccepting() {
    var kept = Path.of("/home/me/.lotus-studio/sources/jdt/shop.jar/ab12/Shop.java");
    var s = showing(kept, TEXT, 1);
    var refused = merges.update(s, new MergesMessage.Accept(kept, 1, Conflicts.Choice.OURS));
    assertThat(text(refused.state(), kept)).isEqualTo(TEXT);
    assertThat(refused.state().toasts().shown().getLast().title())
        .isEqualTo("Shop.java is read-only");
  }
}
