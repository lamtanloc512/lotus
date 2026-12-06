package lotus.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * The factory views build nodes with. It fixes the message type {@code M} once, so chained calls such as
 * {@code ui.row(...).gap(8).onPress(msg)} infer their types without hints.
 *
 * <p>Children come in two forms: static children (varargs, identified by position) or a keyed list from
 * {@link #each}. There is no overload taking an unkeyed {@code List<Node>}: children built from a
 * collection must carry keys.
 *
 * <p>Stateless, immutable and thread-safe.
 *
 * @param <M> the message type handlers produce
 */
public final class Ui<M> {

    private static final Ui<?> INSTANCE = new Ui<>();

    private Ui() {
    }

    /** The factory for message type {@code M}. */
    @SuppressWarnings("unchecked") // Ui holds no M values, so one instance serves every M
    public static <M> Ui<M> of() {
        return (Ui<M>) INSTANCE;
    }

    /**
     * The part drawn by {@code render} from {@code value}, drawn again only when the value at its place changes
     * ({@link Node.Bind}).
     */
    @SuppressWarnings("unchecked") // render only ever receives the value it was given with
    public <T> Node.Bind<M> bind(T value, java.util.function.Function<? super T, ? extends Node<M>> render) {
        Objects.requireNonNull(render, "render");
        return new Node.Bind<>(value, v -> render.apply((T) v));
    }

    /**
     * The children drawn from {@code items}, each by {@code render} with {@code context}, keyed by {@code key}, drawn
     * again only when its item, the context or its place at the end changes ({@link Node.Split}).
     */
    @SuppressWarnings("unchecked") // render and key only ever receive the items and context they were given with
    public <T, C> Node.Split<M> split(List<? extends T> items, Function<? super T, ?> key, C context,
                                      java.util.function.Predicate<? super T> redraws,
                                      java.util.function.BiFunction<? super T, ? super C, ? extends Node<M>> render) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(redraws, "redraws");
        Objects.requireNonNull(render, "render");
        return new Node.Split<>(items, item -> key.apply((T) item), context, item -> redraws.test((T) item),
                (item, c) -> render.apply((T) item, (C) c));
    }

    /** Children left to right. */
    @SafeVarargs
    public final Node.Box<M> row(Node<M>... children) {
        var list = new ArrayList<Node<M>>(children.length);
        for (var child : children) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(child, "child"));
        }
        return box(Axis.ROW, list);
    }

    /** Keyed children left to right. */
    public Node.Box<M> row(List<? extends Node.Keyed<M>> children) {
        return box(Axis.ROW, List.copyOf(children));
    }

    /** Children top to bottom. */
    @SafeVarargs
    public final Node.Box<M> column(Node<M>... children) {
        var list = new ArrayList<Node<M>>(children.length);
        for (var child : children) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(child, "child"));
        }
        return box(Axis.COLUMN, list);
    }

    /** Children stacked in one rectangle, later ones on top; see {@link Axis#STACK}. */
    @SafeVarargs
    public final Node.Box<M> stack(Node<M>... children) {
        var list = new ArrayList<Node<M>>(children.length);
        for (var child : children) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(child, "child"));
        }
        return box(Axis.STACK, list);
    }

    /** Keyed children top to bottom. */
    public Node.Box<M> column(List<? extends Node.Keyed<M>> children) {
        return box(Axis.COLUMN, List.copyOf(children));
    }

    /** A run of text. */
    public Node.Text<M> text(String content) {
        return new Node.Text<>(content, Style.empty());
    }

    /**
     * A single-line text field showing {@code value}; each edit sends {@code onChange.apply(newValue)}.
     * See {@link Node.Input}.
     */
    public Node.Input<M> input(String value, String placeholder, Function<? super String, ? extends M> onChange) {
        return new Node.Input<>(value, placeholder, Style.empty(), Style.empty(), onChange, false);
    }

    /** A vector icon, 16 pixels square in the text colour until styled. See {@link Node.Graphic}. */
    public Node.Graphic<M> icon(Icon icon) {
        return new Node.Graphic<>(icon, Style.empty());
    }

    /** {@code drawing} at its natural size, scaled down to fit the width it gets. See {@link Node.Drawing}. */
    public Node.Drawing<M> drawing(Drawing drawing) {
        return new Node.Drawing<>(drawing, Style.empty());
    }

    /** {@code image} at its natural size, scaled down to fit the width it gets. See {@link Node.Picture}. */
    public Node.Picture<M> picture(Image image) {
        return new Node.Picture<>(image, Node.Picture.Fit.CONTAIN, Style.empty());
    }

    /**
     * A multi-line editor showing {@code text}, with line numbers; each edit sends {@code onChange.apply(change)},
     * the text before it and what it replaced. See {@link Node.Editor}.
     */
    public Node.Editor<M> editor(Rope text, Function<? super Change, ? extends M> onChange) {
        return new Node.Editor<>(text, Style.empty(), Style.empty(), onChange, java.util.Optional.empty(),
                List.of(), Style.empty(), Style.empty(), java.util.Optional.empty(), true, false, Highlighter.NONE, Indent.TABS,
                java.util.Optional.empty(), false, Node.Editor.Assist.none(), Syntax.NONE);
    }

    /**
     * {@link #editor(Rope, Function)} for a text kept as a string: each edit sends
     * {@code onChange.apply(newText)}. {@code \r\n} and {@code \r} are read as {@code \n}.
     */
    public Node.Editor<M> editor(String text, Function<? super String, ? extends M> onChange) {
        Objects.requireNonNull(onChange, "onChange");
        var lines = text.indexOf('\r') < 0 ? text : text.replace("\r\n", "\n").replace('\r', '\n');
        return editor(Rope.of(lines), c -> onChange.apply(c.after().toString()));
    }

    /** A grid of character cells showing {@code cells}: a terminal's screen. See {@link Node.Grid}. */
    public Node.Grid<M> grid(Cells cells) {
        return new Node.Grid<>(cells, Node.Grid.On.none(), Style.empty());
    }

    /** Flexible space with a share of 1. */
    public Node.Spacer<M> spacer() {
        return new Node.Spacer<>(1f);
    }

    /** Flexible space with a share of {@code grow}. */
    public Node.Spacer<M> spacer(float grow) {
        return new Node.Spacer<>(grow);
    }

    /** A pressable row holding {@code label}, sending {@code onPress} when pressed. */
    public Node.Box<M> button(String label, M onPress) {
        return row(text(label)).onPress(onPress);
    }

    /**
     * One keyed node per item, in iteration order.
     *
     * @param items the items
     * @param key   the identity of an item; equal items must have equal keys
     * @param node  builds the node for an item
     * @param <T>   the item type
     */
    public <T> List<Node.Keyed<M>> each(Iterable<? extends T> items,
                                        Function<? super T, ?> key,
                                        Function<? super T, ? extends Node<M>> node) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(node, "node");
        var out = new ArrayList<Node.Keyed<M>>();
        for (T item : items) {
            Node<M> built = node.apply(item);
            out.add(built.key(key.apply(item)));
        }
        return List.copyOf(out);
    }

    private Node.Box<M> box(Axis axis, List<Node<M>> children) {
        return new Node.Box<>(axis, children, Style.empty(), List.of());
    }
}
