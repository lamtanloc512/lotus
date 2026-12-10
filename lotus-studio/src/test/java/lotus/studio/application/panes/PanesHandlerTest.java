package lotus.studio.application.panes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Change;
import lotus.api.Cmd;
import lotus.api.Delta;
import lotus.api.Drag;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.panes.PanesRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The panes' handler: splitting shows the file beside itself, a tab closed in one of two panes
 * showing it only leaves that one, a lone tab is closed by the editor, a pane with unsaved files of
 * its own is not closed, a message from a pane not focused focuses it first, and a divider stops
 * short of the edges.
 */
class PanesHandlerTest {

  private final PanesHandler handler = new PanesHandler();
  private final PanesFollowEditor follow = new PanesFollowEditor();

  private static final Path A = Path.of("/p/a.txt");
  private static final Path B = Path.of("/p/b.txt");

  /** {@code msg} answered, then the panes settled as the reaction settles them. */
  private Next<Studio, Message> send(Studio s, PanesMessage msg) {
    return follow.react(s, msg, handler.update(s, msg));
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

  private static Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var e = s.editors();
    e = EditorRules.opened(e, A, new Contents.Text(Rope.of("a\n"), "\n", "UTF-8"));
    e = EditorRules.opened(e, B, new Contents.Text(Rope.of("b\n"), "\n", "UTF-8"));
    return s.editors(PanesRules.settle(e));
  }

  @Example
  void splittingShowsTheFileBesideItselfInANewFocusedPane() {
    var s = send(open(), new PanesMessage.SplitPane(Axis.ROW)).state();
    var p = s.editors().panes();
    assertThat(p.leaves()).hasSize(2);
    assertThat(p.focused()).isEqualTo(p.leaves().get(1).id());
    assertThat(p.leaves().get(1).tabs()).containsExactly(B);
    assertThat(s.editors().shown()).contains(B);
  }

  @Example
  void splittingNothingChangesNothing() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(send(s, new PanesMessage.SplitPane(Axis.ROW)).state()).isSameAs(s);
  }

  @Example
  void aTabClosedInOneOfTwoPanesShowingItOnlyLeavesThatOne() {
    var s = send(open(), new PanesMessage.SplitPane(Axis.ROW)).state();
    var right = s.editors().panes().focused();
    var closed = send(s, new PanesMessage.CloseIn(right, B));
    assertThat(sent(closed)).isEmpty();
    assertThat(closed.state().editors().tab(B)).isPresent();
    assertThat(closed.state().editors().panes().split()).isFalse();
    assertThat(closed.state().editors().shown()).contains(B);
  }

  @Example
  void aLoneTabIsClosedByTheEditor() {
    var s = open();
    var closed = send(s, new PanesMessage.CloseIn(0, A));
    assertThat(sent(closed)).containsExactly(new EditorMessage.Close(A));
  }

  @Example
  void aPaneWithUnsavedFilesOfItsOwnIsNotClosed() {
    var s = send(open(), new PanesMessage.SplitPane(Axis.ROW)).state();
    var left = s.editors().panes().leaves().getFirst().id();
    var edited = s.editors(EditorRules.edited(s.editors(), A, Rope.of("changed\n")));
    var next = send(edited, new PanesMessage.ClosePane(left));
    assertThat(next.state().editors().panes().split()).isTrue();
    assertThat(next.state().notice()).contains("unsaved");
    var clean = send(s, new PanesMessage.ClosePane(left)).state();
    assertThat(clean.editors().panes().split()).isFalse();
    assertThat(clean.editors().tab(A)).isEmpty();
    assertThat(clean.editors().tab(B)).isPresent();
  }

  @Example
  void aMessageFromAPaneNotFocusedFocusesItFirst() {
    var s = send(open(), new PanesMessage.SplitPane(Axis.ROW)).state();
    var left = s.editors().panes().leaves().getFirst().id();
    var edit =
        new EditorMessage.Edit(A, Change.of(Rope.of("a\n"), Delta.replace(2, 1, 1, Rope.of("b"))));
    var next = send(s, new PanesMessage.In(left, edit));
    assertThat(next.state().editors().panes().focused()).isEqualTo(left);
    assertThat(next.state().editors().shown()).contains(B);
    assertThat(sent(next)).containsExactly(edit);
  }

  @Example
  void aDividerStopsShortOfTheEdges() {
    var s = send(open(), new PanesMessage.SplitPane(Axis.ROW)).state();
    var split = s.editors().panes().splits().getFirst().id();
    var drag = new Drag(Drag.Phase.MOVE, 0, 0, 999, 0, new Drag.Room(0, 0, 1000, 600));
    var ratio =
        send(s, new PanesMessage.Resize(split, Axis.ROW, drag))
            .state()
            .editors()
            .panes()
            .splits()
            .getFirst()
            .ratio();
    assertThat(ratio).isEqualTo(1 - 160 / 1000f);
  }
}
