package lotus.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Access;
import lotus.api.Axis;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;

/**
 * What a screen reader is told about a window: a tree of {@link AccessNode}s built from the placed frame, the focus
 * and the last announcement.
 *
 * <ul>
 *   <li><b>Roles.</b> A box's {@link Access} says its role; a box that says none gets one from what it is: a press
 *       handler makes a {@link Role#BUTTON}, a drag handler a {@link Role#SPLITTER}, an input a
 *       {@link Role#TEXT_FIELD}, an editor a {@link Role#TEXT_AREA} ({@link Role#DOCUMENT} read-only), a grid a
 *       {@link Role#TERMINAL}, a picture or drawing an {@link Role#IMAGE}, a text {@link Role#TEXT}, a scrolling box a
 *       {@link Role#SCROLL_VIEW}, a windowed column a {@link Role#LIST} of {@link Role#LIST_ITEM}s, a layer that covers
 *       its stack and takes its presses a {@link Role#DIALOG}, a box with only a label a {@link Role#GROUP}. Any other
 *       box, an icon with no name, and a box with {@link Role#NONE} are not nodes: what they hold stands in the box
 *       around them. A scrolling box is always a node.</li>
 *   <li><b>Names.</b> A node's name is its label, else its tooltip, else for a control and other roles named by what
 *       they show (a button, a tab, a menu item, a heading, a tree row) the text inside it, joined and cut at
 *       {@value #NAME_LIMIT} characters; an input without a label is named by its placeholder, a dialog without one by
 *       its first {@link Role#HEADING}. Inside a role named by its content, text and pictures are its name, not nodes
 *       of their own, while what can be pressed or focused, and a box that says a role other than {@link Role#TEXT},
 *       stays a node and is left out of the name.</li>
 *   <li><b>Hidden.</b> A box hidden by its {@link Access}, and everything under a layer that covers its stack and
 *       takes its presses, is left out. Ghosts are never in the placed tree.</li>
 *   <li><b>Sets.</b> A child of a windowed column knows its place among all the column's children, those without a
 *       box included.</li>
 *   <li><b>Bounds.</b> A node carries the bounds its box was laid out at, and a scrolling node its offsets; where a
 *       node stands on screen ({@link #screen}) is its bounds less the offsets of the scrolling nodes around it.</li>
 *   <li><b>Reuse.</b> A node equal to the last tree's node of the same id is that instance, so {@link #changes} holds
 *       only what a reader must be told again: one checkbox changed is one node, a scroll is the scrolling node.</li>
 *   <li><b>Text.</b> A field, an editor and a terminal carry the text they show ({@link AccessText}), read by
 *       {@link Texts}: their shown rows as runs, each run with an id of its own, kept while a run starts at the same
 *       place in the same box, and the last tree's run instance when it is equal, so typing on a line changes that
 *       line's run and the box, not every row.</li>
 *   <li><b>Ids.</b> A box keeps its id while it stays a node; ids of boxes gone are dropped. {@link #ROOT} is the
 *       window and {@link #ANNOUNCER} the live region that says the last {@link Announcement}; a new announcement
 *       is always a new node there, so it is in {@link #changes} even when it says what the last one said.</li>
 * </ul>
 *
 * <p>Value type: immutable; a pure function of the frame, the focus, the announcement and the last tree (for ids
 * and reuse). Built in one walk of the placed tree; a host builds it only while a reader listens.
 */
public final class AccessTree {

    /** The window's node. */
    public static final long ROOT = 1;
    /** The live region that says the last announcement. */
    public static final long ANNOUNCER = 2;
    /** The longest name made from the text inside a box. */
    public static final int NAME_LIMIT = 256;
    /** The longest text or value a node carries. */
    public static final int TEXT_LIMIT = 10_000;
    private static final long FIRST = 16;
    private static final Rect NOWHERE = new Rect(0, 0, 0, 0);
    private static final Set<Role> NAMED_BY_CONTENT = EnumSet.of(Role.BUTTON, Role.LINK, Role.CHECKBOX, Role.SWITCH,
            Role.RADIO, Role.TAB, Role.MENU_ITEM, Role.HEADING, Role.TREE_ITEM, Role.SLIDER, Role.PROGRESS,
            Role.IMAGE, Role.TEXT);

