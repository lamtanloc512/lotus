package lotus.desktop;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Role;
import lotus.core.AccessAction;
import lotus.core.AccessNode;
import lotus.core.AccessText;
import lotus.core.AccessTree;

/**
 * What one AccessKit tree update says, as plain values: the nodes to push with the codes of the C library's enums,
 * the focus, and whether it carries the tree's info (the first update a reader gets).
 *
 * <ul>
 *   <li><b>Coordinates.</b> AccessKit wants physical pixels, top-down, from the window's top left, with a node's
 *       transform applying to its own bounds and to everything under it. The root's transform scales logical pixels
 *       to physical ones; a scrolled node's transform moves what is in it by its offsets, and its own bounds are
 *       moved the other way first, so it stays where it is. A node under a scrolled one thus stands where
 *       {@link AccessTree#screen} says, and a scroll is one node in an update, not every node it moves.</li>
 *   <li><b>Changes.</b> A full update pushes every node; an update after {@code before} pushes only
 *       {@link AccessTree#changes} and always names the focus.</li>
 *   <li><b>The root</b> is the window: its role is {@code WINDOW} and, with no name of its own, it is named by the
 *       window's title.</li>
 *   <li><b>Text.</b> A node with text has its runs as {@code TEXT_RUN} children after its other children: each
 *       character's UTF-8 length, caret x and width, the characters that begin words, left to right; its selection
 *       names runs and characters, and is left out when either end is in no run. A changed node pushes only the runs
 *       that are not the same instance as before.</li>
 * </ul>
 *
 * <p>Value type: immutable, a pure function of the trees, the scale and the title. The codes are those of AccessKit C
 * 0.23.2's header; {@link AccessKit} writes an update into the library.
 */
record AccessUpdate(boolean full, long focus, List<Entry> nodes) {

    /** The toolkit name the tree's info gives. */
    static final String TOOLKIT = "Lotus";

    AccessUpdate {
        nodes = List.copyOf(nodes);
    }

    /**
     * One node to push: its id, role code, texts ({@code ""} for none, except a value, which may be empty), bounds as
     * x0, y0, x1, y1 in its coordinate space, its transform as AccessKit's six affine coefficients (empty for none),
     * states, set place (0 for none), live code, scroll offsets, action codes, children, what a text run carries and
     * the text selection.
     */
    record Entry(long id, byte role, String label, String description, Optional<String> value, double[] bounds,
                 Optional<double[]> transform, Optional<Byte> toggled, Optional<Boolean> expanded,
                 Optional<Boolean> selected, boolean disabled, int level, int position, int setSize,
                 Optional<Byte> live, float scrollX, float scrollY, byte[] actions, long[] children,
                 Optional<Run> run, Optional<Selection> selection) {

        Entry {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(selection, "selection");
            bounds = bounds.clone();
            transform = transform.map(double[]::clone);
            actions = actions.clone();
            children = children.clone();
        }

        @Override
        public double[] bounds() {
            return bounds.clone();
        }

        @Override
        public Optional<double[]> transform() {
            return transform.map(double[]::clone);
        }

        @Override
        public byte[] actions() {
            return actions.clone();
        }

        @Override
        public long[] children() {
            return children.clone();
        }
    }

    /**
     * What a text run carries: each character's length in UTF-8 bytes, caret x and width from the run's left, the
     * characters that begin words, and the direction code.
     */
    record Run(byte[] lengths, float[] positions, float[] widths, byte[] words, byte direction) {

        Run {
            lengths = lengths.clone();
            positions = positions.clone();
            widths = widths.clone();
            words = words.clone();
        }

        @Override
        public byte[] lengths() {
            return lengths.clone();
        }

        @Override
        public float[] positions() {
            return positions.clone();
        }

        @Override
        public float[] widths() {
            return widths.clone();
        }

        @Override
        public byte[] words() {
            return words.clone();
        }
    }

    /** A text selection as AccessKit names it: the anchor's and the focus's run ids and characters. */
    record Selection(long anchorRun, long anchorCharacter, long focusRun, long focusCharacter) {
    }

