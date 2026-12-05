package lotus.pad;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Next;

/**
 * Split panes (task 2.7): the editor area as a tree of panes, each a {@link Leaf} that shows some of the open
 * tabs, split in two along an axis by a {@link Split}. Value type, pure.
 *
 * <p>The model's tab list stays the one list of open tabs and its active tab is the focused pane's; a pane holds
 * the ids of the tabs it shows, in the tab list's order. After each message {@link #sync} brings the tree in line
 * with the tabs: closed tabs leave every pane, a pane that loses its last tab goes and its neighbour takes its
 * room, a tab made active joins the focused pane, and a tab in no pane joins it too. One tab can be in two panes
 * (Split Right shows the same file beside itself); the runtime keeps each pane's caret and scroll apart, since
 * each pane's editor has its own key.
 *
 * <p>A tab dragged over a pane's editor can split it (drag to split): its edges are drop zones ({@link Zone}), and
 * dropping on one puts the tab in a new pane on that side ({@link #splitAt}); the middle moves it into the pane.
 * While a tab is dragged, {@link #drop} says so and where it would land, so the view can lay the zones out and show
 * the landing; it is the drag's alone and goes when the drag ends.
 *
 * @param root    the tree
 * @param focused the id of the focused leaf
 * @param drop    the tab being dragged, if one is, and where it would land now
 */
record Panes(Pane root, int focused, Optional<Drop> drop, Dock dock) {

    Panes {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(drop, "drop");
        Objects.requireNonNull(dock, "dock");
    }

    /** Nothing in the bottom panel. */
    Panes(Pane root, int focused, Optional<Drop> drop) {
        this(root, focused, drop, Dock.EMPTY);
    }

    /** No tab being dragged, nothing in the bottom panel. */
    Panes(Pane root, int focused) {
        this(root, focused, Optional.empty());
    }

    /** These panes' bottom panel with {@code root} and {@code focused}. */
    private Panes with(Pane root, int focused) {
        return new Panes(root, focused, Optional.empty(), dock);
    }

    private Panes with(Pane root, int focused, Optional<Drop> drop) {
        return new Panes(root, focused, drop, dock);
    }

    /** The id messages give the bottom panel where they name a pane ({@link In}, {@link DragTab}). */
    static final int DOCK = -2;

    /**
     * The tabs of the editor area shown in the panel under it, beside its terminals ({@link Terminals}): kept out of
     * every pane, in the tab list's order, and the one it shows ({@code -1}: a terminal shows). A tab there is still
     * one of the open tabs, edited, saved and closed as any; it is the active tab while the panel's own is focused.
     *
     * @param tabs  the documents in the panel, by id
     * @param shown the one it shows, or {@code -1}
     */
    record Dock(List<Integer> tabs, int shown) {
        static final Dock EMPTY = new Dock(List.of(), -1);

        Dock {
            tabs = List.copyOf(tabs);
            shown = tabs.contains(shown) ? shown : -1;
        }
    }

    /** These panes with {@code d} as the bottom panel. */
    Panes dock(Dock d) {
        return d.equals(dock) ? this : new Panes(root, focused, drop, d);
    }

    /**
     * Document {@code doc} moved to the bottom panel, which shows it: it leaves every pane (a pane left empty goes),
     * and the focus stays on a pane of the editor area.
     */
    Panes toDock(int doc) {
        return toDock(doc, Optional.empty());
    }

    /**
     * Document {@code doc} moved to the bottom panel before its tab {@code before} (after the last when empty, or when
     * {@code before} is not there), which shows it; a tab already there moves to that place.
     */
    Panes toDock(int doc, Optional<Integer> before) {
        var out = this;
        for (var l : holding(doc)) {
            out = out.dropFrom(l.id(), doc);
        }
        var tabs = new ArrayList<>(dock.tabs());
        tabs.remove(Integer.valueOf(doc));
        int at = before.filter(b -> b != doc).map(tabs::indexOf).filter(i -> i >= 0).orElse(tabs.size());
        tabs.add(at, doc);
        return out.dock(new Dock(tabs, doc));
    }

    /** Document {@code doc} out of the bottom panel and shown in the focused pane. */
    Panes fromDock(int doc) {
        var rest = dock.tabs().stream().filter(t -> t != doc).toList();
        int shown = dock.shown() != doc ? dock.shown() : neighbour(dock.tabs(), doc, rest);
        var out = dock(new Dock(rest, shown));
        return out.show(out.focusedLeaf().id(), doc);
    }

    /** One pane, showing nothing yet. */
    static final Panes ONE = new Panes(new Leaf(0, List.of(), -1), 0);

    /** A node of the tree. */
    sealed interface Pane permits Leaf, Split {
        int id();
    }

    /**
     * A pane: the tabs it holds, by document id, and the one it shows ({@code -1} for none).
     */
    record Leaf(int id, List<Integer> tabs, int shown) implements Pane {
        Leaf {
            tabs = List.copyOf(tabs);
        }
    }

    /**
     * Two panes side by side ({@link Axis#ROW}) or one over the other ({@link Axis#COLUMN}); {@code ratio} is the
     * first's share of the room, from {@link #MIN} to {@code 1 - MIN}.
     */
    record Split(int id, Axis axis, float ratio, Pane first, Pane second) implements Pane {
        Split {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            ratio = Float.isNaN(ratio) ? 0.5f : Math.max(MIN, Math.min(1 - MIN, ratio));
        }
    }

