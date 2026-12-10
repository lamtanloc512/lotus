package lotus.studio.application.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.application.goline.GoLineHandler;
import lotus.studio.application.menus.MenusHandler;
import lotus.studio.application.panes.PanesFollowEditor;
import lotus.studio.application.panes.PanesHandler;
import lotus.studio.application.settings.SettingsHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.goline.GoLineMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.panes.PanesRules;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.Viewing;
import net.jqwik.api.Example;

/**
 * The editor's commands that came with Lotuspad's palette: Go to Line, the right-click menus,
 * closing many tabs (asking about each with edits in turn), Copy and Trim, a tab's theme as the
 * syntax colours, zoom, word wrap and the minimap, and the preset layouts.
 */
class EditorCommandsTest {

  private static final Path A = Path.of("/p/a.txt");
  private static final Path B = Path.of("/p/b.txt");
  private static final Path C = Path.of("/p/c.txt");

  private static Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var e = s.editors();
    for (var f : List.of(A, B, C)) {
      e =
          EditorRules.opened(
              e, f, new Contents.Text(Rope.of("one\n    two\n      three\n"), "\n", "UTF-8"));
    }
    return s.editors(PanesRules.settle(e));
  }

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  private static Optional<Message> command(Studio s, String id) {
    return StudioCommands.REGISTRY.find(Command.Id.of(id)).flatMap(c -> c.message(s));
  }

  @Example
  void goToLinePutsTheCaretOnTheLineTypedAndCloses() {
    var h = new GoLineHandler();
    var s = h.update(open(), new GoLineMessage.Show()).state();
    assertThat(s.goToLine()).contains("");
    s = h.update(s, new GoLineMessage.Typed("2:5")).state();
    s = h.update(s, new GoLineMessage.Confirm()).state();
    assertThat(s.goToLine()).isEmpty();
    var reveal = s.find().reveal().orElseThrow();
    assertThat(reveal.file()).isEqualTo(C);
    assertThat(reveal.range().start()).isEqualTo(8);
  }

  @Example
  void goToLineKeepsTheBarOpenWhenTheTextIsNoPlace() {
    var h = new GoLineHandler();
    var s = h.update(open(), new GoLineMessage.Show()).state();
    s = h.update(s, new GoLineMessage.Typed("twelve")).state();
    assertThat(h.update(s, new GoLineMessage.Confirm()).state().goToLine()).contains("twelve");
  }

  @Example
  void goToLineOpensOnlyOverAText() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(new GoLineHandler().update(s, new GoLineMessage.Show()).state().goToLine())
        .isEmpty();
    assertThat(command(s, "go.line")).isEmpty();
    assertThat(command(open(), "go.line")).contains(new GoLineMessage.Show());
  }

  @Example
  void aMenuOpensAndAPickClosesItAndSendsTheRow() {
    var h = new MenusHandler();
    var at = new Anchor(10, 20, 0, 0);
    var s = h.update(open(), new MenuMessage.Show(new ContextMenu.OnTab(A), at)).state();
    assertThat(s.menu()).contains(new ContextMenu(at, new ContextMenu.OnTab(A)));
    var picked = h.update(s, new MenuMessage.Pick(new EditorMessage.CloseAll()));
    assertThat(picked.state().menu()).isEmpty();
    assertThat(sent(picked)).containsExactly(new EditorMessage.CloseAll());
  }

  @Example
  void theTextMenuOpensAtTheCaretOnlyWhereTheCaretIsDrawn() {
    var h = new MenusHandler();
    var s = open();
    assertThat(h.update(s, new MenuMessage.AtCaret()).state().menu()).isEmpty();
    var at = new Anchor(40, 50, 1, 18);
    var drawn = s.lsp(s.lsp().caretAt(Optional.of(at)));
    assertThat(h.update(drawn, new MenuMessage.AtCaret()).state().menu())
        .contains(new ContextMenu(at, new ContextMenu.Text()));
  }

  @Example
  void closeOthersClosesTheCleanOnesAndAsksAboutEachEditedInTurn() {
    var h = new EditorHandler();
    var s = open();
    s = s.editors(EditorRules.edited(s.editors(), A, Rope.of("changed")));
    s = s.editors(EditorRules.edited(s.editors(), B, Rope.of("changed")));
    var e = h.update(s, new EditorMessage.CloseOthers(C)).state().editors();
    assertThat(e.tabs()).hasSize(3);
    assertThat(e.asking()).contains(A);
    assertThat(e.waiting()).containsExactly(B);
    var after = h.update(s.editors(e), new EditorMessage.Answer(EditorMessage.Choice.DISCARD));
    assertThat(after.state().editors().asking()).contains(B);
    var last =
        h.update(after.state(), new EditorMessage.Answer(EditorMessage.Choice.DISCARD)).state();
    assertThat(last.editors().tabs()).extracting(t -> t.file()).containsExactly(C);
    assertThat(last.editors().asking()).isEmpty();
  }

  @Example
  void cancelStopsAskingAndKeepsTheRest() {
    var h = new EditorHandler();
    var s = open();
    s = s.editors(EditorRules.edited(s.editors(), A, Rope.of("changed")));
    s = s.editors(EditorRules.edited(s.editors(), B, Rope.of("changed")));
    var asking = h.update(s, new EditorMessage.CloseAll()).state();
    var e =
        h.update(asking, new EditorMessage.Answer(EditorMessage.Choice.CANCEL)).state().editors();
    assertThat(e.tabs()).extracting(t -> t.file()).containsExactly(A, B);
    assertThat(e.asking()).isEmpty();
    assertThat(e.waiting()).isEmpty();
  }

  @Example
  void closeSavedLeavesTheEditedTabsWithoutAsking() {
    var s = open();
    s = s.editors(EditorRules.edited(s.editors(), B, Rope.of("changed")));
    var e = new EditorHandler().update(s, new EditorMessage.CloseSaved()).state().editors();
    assertThat(e.tabs()).extracting(t -> t.file()).containsExactly(B);
    assertThat(e.asking()).isEmpty();
  }

  @Example
  void closeLeftAndRightCloseTheirSides() {
    var h = new EditorHandler();
    var left = h.update(open(), new EditorMessage.CloseBeside(B, true)).state();
    assertThat(left.editors().tabs()).extracting(t -> t.file()).containsExactly(B, C);
    var right = h.update(open(), new EditorMessage.CloseBeside(B, false)).state();
    assertThat(right.editors().tabs()).extracting(t -> t.file()).containsExactly(A, B);
  }

  @Example
  void copyAndTrimCopiesTheSelectedLinesOutOfTheirIndent() {
    var s = open();
    s = s.editors(EditorRules.caret(s.editors(), C, new Position(3, 13, 23, 15)));
    var next = new EditorHandler().update(s, new EditorMessage.CopyTrimmed());
    assertThat(asked(next)).containsExactly(new CopyText("two\n  three"));
    assertThat(command(s, "edit.copy-trimmed")).contains(new EditorMessage.CopyTrimmed());
    assertThat(command(open(), "edit.copy-trimmed")).isEmpty();
  }

  @Example
  void aTabsThemeBecomesTheSyntaxColoursAndANonThemePutsTheLooksBack() {
    var h = new EditorHandler();
    var s = open();
    var theme =
        "{\"name\": \"Mine\", \"tokenColors\": [{\"scope\": \"comment\","
            + " \"settings\": {\"foreground\": \"#ff0000\"}}]}";
    s = s.editors(EditorRules.edited(s.editors(), C, Rope.of(theme)));
    var worn = h.update(s, new EditorMessage.UseSyntax()).state();
    assertThat(worn.tabSyntax()).isPresent();
    assertThat(worn.syntax()).isEqualTo(worn.tabSyntax().get());
    var back =
        h.update(
                worn.editors(EditorRules.edited(worn.editors(), C, Rope.of("not a theme"))),
                new EditorMessage.UseSyntax())
            .state();
    assertThat(back.tabSyntax()).isEmpty();
    assertThat(back.syntax()).isEqualTo(back.look().syntax());
  }

  @Example
  void zoomStepsTheCodeSizeAndSaysIt() {
    var h = new SettingsHandler();
    var s = h.update(open(), new SettingsMessage.Zoom(1)).state();
    assertThat(s.settings().viewing().codeSize()).isEqualTo(Viewing.DEFAULT.codeSize() + 1);
    assertThat(s.notice()).isEqualTo("Code size 14");
    s = h.update(s, new SettingsMessage.Zoom(0)).state();
    assertThat(s.settings().viewing().codeSize()).isEqualTo(Viewing.DEFAULT.codeSize());
  }

  @Example
  void wrapAndTheMinimapToggleTheirSettings() {
    var h = new SettingsHandler();
    var s = open();
    s = h.update(s, (SettingsMessage) command(s, "view.wrap").orElseThrow()).state();
    assertThat(s.settings().viewing().wrap()).isTrue();
    s = h.update(s, (SettingsMessage) command(s, "view.minimap").orElseThrow()).state();
    assertThat(s.settings().viewing().minimap()).isFalse();
    s = h.update(s, (SettingsMessage) command(s, "view.wrap").orElseThrow()).state();
    assertThat(s.settings().viewing().wrap()).isFalse();
  }

  @Example
  void aPresetLayoutPutsAFileInEachPane() {
    var h = new PanesHandler();
    var follow = new PanesFollowEditor();
    var s = open();
    var msg = new PanesMessage.Layout(3, Axis.ROW);
    var three = follow.react(s, msg, h.update(s, msg)).state();
    assertThat(three.editors().panes().leaves()).hasSize(3);
    assertThat(three.editors().shown()).contains(C);
    var one = new PanesMessage.Layout(1, Axis.ROW);
    var single = follow.react(three, one, h.update(three, one)).state();
    assertThat(single.editors().panes().split()).isFalse();
    assertThat(single.editors().panes().focusedLeaf().tabs()).containsExactly(A, B, C);
  }
}
