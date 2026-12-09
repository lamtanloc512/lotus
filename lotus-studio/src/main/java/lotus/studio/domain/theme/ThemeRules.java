package lotus.studio.domain.theme;

import java.util.Optional;
import lotus.studio.domain.Studio;

/**
 * Select Color Theme's rules, as pure functions of the state: the chosen row is worn at once, so
 * moving and typing preview it without saving; keeping wears it and closes; closing puts back what
 * was worn before.
 *
 * <p>Laws: opening and then closing leaves the settings and the imported look as they were, however
 * the rows moved in between; after keeping, the settings' theme is the kept row's.
 */
public final class ThemeRules {

  private ThemeRules() {}

  /** {@code s} with the picker open on the theme worn; the same state when it is open already. */
  public static Studio open(Studio s) {
    if (s.picker().isPresent()) {
      return s;
    }
    var p = new Picker("", 0, s.settings().theme(), s.imported(), Shelf.EMPTY);
    return s.picker(Optional.of(p.selected(Picker.indexOf(p.rows(), s.settings().theme()))));
  }

  /** {@code s} with {@code shelf} listed, the same row still chosen. */
  public static Studio listed(Studio s, Shelf shelf) {
    return s.picker()
        .map(p -> {
          var rows = p.rows();
          var worn = rows.isEmpty() ? s.settings().theme() : rows.get(p.selected()).choice();
          var next = p.shelf(shelf, 0);
          return s.picker(Optional.of(next.selected(Picker.indexOf(next.rows(), worn))));
        })
        .orElse(s);
  }

  /** {@code s} with {@code text} typed, its first matching row worn. */
  public static Studio typed(Studio s, String text) {
    var clean = text.replace("\n", "").replace("\r", "");
    return s.picker()
        .filter(p -> !p.typed().equals(clean))
        .map(p -> wear(s, p.typed(clean, 0)))
        .orElse(s);
  }

  /** {@code s} with the chosen row moved by {@code delta}, wrapping round, and worn. */
  public static Studio move(Studio s, int delta) {
    return s.picker()
        .map(p -> {
          int n = p.rows().size();
          return n == 0 ? s : wear(s, p.selected(Math.floorMod(p.selected() + delta, n)));
        })
        .orElse(s);
  }

  /** The row {@code choice} names among all, while the picker is open. */
  public static Optional<Picker.Item> item(Studio s, ThemeChoice choice) {
    return s.picker()
        .flatMap(p -> p.items().stream().filter(i -> i.choice().equals(choice)).findFirst());
  }

  /** The chosen row, while the picker is open and a row matches. */
  public static Optional<Picker.Item> chosen(Studio s) {
    return s.picker()
        .flatMap(p -> {
          var rows = p.rows();
          return p.selected() < rows.size()
              ? Optional.of(rows.get(p.selected()))
              : Optional.empty();
        });
  }

  /** {@code s} wearing {@code item}, closed. */
  public static Studio keep(Studio s, Picker.Item item) {
    return s.picker().map(p -> worn(s, p, item)).orElse(s).picker(Optional.empty());
  }

  /** {@code s} wearing what it wore when the picker opened, closed. */
  public static Studio close(Studio s) {
    return s.picker().map(p -> restored(s, p)).orElse(s).picker(Optional.empty());
  }

  /** Whether keeping {@code item} needs its file read: a file whose look is not known. */
  public static boolean needsReading(Picker.Item item) {
    return item.look().isEmpty() && item.choice() instanceof ThemeChoice.Imported;
  }

  private static Studio wear(Studio s, Picker p) {
    var rows = p.rows();
    var shown = rows.isEmpty() ? restored(s, p) : worn(s, p, rows.get(p.selected()));
    return shown.picker(Optional.of(p));
  }

  private static Studio worn(Studio s, Picker p, Picker.Item item) {
    return s.settings(s.settings().theme(item.choice())).imported(item.look().or(p::imported));
  }

  private static Studio restored(Studio s, Picker p) {
    return s.settings(s.settings().theme(p.theme())).imported(p.imported());
  }
}