    /** No window yet: a root with nothing in it. */
    public static final AccessTree EMPTY = new AccessTree(Map.of(ROOT, new AccessNode(ROOT, NodeId.ROOT,
            Access.of(Role.GROUP), NOWHERE, 0, 0, 0, 0, Set.of(), List.of())), Map.of(), Map.of(), FIRST, ROOT,
            Announcement.NONE, null, Texts.NONE, Map.of(), Map.of());

    /**
     * What the text boxes of a frame show: a field's value and caret, an editor's shown rows, a terminal's screen.
     * The runtime's ({@link Interaction#texts}) reads its editing state; equal readers read the same.
     */
    public interface Texts {
        /** No text: boxes are named and valued, as before text was read. */
        Texts NONE = new Texts() {
            @Override
            public Optional<AccessText> of(LayoutBox<?> box, NodeId path) {
                return Optional.empty();
            }

            @Override
            public String toString() {
                return "Texts.NONE";
            }
        };

        /** The text {@code box}, at {@code path}, shows; empty when it shows none. */
        Optional<AccessText> of(LayoutBox<?> box, NodeId path);
    }

    /**
     * Where a run is.
     *
     * @param node  the node whose text it is part of
     * @param index its place among that text's runs
     * @param run   the run
     */
    public record RunAt(long node, int index, AccessText.Run run) {
    }

    /**
     * A place in a node's text.
     *
     * @param node   the node
     * @param offset the offset in its whole text
     */
    public record TextPlace(long node, int offset) {
    }

    /**
     * A place among a node's runs, as a screen reader names it.
     *
     * @param run       the run's id
     * @param character the character in the run, up to its length for its end
     */
    public record RunPlace(long run, int character) {
    }

    private record RunKey(NodeId path, int start) {
    }

    private final Map<Long, AccessNode> nodes;
    private final Map<Long, Long> parents;
    private final Map<NodeId, Long> ids;
    private final long next;
    private final long focus;
    private final Announcement said;
    private final Measured<?> frame;
    private final Texts texts;
    private final Map<RunKey, Long> runIds;
    private final Map<Long, RunAt> runs;

    private AccessTree(Map<Long, AccessNode> nodes, Map<Long, Long> parents, Map<NodeId, Long> ids, long next,
                       long focus, Announcement said, Measured<?> frame, Texts texts, Map<RunKey, Long> runIds,
                       Map<Long, RunAt> runs) {
        this.nodes = nodes;
        this.parents = parents;
        this.ids = ids;
        this.next = next;
        this.focus = focus;
        this.said = said;
        this.frame = frame;
        this.texts = texts;
        this.runIds = runIds;
        this.runs = runs;
    }

    /**
     * The tree of {@code frame} (a placed frame, with its offsets) with {@code focused} focused and {@code said} the
     * last announcement, keeping the ids and the equal nodes of {@code previous}: {@code previous} itself when all
     * three are what it was built from.
     */
    public static <M> AccessTree of(Measured<M> frame, Optional<NodeId> focused, Announcement said,
                                    AccessTree previous) {
        return of(frame, focused, said, Texts.NONE, previous);
    }

