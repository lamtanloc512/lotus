package lotus.studio.domain.encoding;

import java.util.Optional;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;

/**
 * What the encoding picker's messages do to the state. Pure functions.
 *
 * <p>Laws ({@code EncodingRulesTest}): it opens only on a text file shown, on that file's own
 * encoding; the chosen row stays among the rows; moving by {@code n} then {@code -n} chooses the
 * row chosen before.
 */
public final class EncodingRules {

  private EncodingRules() {}

  /**
   * {@code s} with the picker open in {@code mode} on the text file shown, its encoding chosen; the
   * picker open already switches to {@code mode}; nothing shown or not text, as it was.
   */
  public static Studio open(Studio s, EncodingPicker.Mode mode) {
    if (s.encoding().isPresent()) {
      var p = s.encoding().get();
      return s.encoding(Optional.of(new EncodingPicker(mode, p.file(), p.typed(), p.selected())));
    }
    if (!(s.editors().current().orElse(null) instanceof Tab.Doc d)) {
      return s;
    }
    return s.encoding(Optional.of(new EncodingPicker(mode, d.file(), "", indexOf(d.charset()))));
  }

  /** The index of {@code charset} among all encodings, or 0. */
  public static int indexOf(String charset) {
    var all = Encodings.ALL;
    for (int i = 0; i < all.size(); i++) {
      if (all.get(i).charset().equalsIgnoreCase(charset)) {
        return i;
      }
    }
    return 0;
  }

  /** The field now says {@code text}: the first row that matches is chosen. */
  public static Studio typed(Studio s, String text) {
    return s.encoding(s.encoding().map(p -> new EncodingPicker(p.mode(), p.file(), text, 0)));
  }

  /** The chosen row moved by {@code delta}, wrapping round; nothing when no row matches. */
  public static Studio move(Studio s, int delta) {
    return s.encoding(
        s.encoding()
            .map(p -> {
              int n = p.rows().size();
              return n == 0
                  ? p
                  : new EncodingPicker(
                      p.mode(), p.file(), p.typed(), Math.floorMod(p.selected() + delta, n));
            }));
  }

  /** The chosen row, while the picker is open and a row matches. */
  public static Optional<Encodings.Encoding> chosen(Studio s) {
    return s.encoding()
        .flatMap(p -> {
          var rows = p.rows();
          return p.selected() < rows.size()
              ? Optional.of(rows.get(p.selected()))
              : Optional.empty();
        });
  }
}