    /** The least share of a split a pane keeps. */
    static final float MIN = 0.1f;

    // ---- reading --------------------------------------------------------------------------------------

    /** The leaves, first to last (left to right, top to bottom). */
    List<Leaf> leaves() {
        var out = new ArrayList<Leaf>();
        collect(root, out);
        return out;
    }

    private static void collect(Pane p, List<Leaf> out) {
        switch (p) {
            case Leaf l -> out.add(l);
            case Split s -> {
                collect(s.first(), out);
                collect(s.second(), out);
            }
        }
    }

    Optional<Leaf> leaf(int id) {
        return leaves().stream().filter(l -> l.id() == id).findFirst();
    }

    /** The focused leaf (the first when the focus names none). */
    Leaf focusedLeaf() {
        return leaf(focused).orElse(leaves().getFirst());
    }

    /** More than one pane. */
    boolean split() {
        return root instanceof Split;
    }

    /** The leaves that hold document {@code doc}. */
    List<Leaf> holding(int doc) {
        return leaves().stream().filter(l -> l.tabs().contains(doc)).toList();
    }

    /**
     * The leaf other than {@code except} that holds one of {@code docs}: the first that shows one of them, else the
     * first that holds one, in the leaves' order. Empty when no other leaf holds any.
     */
    Optional<Leaf> holder(java.util.Collection<Integer> docs, int except) {
        var holding = leaves().stream().filter(l -> l.id() != except && l.tabs().stream().anyMatch(docs::contains)).toList();
        return holding.stream().filter(l -> docs.contains(l.shown())).findFirst().or(() -> holding.stream().findFirst());
    }

    private int nextId() {
        return maxId(root) + 1;
    }

    private static int maxId(Pane p) {
        return switch (p) {
            case Leaf l -> l.id();
            case Split s -> Math.max(s.id(), Math.max(maxId(s.first()), maxId(s.second())));
        };
    }

    // ---- changes --------------------------------------------------------------------------------------

    /** The focused pane split along {@code axis}: a new pane after it shows its tab and takes the focus. */
    Panes splitFocused(Axis axis) {
        var at = focusedLeaf();
        int split = nextId();
        var fresh = new Leaf(split + 1, at.shown() < 0 ? List.of() : List.of(at.shown()), at.shown());
        return with(replace(root, at.id(), l -> new Split(split, axis, 0.5f, l, fresh)), fresh.id());
    }

    /**
     * {@code count} panes of equal size side by side ({@link Axis#ROW}) or stacked ({@link Axis#COLUMN}), in place
     * of every pane: each other pane holds and shows one of the open tabs ({@code open}, by id) after {@code shown},
     * or {@code shown} again when there are no more, and the first holds the rest and shows {@code shown}, so a tab
     * is in one pane while there are enough. The first is focused. With no tab open, or a count of one, a single
     * pane.
     */
    static Panes layout(int count, Axis axis, List<Integer> open, int shown) {
        if (open.isEmpty() || count <= 1) {
            return new Panes(new Leaf(0, open, open.isEmpty() ? -1 : shown), 0);
        }
        var others = new ArrayList<Integer>();
        int from = Math.max(0, open.indexOf(shown));
        for (int i = 1; i < open.size() && others.size() < count - 1; i++) {
            others.add(open.get((from + i) % open.size()));
        }
        while (others.size() < count - 1) {
            others.add(shown);
        }
        int id = 0;
        var leaves = new ArrayList<Pane>();
        leaves.add(new Leaf(id++, open.stream().filter(t -> t == shown || !others.contains(t)).toList(), shown));
        for (var doc : others) {
            leaves.add(new Leaf(id++, List.of(doc), doc));
        }
        Pane tree = leaves.getLast();
        for (int i = leaves.size() - 2; i >= 0; i--) {
            tree = new Split(id++, axis, 1f / (leaves.size() - i), leaves.get(i), tree);
        }
        return new Panes(tree, 0);
    }

    /** The panes after {@link #beside}, and the leaf it found. */
    record Beside(Panes panes, int leaf) {
    }

    /**
     * The leaf to show something in beside leaf {@code from}, with the focus kept on {@code from}: the first other
     * leaf, or, with a single pane, a new one split off to its right (it shows what {@code from} shows until
     * something replaces it).
     */
    Beside beside(int from) {
        var other = leaves().stream().filter(l -> l.id() != from).findFirst();
        if (other.isPresent()) {
            return new Beside(focus(from), other.get().id());
        }
        var split = focus(from).splitFocused(Axis.ROW);
        return new Beside(split.with(split.root(), from), split.focused());
    }

    /** The focus on leaf {@code id}, if there is one. */
    Panes focus(int id) {
        return leaf(id).isPresent() ? with(root, id) : this;
    }

    /** The leaf after the focused one, the first after the last. */
    Panes focusNext(int delta) {
        var all = leaves();
        int i = all.indexOf(focusedLeaf());
        return with(root, all.get(Math.floorMod(i + delta, all.size())).id());
    }

    /** The least width (or height) a pane keeps when its divider is dragged, in logical pixels. */
    static final float PANE_MIN = 160;

    /**
     * {@code ratio} kept in the range that leaves each side of a split {@code size} pixels across at least
     * {@link #PANE_MIN}, or half each when it has less than twice that; {@code size <= 0} (not known) keeps
     * a twentieth of it on each side. So a divider dragged to the edge stops short of it.
     */
    static float clampRatio(float ratio, float size) {
        float least = size <= 0 ? 0.05f : Math.min(PANE_MIN / size, 0.5f);
        return Math.clamp(ratio, least, 1 - least);
    }

