package lotus.studio.application.panes;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Axis;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.panes.PanesRules;
import lotus.studio.domain.terminal.Docking;

/**
 * The split panes: splitting, focusing, showing a file in a pane, closing a tab in one pane or a
 * whole pane, dragging a divider or a tab ({@link PanesRules}). A tab closed in a pane while
 * another pane shows it only leaves that pane; otherwise the editor closes it ({@link
 * EditorMessage.Close}), asking first about unsaved edits. A message from a pane that is not
 * focused focuses it, then goes on to its feature. Asks no I/O.
 */
@Singleton
public final class PanesHandler implements Handler<PanesMessage> {

  @Override
  public Class<PanesMessage> owns() {
    return PanesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, PanesMessage msg) {
    var e = s.editors();
    var p = e.panes();
    return switch (msg) {
      case PanesMessage.SplitPane(var axis) ->
          e.current().isEmpty()
              ? Next.of(s)
              : Next.of(s.editors(PanesRules.focused(e, p.splitFocused(axis))));
      case PanesMessage.Layout(var count, var axis) ->
          Next.of(
              s.editors(
                  PanesRules.focused(
                      e,
                      Panes.layout(
                          count,
                          axis,
                          e.tabs().stream().map(Tab::file).toList(),
                          p.focusedLeaf().shown()))));
      case PanesMessage.Focus(var leaf) -> Next.of(s.editors(PanesRules.focused(e, p.focus(leaf))));
      case PanesMessage.FocusNext(var delta) ->
          Next.of(s.editors(PanesRules.focused(e, p.focusNext(delta))));
      case PanesMessage.ShowIn(var leaf, var file) ->
          e.tab(file).isEmpty() || p.leaf(leaf).isEmpty()
              ? Next.of(s)
              : Next.of(s.editors(PanesRules.focused(e, p.focus(leaf).show(leaf, file))));
      case PanesMessage.CloseIn(var leaf, var file) ->
          PanesRules.closeIn(e, leaf, file)
              .map(x -> Next.<Studio, Message>of(s.editors(x)))
              .orElseGet(() ->
                  Next.of(
                      s.editors(PanesRules.focused(e, p.focus(leaf))),
                      Requests.send(new EditorMessage.Close(file))));
      case PanesMessage.CloseHere() ->
          e.shown()
              .map(file -> update(s, new PanesMessage.CloseIn(p.focusedLeaf().id(), file)))
              .orElseGet(() -> Next.of(s));
      case PanesMessage.ClosePane(var leaf) -> {
        var closed = PanesRules.closePane(e, leaf);
        yield closed == e && p.split() && p.leaf(leaf).isPresent()
            ? Next.of(s.notice("Save or close the unsaved files of this pane first."))
            : Next.of(s.editors(closed));
      }
      case PanesMessage.CloseFocused() ->
          update(s, new PanesMessage.ClosePane(p.focusedLeaf().id()));
      case PanesMessage.Resize(var split, var axis, var drag) -> {
        float size = axis == Axis.ROW ? drag.within().width() : drag.within().height();
        yield Next.of(
            s.editors(e.panes(p.resize(split, Panes.clampRatio(drag.fraction(axis), size)))));
      }
      case PanesMessage.In(var leaf, var inner) ->
          Next.of(s.editors(PanesRules.focused(e, p.focus(leaf))), Requests.send(inner));
      case PanesMessage.DragTab(var leaf, var file, var drag) -> {
        var toPanel = Docking.draggedFromEditor(s, file, drag);
        if (toPanel.isPresent()) {
          yield Next.of(toPanel.get());
        }
        var calm = s.terminals(s.terminals().drop(Optional.empty()));
        yield Next.of(calm.editors(PanesRules.dragged(e, leaf, file, drag)));
      }
    };
  }
}