    /**
     * As {@link #of(Measured, Optional, Announcement, AccessTree)}, with the text boxes read by {@code texts}:
     * {@code previous} itself when the frame, the focus, the announcement and an equal reader are what it was built
     * from.
     */
    public static <M> AccessTree of(Measured<M> frame, Optional<NodeId> focused, Announcement said, Texts texts,
                                    AccessTree previous) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(focused, "focused");
        Objects.requireNonNull(said, "said");
        Objects.requireNonNull(texts, "texts");
        Objects.requireNonNull(previous, "previous");
        if (previous.frame == frame && previous.said.equals(said) && previous.texts.equals(texts)
                && previous.focus == focused.map(previous.ids::get).orElse(ROOT)) {
            return previous;
        }
        return new Build<>(frame, previous, texts).tree(focused, said);
    }

    /** The run with {@code id}, if the tree has it. */
    public Optional<RunAt> run(long id) {
        return Optional.ofNullable(runs.get(id));
    }

    /** The place in its node's text of character {@code character} of run {@code run}. */
    public Optional<TextPlace> textPlace(long run, int character) {
        var at = runs.get(run);
        if (at == null) {
            return Optional.empty();
        }
        var text = nodes.get(at.node()).text().orElseThrow();
        return text.offset(at.index(), character).map(o -> new TextPlace(at.node(), o));
    }

    /** Where offset {@code offset} of node {@code node}'s text is among its runs; empty when no run shows it. */
    public Optional<RunPlace> runPlace(long node, int offset) {
        var n = nodes.get(node);
        if (n == null || n.text().isEmpty()) {
            return Optional.empty();
        }
        return n.text().get().place(offset).map(p -> new RunPlace(n.runs().get(p[0]), p[1]));
    }

    /** The node with {@code id}, if the tree has it. */
    public Optional<AccessNode> node(long id) {
        return Optional.ofNullable(nodes.get(id));
    }

    /** The window's node. */
    public AccessNode root() {
        return nodes.get(ROOT);
    }

    /** Every node, the root first, in reading order. */
    public List<AccessNode> nodes() {
        return List.copyOf(nodes.values());
    }

    /** How many nodes there are, the root included. */
    public int size() {
        return nodes.size();
    }

    /** The focused node's id: {@link #ROOT} when the focus is on no node. */
    public long focus() {
        return focus;
    }

    /** The id of the box at {@code path}, if that box is a node. */
    public Optional<Long> idOf(NodeId path) {
        return Optional.ofNullable(ids.get(path));
    }

    /** The parent of node {@code id}; empty for the root and for an id the tree lacks. */
    public Optional<Long> parentOf(long id) {
        return Optional.ofNullable(parents.get(id));
    }

    /**
     * The nodes a reader must be told again after {@code before}: those that are not the same instance as
     * {@code before}'s node of their id, in reading order.
     */
    public List<AccessNode> changes(AccessTree before) {
        Objects.requireNonNull(before, "before");
        var out = new ArrayList<AccessNode>();
        for (var n : nodes.values()) {
            if (before.nodes.get(n.id()) != n) {
                out.add(n);
            }
        }
        return out;
    }

    /** Where node {@code id} stands on screen: its bounds less the offsets of the scrolling nodes around it. */
    public Optional<Rect> screen(long id) {
        var n = nodes.get(id);
        if (n == null) {
            return Optional.empty();
        }
        float dx = 0;
        float dy = 0;
        for (var p = parents.get(id); p != null; p = parents.get(p)) {
            var up = nodes.get(p);
            dx += up.scrollX();
            dy += up.scrollY();
        }
        var b = n.bounds();
        return Optional.of(new Rect(b.x() - dx, b.y() - dy, b.width(), b.height()));
    }

    /**
     * The tree as text, one node a line, indented by depth: its role, its name in quotes (cut at 80 characters), its
     * states, its place in a set, {@code focused}. What a reader would be told, for tests and agents.
     */
    public String dump() {
        var out = new StringBuilder();
        dump(out, ROOT, 0);
        return out.toString();
    }

    private void dump(StringBuilder out, long id, int depth) {
        var n = nodes.get(id);
        out.append("  ".repeat(depth)).append(n.role().name().toLowerCase(java.util.Locale.ROOT));
        if (!n.name().isEmpty()) {
            var name = n.name().replace('\n', ' ');
            out.append(" \"").append(name.length() > 80 ? name.substring(0, 79) + "…" : name).append('"');
        }
        var a = n.access();
        a.value().ifPresent(v -> out.append(" value=\"").append(v.length() > 40 ? v.substring(0, 39) + "…" : v)
                .append('"'));
        a.checked().ifPresent(c -> out.append(" checked=").append(c.name().toLowerCase(java.util.Locale.ROOT)));
        a.expanded().ifPresent(e -> out.append(" expanded=").append(e));
        a.selected().filter(s -> s).ifPresent(_ -> out.append(" selected"));
        a.disabled().filter(d -> d).ifPresent(_ -> out.append(" disabled"));
        a.level().ifPresent(l -> out.append(" level=").append(l));
        a.live().ifPresent(l -> out.append(" live=").append(l.name().toLowerCase(java.util.Locale.ROOT)));
        if (n.position() > 0) {
            out.append(' ').append(n.position()).append('/').append(n.setSize());
        }
        if (id == focus && id != ROOT) {
            out.append(" focused");
        }
        out.append('\n');
        for (var child : n.children()) {
            dump(out, child, depth + 1);
        }
    }

    @Override
    public String toString() {
        return "AccessTree[" + nodes.size() + " nodes, focus " + focus + "]";
    }

    /** One walk of a placed frame. */
    private static final class Build<M> {
        private final Measured<M> frame;
        private final AccessTree previous;
        private final Map<NodeId, Windows.Placed> columns = new HashMap<>();
        private final LinkedHashMap<Long, AccessNode> nodes = new LinkedHashMap<>();
        private final Map<Long, Long> parents = new HashMap<>();
        private final Map<NodeId, Long> ids = new HashMap<>();
        private final Texts texts;
        private final Map<RunKey, Long> runIds = new HashMap<>();
        private final Map<Long, RunAt> runs = new HashMap<>();
        private long next;

        Build(Measured<M> frame, AccessTree previous, Texts texts) {
            this.frame = frame;
            this.previous = previous;
            this.texts = texts;
            this.next = previous.next;
            for (var w : frame.windows()) {
                columns.put(w.column(), w);
            }
        }

        AccessTree tree(Optional<NodeId> focused, Announcement said) {
            nodes.put(ROOT, null);
            var kids = new ArrayList<>(walk(frame.root(), NodeId.ROOT, false, 0, 0, false));
            if (said.said() > 0) {
                var made = new AccessNode(ANNOUNCER, NodeId.ROOT, Access.of(Role.STATUS).label(said.text())
                        .live(said.how()), NOWHERE, 0, 0, 0, 0, Set.of(), List.of());
                if (said.said() == previous.said.said()) {
                    put(made);
                } else {
                    nodes.put(ANNOUNCER, made);
                }
                kids.add(ANNOUNCER);
            }
            for (var k : kids) {
                parents.put(k, ROOT);
            }
            put(new AccessNode(ROOT, NodeId.ROOT, Access.of(Role.GROUP), frame.root().bounds(), 0, 0, 0, 0, Set.of(),
                    kids));
            long focus = focused.map(ids::get).orElse(ROOT);
            return new AccessTree(Collections.unmodifiableMap(nodes), Map.copyOf(parents), Map.copyOf(ids), next,
                    focus, said, frame, texts, Map.copyOf(runIds), Map.copyOf(runs));
        }

        private void put(AccessNode made) {
            var old = previous.nodes.get(made.id());
            nodes.put(made.id(), made.equals(old) ? old : made);
        }

        private long idFor(NodeId path) {
            var known = previous.ids.get(path);
            long id = known != null ? known : next++;
            ids.put(path, id);
            return id;
        }

        /** The ids of the nodes {@code box} and what it holds give the node around it. */
        private List<Long> walk(LayoutBox<M> box, NodeId path, boolean inside, int position, int setSize,
                                boolean layer) {
            var node = box.content();
            var style = styleOf(node);
            if (style == null) {
                return List.of();
            }
            var given = style.access().orElse(Access.empty());
            if (given.hidden()) {
                return List.of();
            }
            boolean scrolls = scrolls(node);
            boolean acts = HitTest.pressable(box) || FocusTree.focusable(box);
            var role = given.role().orElseGet(() -> inferred(box, node, style, layer, position > 0));
            if (role == Role.NONE && scrolls) {
                role = Role.SCROLL_VIEW;
            }
            boolean exposed = role != null && role != Role.NONE
                    && (!inside || acts || scrolls || given.role().isPresent() && role != Role.TEXT);
            if (!exposed) {
                return children(box, path, inside);
            }
            long id = idFor(path);
            nodes.put(id, null);
            var kids = children(box, path, inside || NAMED_BY_CONTENT.contains(role));
            for (var k : kids) {
                parents.put(k, id);
            }
            var text = texts.of(box, path);
            var runList = new ArrayList<Long>();
            if (text.isPresent()) {
                text = Optional.of(reused(id, path, text.get(), runList));
            }
            put(new AccessNode(id, path, resolved(box, node, style, given, role), box.bounds(),
                    frame.offsets().x(box), frame.offsets().y(box), position, setSize,
                    actions(box, text.isPresent()), kids, text, runList));
            return List.of(id);
        }

        /** {@code text} with each run that equals the last tree's run of its id that instance, and the runs' ids. */
        private AccessText reused(long node, NodeId path, AccessText text, List<Long> ids) {
            var kept = new ArrayList<AccessText.Run>(text.runs().size());
            for (int i = 0; i < text.runs().size(); i++) {
                var run = text.runs().get(i);
                var key = new RunKey(path, run.start());
                var known = previous.runIds.get(key);
                long id = known != null ? known : next++;
                runIds.put(key, id);
                var old = previous.runs.get(id);
                var same = old != null && old.run().equals(run) ? old.run() : run;
                kept.add(same);
                runs.put(id, new RunAt(node, i, same));
                ids.add(id);
            }
            var made = new AccessText(kept, text.anchor(), text.focus());
            var before = previous.nodes.get(node);
            return before != null && before.text().filter(made::equals).isPresent() ? before.text().get() : made;
        }

        private List<Long> children(LayoutBox<M> box, NodeId path, boolean inside) {
            var children = box.children();
            if (children.isEmpty()) {
                return List.of();
            }
            int from = 0;
            int layer = -1;
            if (box.content() instanceof Node.Box<M> b && b.axis() == Axis.STACK) {
                for (int i = children.size() - 1; i > 0; i--) {
                    if (covers(children.get(i), box)) {
                        from = i;
                        layer = i;
                        break;
                    }
                }
            }
            var placed = columns.get(path);
            var out = new ArrayList<Long>();
            for (int i = from; i < children.size(); i++) {
                var child = children.get(i);
                int position = 0;
                int setSize = 0;
                if (placed != null && child.node() instanceof Node.Keyed<M> k) {
                    int at = placed.indexOf(k.key());
                    if (at >= 0) {
                        position = at + 1;
                        setSize = placed.count();
                    }
                }
                out.addAll(walk(child, path.child(Scrolling.step(child, i)), inside, position, setSize, i == layer));
            }
            return out;
        }

        private static Role inferred(LayoutBox<?> box, Node<?> node, Style style, boolean layer, boolean member) {
            return switch (node) {
                case Node.Text<?> _ -> Role.TEXT;
                case Node.Input<?> _ -> Role.TEXT_FIELD;
                case Node.Editor<?> e -> e.assist().readOnly() ? Role.DOCUMENT : Role.TEXT_AREA;
                case Node.Grid<?> _ -> Role.TERMINAL;
                case Node.Picture<?> _, Node.Drawing<?> _ -> Role.IMAGE;
                case Node.Graphic<?> _ -> style.tooltip().isPresent() || labelled(style) ? Role.IMAGE : null;
                case Node.Box<?> b -> {
                    if (HitTest.pressable(box)) {
                        yield Role.BUTTON;
                    }
                    if (has(b, Handler.OnDrag.class)) {
                        yield Role.SPLITTER;
                    }
                    if (layer) {
                        yield Role.DIALOG;
                    }
                    if (style.windowed().orElse(false)) {
                        yield Role.LIST;
                    }
                    if (member) {
                        yield Role.LIST_ITEM;
                    }
                    if (scrolls(b)) {
                        yield Role.SCROLL_VIEW;
                    }
                    yield labelled(style) || style.tooltip().isPresent() ? Role.GROUP : null;
                }
                case Node.Spacer<?> _, Node.Keyed<?> _, Node.Bind<?> _, Node.Split<?> _ -> null;
            };
        }

        private static boolean labelled(Style style) {
            return style.access().flatMap(Access::label).isPresent();
        }

        private static boolean has(Node.Box<?> b, Class<?> kind) {
            for (var h : b.handlers()) {
                if (kind.isInstance(h)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean scrolls(Node<?> node) {
            return node instanceof Node.Box<?> b && (b.style().scrollY().isPresent() || b.style().scrollsX());
        }

        private static boolean covers(LayoutBox<?> layer, LayoutBox<?> stack) {
            if (!(layer.content() instanceof Node.Box<?> b) || b.style().passThrough().orElse(false)) {
                return false;
            }
            var l = layer.bounds();
            var s = stack.bounds();
            float e = 0.5f;
            return l.x() <= s.x() + e && l.y() <= s.y() + e && l.x() + l.width() >= s.x() + s.width() - e
                    && l.y() + l.height() >= s.y() + s.height() - e;
        }

        private static Style styleOf(Node<?> node) {
            return switch (node) {
                case Node.Box<?> b -> b.style();
                case Node.Text<?> t -> t.style();
                case Node.Input<?> i -> i.style();
                case Node.Editor<?> e -> e.style();
                case Node.Graphic<?> g -> g.style();
                case Node.Picture<?> p -> p.style();
                case Node.Drawing<?> d -> d.style();
                case Node.Grid<?> g -> g.style();
                case Node.Spacer<?> _, Node.Keyed<?> _, Node.Bind<?> _, Node.Split<?> _ -> null;
            };
        }

        private static Access resolved(LayoutBox<?> box, Node<?> node, Style style, Access given, Role role) {
            var out = given.role().isPresent() ? given : given.role(role);
            if (out.label().isEmpty()) {
                var name = style.tooltip().orElse("");
                if (name.isEmpty() && node instanceof Node.Input<?> in) {
                    name = in.placeholder();
                }
                if (name.isEmpty() && node instanceof Node.Text<?> t) {
                    name = cut(t.content(), TEXT_LIMIT);
                }
                if (name.isEmpty() && NAMED_BY_CONTENT.contains(role)) {
                    var text = new StringBuilder();
                    collect(box, text, true);
                    name = cut(text.toString().strip(), NAME_LIMIT);
                }
                if (name.isEmpty() && role == Role.DIALOG) {
                    name = heading(box).orElse("");
                }
                out = out.label(name);
            }
            if (out.value().isEmpty() && node instanceof Node.Input<?> in && !in.value().isEmpty()) {
                out = out.value(cut(in.value(), TEXT_LIMIT));
            }
            return out;
        }

        private static void collect(LayoutBox<?> box, StringBuilder out, boolean top) {
            var node = box.content();
            var style = styleOf(node);
            if (style == null || style.access().map(Access::hidden).orElse(false) || out.length() > NAME_LIMIT) {
                return;
            }
            if (!top && (HitTest.pressable(box) || FocusTree.focusable(box) || ownNode(style))) {
                return;
            }
            var label = style.access().flatMap(Access::label);
            if (!top && label.isPresent()) {
                append(out, label.get());
                return;
            }
            switch (node) {
                case Node.Text<?> t -> append(out, t.content());
                case Node.Graphic<?> _ -> style.tooltip().ifPresent(tip -> append(out, tip));
                default -> {
                    for (var child : box.children()) {
                        collect(child, out, false);
                    }
                }
            }
        }

        /** Whether a box inside a role named by its content is a node of its own: it says a role, and not text. */
        private static boolean ownNode(Style style) {
            var role = style.access().flatMap(Access::role);
            return role.isPresent() && role.get() != Role.TEXT && role.get() != Role.NONE;
        }

        /** The name of the first box under {@code box} that says it is a {@link Role#HEADING}, in tree order. */
        private static Optional<String> heading(LayoutBox<?> box) {
            for (var child : box.children()) {
                var style = styleOf(child.content());
                if (style == null || style.access().map(Access::hidden).orElse(false)) {
                    continue;
                }
                if (style.access().flatMap(Access::role).orElse(null) == Role.HEADING) {
                    var label = style.access().flatMap(Access::label);
                    if (label.isPresent()) {
                        return label;
                    }
                    var text = new StringBuilder();
                    collect(child, text, true);
                    return Optional.of(cut(text.toString().strip(), NAME_LIMIT));
                }
                var found = heading(child);
                if (found.isPresent()) {
                    return found;
                }
            }
            return Optional.empty();
        }

        private static void append(StringBuilder out, String text) {
            var t = text.strip();
            if (t.isEmpty()) {
                return;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(t);
        }

        private static String cut(String text, int limit) {
            return text.length() <= limit ? text : text.substring(0, limit);
        }

        private static Set<AccessAction> actions(LayoutBox<?> box, boolean text) {
            var out = EnumSet.of(AccessAction.SCROLL_INTO_VIEW);
            if (text && box.content() instanceof Node.Input<?>) {
                out.add(AccessAction.SET_TEXT_SELECTION);
                out.add(AccessAction.REPLACE_SELECTED_TEXT);
            }
            if (text && box.content() instanceof Node.Editor<?> e) {
                out.add(AccessAction.SET_TEXT_SELECTION);
                if (!e.assist().readOnly()) {
                    out.add(AccessAction.REPLACE_SELECTED_TEXT);
                }
            }
            if (HitTest.pressable(box)) {
                out.add(AccessAction.CLICK);
            }
            if (FocusTree.focusable(box)) {
                out.add(AccessAction.FOCUS);
            }
            if (box.content() instanceof Node.Box<?> b && has(b, Handler.OnContextMenu.class)) {
                out.add(AccessAction.SHOW_CONTEXT_MENU);
            }
            return out;
        }
    }
}
