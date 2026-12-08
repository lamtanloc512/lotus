package lotus.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.ScrollAnchor;

/**
 * Scroll geometry, pure: how far a scrolling box can scroll, and the frame on screen once scroll
 * offsets apply.
 *
 * <p>Layout ignores scrolling: a scrolling column lays its children out at their natural heights,
 * past its bottom edge if they need the room. {@link #place} then gives the frame on screen: the
 * same tree with each scrolling box's {@link Offsets}, which move its descendants up by its offset
 * where they are drawn and hit. Boxes keep their own bounds, so a scrolling box is its viewport;
 * anything moved outside it is clipped by the painter and cannot be hit ({@link HitTest} only
 * descends into a child inside its parent).
 *
 * <p>A box that scrolls sideways ({@link lotus.api.Style#scrollX}) keeps its offset under {@link
 * #across} of its id, in the same map: its descendants move left by it.
 *
 * <p>{@link #apply} copies the tree with every box at its place on screen: what a frame with
 * offsets stands for, kept for tests and tools that read a box's bounds as on screen.
 */
public final class Scrolling {

  private Scrolling() {}

  /** The scroll anchor of {@code box}, if it scrolls. */
  public static Optional<ScrollAnchor> anchor(LayoutBox<?> box) {
    return box.content() instanceof Node.Box<?> b ? b.style().scrollY() : Optional.empty();
  }

  /** Whether {@code box} scrolls sideways. */
  public static boolean sideways(LayoutBox<?> box) {
    return box.content() instanceof Node.Box<?> b && b.style().scrollsX();
  }

  /**
   * The key of {@code id}'s sideways offset in a map of offsets: the index -1, which no child has.
   */
  public static NodeId across(NodeId id) {
    return id.child(-1);
  }

  /**
   * The key of editor {@code id}'s glide in a map of offsets, the motion a stepped wheel starts:
   * the index -2, which no child has.
   */
  static NodeId glide(NodeId id) {
    return id.child(-2);
  }

  /** The editor whose glide {@code key} is, or null when it is no glide's key. */
  static NodeId glided(NodeId key) {
    return Integer.valueOf(-2).equals(key.last()) ? key.parent() : null;
  }

  /**
   * The key of editor {@code id}'s minimap offset in a map of offsets: how far its miniature is
   * drawn from where the editor's scroll puts it, held while a press keeps it still and easing to 0
   * after. The index -3, which no child has.
   */
  static NodeId mini(NodeId id) {
    return id.child(-3);
  }

  /** The editor whose minimap offset {@code key} is, or null when it is no such key. */
  static NodeId minied(NodeId key) {
    return Integer.valueOf(-3).equals(key.last()) ? key.parent() : null;
  }

  /**
   * How far past its content's ends a box that pans ({@link lotus.api.Style#pans}) can be pushed,
   * sideways when {@code across}: half its own width or height, so an edge of what it shows comes
   * as far as its middle and the content never leaves it. 0 for a box that does not pan. Its
   * offsets run over the content plus this much at each end; one at {@code slack} shows the content
   * where it is laid out, and that is where it opens.
   */
  public static float slack(LayoutBox<?> box, boolean across) {
    return box.content() instanceof Node.Box<?> b && b.style().pans().orElse(false)
        ? (across ? box.bounds().width() : box.bounds().height()) / 2
        : 0;
  }

  /**
   * How far {@code box} can scroll sideways: how much its content (children plus right padding)
   * reaches past its right edge. 0 when everything fits or the box does not scroll sideways.
   */
  public static float maxOffsetX(LayoutBox<?> box) {
    if (!sideways(box) || box.children().isEmpty()) {
      return 0;
    }
    float right = Float.NEGATIVE_INFINITY;
    for (var child : box.children()) {
      right = Math.max(right, child.bounds().right());
    }
    var pad = ((Node.Box<?>) box.content()).style().padding().orElse(Insets.ZERO);
    return Math.max(0, right + pad.right() - box.bounds().right()) + 2 * slack(box, true);
  }