    /** Split {@code id} giving its first pane {@code ratio} of the room. */
    Panes resize(int id, float ratio) {
        return with(map(root, p -> p instanceof Split s && s.id() == id
                ? new Split(s.id(), s.axis(), ratio, s.first(), s.second()) : p), focused);
    }

    /** Leaf {@code leaf} holding document {@code doc} alone. */
    Panes only(int leaf, int doc) {
        return with(replace(root, leaf, l -> new Leaf(l.id(), List.of(doc), doc)), focused);
    }

    /** Leaf {@code leaf} showing document {@code doc}, which it gains if it lacks it. */
    Panes show(int leaf, int doc) {
        return with(replace(root, leaf, l -> new Leaf(l.id(), l.tabs().contains(doc) ? l.tabs()
                : append(l.tabs(), doc), doc)), focused);
    }

    /**
     * Document {@code doc} taken out of the focused pane alone, which then shows the tab beside it; the pane
     * goes if it held nothing else.
     */
    Panes drop(int doc) {
        return dropFrom(focusedLeaf().id(), doc);
    }

    /** Document {@code doc} taken out of leaf {@code leaf} alone, as {@link #drop} does for the focused one. */
    Panes dropFrom(int leaf, int doc) {
        var found = leaf(leaf);
        if (found.isEmpty() || !found.get().tabs().contains(doc)) {
            return this;
        }
        var at = found.get();
        var rest = at.tabs().stream().filter(t -> t != doc).toList();
        int shown = at.shown() != doc ? at.shown() : neighbour(at.tabs(), doc, rest);
        var next = with(replace(root, at.id(), l -> new Leaf(l.id(), rest, shown)), focused);
        return rest.isEmpty() ? next.collapse() : next;
    }

    // ---- drag to split ------------------------------------------------------------------------------------

    /**
     * A part of a pane's editor a dragged tab can be dropped on: its middle, which moves the tab into the pane, or one
     * of its edges, which splits the pane and puts the tab in a new pane on that side.
     */
    enum Zone {
        CENTER, LEFT, RIGHT, TOP, BOTTOM;

        /** The axis a drop on this edge splits along: side by side for the left and right, stacked otherwise. */
        Axis axis() {
            return this == LEFT || this == RIGHT ? Axis.ROW : Axis.COLUMN;
        }

        /** Whether the new pane comes before the pane it splits (on the left, or above). */
        boolean before() {
            return this == LEFT || this == TOP;
        }
    }

    /** Zone {@code zone} of pane {@code leaf}. */
    record Target(int leaf, Zone zone) {
        Target {
            Objects.requireNonNull(zone, "zone");
        }
    }

    /**
     * Tab {@code doc} is being dragged from pane {@code from}, the pointer at {@code x}, {@code y} in the window, and
     * would land if dropped now on {@code target}, a zone of a pane's editor, on {@code strip}, a place in a tab
     * strip, or, when {@code dock}, in the panel under the editor area (none of them when it is over nothing, or where
     * it would change nothing).
     */
    record Drop(int from, int doc, Optional<Target> target, Optional<Landing> strip, boolean dock,
                Optional<Integer> dockBefore, float x, float y) {
        Drop {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(strip, "strip");
            Objects.requireNonNull(dockBefore, "dockBefore");
        }

        /** Over the panel or not, landing at the end of its strip. */
        Drop(int from, int doc, Optional<Target> target, Optional<Landing> strip, boolean dock, float x, float y) {
            this(from, doc, target, strip, dock, Optional.empty(), x, y);
        }

        /** Not over the panel under the editor area. */
        Drop(int from, int doc, Optional<Target> target, Optional<Landing> strip, float x, float y) {
            this(from, doc, target, strip, false, x, y);
        }

        /** Over a zone or nothing, the pointer's place not known. */
        Drop(int from, int doc, Optional<Target> target) {
            this(from, doc, target, Optional.empty(), 0, 0);
        }
    }

