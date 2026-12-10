package lotus.studio.ui.common;

import java.util.ArrayList;
import java.util.Map;
import java.util.function.Function;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;

/** The parts every picker draws: a field that takes focus, and a window of rows. Pure views. */
public final class Picking {

  private Picking() {}

  /** How many rows a list draws at once. */
  public static final int SHOWN = 12;

  /** One row of a list. */
  @FunctionalInterface
  public interface Row<M> {
    /** The row for item {@code index}, drawn as the chosen one when {@code chosen}. */
    Node<M> at(int index, boolean chosen);
  }

  /** The first row drawn when the list has {@code size} rows and row {@code selected} is chosen. */
  public static int first(int size, int selected) {
    int n = Math.min(SHOWN, size);
    return Math.clamp(selected - n + 1, 0, Math.max(0, size - n));
  }

  /**
   * The picker's field: {@code typed} in a framed line that takes focus when it appears, {@code
   * hint} while it is empty, {@code captures} (key to message) taken before the field handles the
   * key; {@code key} names it, so the runtime keeps its caret.
   */
  public static <M> Node.Box<M> field(
      Kit<M> k,
      String typed,
      String hint,
      Function<String, M> onTyped,
      Map<String, M> captures,
      String key) {
    var ui = k.ui();
    var editor =
        ui.editor(typed, onTyped).label(hint).lineNumbers(false).autofocus(true).captures(captures);
    var shown = typed.isEmpty() ? hint : "";
    return k.framed(
        ui.stack(
                ui.column(k.fieldHint(shown, Kit.Size.SM)).padding(Insets.of(0, 0, 0, 6)),
                k.lineEditor(editor, Kit.Size.SM).key(key))
            .grow(1),
        Kit.Size.SM);
  }

  /** The window of {@code size} rows with row {@code selected} chosen. */
  public static <M> Node.Box<M> list(Kit<M> k, int size, int selected, Row<M> row) {
    int first = first(size, selected);
    var rows = new ArrayList<Node.Keyed<M>>();
    for (int i = first; i < first + Math.min(SHOWN, size); i++) {
      rows.add(row.at(i, i == selected).key(i));
    }
    return k.ui().column(rows).gap(k.theme().space(0.25f));
  }
}
