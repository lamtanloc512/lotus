package lotus.pad;

import java.util.ArrayList;
import java.util.Arrays;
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
 * a restart shows the same. A block draws one surface ({@link Surface#named}, or the surface a
 * block cut short reads as so far); it is {@link Lock.Sent} by the first later message of the user
 * that is a UI action on that surface ({@link GenUi#acted}) unless a later block draws the surface
 * before that message, then it is {@link Lock.Stale}; with no such message it is {@link Lock.Stale}
 * when a later block draws the surface, else {@link Lock.Live}. So each action answers the newest
 * block of its surface before it, and only the newest unanswered block of a surface is live. The
 * requests waiting to be sent ({@link #of(Session, List)}) count as messages after the last item.
 *
 * <p>Value type (FP core): {@link #then} folds one item in, {@link #waiting} one waiting request.
 * Folds made from one another share append-only logs (local mutation, never seen from outside), so
 * folding an item costs the same however long the session is. {@link #of(Session, List)} keeps, per
 * session, a fold at each settled user message, steer and reply; a frame folds only the items after
 * the newest one still in place.
 *
 * <p>Laws ({@code AnswersLawsTest}): a block is sent exactly when an action on its surface comes
 * after it with no block of its surface between, by that action's name; an action on another
 * surface changes no lock; appending items never unlocks a block; only the newest unanswered block
 * of a surface is live; the kept fold is the fold, whatever edits come between calls.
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

  /** An action on {@code surface} named {@code name}, sent as item {@code at}. */
  private record Act(int at, String surface, String name) {}

  /** Where a waiting request stands: after every item. */
  private static final int WAITING = Integer.MAX_VALUE;

  /** Growable indices into a log, ascending. */
  private static final class Ints {
    private int[] values = new int[4];
    private int size;

    void add(int value) {
      if (size == values.length) {
        values = Arrays.copyOf(values, size * 2);
      }
      values[size++] = value;
    }
  }

  /**
   * The blocks and actions of folds made from one another, in order, with each surface's places in
   * them. A fold sees the first {@code blocks} and {@code acts} of them; a fold that appends what
   * is already next shares them, any other append copies the part it sees.
   */
  private static final class Logs {
    private final ArrayList<Block> blocks = new ArrayList<>();
    private final ArrayList<Act> acts = new ArrayList<>();
    private final HashMap<String, Ints> blocksOf = new HashMap<>();
    private final HashMap<String, Ints> actsOf = new HashMap<>();

    void add(Block b) {
      blocksOf.computeIfAbsent(b.surface(), x -> new Ints()).add(blocks.size());
      blocks.add(b);
    }

    void add(Act a) {
      actsOf.computeIfAbsent(a.surface(), x -> new Ints()).add(acts.size());
      acts.add(a);
    }

    Logs prefix(int blockCount, int actCount) {
      var out = new Logs();
      for (int i = 0; i < blockCount; i++) {
        out.add(blocks.get(i));
      }
      for (int i = 0; i < actCount; i++) {
        out.add(acts.get(i));
      }
      return out;
    }
  }

  private final Logs logs;
  private final int blockCount;
  private final int actCount;

  private Answers(Logs logs, int blockCount, int actCount) {
    this.logs = logs;
    this.blockCount = blockCount;
    this.actCount = actCount;
  }

  /** Nothing folded yet. */
  static final Answers NONE = new Answers(new Logs(), 0, 0);

  /** What a fold has seen: its logs, by identity, and how far into them it sees. */
  private record Key(Logs logs, int blocks, int acts) {}

  /**
   * A value for a view to be keyed on, so it is drawn again only when some lock may differ: folds
   * with equal keys hold the same blocks and actions (folds that hold the same may still have keys
   * that differ, after one of them copied its logs). A fold carried on from the one before, with
   * nothing new, has the same key.
   */
  Object key() {
    return new Key(logs, blockCount, actCount);
  }

  /** Every block folded in, in order. */
  List<Block> blocks() {
    synchronized (logs) {
      return List.copyOf(logs.blocks.subList(0, blockCount));
    }
  }

  /** What {@code b} takes. */
  Lock lock(Block b) {
    Block next;
    Act act;
    synchronized (logs) {
      next = nextBlock(b);
      act = firstAct(b.surface(), b.spot().at());
    }
    if (act != null) {
      return next == null || next.spot().at() > act.at() ? new Lock.Sent(act.name()) : STALE;
    }
    return next == null ? LIVE : STALE;
  }

  private Block nextBlock(Block b) {
    var of = logs.blocksOf.get(b.surface());
    if (of == null) {
      return null;
    }
    int lo = 0, hi = of.size;
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (of.values[mid] < blockCount
          && logs.blocks.get(of.values[mid]).spot().compareTo(b.spot()) <= 0) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo < of.size && of.values[lo] < blockCount ? logs.blocks.get(of.values[lo]) : null;
  }

  private Act firstAct(String surface, int after) {
    var of = logs.actsOf.get(surface);
    if (of == null) {
      return null;
    }
    int lo = 0, hi = of.size;
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (of.values[mid] >= actCount || logs.acts.get(of.values[mid]).at() > after) {
        hi = mid;
      } else {
        lo = mid + 1;
      }
    }
    return lo < of.size && of.values[lo] < actCount ? logs.acts.get(of.values[lo]) : null;
  }

  /**
   * The locks of session {@code session}'s blocks in items {@code first} to {@code last} that take
   * no input, by block key ({@link GenUi#prefix} and the block's place): empty while all take it.
   */
  Map<String, Lock> locks(String session, int first, int last) {
    List<Block> within;
    synchronized (logs) {
      int from = from(first);
      int to = from;
      while (to < blockCount && logs.blocks.get(to).spot().at() <= last) {
        to++;
      }
      within = from == to ? List.of() : List.copyOf(logs.blocks.subList(from, to));
    }
    Map<String, Lock> out = null;
    for (var b : within) {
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
    int lo = 0, hi = blockCount;
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (logs.blocks.get(mid).spot().at() < first) {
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

  /** This fold with request {@code text} waiting to be sent, after every item. */
  Answers waiting(String text) {
    return acted(WAITING, text);
  }

  private Answers acted(int at, String text) {
    var a = GenUi.acted(text);
    return a.isEmpty() ? this : plus(new Act(at, a.get().surface(), a.get().name()));
  }

  private Answers drawn(int at, String text) {
    if (!GenUi.mayHold(text)) {
      return this;
    }
    var out = this;
    var parts = Markdown.cached(text);
    for (int i = 0; i < parts.size(); i++) {
      if (parts.get(i) instanceof Markdown.Fence f && GenUi.is(f)) {
        var surface = NAMED.get(f.text(), Answers::named);
        if (surface.isPresent()) {
          out = out.plus(new Block(new Spot(at, i), surface.get()));
        }
      }
    }
    return out;
  }

  private static Optional<String> named(String text) {
    return Surface.named(text).or(() -> Surface.partial(text, Map.of()).map(Surface::id));
  }

  private Answers plus(Block b) {
    synchronized (logs) {
      if (logs.blocks.size() == blockCount) {
        logs.add(b);
        return new Answers(logs, blockCount + 1, actCount);
      }
      if (logs.blocks.get(blockCount).equals(b)) {
        return new Answers(logs, blockCount + 1, actCount);
      }
      var copy = logs.prefix(blockCount, actCount);
      copy.add(b);
      return new Answers(copy, blockCount + 1, actCount);
    }
  }

  private Answers plus(Act a) {
    synchronized (logs) {
      if (logs.acts.size() == actCount) {
        logs.add(a);
        return new Answers(logs, blockCount, actCount + 1);
      }
      if (logs.acts.get(actCount).equals(a)) {
        return new Answers(logs, blockCount, actCount + 1);
      }
      var copy = logs.prefix(blockCount, actCount);
      copy.add(a);
      return new Answers(copy, blockCount, actCount + 1);
    }
  }

  /** The fold of {@code items}, in order. */
  static Answers of(List<Session.Item> items) {
    return of(items, List.of());
  }

  /** The fold of {@code items}, in order, then of the requests {@code waiting} to be sent. */
  static Answers of(List<Session.Item> items, List<String> waiting) {
    var out = NONE;
    for (int i = 0; i < items.size(); i++) {
      out = out.then(i, items.get(i));
    }
    for (var w : waiting) {
      out = out.waiting(w);
    }
    return out;
  }

  private static final Memo<String, Optional<String>> NAMED =
      new Memo<>(1024, 4_000_000, String::length);

  /** The fold of the items up to and including item {@code at}, which was {@code item}. */
  private record Check(int at, Session.Item item, Answers through, Check before) {}

  /**
   * A session's newest settled fold, and the fold of all its items and the requests waiting when
   * they were {@code seen} and {@code waiting}.
   */
  private record Kept(Check last, List<Session.Item> seen, List<String> waiting, Answers whole) {}

  private static final int SESSIONS = 64;

  private static final Map<String, Kept> KEPT =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Kept> eldest) {
          return size() > SESSIONS;
        }
      };

  /**
   * The fold of {@code s}'s items and then of the requests {@code waiting} to be sent ({@link
   * #of(List, List)}). Kept while both are the same; else carried on from the newest kept fold at a
   * settled user message, steer or reply that is still the same instance at the same place. Only
   * the steers at the end and a reply just before them, or last, may still change, so they are
   * folded again on every call and never kept. A summary or any item put in before a kept place
   * moves it, which drops that fold for an older one. Contract: an item instance stands at one
   * place of a transcript only.
   */
  static Answers of(Session s, List<String> waiting) {
    var items = s.items();
    Kept kept;
    synchronized (KEPT) {
      kept = KEPT.get(s.id());
    }
    if (kept != null && kept.seen() == items && kept.waiting().equals(waiting)) {
      return kept.whole();
    }
    int settled = settled(items);
    var check = kept == null ? null : kept.last();
    while (check != null && !(check.at() < settled && items.get(check.at()) == check.item())) {
      check = check.before();
    }
    var base = check == null ? NONE : check.through();
    for (int i = check == null ? 0 : check.at() + 1; i < settled; i++) {
      var item = items.get(i);
      if (anchors(item)) {
        base = base.then(i, item);
        check = new Check(i, item, base, check);
      }
    }
    var whole = base;
    for (int i = settled; i < items.size(); i++) {
      whole = whole.then(i, items.get(i));
    }
    for (var w : waiting) {
      whole = whole.waiting(w);
    }
    synchronized (KEPT) {
      KEPT.put(s.id(), new Kept(check, items, List.copyOf(waiting), whole));
    }
    return whole;
  }

  /** {@link #of(Session, List)} with no request waiting. */
  static Answers of(Session s) {
    return of(s, List.of());
  }

  private static boolean anchors(Session.Item item) {
    return item instanceof Session.User
        || item instanceof Session.Steer
        || item instanceof Session.Reply;
  }

  /** Where the items that may still change begin: the steers at the end and a reply before them. */
  private static int settled(List<Session.Item> items) {
    int at = items.size();
    while (at > 0 && items.get(at - 1) instanceof Session.Steer) {
      at--;
    }
    return at > 0 && items.get(at - 1) instanceof Session.Reply ? at - 1 : at;
  }
}
