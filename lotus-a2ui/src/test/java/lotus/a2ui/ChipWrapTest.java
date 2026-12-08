package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import org.junit.jupiter.api.Test;

/**
 * A chip of a {@code ChoicePicker} is never wider than the row it sits in; a label too long for the
 * row wraps inside its chip, and a short one keeps its one-line pill and flows beside the others.
 */
class ChipWrapTest {

  private static final Kit<Signal> K = Kit.of(Theme.light());
  private static final TextMeasurer TEXT = TextMeasurer.monospace();
  static final float COLUMN = 320;

  static final String LONG =
      "Cây Project kiểu JetBrains: module Maven/Gradle in đậm có icon, gốc ghi 'lotus-ui"
          + " [lotus-parent] ~/path', gộp package Java (lotus.pad), icon theo loại";

  static String picker(String... labels) {
    var options = new StringBuilder();
    for (int i = 0; i < labels.length; i++) {
      options.append(i == 0 ? "" : ",");
      options.append("{\"label\":\"%s\",\"value\":\"v%d\"}".formatted(labels[i], i));
    }
    return """
    {"surfaceId":"c","components":[
      {"id":"root","component":"ChoicePicker","variant":"multipleSelection","displayStyle":"chips",
       "options":[%s],"value":{"path":"/pick"}}
    ],"data":{"pick":["v0"]}}
    """
        .formatted(options);
  }

  static Node<Signal> view(String... labels) {
    var surface = ((Result.Ok<Surface>) Surface.read(picker(labels))).value();
    return SurfaceView.view(surface, K, s -> s);
  }

  private static LayoutBox<Signal> laidOut(String... labels) {
    return Layout.measure(view(labels), new Size(COLUMN, 2000), TEXT).root();
  }

  private static void chips(LayoutBox<Signal> box, List<LayoutBox<Signal>> out) {
    if (box.content() instanceof Node.Box<Signal> b
        && b.style().access().flatMap(a -> a.role()).filter(Role.RADIO::equals).isPresent()) {
      out.add(box);
      return;
    }
    box.children().forEach(c -> chips(c, out));
  }

  private static List<LayoutBox<Signal>> chipsOf(LayoutBox<Signal> root) {
    var out = new ArrayList<LayoutBox<Signal>>();
    chips(root, out);
    return out;
  }

  private static LayoutBox<Signal> labelOf(LayoutBox<Signal> box) {
    if (box.content() instanceof Node.Text<Signal>) {
      return box;
    }
    for (var child : box.children()) {
      var found = labelOf(child);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  @Test
  void aChipIsNeverWiderThanItsColumnAndItsLabelWraps() {
    var chips = chipsOf(laidOut("Redis", "Auth", LONG));
    assertThat(chips).hasSize(3);
    assertThat(chips).allSatisfy(c -> assertThat(c.bounds().right()).isLessThanOrEqualTo(COLUMN));
    var longChip = chips.get(2);
    var label = labelOf(longChip);
    var oneLine = labelOf(chips.getFirst()).bounds().height();
    assertThat(label.bounds().right()).isLessThanOrEqualTo(longChip.bounds().right());
    assertThat(label.bounds().height()).isGreaterThan(oneLine * 1.9f);
    assertThat(longChip.bounds().height()).isGreaterThan(chips.getFirst().bounds().height());
  }

  @Test
  void shortChipsKeepTheirOnePillHeightAndFlowSideBySide() {
    var chips = chipsOf(laidOut("Redis", "Auth", "Search"));
    assertThat(chips).hasSize(3);
    var first = chips.getFirst().bounds();
    assertThat(chips)
        .allSatisfy(c -> {
          assertThat(c.bounds().height()).isEqualTo(first.height());
          assertThat(c.bounds().y()).isEqualTo(first.y());
        });
    assertThat(chips.get(1).bounds().x()).isGreaterThanOrEqualTo(first.right());
    assertThat(chips.get(2).bounds().x()).isGreaterThanOrEqualTo(chips.get(1).bounds().right());
    assertThat(first.height()).isCloseTo(K.metrics(Kit.Size.SM).height(), within(0.05f));
  }
}