    /** The key of zone {@code zone} of pane {@code leaf}, which the view puts on that part of the pane. */
    static String zoneKey(int leaf, Zone zone) {
        return "drop-" + leaf + "-" + zone.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The innermost zone of a pane of these panes among the keys {@code over} (see {@link lotus.api.Drag#over}). Pure. */
    Optional<Target> zoneAt(List<Object> over) {
        for (var key : over) {
            if (key instanceof String k && k.startsWith("drop-")) {
                var parts = k.split("-");
                if (parts.length != 3) {
                    continue;
                }
                try {
                    int leaf = Integer.parseInt(parts[1]);
                    var zone = Zone.valueOf(parts[2].toUpperCase(java.util.Locale.ROOT));
                    if (leaf(leaf).isPresent()) {
                        return Optional.of(new Target(leaf, zone));
                    }
                } catch (IllegalArgumentException e) {
                    // not a zone's key
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Whether dropping tab {@code doc} of pane {@code from} on {@code target} changes anything: the middle of another
     * pane, or an edge of any pane but the tab's own when it holds that tab alone (it would only split off itself).
     */
    boolean moves(int from, int doc, Target target) {
        var at = leaf(target.leaf());
        if (at.isEmpty()) {
            return false;
        }
        if (target.zone() == Zone.CENTER) {
            return target.leaf() != from;
        }
        return !(target.leaf() == from && at.get().tabs().equals(List.of(doc)));
    }

    /**
     * Whether dropping tab {@code doc} of pane {@code from} on {@code landing} in a tab strip changes anything: before
     * another tab, or into another pane. Not onto itself, and not onto its own pane's strip with no tab named.
     */
    boolean lands(int from, int doc, Landing landing) {
        if (leaf(landing.leaf()).isEmpty() || landing.before().filter(b -> b == doc).isPresent()) {
            return false;
        }
        return landing.leaf() != from || landing.before().isPresent();
    }

    /**
     * Pane {@code leaf} split along {@code zone}'s axis with a new pane on {@code zone}'s side that holds and shows
     * {@code doc} alone and takes the focus; the pane split keeps its tabs and its half of the room. Pure. {@code zone}
     * is an edge; for {@link Zone#CENTER}, or a pane there is not, the panes are as they were.
     */
    Panes splitAt(int leaf, Zone zone, int doc) {
        if (zone == Zone.CENTER || leaf(leaf).isEmpty()) {
            return this;
        }
        int split = nextId();
        var fresh = new Leaf(split + 1, List.of(doc), doc);
        return with(replace(root, leaf, l -> zone.before() ? new Split(split, zone.axis(), 0.5f, fresh, l)
                : new Split(split, zone.axis(), 0.5f, l, fresh)), fresh.id(), drop);
    }

    /** These panes with {@code d} as where a dragged tab would land. */
    Panes dropping(Optional<Drop> d) {
        return d.equals(drop) ? this : with(root, focused, d);
    }

    // ---- keeping in line with the tabs ------------------------------------------------------------------

    /** The panes after {@link #sync}, and the document the focused pane shows ({@code -1}: none). */
    record Synced(Panes panes, int active) {
    }

    /**
     * The panes brought in line with the open documents {@code open} (in tab order) when the active one is
     * {@code active} ({@code -1}: none). Pure; idempotent; every open document ends in a pane, every pane holds
     * only open documents and shows one it holds, no pane is empty but a lone one, and the focused pane shows
     * the active document, unless the focused pane's own tab was closed and the active one is another pane's:
     * then it shows its neighbour, which becomes the active one.
     */
    Synced sync(List<Integer> open, int active) {
        if (open.isEmpty()) {
            return new Synced(with(new Leaf(focusedLeaf().id(), List.of(), -1), focusedLeaf().id()), -1);
        }
        var openSet = new LinkedHashSet<>(open);
        var before = focusedLeaf();
        // the focused pane's tab closed while the model made one of the other panes' tabs active; a tab new to
        // every pane (a preview tab replaced in its place) is the active one as the model says
        boolean fresh = leaves().stream().noneMatch(l -> l.tabs().contains(active));
        boolean lost = before.shown() >= 0 && !openSet.contains(before.shown()) && !fresh;
        // closed tabs leave every pane; a pane whose shown tab closed shows its neighbour
        var trimmed = with(map(root, p -> {
            if (!(p instanceof Leaf l)) {
                return p;
            }
            var rest = open.stream().filter(l.tabs()::contains).toList();
            int shown = rest.contains(l.shown()) ? l.shown() : neighbour(l.tabs(), l.shown(), rest);
            return new Leaf(l.id(), rest, shown);
        }), focused).collapse();
        // the active document: the focused pane's neighbour when its own tab closed, else it joins the pane
        int want = lost && !trimmed.focusedLeaf().tabs().isEmpty() ? trimmed.focusedLeaf().shown()
                : openSet.contains(active) ? active : open.getFirst();
        var shown = trimmed.show(trimmed.focusedLeaf().id(), want);
        // tabs in no pane join the focused one
        var held = new LinkedHashSet<Integer>();
        shown.leaves().forEach(l -> held.addAll(l.tabs()));
        var loose = open.stream().filter(d -> !held.contains(d)).toList();
        var all = loose.isEmpty() ? shown : with(replace(shown.root(), shown.focusedLeaf().id(), l ->
                new Leaf(l.id(), open.stream().filter(d -> l.tabs().contains(d) || loose.contains(d)).toList(),
                        l.shown())), shown.focused());
        // each pane's tabs in the tab list's order
        var ordered = with(map(all.root(), p -> p instanceof Leaf l
                ? new Leaf(l.id(), open.stream().filter(l.tabs()::contains).toList(), l.shown()) : p),
                all.focusedLeaf().id());
        return new Synced(ordered, ordered.focusedLeaf().shown());
    }

    /** Empty leaves gone, their split's other side in its place, the focus kept or moved to the nearest leaf. */
    private Panes collapse() {
        if (!(root instanceof Split)) {
            return this;
        }
        var kept = prune(root);
        var tree = kept.orElse(new Leaf(focused, List.of(), -1));
        var next = with(tree, focused);
        if (next.leaf(focused).isPresent()) {
            return next;
        }
        // the focused leaf went: the leaf that took its room, else the first
        var lost = nearest(root, focused);
        return with(tree, lost.filter(id -> next.leaf(id).isPresent()).orElse(next.leaves().getFirst().id()));
    }

    private static Optional<Pane> prune(Pane p) {
        return switch (p) {
            case Leaf l -> l.tabs().isEmpty() ? Optional.empty() : Optional.of(l);
            case Split s -> {
                var a = prune(s.first());
                var b = prune(s.second());
                yield a.isPresent() && b.isPresent()
                        ? Optional.of(new Split(s.id(), s.axis(), s.ratio(), a.get(), b.get()))
                        : a.isPresent() ? a : b;
            }
        };
    }

    /** The first non-empty leaf of the side that is left when leaf {@code id} goes. */
    private static Optional<Integer> nearest(Pane p, int id) {
        if (!(p instanceof Split s)) {
            return Optional.empty();
        }
        if (s.first() instanceof Leaf l && l.id() == id) {
            return firstHeld(s.second());
        }
        if (s.second() instanceof Leaf l && l.id() == id) {
            return lastHeld(s.first());
        }
        return nearest(s.first(), id).or(() -> nearest(s.second(), id));
    }

    private static Optional<Integer> firstHeld(Pane p) {
        var out = new ArrayList<Leaf>();
        collect(p, out);
        return out.stream().filter(l -> !l.tabs().isEmpty()).map(Leaf::id).findFirst();
    }

    private static Optional<Integer> lastHeld(Pane p) {
        var out = new ArrayList<Leaf>();
        collect(p, out);
        return out.reversed().stream().filter(l -> !l.tabs().isEmpty()).map(Leaf::id).findFirst();
    }

    /** The tab that takes {@code gone}'s place in {@code before}: the next one still in {@code rest}, else the one before. */
    private static int neighbour(List<Integer> before, int gone, List<Integer> rest) {
        if (rest.isEmpty()) {
            return -1;
        }
        int at = before.indexOf(gone);
        if (at < 0) {
            return rest.getFirst();
        }
        for (int i = at + 1; i < before.size(); i++) {
            if (rest.contains(before.get(i))) {
                return before.get(i);
            }
        }
        for (int i = at - 1; i >= 0; i--) {
            if (rest.contains(before.get(i))) {
                return before.get(i);
            }
        }
        return rest.getFirst();
    }

    private static List<Integer> append(List<Integer> list, int x) {
        var out = new ArrayList<>(list);
        out.add(x);
        return out;
    }

    private static Pane replace(Pane p, int leaf, java.util.function.Function<Leaf, Pane> with) {
        return map(p, q -> q instanceof Leaf l && l.id() == leaf ? with.apply(l) : q);
    }

    /** {@code f} applied to every node, the children first. */
    private static Pane map(Pane p, UnaryOperator<Pane> f) {
        return switch (p) {
            case Leaf l -> f.apply(l);
            case Split s -> f.apply(new Split(s.id(), s.axis(), s.ratio(), map(s.first(), f), map(s.second(), f)));
        };
    }

    // ---- in Lotuspad ------------------------------------------------------------------------------------

    sealed interface Msg extends Pad.Msg permits SplitPane, Layout, Focus, FocusNext, ShowIn, Resize, In, ClosePane, DragTab,
            ToDock, FromDock, DockShow {
    }

    /** Move tab {@code doc} to the panel under the editor area; a terminal's tab goes back to being the panel's. */
    record ToDock(int doc, Optional<Integer> before) implements Msg {
        public ToDock {
            Objects.requireNonNull(before, "before");
        }

        /** After the panel's last tab. */
        public ToDock(int doc) {
            this(doc, Optional.empty());
        }
    }

    /** Move tab {@code doc} from the panel under the editor area to the focused pane. */
    record FromDock(int doc) implements Msg {
    }

    /** The panel shows tab {@code doc}, which becomes the active tab; {@code -1}: its terminal. */
    record DockShow(int doc) implements Msg {
    }

    /** Split the focused pane: {@link Axis#ROW} puts the new pane to the right, {@link Axis#COLUMN} below. */
    record SplitPane(Axis axis) implements Msg {
    }

    /** Lay the editor out as {@code count} panes of equal size along {@code axis} ({@link #layout}). */
    record Layout(int count, Axis axis) implements Msg {
    }

    /** Focus pane {@code leaf}. */
    record Focus(int leaf) implements Msg {
    }

    /** Focus the next pane ({@code delta} 1) or the one before (-1). */
    record FocusNext(int delta) implements Msg {
    }

    /** Pane {@code leaf} shows document {@code doc}, and takes the focus. */
    record ShowIn(int leaf, int doc) implements Msg {
    }

    /** The divider of split {@code split} dragged. */
    record Resize(int split, Axis axis, Drag drag) implements Msg {
    }

    /** A message from the editor of pane {@code leaf}, which is not focused: the pane takes the focus first. */
    record In(int leaf, Pad.Msg msg) implements Msg {
    }

    /**
     * Tab {@code doc} of pane {@code leaf} dragged (task 2.8): dropped on a tab it takes that tab's place, on a pane
     * it moves there, on an edge of a pane's editor it splits that pane and goes to the new one; the keys under the
     * pointer ({@link Drag#over}) say where: {@code tab-<leaf>-<doc>}, {@code drop-<leaf>-<zone>} and
     * {@code pane-<leaf>}. While it moves, {@link #drop} follows the zone under it.
     */
    record DragTab(int leaf, int doc, Drag drag) implements Msg {
    }

    /** The key the panel under the editor area carries, where a tab dropped moves to it. */
    static final String DOCK_KEY = "dock";

    /** The key of the pill of tab {@code doc} in the bottom panel's strip. */
    static String dockedKey(int doc) {
        return "docked-" + doc;
    }

    /**
     * The tab of the bottom panel whose pill is among the keys {@code over}, the innermost first: a file's id, or a
     * terminal of the panel as {@link #terminalDoc}. Pure.
     */
    static Optional<Integer> dockedAt(List<Object> over) {
        for (var key : over) {
            if (key instanceof String k && (k.startsWith("docked-") || k.startsWith("terminal-"))) {
                try {
                    int n = Integer.parseInt(k.substring(k.indexOf('-') + 1));
                    return Optional.of(k.startsWith("docked-") ? n : terminalDoc(n));
                } catch (NumberFormatException e) {
                    // not a pill's key
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The id a terminal of the panel takes where a drag names tabs ({@link Drop#doc}, {@link Drop#dockBefore}): below
     * {@link #DOCK}, so it is no file's id and no pane's.
     */
    static int terminalDoc(int terminal) {
        return DOCK - 1 - terminal;
    }

    /** The terminal {@code doc} stands for, when it is one ({@link #terminalDoc}). */
    static Optional<Integer> terminalOf(int doc) {
        return doc < DOCK ? Optional.of(DOCK - 1 - doc) : Optional.empty();
    }

    /** The key of the pill of tab {@code doc} in pane {@code leaf}. */
    static String tabKey(int leaf, int doc) {
        return "tab-" + leaf + "-" + doc;
    }

    /** Where a tab dragged from pane {@code from} lands when the keys under the pointer are {@code over}. */
    record Landing(int leaf, Optional<Integer> before) {
    }

    /**
     * The pane and the tab a tab dropped over {@code over} lands on: the innermost tab pill or pane named; empty
     * when it is dropped on neither. Pure.
     */
    Optional<Landing> landing(List<Object> over) {
        for (var key : over) {
            if (key instanceof String k && k.startsWith("tab-")) {
                var parts = k.split("-");
                if (parts.length == 3) {
                    try {
                        int leaf = Integer.parseInt(parts[1]);
                        int doc = Integer.parseInt(parts[2]);
                        if (leaf(leaf).isPresent()) {
                            return Optional.of(new Landing(leaf, Optional.of(doc)));
                        }
                    } catch (NumberFormatException e) {
                        // not a tab's key
                    }
                }
            }
            if (key instanceof String k && k.startsWith("pane-")) {
                try {
                    int leaf = Integer.parseInt(k.substring(5));
                    if (leaf(leaf).isPresent()) {
                        return Optional.of(new Landing(leaf, Optional.empty()));
                    }
                } catch (NumberFormatException e) {
                    // not a pane's key
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Whether {@link #moved} puts {@code doc} just after {@code onto} (it comes from before it) rather than just before
     * it: the side a drop's bar is drawn on. Pure.
     */
    static <T> boolean after(List<T> tabs, java.util.function.ToIntFunction<T> id, int doc, int onto) {
        int from = -1;
        int to = -1;
        for (int i = 0; i < tabs.size(); i++) {
            if (id.applyAsInt(tabs.get(i)) == doc) {
                from = i;
            }
            if (id.applyAsInt(tabs.get(i)) == onto) {
                to = i;
            }
        }
        return from >= 0 && to >= 0 && from < to;
    }

    /**
     * The tab list with {@code doc} moved onto {@code onto}'s place: after it when it came from before it, else
     * before it. Pure; the same tabs, in another order.
     */
    static <T> List<T> moved(List<T> tabs, java.util.function.ToIntFunction<T> id, int doc, int onto) {
        int from = -1;
        int to = -1;
        for (int i = 0; i < tabs.size(); i++) {
            if (id.applyAsInt(tabs.get(i)) == doc) {
                from = i;
            }
            if (id.applyAsInt(tabs.get(i)) == onto) {
                to = i;
            }
        }
        if (from < 0 || to < 0 || from == to) {
            return tabs;
        }
        var out = new ArrayList<>(tabs);
        var t = out.remove(from);
        out.add(to, t); // after the removal, index {@code to} is just after onto when from < to, onto itself else
        return out;
    }

    /** Close the focused pane: its tabs that no other pane shows close as Close All would close them. */
    record ClosePane() implements Msg {
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var p = m.panes();
        return switch (msg) {
            case SplitPane(var axis) -> m.tab().isEmpty() ? Next.of(m) : Next.of(m.panes(p.splitFocused(axis)));
            case Layout(var count, var axis) -> Next.of(m.panes(layout(count, axis, m.docs().stream().map(Pad.Tab::id)
                    .filter(d -> !p.dock().tabs().contains(d)).toList(), p.focusedLeaf().shown()).dock(p.dock())));
            case Focus(var leaf) -> Next.of(focused(m, p.focus(leaf)));
            case FocusNext(var delta) -> Next.of(focused(m, p.focusNext(delta)));
            case ShowIn(var leaf, var doc) -> Next.of(focused(m, p.focus(leaf).show(leaf, doc)));
            case Resize(var split, var axis, var drag) -> {
                float size = axis == Axis.ROW ? drag.within().width() : drag.within().height();
                yield Next.of(m.panes(p.resize(split, clampRatio(drag.fraction(axis), size))));
            }
            case DragTab(var from, var doc, var drag) when drag.phase() == Drag.Phase.END && from != DOCK
                    && drag.over().contains(DOCK_KEY) -> update(m.panes(p.dropping(Optional.empty())),
                    new ToDock(doc, dockedAt(drag.over()).filter(b -> b >= 0)), env);
            case DragTab(var from, var doc, var drag) when from == DOCK -> {
                var zone = p.zoneAt(drag.over()).filter(z -> p.moves(from, doc, z));
                var strip = zone.isPresent() ? Optional.<Landing>empty()
                        : p.landing(drag.over()).filter(l -> p.lands(from, doc, l));
                if (drag.phase() != Drag.Phase.END) {
                    var before = zone.isEmpty() && strip.isEmpty() && drag.over().contains(DOCK_KEY)
                            ? dockedAt(drag.over()).filter(b -> b != doc && b >= 0) : Optional.<Integer>empty();
                    var shown = p.dropping(Optional.of(new Drop(from, doc, zone, strip, false, before, drag.x(),
                            drag.y())));
                    yield shown == p ? Next.of(m) : Next.of(m.panes(shown));
                }
                var clean = p.dropping(Optional.empty());
                if (zone.isEmpty() && strip.isEmpty()) { // over the panel: a place among its tabs, or nothing
                    var before = dockedAt(drag.over()).filter(b -> b != doc && b >= 0 && drag.over().contains(DOCK_KEY));
                    yield before.isPresent() ? update(m.panes(clean), new ToDock(doc, before), env) : Next.of(m.panes(clean));
                }
                var out = clean.fromDock(doc);
                int took = out.focusedLeaf().id();
                if (zone.isPresent() && zone.get().zone() != Zone.CENTER) { // an edge: a new pane on that side
                    var split = out.splitAt(zone.get().leaf(), zone.get().zone(), doc);
                    yield Next.of(focused(m, split.dropFrom(took, doc).focus(split.focused())));
                }
                int leaf = strip.map(Landing::leaf).or(() -> zone.map(Target::leaf)).orElse(took);
                var docs = strip.flatMap(Landing::before).map(onto -> moved(m.docs(), Pad.Tab::id, doc, onto))
                        .orElse(m.docs());
                var placed = (leaf == took ? out : out.dropFrom(took, doc)).show(leaf, doc);
                yield Next.of(focused(m.docs(docs, indexOf(docs, doc)), placed.focus(leaf).show(leaf, doc)));
            }
            case DragTab(var from, var doc, var drag) -> {
                var zone = p.zoneAt(drag.over()).filter(z -> p.moves(from, doc, z));
                if (drag.phase() != Drag.Phase.END) {
                    var strip = zone.isPresent() ? Optional.<Landing>empty()
                            : p.landing(drag.over()).filter(l -> p.lands(from, doc, l));
                    boolean dock = zone.isEmpty() && strip.isEmpty() && drag.over().contains(DOCK_KEY);
                    var before = dock ? dockedAt(drag.over()).filter(b -> b >= 0) : Optional.<Integer>empty();
                    var shown = p.dropping(Optional.of(new Drop(from, doc, zone, strip, dock, before, drag.x(),
                            drag.y())));
                    yield shown == p ? Next.of(m) : Next.of(m.panes(shown));
                }
                var clean = p.dropping(Optional.empty());
                if (zone.isPresent() && zone.get().zone() != Zone.CENTER) {
                    var split = clean.splitAt(zone.get().leaf(), zone.get().zone(), doc);
                    var after = split.dropFrom(from, doc);
                    yield Next.of(focused(m, after.focus(split.focused())));
                }
                var landing = clean.landing(drag.over()).or(() -> clean.split() ? Optional.empty()
                        : Optional.of(new Landing(clean.focusedLeaf().id(), Optional.empty())));
                if (landing.isEmpty() || landing.get().leaf() == from && landing.get().before().isEmpty()) {
                    yield Next.of(m.panes(clean));
                }
                var to = landing.get();
                var docs = to.before().map(onto -> moved(m.docs(), Pad.Tab::id, doc, onto)).orElse(m.docs());
                var panes = to.leaf() == from ? clean : clean.show(to.leaf(), doc).dropFrom(from, doc);
                var placed = m.docs(docs, indexOf(docs, doc)).panes(panes);
                yield Next.of(focused(placed, panes.focus(to.leaf()).show(to.leaf(), doc)));
            }
            case In(var leaf, var inner) when leaf == DOCK -> Pad.update(m.docs(m.docs(), indexOf(m.docs(),
                    p.dock().shown())), inner, env);
            case In(var leaf, var inner) -> Pad.update(focused(m, p.focus(leaf)), inner, env);
            case ToDock(var doc, var before) -> {
                if (m.docs().stream().filter(d -> d.id() == doc).findFirst().orElse(null) instanceof Pad.Term t) {
                    yield Terminals.update(m, new Terminals.ToPanel(t.terminal()), env);
                }
                var docked = p.toDock(doc, before);
                // the panel lists its tabs in the order of all tabs: the place it takes is its place among them
                var docs = before.filter(b -> b != doc).map(onto -> moved(m.docs(), Pad.Tab::id, doc, onto))
                        .orElse(m.docs());
                var shown = m.docs(docs, indexOf(docs, doc)).panes(docked);
                yield Next.of(shown.terminals(shown.terminals().open(true)));
            }
            case FromDock(var doc) -> Next.of(focused(m, p.fromDock(doc)));
            case DockShow(var doc) -> {
                var d = p.dock();
                var shown = m.panes(p.dock(new Dock(d.tabs(), doc)));
                yield Next.of(doc >= 0 ? shown.docs(shown.docs(), indexOf(shown.docs(), doc)) : shown);
            }
            case ClosePane() -> {
                if (!p.split()) {
                    yield Pad.update(m, new Menus.CloseAll(), env);
                }
                var at = p.focusedLeaf();
                var only = at.tabs().stream().filter(d -> p.holding(d).size() == 1).toList();
                if (m.texts().stream().anyMatch(t -> only.contains(t.id()) && t.dirty())) {
                    yield Toasts.show(m, lotus.kit.Kit.Tone.WARNING, "Unsaved changes in this pane",
                            "Save or close its unsaved files first.");
                }
                var left = p.with(replace(p.root(), at.id(), l -> new Leaf(l.id(), List.of(), -1)), p.focused())
                        .collapse();
                var docs = m.docs().stream().filter(t -> !only.contains(t.id())).toList();
                yield Next.of(m.docs(docs, indexOf(docs, left.focusedLeaf().shown())).panes(left));
            }
        };
    }

    /**
     * A tab closed from the focused pane when another pane also shows it: it leaves this pane alone and stays
     * open. Empty when the close is the model's to make.
     */
    static Optional<Pad.Model> closeHere(Pad.Model m, int index) {
        if (index < 0 || index >= m.docs().size()) {
            return Optional.empty();
        }
        int doc = m.docs().get(index).id();
        var p = m.panes();
        if (!p.focusedLeaf().tabs().contains(doc) || p.holding(doc).size() < 2) {
            return Optional.empty();
        }
        return Optional.of(focused(m, p.drop(doc)));
    }

    /** {@code m} with {@code p}, its active tab the one {@code p}'s focused pane shows. */
    static Pad.Model focused(Pad.Model m, Panes p) {
        if (p.focusedLeaf().shown() < 0 && p.dock().tabs().contains(m.tab().map(Pad.Tab::id).orElse(-1))) {
            return m.docs(m.docs(), -1).panes(p); // only the panel holds tabs, and it shows its terminal
        }
        int index = indexOf(m.docs(), p.focusedLeaf().shown());
        return (index >= 0 && index != m.active() ? m.docs(m.docs(), index) : m).panes(p);
    }

    private static int indexOf(List<Pad.Tab> docs, int id) {
        for (int i = 0; i < docs.size(); i++) {
            if (docs.get(i).id() == id) {
                return i;
            }
        }
        return docs.isEmpty() ? -1 : 0;
    }

    /**
     * Lotuspad's update with the panes: a tab closed in one pane while another shows it only leaves this one,
     * ⌃Tab cycles through the focused pane's tabs, and after every message the panes are brought in line.
     */
    static Next<Pad.Model, Pad.Msg> step(Pad.Model m, Pad.Msg msg, Pad.Env env) {
        Optional<Pad.Model> here = switch (msg) {
            case Pad.Close(var i) -> closeHere(m, i);
            case Pad.CloseActive() -> closeHere(m, m.active());
            case Pad.Cycle(var delta) when m.panes().split() && m.tab().isPresent() -> {
                var tabs = m.panes().focusedLeaf().tabs();
                int at = tabs.indexOf(m.tab().get().id());
                yield tabs.isEmpty() ? Optional.of(m) : Optional.of(focused(m, m.panes().show(
                        m.panes().focusedLeaf().id(), tabs.get(Math.floorMod(at + delta, tabs.size())))));
            }
            default -> Optional.empty();
        };
        var asked = Pad.background(msg) || msg instanceof References.Msg ? m : References.dropPending(m);
        var next = here.map(Next::<Pad.Model, Pad.Msg>of).orElseGet(() -> Pad.update(asked, msg, env));
        var settled = settle(next.state());
        return settled == next.state() ? next : new Next<>(settled, next.cmd());
    }

    /** {@code m} after a message: the panes in line with its tabs, and its active tab the focused pane's. */
    static Pad.Model settle(Pad.Model routed) {
        var m = References.route(routed);
        var all = m.docs().stream().map(Pad.Tab::id).toList();
        int current = m.tab().map(Pad.Tab::id).orElse(-1);
        var before = m.panes().dock();
        var docked = all.stream().filter(before.tabs()::contains).toList();
        boolean inDock = docked.contains(current);
        // the panel's tabs stay out of the panes; while one of them is active the panes keep what they show
        var open = all.stream().filter(d -> !docked.contains(d)).toList();
        int treeShown = m.panes().focusedLeaf().shown();
        int active = inDock ? (open.contains(treeShown) ? treeShown : -1) : current;
        int dockShown = inDock ? current : docked.contains(before.shown()) ? before.shown()
                : before.shown() < 0 ? -1 : neighbour(before.tabs(), before.shown(), docked);
        var synced = m.panes().dock(new Dock(docked, dockShown)).sync(open, active);
        var kept = synced.panes().dropping(m.panes().drop()
                .filter(d -> all.contains(d.doc()) || terminalOf(d.doc()).isPresent())
                .map(d -> new Drop(d.from(), d.doc(), d.target().filter(z -> synced.panes().leaf(z.leaf()).isPresent()),
                        d.strip().filter(l -> synced.panes().leaf(l.leaf()).isPresent()
                                && l.before().map(open::contains).orElse(true)), d.dock(),
                        d.dockBefore().filter(b -> all.contains(b) || terminalOf(b).isPresent()), d.x(), d.y())));
        var next = kept.equals(m.panes()) ? m : m.panes(kept);
        if (inDock) {
            return next; // the panel's tab stays the active one
        }
        int index = indexOf(next.docs(), synced.active());
        return synced.active() >= 0 && index != next.active() ? next.docs(next.docs(), index) : next;
    }
}
