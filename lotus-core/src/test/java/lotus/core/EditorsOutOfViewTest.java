package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Update;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Editors in a long scrolling list (code blocks in a chat): only those in the window have their
 * lines worked out.
 */
class EditorsOutOfViewTest {

  private static Headless<Integer, Update<Integer>> list(int editors) {
    var program =
        Program.<Integer>simple(
            0,
            (s, ui) -> {
              var items = new ArrayList<Node.Keyed<Update<Integer>>>();
              for (int i = 0; i < editors; i++) {
                items.add(
                    ui.editor("block " + i + "\nsecond line", x -> n -> n)
                        .style(Style.empty().height(40))
                        .key(i));
              }
              return ui.column(ui.column(items).gap(10).scrollY().grow(1));
            });
    return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.MAC);
  }

  @Property(tries = 20)
  void onlyTheEditorsInTheWindowHaveAView(@ForAll @IntRange(min = 1, max = 60) int editors) {
    var app = list(editors);
    int shown = Math.min(editors, 200 / 50 + 1);
    assertThat(app.overlay().editors()).hasSize(shown);
    for (var box : app.overlay().editors().keySet()) {
      assertThat(box.bounds().y()).isLessThanOrEqualTo(200);
    }
  }

  @Example
  void scrollingBringsTheirViewsIn() {
    var app = list(40);
    app.scroll(150, 100, 1000).settle();
    assertThat(app.overlay().editors())
        .hasSize(5)
        .allSatisfy((box, view) -> assertThat(box.bounds().bottom()).isGreaterThanOrEqualTo(0));
  }
}
