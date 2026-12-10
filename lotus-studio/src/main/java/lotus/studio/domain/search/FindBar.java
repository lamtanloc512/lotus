package lotus.studio.domain.search;

import java.util.Objects;

/**
 * The find bar over the shown file: whether it is open, whether its replace row shows, what it
 * finds and what replaces it. Value type.
 *
 * @param open whether the bar shows
 * @param replacing whether its replace row shows
 * @param find the find text and its options
 * @param replace what replaces a match
 */
public record FindBar(boolean open, boolean replacing, Search.Find find, String replace) {

  /** Closed, nothing typed. */
  public static final FindBar CLOSED = new FindBar(false, false, Search.Find.EMPTY, "");

  public FindBar {
    Objects.requireNonNull(find, "find");
    Objects.requireNonNull(replace, "replace");
  }

  public FindBar open(boolean o) {
    return new FindBar(o, replacing, find, replace);
  }

  public FindBar replacing(boolean r) {
    return new FindBar(open, r, find, replace);
  }

  public FindBar find(Search.Find f) {
    return new FindBar(open, replacing, f, replace);
  }

  public FindBar replace(String r) {
    return new FindBar(open, replacing, find, r);
  }
}
