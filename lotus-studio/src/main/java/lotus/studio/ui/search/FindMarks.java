package lotus.studio.ui.search;

import java.util.List;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.search.Search;

/**
 * The find bar's matches in the shown file, worked out once per text and find: the text is compared
 * by identity (an edit makes a new rope), the find by value. So a frame that changes neither costs
 * nothing, and only an edit or a keystroke in the bar reads the text again. One entry: only the
 * shown file is marked.
 *
 * <p>Engine: a memo of a pure function; thread-safe.
 */
final class FindMarks {

  private FindMarks() {}

  private record Entry(Rope text, Search.Find find, Result<List<TextRange>> matches) {}

  private static Entry last;

  /** {@link FindRules#matches} of {@code text} and {@code find}. */
  static synchronized Result<List<TextRange>> of(Rope text, Search.Find find) {
    var l = last;
    if (l != null && l.text() == text && l.find().equals(find)) {
      return l.matches();
    }
    var matches = FindRules.matches(text, find);
    last = new Entry(text, find, matches);
    return matches;
  }
}
