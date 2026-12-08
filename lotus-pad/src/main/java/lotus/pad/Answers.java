package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.a2ui.Surface;
import lotus.agent.Session;
import lotus.pad.markdown.Markdown;
import lotus.pad.text.Memo;

/**
 * Which UI blocks of a conversation still take input (ADR 0097), read from the transcript alone, so
 * a restart shows the same. A block draws one surface ({@link Surface#named}); it is {@link
 * Lock.Sent} when a later message of the user is a UI action on that surface ({@link GenUi#acted}),
 * else {@link Lock.Stale} when a later block draws the same surface, else {@link Lock.Live}. So
 * only the newest unanswered block of a surface is live. Value type (FP core): {@link #then} folds
 * one item in; {@link #of(Session)} keeps the fold of all but a session's last item, so a frame
 * folds only what was added since and the last item, however long the session.
 *
 * <p>Laws ({@code AnswersLawsTest}): a block with no later action on its surface is not sent; a
 * later action on its surface sends it; an action on another surface does not; appending items
 * never unlocks a block; the kept fold is the fold.
 */
final class Answers {

  /** What a block takes. */
  sealed interface Lock {
    /** Input, as drawn: the newest block of its surface, not answered. */
    record Live() implements Lock {}

    /** Nothing: a later action on its surface, named {@code action}, answered it. */
    record Sent(String action) implements Lock {}

    /** Nothing: a later block draws its surface again. */
    record Stale() implements Lock {}
  }

  private static final Lock LIVE = new Lock.Live();

  private static final Lock STALE = new Lock.Stale();

  /** Where a block stands: its item, and its place among the item's Markdown blocks. */
  record Spot(int at, int index) implements Comparable<Spot> {
    @Override
    public int compareTo(Spot o) {
      return at != o.at ? Integer.compare(at, o.at) : Integer.compare(index, o.index);
    }
  }

  /** A UI block: where it stands and the surface it draws. */
  record Block(Spot spot, String surface) {}

  /** The last action on a surface: the item it is and its name. */
  private record Acted(int at, String action) {}

  /** Nothing folded yet. */
  static final Answers NONE = new Answers(Map.of(), Map.of(), List.of());

  private final Map<String, Acted> acted;
  private final Map<String, Spot> drawn;
  private final List<Block> blocks;

  private Answers(Map<String, Acted> acted, Map<String, Spot> drawn, List<Block> blocks) {
    this.acted = acted;
    this.drawn = drawn;
    this.blocks = blocks;
  }

  /** Every block folded in, in order. */
  List<Block> blocks() {
    return blocks;
  }

  /** What {@code b} takes. */
  Lock lock(Block b) {
    var a = acted.get(b.surface());
    if (a != null && a.at() > b.spot().at()) {
      return new Lock.Sent(a.action());
    }
    var d = drawn.get(b.surface());
    return d != null && d.compareTo(b.spot()) > 0 ? STALE : LIVE;
  }

  /**
   * The locks of session {@code session}'s blocks in items {@code first} to {@code last} that take
   * no input, by block key ({@link GenUi#prefix} and the block's place): empty while all take it.
   */
  Map<String, Lock> locks(String session, int first, int last) {
    Map<String, Lock> out = null;
    for (int i = from(first); i < blocks.size() && blocks.get(i).spot().at() <= last; i++) {
      var b = blocks.get(i);
      var lock = lock(b);
      if (lock != LIVE) {
        if (out == null) {
          out = new HashMap<>();
        }
        out.put(GenUi.prefix(session, b.spot().at()) + b.spot().index(), lock);
      }
    }
    return out == null ? Map.of() : Map.copyOf(out);
  }

  private int from(int first) {
    int lo = 0, hi = blocks.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (blocks.get(mid).spot().at() < first) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo;
  }

  /** This fold with item {@code item}, at {@code at}, after every item folded so far. */
  Answers then(int at, Session.Item item) {
    return switch (item) {
      case Session.User(var text) -> acted(at, text);
      case Session.Steer steer -> acted(at, steer.text());
      case Session.Reply(var _, var text) -> drawn(at, text);
      default -> this;
    };
  }

  private Answers acted(int at, String text) {
    var a = GenUi.acted(text);
    if (a.isEmpty()) {
      return this;
    }
    var next = new HashMap<>(acted);
    next.put(a.get().surface(), new Acted(at, a.get().name()));
    return new Answers(Map.copyOf(next), drawn, blocks);
  }

  private Answers drawn(int at, String text) {
    if (!GenUi.mayHold(text)) {
      return this;
    }
    var found = new ArrayList<Block>();
    var parts = Markdown.cached(text);
    for (int i = 0; i < parts.size(); i++) {
      if (parts.get(i) instanceof Markdown.Fence f && GenUi.is(f)) {
        var surface = NAMED.get(f.text(), Surface::named);
        if (surface.isPresent()) {
          found.add(new Block(new Spot(at, i), surface.get()));
        }
      }
    }
    if (found.isEmpty()) {
      return this;
    }
    var nextDrawn = new HashMap<>(drawn);
    var nextBlocks = new ArrayList<>(blocks);
    for (var b : found) {
      nextDrawn.put(b.surface(), b.spot());
      nextBlocks.add(b);
    }
    return new Answers(acted, Map.copyOf(nextDrawn), List.copyOf(nextBlocks));
  }

  /** The fold of {@code items}, in order. */
  static Answers of(List<Session.Item> items) {
    var out = NONE;
    for (int i = 0; i < items.size(); i++) {
      out = out.then(i, items.get(i));
    }
    return out;
  }

  private static final Memo<String, Optional<String>> NAMED =
      new Memo<>(1024, 4_000_000, String::length);

  /**
   * The fold of a session's items before {@code upto}, the last of which is {@code last}; and the
   * fold of all of them, {@code whole}, when they were the list {@code seen}.
   */
  private record Kept(
      int upto, Session.Item last, Answers answers, List<Session.Item> seen, Answers whole) {}

  private static final int SESSIONS = 64;

  private static final Map<String, Kept> KEPT =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Kept> eldest) {
          return size() > SESSIONS;
        }
      };

  /**
   * The fold of {@code s}'s items ({@link #of(List)}): kept while the session's list of items is
   * the same instance, else carried on from the fold of all but the last item asked last time, as
   * long as the item that fold ended on is still there; earlier items never change without that one
   * changing too.
   */
  static Answers of(Session s) {
    var items = s.items();
    int n = items.size();
    if (n == 0) {
      return NONE;
    }
    Kept kept;
    synchronized (KEPT) {
      kept = KEPT.get(s.id());
    }
    if (kept != null && kept.seen() == items) {
      return kept.whole();
    }
    boolean carried = kept != null && kept.upto() <= n - 1 && holds(items, kept);
    int from = carried ? kept.upto() : 0;
    var base = carried ? kept.answers() : NONE;
    for (int i = from; i < n - 1; i++) {
      base = base.then(i, items.get(i));
    }
    var whole = base.then(n - 1, items.get(n - 1));
    var next = new Kept(n - 1, n > 1 ? items.get(n - 2) : null, base, items, whole);
    synchronized (KEPT) {
      KEPT.put(s.id(), next);
    }
    return whole;
  }

  private static boolean holds(List<Session.Item> items, Kept kept) {
    if (kept.upto() == 0) {
      return true;
    }
    var item = items.get(kept.upto() - 1);
    return item == kept.last() || item.equals(kept.last());
  }
}
