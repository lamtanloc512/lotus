package lotus.studio.domain.pickers;

import java.util.List;
import java.util.Objects;
import lotus.api.Anchor;

/**
 * A title bar picker while it is open. Value type.
 *
 * @param kind which one
 * @param at where its button is
 * @param typed the field's text
 * @param selected the chosen row of those {@link PickerRules#rows} gives
 * @param items what it lists before filtering; the branch picker's are empty until git answers
 * @param naming whether the field names a new branch (after Create Branch…)
 */
public record TitlePicker(
    Kind kind, Anchor at, String typed, int selected, List<PickerItem> items, boolean naming) {

  /** Which picker. */
  public enum Kind {
    PROJECT,
    WORKTREE,
    BRANCH
  }

  public TitlePicker {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(at, "at");
    Objects.requireNonNull(typed, "typed");
    items = List.copyOf(items);
  }

  /** A picker of {@code kind} under {@code at}, nothing typed, listing {@code items}. */
  public static TitlePicker of(Kind kind, Anchor at, List<PickerItem> items) {
    return new TitlePicker(kind, at, "", 0, items, false);
  }

  /** This picker with {@code t} typed and its first row chosen. */
  public TitlePicker typed(String t) {
    return new TitlePicker(kind, at, t, 0, items, naming);
  }

  /** This picker with row {@code s} chosen. */
  public TitlePicker selected(int s) {
    return new TitlePicker(kind, at, typed, s, items, naming);
  }

  /** This picker listing {@code list}, its first row chosen. */
  public TitlePicker items(List<PickerItem> list) {
    return new TitlePicker(kind, at, typed, 0, list, naming);
  }

  /** This picker naming a new branch, on an empty field. */
  public TitlePicker toNaming() {
    return new TitlePicker(kind, at, "", 0, items, true);
  }
}
