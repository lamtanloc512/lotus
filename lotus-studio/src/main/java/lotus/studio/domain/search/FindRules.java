package lotus.studio.domain.search;

import java.util.List;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;

/**
 * What the find bar does to the state: open with the selected text, find as typed, next and
 * previous round the file, replace one and all. Each match found is selected in the shown file's
 * editor through a {@link Reveal}. Pure functions.
 *
 * <p>Laws ({@code FindRulesTest}): next from a match selects the following match, wrapping round;
 * previous undoes next; replace all leaves no match of a find whose replacement holds none and
 * counts what it replaced; closing keeps the find text for the next opening.
 */
public final class FindRules {

  private FindRules() {}

  /** At most this many matches are counted and marked in the text. */
  public static final int COUNTED = 10_000;

  /** At most this many matches are marked in the text. */
  public static final int MARKED = 2_000;

  /** The text file shown, if any. */
  public static Optional<Tab.Doc> doc(Studio s) {
    return s.editors().current().filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }

  /**
   * The bar opened, its replace row shown when {@code replacing}: a selection on one line becomes
   * the find text and its first match from the selection's start is selected.
   */
  public static Studio show(Studio s, boolean replacing) {
    var f = s.find();
    var bar = f.bar().open(true).replacing(replacing);
    var seed = doc(s).flatMap(FindRules::selected);
    var shown = s.find(f.bar(seed.map(t -> bar.find(bar.find().text(t))).orElse(bar)));
    return seed.isPresent() ? search(shown.notice("")) : shown.notice("");
  }

  /** The selected text of {@code d}, when it is on one line. */
  static Optional<String> selected(Tab.Doc d) {
    var c = d.caret();
    if (c.selected() == 0) {
      return Optional.empty();
    }
    var text = d.text().subSequence(c.start(), c.end()).toString();
    return text.indexOf('\n') >= 0 ? Optional.empty() : Optional.of(text);
  }

  /** The find text became {@code text}: its first match from the selection's start is selected. */
  public static Studio typed(Studio s, String text) {
    var f = s.find();
    return search(s.find(f.bar(f.bar().find(f.bar().find().text(text)))).notice(""));
  }

  /** {@code option} switched, the bar opened if it was closed, and the find run again. */
  public static Studio toggle(Studio s, Search.Option option) {
    var f = s.find();
    var find = f.bar().find();
    return search(
        s.find(f.bar(f.bar().open(true).find(find.options(find.options().flip(option)))))
            .notice(""));
  }

  /** The replacement became {@code text}. */
  public static Studio replaceTyped(Studio s, String text) {
    var f = s.find();
    return s.find(f.bar(f.bar().replace(text)));
  }

  /** The bar closed; what it finds is kept for the next time it opens. */
  public static Studio close(Studio s) {
    var f = s.find();
    return s.find(f.bar(f.bar().open(false)));
  }

  /** The matches of the bar's find in {@code text}, at most {@link #COUNTED}, or why none. */
  public static Result<List<TextRange>> matches(CharSequence text, Search.Find find) {
    return Search.all(text, find, COUNTED);
  }

  private static Studio search(Studio s) {
    return doc(s)
        .map(d -> {
          var find = s.find().bar().find();
          return Search.next(d.text(), find, d.caret().start())
              .fold(r -> found(s, d, r, false), err -> s);
        })
        .orElse(s);
  }

  /** The next match after the selection, the first after the last. */
  public static Studio next(Studio s) {
    return doc(s)
        .map(d ->
            Search.next(d.text(), s.find().bar().find(), d.caret().end())
                .fold(r -> found(s, d, r, true), err -> s.notice(err)))
        .orElse(s);
  }

  /** The match before the selection, the last before the first. */
  public static Studio previous(Studio s) {
    return doc(s)
        .map(d ->
            Search.previous(d.text(), s.find().bar().find(), d.caret().start() - 1)
                .fold(r -> found(s, d, r, true), err -> s.notice(err)))
        .orElse(s);
  }

  private static Studio found(Studio s, Tab.Doc d, Optional<TextRange> r, boolean say) {
    return r.map(x -> s.find(s.find().reveal(d.file(), x)))
        .orElseGet(() -> say && !s.find().bar().find().isEmpty() ? s.notice("No match") : s);
  }

  /**
   * The selected match replaced and the next one selected; with no match selected, the next one
   * selected.
   */
  public static Studio replaceOne(Studio s) {
    var shown = doc(s);
    if (shown.isEmpty() || shown.get().caret().selected() == 0) {
      return next(s);
    }
    var d = shown.get();
    var c = d.caret();
    var at = new TextRange(c.start(), c.end());
    var bar = s.find().bar();
    return Search.replaceOne(d.text().toString(), bar.find(), at, bar.replace())
        .fold(
            replaced ->
                replaced
                    .map(text -> {
                      int after = at.end() + text.length() - d.text().length();
                      var edited = edited(s, d, text);
                      return Search.next(text, bar.find(), after)
                          .fold(r -> found(edited, d, r, false), err -> edited);
                    })
                    .orElseGet(() -> next(s)),
            err -> s.notice("Cannot replace: " + err));
  }

  /** Every match in the shown file replaced, and how many said. */
  public static Studio replaceAll(Studio s) {
    var shown = doc(s);
    var bar = s.find().bar();
    if (shown.isEmpty() || bar.find().isEmpty()) {
      return s;
    }
    var d = shown.get();
    return Search.replaceAll(d.text().toString(), bar.find(), bar.replace())
        .fold(
            done ->
                (done.count() == 0 ? s : edited(s, d, done.text()))
                    .notice(
                        "Replaced " + done.count() + (done.count() == 1 ? " match" : " matches")),
            err -> s.notice("Cannot replace: " + err));
  }

  private static Studio edited(Studio s, Tab.Doc d, String text) {
    return s.editors(EditorRules.edited(s.editors(), d.file(), Rope.of(text)));
  }
}