    /** {@code ACCESSKIT_ROLE_TEXT_RUN}. */
    static final byte TEXT_RUN = 1;

    /** {@code ACCESSKIT_TEXT_DIRECTION_LEFT_TO_RIGHT}. */
    static final byte LEFT_TO_RIGHT = 0;

    /** The whole of {@code tree}, with the tree's info: what a reader gets when it starts listening. */
    static AccessUpdate full(AccessTree tree, float scale, String title) {
        var out = new ArrayList<Entry>(tree.size());
        for (var n : tree.nodes()) {
            out.add(entry(tree, n, scale, title));
            runs(n, AccessTree.EMPTY, out);
        }
        return new AccessUpdate(true, tree.focus(), out);
    }

    /** What changed from {@code before} to {@code tree}, and the focus. */
    static AccessUpdate changes(AccessTree before, AccessTree tree, float scale, String title) {
        var out = new ArrayList<Entry>();
        for (var n : tree.changes(before)) {
            out.add(entry(tree, n, scale, title));
            runs(n, before, out);
        }
        return new AccessUpdate(false, tree.focus(), out);
    }

    private static void runs(AccessNode n, AccessTree before, List<Entry> out) {
        if (n.text().isEmpty()) {
            return;
        }
        var runs = n.text().get().runs();
        for (int i = 0; i < runs.size(); i++) {
            long id = n.runs().get(i);
            var run = runs.get(i);
            if (before.run(id).map(AccessTree.RunAt::run).orElse(null) != run) {
                out.add(run(id, run));
            }
        }
    }

    private static Entry run(long id, AccessText.Run run) {
        var b = run.bounds();
        var text = run.text();
        int n = run.characters();
        var lengths = new byte[n];
        int at = 0;
        var chars = run.lengths();
        for (int i = 0; i < n; i++) {
            lengths[i] = (byte) text.substring(at, at + chars[i]).getBytes(StandardCharsets.UTF_8).length;
            at += chars[i];
        }
        var starts = run.words();
        var words = new byte[starts.length];
        for (int i = 0; i < words.length; i++) {
            words[i] = (byte) starts[i];
        }
        return new Entry(id, TEXT_RUN, "", "", Optional.of(text),
                new double[] {b.x(), b.y(), b.x() + b.width(), b.y() + b.height()}, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, 0, 0, 0, Optional.empty(), 0, 0,
                new byte[0], new long[0],
                Optional.of(new Run(lengths, run.positions(), run.widths(), words, LEFT_TO_RIGHT)),
                Optional.empty());
    }

    private static Optional<Selection> selection(AccessTree tree, AccessNode n) {
        var text = n.text().filter(AccessText::hasSelection);
        if (text.isEmpty()) {
            return Optional.empty();
        }
        var anchor = tree.runPlace(n.id(), text.get().anchor());
        var focus = tree.runPlace(n.id(), text.get().focus());
        if (anchor.isEmpty() || focus.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Selection(anchor.get().run(), anchor.get().character(), focus.get().run(),
                focus.get().character()));
    }

    /** Only the focus: what an update says when nothing could be built. */
    static AccessUpdate focusOnly(long focus) {
        return new AccessUpdate(false, focus, List.of());
    }

