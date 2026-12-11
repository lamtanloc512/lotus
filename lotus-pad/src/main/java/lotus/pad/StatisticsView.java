package lotus.pad;

import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;

/** The Agent view's Statistics tab (ADR 0124): one card per turn, with its numbers. Pure. */
final class StatisticsView {

  private StatisticsView() {}

  /** The tab's content for the shown session of {@code m}. */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var t = k.theme();
    return k.ui()
        .column(k.muted("Coming soon"))
        .padding(Insets.symmetric(t.space(6), t.space(6)))
        .grow(1);
  }
}
