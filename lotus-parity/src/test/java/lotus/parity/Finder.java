package lotus.parity;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.api.Node;
import lotus.core.LayoutBox;
import lotus.core.Rect;

/**
 * Where a region stands in one app's placed tree: a box found by what it holds (a key, a text, an
 * icon), or the nearest box around one that has some shape. Finding by the tree, not by
 * coordinates, keeps a region the same region when the window around it moves. Pure.
 */
@FunctionalInterface
interface Finder {

  /** The region's bounds in {@code root}, in points; empty when the app does not draw it. */
  Optional<Rect> find(LayoutBox<?> root);

  /** Never found: the app has no such region. */
  Finder NONE = root -> Optional.empty();

  /** The first box, in reading order, whose key's text passes {@code key}. */
  static Finder key(Predicate<String> key) {
    return root -> first(root, b -> keyOf(b).filter(key).isPresent()).map(LayoutBox::bounds);
  }

  /** The first box whose key's text is {@code key}. */
  static Finder key(String key) {
    return key(key::equals);
  }

  /** The first box whose key's text starts with {@code prefix}. */
  static Finder keyStarting(String prefix) {
    return key(k -> k.startsWith(prefix));
  }

  /**
   * The innermost box around the first box {@code inner} finds (that box included) whose bounds
   * pass {@code shape}.
   */
  static Finder around(Predicate<LayoutBox<?>> inner, Predicate<Rect> shape) {
    return root -> {
      var path = pathTo(root, inner);
      for (int i = path.size() - 1; i >= 0; i--) {
        if (shape.test(path.get(i).bounds())) {
          return Optional.of(path.get(i).bounds());
        }
      }
      return Optional.empty();
    };
  }

  /**
   * The first box, in reading order, inside the first box {@code outer} finds (that box left out)
   * that passes {@code inner}.
   */
  static Finder inside(Predicate<LayoutBox<?>> outer, Predicate<LayoutBox<?>> inner) {
    return root ->
        first(root, outer)
            .flatMap(o ->
                o.children().stream()
                    .map(c -> first(c, inner))
                    .flatMap(Optional::stream)
                    .findFirst())
            .map(LayoutBox::bounds);
  }

  /** The first box whose key's text passes {@code key} and that holds the text {@code content}. */
  static Finder keyedHolding(Predicate<String> key, String content) {
    return root ->
        first(root, b -> keyed(key).test(b) && first(b, text(content)).isPresent())
            .map(LayoutBox::bounds);
  }

  /** A box whose bounds pass {@code shape}. */
  static Predicate<LayoutBox<?>> shaped(Predicate<Rect> shape) {
    return b -> shape.test(b.bounds());
  }

  /** A box holding exactly the text {@code content}. */
  static Predicate<LayoutBox<?>> text(String content) {
    return b -> b.content() instanceof Node.Text<?> t && t.content().equals(content);
  }

  /** A box holding a text that starts with {@code prefix}. */
  static Predicate<LayoutBox<?>> textStarting(String prefix) {
    return b -> b.content() instanceof Node.Text<?> t && t.content().startsWith(prefix);
  }

  /** A box whose key's text passes {@code key}. */
  static Predicate<LayoutBox<?>> keyed(Predicate<String> key) {
    return b -> keyOf(b).filter(key).isPresent();
  }

  /** The text of {@code box}'s key, if it is keyed. */
  static Optional<String> keyOf(LayoutBox<?> box) {
    return box.node() instanceof Node.Keyed<?> k
        ? Optional.of(String.valueOf(k.key().value()))
        : Optional.empty();
  }

  /** The first box, in reading order, that passes {@code test}. */
  static Optional<LayoutBox<?>> first(LayoutBox<?> root, Predicate<LayoutBox<?>> test) {
    var path = pathTo(root, test);
    return path.isEmpty() ? Optional.empty() : Optional.of(path.getLast());
  }

  /** The boxes from {@code root} down to the first that passes {@code test}; empty if none. */
  static List<LayoutBox<?>> pathTo(LayoutBox<?> root, Predicate<LayoutBox<?>> test) {
    var path = new ArrayList<LayoutBox<?>>();
    return walk(root, test, path) ? path : List.of();
  }

  private static boolean walk(
      LayoutBox<?> box, Predicate<LayoutBox<?>> test, List<LayoutBox<?>> path) {
    path.add(box);
    if (test.test(box)) {
      return true;
    }
    for (var child : box.children()) {
      if (walk(child, test, path)) {
        return true;
      }
    }
    path.removeLast();
    return false;
  }
}
