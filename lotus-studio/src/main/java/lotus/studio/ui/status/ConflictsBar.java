package lotus.studio.ui.status;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.merges.Merges;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.search.FindRules;

/**
 * How many merge conflicts the shown file holds (ADR 0117): a quiet item of the status bar, after
 * the problems and before the message at the caret, whose press goes to the next conflict; none in
 * the Agent view or for a file without conflicts. Pure view.
 */
final class ConflictsBar {

  private ConflictsBar() {}

  /** Adds the conflicts' item to the bar's {@code row}, when the shown file has any. */
  static void items(Studio s, Kit<Message> k, List<Node.Keyed<Message>> row) {
    FindRules.doc(s)
        .filter(_ -> !s.agent().view())
        .map(Merges::of)
        .filter(r -> !r.isEmpty())
        .ifPresent(r -> row.add(conflicts(k, r.size()).key("conflicts")));
  }

  private static Node.Box<Message> conflicts(Kit<Message> k, int count) {
    var t = k.theme();
    var content =
        List.<Node<Message>>of(
            k.icon(Icons.GIT_BRANCH, k.metrics(Kit.Size.XS).icon()).color(t.warning()),
            k.text(count + (count == 1 ? " conflict" : " conflicts"), Type.XS)
                .color(t.foreground())
                .noWrap());
    var keyed = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < content.size(); i++) {
      keyed.add(content.get(i).key(i));
    }
    return StatusBarView.rank(
            k.quiet(
                k.ui()
                    .row(keyed)
                    .gap(t.space(1))
                    .align(Align.CENTER)
                    .height(t.space(5))
                    .radius(t.radiusSm())
                    .padding(Insets.symmetric(0, t.space(1.5f)))),
            ProblemsBar.IN_FILE)
        .onPress(new MergesMessage.Go(true));
  }
}