  /**
   * How far {@code box} can scroll: how much its content (children plus bottom padding) reaches
   * below its bottom edge, laid out unscrolled. 0 when everything fits or the box does not scroll.
   */
  public static float maxOffset(LayoutBox<?> box) {
    if (anchor(box).isEmpty() || box.children().isEmpty()) {
      return 0;
    }
    float bottom = Float.NEGATIVE_INFINITY;
    for (var child : box.children()) {
      bottom = Math.max(bottom, child.bounds().bottom());
    }
    var pad = ((Node.Box<?>) box.content()).style().padding().orElse(Insets.ZERO);
    return Math.max(0, bottom + pad.bottom() - box.bounds().bottom()) + 2 * slack(box, false);
  }

  /**
   * The scrolling boxes of {@code measured}, either way (laid out unscrolled), with their ids, in
   * tree order. Worked out once per tree; the map cannot be changed.
   *
   * @return id to box
   */
  public static <M> Map<NodeId, LayoutBox<M>> boxes(Measured<M> measured) {
    return measured.scrolling(() -> {
      var out = new LinkedHashMap<NodeId, LayoutBox<M>>();
      collect(measured.root(), NodeId.ROOT, out);
      return out;
    });
  }

  /**
   * The frame on screen: {@code measured} as laid out, with each scrolling box's offset in {@code
   * offsets} and its {@link #across} offset (missing ids: 0). Offsets are used as given; clamp them
   * first. The tree is not copied: the frame shares its root, its index and its scrolling boxes
   * with {@code measured}, and asking again with the same offsets gives the same frame.
   */
  public static <M> Measured<M> place(Measured<M> measured, Map<NodeId, Float> offsets) {
    Objects.requireNonNull(offsets, "offsets");
    var laid = measured.laidOut();
    return laid.shifted(offsets, () -> Offsets.of(boxes(laid), offsets));
  }

  /**
   * {@code measured} copied with each scrolling box's content moved up by its offset in {@code
   * offsets}, and left by its {@link #across} offset (missing ids: 0): every box at its place on
   * screen, with no offsets. A frame's offsets ({@link #place}) stand for this copy; boxes a scroll
   * does not move are shared.
   */
  public static <M> Measured<M> apply(Measured<M> measured, Map<NodeId, Float> offsets) {
    Objects.requireNonNull(offsets, "offsets");
    var laid = measured.laidOut();
    if (offsets.values().stream().allMatch(o -> o == 0)) {
      return laid;
    }
    return new Measured<>(laid.viewport(), shift(laid.root(), NodeId.ROOT, 0, 0, offsets));
  }

  /**
   * {@code frame} copied with every box at its place on screen ({@link #apply} with its offsets).
   */
  public static <M> Measured<M> copy(Measured<M> frame) {
    return apply(frame, frame.offsets().byId());
  }

  @SuppressWarnings("unchecked")
  private static <M> LayoutBox<M> shift(
      LayoutBox<M> box, NodeId id, float dx, float dy, Map<NodeId, Float> offsets) {
    float innerY = dy + offset(offsets, id);
    float innerX = sideways(box) ? dx + offset(offsets, across(id)) : dx;
    var old = box.children();
    LayoutBox<M>[] moved = null;
    for (int i = 0; i < old.size(); i++) {
      var child = old.get(i);
      var next = shift(child, id.child(step(child, i)), innerX, innerY, offsets);
      if (next != child && moved == null) {
        moved = old.toArray(LayoutBox[]::new);
      }
      if (moved != null) {
        moved[i] = next;
      }
    }
    if (dx == 0 && dy == 0 && moved == null) {
      return box;
    }
    var b = box.bounds();
    var bounds = dx == 0 && dy == 0 ? b : new Rect(b.x() - dx, b.y() - dy, b.width(), b.height());
    return new LayoutBox<>(box.node(), bounds, moved == null ? old : List.of(moved));
  }

  private static float offset(Map<NodeId, Float> offsets, NodeId id) {
    var known = offsets.get(id);
    return known == null ? 0 : known;
  }

  private static <M> void collect(LayoutBox<M> box, NodeId id, Map<NodeId, LayoutBox<M>> out) {
    if (anchor(box).isPresent() || sideways(box)) {
      out.put(id, box);
    }
    for (int i = 0; i < box.children().size(); i++) {
      var child = box.children().get(i);
      collect(child, id.child(step(child, i)), out);
    }
  }

  static Object step(LayoutBox<?> child, int index) {
    return child.node() instanceof Node.Keyed<?> k ? k.key() : index;
  }
}
