package lotus.desktop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Role;
import lotus.core.AccessAction;
import lotus.core.AccessNode;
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
     * states, set place (0 for none), live code, scroll offsets, action codes and children.
     */
    record Entry(long id, byte role, String label, String description, Optional<String> value, double[] bounds,
                 Optional<double[]> transform, Optional<Byte> toggled, Optional<Boolean> expanded,
                 Optional<Boolean> selected, boolean disabled, int level, int position, int setSize,
                 Optional<Byte> live, float scrollX, float scrollY, byte[] actions, long[] children) {

        Entry {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(description, "description");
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

    /** The whole of {@code tree}, with the tree's info: what a reader gets when it starts listening. */
    static AccessUpdate full(AccessTree tree, float scale, String title) {
        var out = new ArrayList<Entry>(tree.size());
        for (var n : tree.nodes()) {
            out.add(entry(n, scale, title));
        }
        return new AccessUpdate(true, tree.focus(), out);
    }

    /** What changed from {@code before} to {@code tree}, and the focus. */
    static AccessUpdate changes(AccessTree before, AccessTree tree, float scale, String title) {
        var out = new ArrayList<Entry>();
        for (var n : tree.changes(before)) {
            out.add(entry(n, scale, title));
        }
        return new AccessUpdate(false, tree.focus(), out);
    }

    /** Only the focus: what an update says when nothing could be built. */
    static AccessUpdate focusOnly(long focus) {
        return new AccessUpdate(false, focus, List.of());
    }

    private static Entry entry(AccessNode n, float scale, String title) {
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
        var children = new long[n.children().size()];
        for (int c = 0; c < children.length; c++) {
            children[c] = n.children().get(c);
        }
        return new Entry(n.id(), root ? WINDOW : role(n.role()), label, a.description().orElse(""), a.value(),
                new double[] {x, y, x + b.width(), y + b.height()}, transform,
                a.checked().map(AccessUpdate::toggled), a.expanded(), a.selected(),
                a.disabled().orElse(false), a.level().orElse(0), n.position(), n.setSize(),
                a.live().map(AccessUpdate::live), n.scrollX(), n.scrollY(), actions, children);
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
        };
    }

    /** The action an {@code accesskit_action} code asks for, if it is one a node offers. */
    static Optional<AccessAction> action(byte code) {
        return switch (code) {
            case 0 -> Optional.of(AccessAction.CLICK);
            case 1 -> Optional.of(AccessAction.FOCUS);
            case 15 -> Optional.of(AccessAction.SCROLL_INTO_VIEW);
            case 21 -> Optional.of(AccessAction.SHOW_CONTEXT_MENU);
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
