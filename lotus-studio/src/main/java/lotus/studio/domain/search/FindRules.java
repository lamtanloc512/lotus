package lotus.studio.domain.search;

import java.util.List;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Lsp;

/**
 * What the find bar does to the state: open with the selected text, find as typed, next and
 * previous round the file, replace one and all. Each match found is selected in the shown file's
 * editor through a {@link Reveal}. Pure functions.
 *
 * <p>Laws ({@code FindRulesTest}): next from a match selects the following match, wrapping round;
 * previous undoes next; replace all leaves no match of a find whose replacement holds none and
 * counts what it replaced; closing keeps the find text for the next opening; searching in the
 * selection twice searches the whole file again, and while on every match lies in the selection.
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
   * The bar opened, its replace row shown when {@code replacing}; with nothing typed yet it starts
   * with the options the settings name ({@link #defaults}), else it keeps its find: a selection on
   * one line becomes the find text and its first match from the selection's start is selected.
   */
  public static Studio show(Studio s, boolean replacing) {
    var f = s.find();
    var from =
        f.bar().open() || !f.bar().find().isEmpty()
            ? f.bar()
            : f.bar().find(f.bar().find().options(defaults(s)));
    var bar = from.open(true).replacing(replacing);
    var seed = seed(s);
    var shown = s.find(f.bar(seed.map(t -> bar.find(bar.find().text(t))).orElse(bar)));
    return seed.isPresent() ? search(shown.notice("")) : shown.notice("");
  }

  /**
   * What opening find or project search puts in its field, as {@code seed_search_query_from_cursor}
   * says: nothing with {@code never}; the selection when on one line; with {@code always} and
   * nothing selected, the word at or just before the caret.
   *
   * <p>Laws: {@code never} gives nothing; {@code selection} gives exactly {@link #selected}; what
   * is given never holds a line break.
   */
  public static Optional<String> seed(Studio s) {
    var how = s.inUse().options().text("seed_search_query_from_cursor");
    if (how.equals("never")) {
      return Optional.empty();
    }
    return doc(s).flatMap(d -> seed(d, how.equals("always")));
  }

  /**
   * {@link #seed} of {@code d}: the selection on one line, else the word at the caret if {@code
   * word}.
   */
  static Optional<String> seed(Tab.Doc d, boolean word) {
    if (d.caret().selected() > 0 || !word) {
      return selected(d);
    }
    int at = d.caret().index();
    return Lsp.wordAt(d.text(), at)
        .or(() -> Lsp.wordAt(d.text(), at - 1))
        .map(r -> d.text().subSequence(r.start(), r.end()).toString());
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

  /**
   * The find text became {@code text}: its first match from the selection's start is selected,
   * unless {@code search.search_on_type} is off, when only Enter searches.
   */
  public static Studio typed(Studio s, String text) {
    var f = s.find();
    var typed = s.find(f.bar(f.bar().find(f.bar().find().text(text)))).notice("");
    return s.inUse().options().bool("search.search_on_type") ? search(typed) : typed;
  }

  /**
   * The options find starts with: {@code search.regex}, {@code search.case_sensitive}, {@code
   * search.whole_word}.
   */
  public static Search.Options defaults(Studio s) {
    var o = s.inUse().options();
    return new Search.Options(
        o.bool("search.regex"), o.bool("search.case_sensitive"), o.bool("search.whole_word"));
  }

  /**
   * {@code find} as it runs: with {@code use_smartcase_search} on, a query holding a capital letter
   * matches case.
   */
  public static Search.Find effective(Studio s, Search.Find find) {
    if (!s.inUse().options().bool("use_smartcase_search")
        || find.options().matchCase()
        || find.text().chars().noneMatch(Character::isUpperCase)) {
      return find;
    }
    return find.options(find.options().flip(Search.Option.MATCH_CASE));
  }

  /** {@code option} switched, the bar opened if it was closed, and the find run again. */
  public static Studio toggle(Studio s, Search.Option option) {
    var f = s.find();
    var find = f.bar().find();
    return search(
        s.find(f.bar(f.bar().open(true).find(find.options(find.options().flip(option)))))
            .notice(""));
  }

  /**
   * Searching only the selection switched: on, the shown file's selection, unless it is only the
   * match the bar selected, becomes the span searched; off, the whole file is. With nothing
   * selected it stays off and says to select first. The bar opens if it was closed.
   */
  public static Studio inSelection(Studio s) {
    var f = s.find();
    var find = f.bar().find();
    var o = find.options();
    var opened = s.find(f.bar(f.bar().open(true)));
    var span =
        o.within().isPresent() ? Optional.<TextRange>empty() : doc(s).flatMap(d -> selection(s, d));
    if (o.within().isEmpty() && span.isEmpty()) {
      return opened.notice("Select some text first to search in it");
    }
    var bar = opened.find().bar();
    return search(opened.find(opened.find().bar(bar.find(find.options(o.within(span))))))
        .notice("");
  }

  /** The selection of {@code d}, unless it is only the match the bar selected. */
  private static Optional<TextRange> selection(Studio s, Tab.Doc d) {
    var c = d.caret();
    if (c.selected() == 0) {
      return Optional.empty();
    }
    var r = new TextRange(c.start(), c.end());
    var found = s.find().reveal().filter(v -> v.file().equals(d.file())).map(Reveal::range);
    return found.filter(r::equals).isPresent() ? Optional.empty() : Optional.of(r);
  }

  /** The replacement became {@code text}. */
  public static Studio replaceTyped(Studio s, String text) {
    var f = s.find();
    return s.find(f.bar(f.bar().replace(text)));
  }

  /**
   * The bar closed; what it finds is kept for the next time it opens, and the match it selected is
   * no longer asked of editors, so one made later (a new pane, a tab opened again) does not select
   * it.
   */
  public static Studio close(Studio s) {
    var f = s.find();
    return s.find(f.bar(f.bar().open(false)).unrevealed());
  }

  /** The matches of the bar's find in {@code text}, at most {@link #COUNTED}, or why none. */
  public static Result<List<TextRange>> matches(CharSequence text, Search.Find find) {
    return Search.all(text, find, COUNTED);
  }

  private static Studio search(Studio s) {
    return doc(s)
        .map(d -> {
          var find = effective(s, s.find().bar().find());
          return Search.next(d.text(), find, d.caret().start())
              .fold(r -> found(s, d, r, false), err -> s);
        })
        .orElse(s);
  }

  /**
   * The next match after the selection; past the last, the first unless {@code search_wrap} is off.
   */
  public static Studio next(Studio s) {
    boolean wrap = s.inUse().options().bool("search_wrap");
    return doc(s)
        .map(d ->
            Search.next(d.text(), effective(s, s.find().bar().find()), d.caret().end())
                .map(r -> r.filter(x -> wrap || x.start() >= d.caret().end()))
                .fold(r -> found(s, d, r, true), err -> s.notice(err)))
        .orElse(s);
  }

  /**
   * The match before the selection; before the first, the last unless {@code search_wrap} is off.
   */
  public static Studio previous(Studio s) {
    boolean wrap = s.inUse().options().bool("search_wrap");
    return doc(s)
        .map(d ->
            Search.previous(d.text(), effective(s, s.find().bar().find()), d.caret().start() - 1)
                .map(r -> r.filter(x -> wrap || x.start() < d.caret().start()))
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
                      int delta = text.length() - d.text().length();
                      int after = at.end() + delta;
                      var edited = shifted(edited(s, d, text), delta);
                      return Search.next(text, edited.find().bar().find(), after)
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
                (done.count() == 0
                        ? s
                        : shifted(
                            edited(s, d, done.text()), done.text().length() - d.text().length()))
                    .notice(
                        "Replaced " + done.count() + (done.count() == 1 ? " match" : " matches")),
            err -> s.notice("Cannot replace: " + err));
  }

  /**
   * {@code s} with the span searched grown by {@code delta}, the text having grown so inside it.
   */
  private static Studio shifted(Studio s, int delta) {
    var bar = s.find().bar();
    return s.find(s.find().bar(bar.find(bar.find().options(bar.find().options().shift(delta)))));
  }

  private static Studio edited(Studio s, Tab.Doc d, String text) {
    return s.editors(EditorRules.edited(s.editors(), d.file(), Rope.of(text)));
  }
}