    private static Entry entry(AccessTree tree, AccessNode n, float scale, String title) {
        var a = n.access();
        boolean root = n.id() == AccessTree.ROOT;
        var b = n.bounds();
        double sx = n.scrollX();
        double sy = n.scrollY();
        Optional<double[]> transform = Optional.empty();
        double x = b.x();
        double y = b.y();
        if (root && scale != 1f) {
            transform = Optional.of(new double[] {scale, 0, 0, scale, 0, 0});
        } else if (!root && (sx != 0 || sy != 0)) {
            transform = Optional.of(new double[] {1, 0, 0, 1, -sx, -sy});
            x += sx;
            y += sy;
        }
        String label = n.name().isEmpty() && root ? title : n.name();
        var actions = new byte[n.actions().size()];
        int i = 0;
        for (var action : AccessAction.values()) {
            if (n.actions().contains(action)) {
                actions[i++] = action(action);
            }
        }
        var children = new long[n.children().size() + n.runs().size()];
        for (int c = 0; c < n.children().size(); c++) {
            children[c] = n.children().get(c);
        }
        for (int r = 0; r < n.runs().size(); r++) {
            children[n.children().size() + r] = n.runs().get(r);
        }
        return new Entry(n.id(), root ? WINDOW : role(n.role()), label, a.description().orElse(""), a.value(),
                new double[] {x, y, x + b.width(), y + b.height()}, transform,
                a.checked().map(AccessUpdate::toggled), a.expanded(), a.selected(),
                a.disabled().orElse(false), a.level().orElse(0), n.position(), n.setSize(),
                a.live().map(AccessUpdate::live), n.scrollX(), n.scrollY(), actions, children, Optional.empty(),
                selection(tree, n));
    }

    /** {@code ACCESSKIT_ROLE_WINDOW}. */
    static final byte WINDOW = (byte) 133;

    /** The {@code accesskit_role} for {@code role}; {@link Role#NONE}, which is never a node, is a generic container. */
    static byte role(Role role) {
        return (byte) switch (role) {
            case BUTTON -> 18;
            case LINK -> 5;
            case CHECKBOX -> 15;
            case SWITCH -> 29;
            case RADIO -> 16;
            case RADIO_GROUP -> 102;
            case SLIDER -> 113;
            case TEXT_FIELD -> 17;
            case TEXT_AREA -> 31;
            case TAB -> 120;
            case TAB_LIST -> 121;
            case TAB_PANEL -> 122;
            case LIST -> 24;
            case LIST_ITEM -> 7;
            case TREE -> 129;
            case TREE_ITEM -> 9;
            case MENU -> 30;
            case MENU_ITEM -> 11;
            case MENU_BAR -> 93;
            case DIALOG -> 66;
            case ALERT -> 44;
            case STATUS -> 116;
            case HEADING -> 80;
            case IMAGE -> 4;
            case PROGRESS -> 101;
            case TOOLBAR -> 127;
            case GROUP -> 78;
            case REGION -> 103;
            case SCROLL_VIEW -> 108;
            case SPLITTER -> 115;
            case TERMINAL -> 181;
            case DOCUMENT -> 68;
            case TEXT -> 3;
            case NONE -> 14;
        };
    }

    /** The {@code accesskit_action} for {@code action}. */
    static byte action(AccessAction action) {
        return (byte) switch (action) {
            case CLICK -> 0;
            case FOCUS -> 1;
            case SCROLL_INTO_VIEW -> 15;
            case SHOW_CONTEXT_MENU -> 21;
            case SET_TEXT_SELECTION -> 18;
            case REPLACE_SELECTED_TEXT -> 10;
        };
    }

    /** The action an {@code accesskit_action} code asks for, if it is one a node offers. */
    static Optional<AccessAction> action(byte code) {
        return switch (code) {
            case 0 -> Optional.of(AccessAction.CLICK);
            case 1 -> Optional.of(AccessAction.FOCUS);
            case 15 -> Optional.of(AccessAction.SCROLL_INTO_VIEW);
            case 21 -> Optional.of(AccessAction.SHOW_CONTEXT_MENU);
            case 18 -> Optional.of(AccessAction.SET_TEXT_SELECTION);
            case 10 -> Optional.of(AccessAction.REPLACE_SELECTED_TEXT);
            default -> Optional.empty();
        };
    }

    /** The {@code accesskit_toggled} for {@code checked}. */
    static byte toggled(Access.Checked checked) {
        return (byte) switch (checked) {
            case OFF -> 0;
            case ON -> 1;
            case MIXED -> 2;
        };
    }

    /** The {@code accesskit_live} for {@code how}. */
    static byte live(Access.Politeness how) {
        return (byte) switch (how) {
            case POLITE -> 1;
            case ASSERTIVE -> 2;
        };
    }
}
