package lotus.api;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Consumer;
import lotus.motion.Spring;

/**
 * Visual and sizing properties of a node. Each property is either set or unset.
 *
 * <p>Monoid: {@link #empty()} with {@link #combine}: a property set on the right overrides the left.
 * <ul>
 *   <li>Associativity: {@code a.combine(b).combine(c).equals(a.combine(b.combine(c)))}</li>
 *   <li>Identity: {@code empty().combine(a).equals(a) && a.combine(empty()).equals(a)}</li>
 *   <li>Right wins: if {@code b} sets a property, {@code a.combine(b)} has {@code b}'s value</li>
 * </ul>
 *
 * <p>Value type: immutable and thread-safe. Every "setter" returns a new style.
 */
public final class Style {

    private static final Style EMPTY = new Builder().build();

    // null means "unset"; accessors expose these as Optional / OptionalDouble (Effective Java Item 55)
    private final Insets padding;
    private final Float gap;
    private final Color background;
    private final Float radius;
    private final Align align;
    private final Color color;
    private final Float fontSize;
    private final FontWeight fontWeight;
    private final Boolean italic;
    private final Float width;
    private final Float height;
    private final Float grow;
    private final Border border;
    private final Shadow shadow;
    private final Float lineHeight;
    private final Float letterSpacing;
    private final Integer maxLines;
    private final Float maxWidth;
    private final Float shrinkTo;
    private final Float maxHeight;
    private final String fontFamily;
    private final ScrollAnchor scrollY;
    private final Boolean scrollX;
    private final Style hover;
    private final Style active;
    private final Spring transition;
    private final Boolean clip;
    private final Boolean passThrough;
    private final Boolean reveal;
    private final Boolean noWrap;
    private final Boolean wraps;
    private final Integer giveUp;
    private final Boolean keepEnd;
    private final Float sheen;
    private final Float opacity;
    private final Offstage enter;
    private final Offstage exit;
    private final Cycle cycle;
    private final Cursor cursor;
    private final String tooltip;
    private final Boolean selectable;
    private final Boolean windowed;
    private final Boolean pans;
    private final Access access;

    private Style(Builder b) {
        padding = b.padding;
        gap = b.gap;
        background = b.background;
        radius = b.radius;
        align = b.align;
        color = b.color;
        fontSize = b.fontSize;
        fontWeight = b.fontWeight;
        italic = b.italic;
        width = b.width;
        height = b.height;
        grow = b.grow;
        border = b.border;
        shadow = b.shadow;
        lineHeight = b.lineHeight;
        letterSpacing = b.letterSpacing;
        maxLines = b.maxLines;
        maxWidth = b.maxWidth;
        shrinkTo = b.shrinkTo;
        maxHeight = b.maxHeight;
        fontFamily = b.fontFamily;
        scrollY = b.scrollY;
        scrollX = b.scrollX;
        hover = b.hover;
        active = b.active;
        transition = b.transition;
        clip = b.clip;
        passThrough = b.passThrough;
        reveal = b.reveal;
        noWrap = b.noWrap;
        wraps = b.wraps;
        giveUp = b.giveUp;
        keepEnd = b.keepEnd;
        sheen = b.sheen;
        opacity = b.opacity;
        enter = b.enter;
        exit = b.exit;
        cycle = b.cycle;
        cursor = b.cursor;
        tooltip = b.tooltip;
        selectable = b.selectable;
        windowed = b.windowed;
        pans = b.pans;
        access = b.access;
    }

    /** A style with no property set; the identity of {@link #combine}. */
    public static Style empty() {
        return EMPTY;
    }

    /** Properties set in {@code other} override those in this style. */
    public Style combine(Style other) {
        Objects.requireNonNull(other, "other");
        if (other == EMPTY) {
            return this;
        }
        if (this == EMPTY) {
            return other;
        }
        return with(b -> {
            if (other.padding != null) b.padding = other.padding;
            if (other.gap != null) b.gap = other.gap;
            if (other.background != null) b.background = other.background;
            if (other.radius != null) b.radius = other.radius;
            if (other.align != null) b.align = other.align;
            if (other.color != null) b.color = other.color;
            if (other.fontSize != null) b.fontSize = other.fontSize;
            if (other.fontWeight != null) b.fontWeight = other.fontWeight;
            if (other.italic != null) b.italic = other.italic;
            if (other.width != null) b.width = other.width;
            if (other.height != null) b.height = other.height;
            if (other.grow != null) b.grow = other.grow;
            if (other.border != null) b.border = other.border;
            if (other.shadow != null) b.shadow = other.shadow;
            if (other.lineHeight != null) b.lineHeight = other.lineHeight;
            if (other.letterSpacing != null) b.letterSpacing = other.letterSpacing;
            if (other.maxLines != null) b.maxLines = other.maxLines;
            if (other.maxWidth != null) b.maxWidth = other.maxWidth;
            if (other.shrinkTo != null) b.shrinkTo = other.shrinkTo;
            if (other.maxHeight != null) b.maxHeight = other.maxHeight;
            if (other.fontFamily != null) b.fontFamily = other.fontFamily;
            if (other.scrollY != null) b.scrollY = other.scrollY;
            if (other.scrollX != null) b.scrollX = other.scrollX;
            if (other.hover != null) b.hover = b.hover == null ? other.hover : b.hover.combine(other.hover);
            if (other.active != null) b.active = b.active == null ? other.active : b.active.combine(other.active);
            if (other.transition != null) b.transition = other.transition;
            if (other.clip != null) b.clip = other.clip;
            if (other.passThrough != null) b.passThrough = other.passThrough;
            if (other.reveal != null) b.reveal = other.reveal;
            if (other.noWrap != null) b.noWrap = other.noWrap;
            if (other.wraps != null) b.wraps = other.wraps;
            if (other.giveUp != null) b.giveUp = other.giveUp;
            if (other.keepEnd != null) b.keepEnd = other.keepEnd;
            if (other.sheen != null) b.sheen = other.sheen;
            if (other.opacity != null) b.opacity = other.opacity;
            if (other.enter != null) b.enter = other.enter;
            if (other.exit != null) b.exit = other.exit;
            if (other.cycle != null) b.cycle = other.cycle;
            if (other.cursor != null) b.cursor = other.cursor;
            if (other.tooltip != null) b.tooltip = other.tooltip;
            if (other.selectable != null) b.selectable = other.selectable;
            if (other.windowed != null) b.windowed = other.windowed;
            if (other.pans != null) b.pans = other.pans;
            if (other.access != null) b.access = b.access == null ? other.access : b.access.combine(other.access);
        });
    }

    /** Space inside the box, around its children. */
    public Style padding(Insets value) {
        Objects.requireNonNull(value, "padding");
        return with(b -> b.padding = value);
    }

    /**
     * Space between adjacent children, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style gap(float value) {
        var v = nonNegative("gap", value);
        return with(b -> b.gap = v);
    }

    /** Fill colour behind the content. */
    public Style background(Color value) {
        Objects.requireNonNull(value, "background");
        return with(b -> b.background = value);
    }

    /**
     * Corner radius, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style radius(float value) {
        var v = nonNegative("radius", value);
        return with(b -> b.radius = v);
    }

    /** Cross-axis alignment of children. */
    public Style align(Align value) {
        Objects.requireNonNull(value, "align");
        return with(b -> b.align = value);
    }

    /** Text colour. */
    public Style color(Color value) {
        Objects.requireNonNull(value, "color");
        return with(b -> b.color = value);
    }

    /**
     * Font size, in logical pixels.
     *
     * @throws IllegalArgumentException if not positive, NaN or infinite
     */
    public Style fontSize(float value) {
        if (!Float.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("fontSize must be finite and > 0, got " + value);
        }
        return with(b -> b.fontSize = value);
    }

    /** Font weight. */
    public Style fontWeight(FontWeight value) {
        Objects.requireNonNull(value, "fontWeight");
        return with(b -> b.fontWeight = value);
    }

    /** Italic ({@code true}) or upright; drawn in the editor's syntax colours. */
    public Style italic(boolean value) {
        return with(b -> b.italic = value);
    }

    /**
     * A fixed width in logical pixels, padding included. Replaces the intrinsic width and is not stretched.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style width(float value) {
        var v = nonNegative("width", value);
        return with(b -> b.width = v);
    }

    /**
     * A fixed height in logical pixels, padding included. Replaces the intrinsic height and is not
     * stretched.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style height(float value) {
        var v = nonNegative("height", value);
        return with(b -> b.height = v);
    }

    /**
     * This node's share of the free space on its parent's main axis, added to its own size. 0 (the default)
     * takes no share.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style grow(float value) {
        var v = nonNegative("grow", value);
        return with(b -> b.grow = v);
    }

    /** A line around the box, drawn inside its bounds. */
    public Style border(Border value) {
        Objects.requireNonNull(value, "border");
        return with(b -> b.border = value);
    }

    /** A soft shadow behind the box. */
    public Style shadow(Shadow value) {
        Objects.requireNonNull(value, "shadow");
        return with(b -> b.shadow = value);
    }

    /**
     * Line height as a multiple of the font size (1.5 is airy body text).
     *
     * @throws IllegalArgumentException if not positive and finite
     */
    public Style lineHeight(float multiple) {
        if (!Float.isFinite(multiple) || multiple <= 0) {
            throw new IllegalArgumentException("lineHeight must be finite and > 0, got " + multiple);
        }
        return with(b -> b.lineHeight = multiple);
    }

    /**
     * Extra space after every character, in logical pixels; negative tightens.
     *
     * @throws IllegalArgumentException if NaN or infinite
     */
    public Style letterSpacing(float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("letterSpacing must be finite, got " + value);
        }
        var v = value == 0f ? 0f : value;
        return with(b -> b.letterSpacing = v);
    }

    /**
     * The most lines text may wrap to; the last one ends in an ellipsis if text is cut.
     *
     * @throws IllegalArgumentException if less than 1
     */
    public Style maxLines(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("maxLines must be >= 1, got " + value);
        }
        return with(b -> b.maxLines = value);
    }

    /**
     * The widest the node may be, padding included; text wraps to fit.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style maxWidth(float value) {
        var v = nonNegative("maxWidth", value);
        return with(b -> b.maxWidth = v);
    }

    /**
     * Lets a node with a fixed {@link #width} give some of it back when its row overflows, down to {@code value}
     * (padding included): {@code flex: 0 1 width} with a {@code min-width}. Nodes that shrink share the loss in
     * proportion to their widths; a fixed width without this never shrinks, and a row that cannot lose enough
     * overflows as ever. The node counts as {@code value} wide when an enclosing row works out its own minimum.
     * Meant for panels the user sizes, which a small window must not squeeze out the content next to them. In a
     * column it does the same for a fixed {@link #height}, once the column's growers have given all their room.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style shrinkTo(float value) {
        var v = nonNegative("shrinkTo", value);
        return with(b -> b.shrinkTo = v);
    }

    /**
     * The tallest the node may be, padding included: a column taller than this is cut to it, and scrolls if
     * it is a {@link #scrollY} column. An explicit {@link #height} wins.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style maxHeight(float value) {
        var v = nonNegative("maxHeight", value);
        return with(b -> b.maxHeight = v);
    }

    /**
     * The font family text is set in, by name ({@code "Recursive"}); unset means the renderer's default.
     *
     * @throws IllegalArgumentException if blank
     */
    public Style fontFamily(String family) {
        Objects.requireNonNull(family, "fontFamily");
        if (family.isBlank()) {
            throw new IllegalArgumentException("fontFamily must not be blank");
        }
        return with(b -> b.fontFamily = family);
    }

    /**
     * Scrolls the box's content vertically when it is taller than the box, keeping {@code anchor}'s edge in
     * view. The box needs a bounded height to scroll: a fixed height, or {@code grow} inside a column (a
     * growing child gives space back when its column overflows). The offset belongs to the runtime, not to
     * the view: scrolling never re-runs {@code view}.
     */
    public Style scrollY(ScrollAnchor anchor) {
        Objects.requireNonNull(anchor, "anchor");
        return with(b -> b.scrollY = anchor);
    }

    /**
     * Scrolls a column's content sideways when a child is wider than the box. The children are laid out as wide as
     * the widest of them wants, the box's width at least, so none is cut short and all stay one width; the offset
     * belongs to the runtime, as {@link #scrollY}'s does.
     */
    public Style scrollX() {
        return with(b -> b.scrollX = true);
    }

    /**
     * Combined over this style while the pointer is over the box, like CSS {@code :hover}. Hover styles
     * combine with each other as styles do, so the monoid laws hold. The runtime applies them; the view never
     * knows where the pointer is.
     */
    public Style hover(Style extra) {
        Objects.requireNonNull(extra, "extra");
        return with(b -> b.hover = b.hover == null ? extra : b.hover.combine(extra));
    }

    /**
     * Combined over this style (and its hover style) while the pointer holds the box down, like CSS
     * {@code :active}: a button that answers the press. Active styles combine like hover styles.
     */
    public Style active(Style extra) {
        Objects.requireNonNull(extra, "extra");
        return with(b -> b.active = b.active == null ? extra : b.active.combine(extra));
    }

    /** The style combined over this one while the box is pressed, if set. */
    public Optional<Style> active() {
        return Optional.ofNullable(active);
    }

    /**
     * Animates changes of this box's background and border colour and its {@link #opacity} (from hover, or from
     * a new view) on {@code spring}, like a CSS {@code transition}. Colours move in OKLab, so a fade looks even.
     * Nothing animates when the box first appears: that is {@link #enter}.
     */
    public Style transition(Spring spring) {
        Objects.requireNonNull(spring, "spring");
        return with(b -> b.transition = spring);
    }

    /**
     * Clips the box's children to its rounded shape, like CSS {@code overflow: hidden}, so a child's square
     * background never covers the box's corners. The box's border is drawn over its children either way.
     */
    public Style clip(boolean value) {
        return with(b -> b.clip = value);
    }

    /**
     * Lets the pointer through to what lies under the box, like CSS {@code pointer-events: none}: for a layer
     * that covers the window but only shows a few things (notifications, a hover card). Inherited: the box's
     * children let it through too, unless one sets it {@code false} again (a notification's card).
     */
    public Style reveal(boolean value) {
        return with(b -> b.reveal = value);
    }

    /**
     * Whether the scrolling boxes around this node scroll to show it when it appears (its node id was not on screen in
     * the frame before): the program moves a list's chosen row by giving the chosen row's node a new key and this flag.
     */
    public Optional<Boolean> reveal() {
        return Optional.ofNullable(reveal);
    }

    public Style passThrough(boolean value) {
        return with(b -> b.passThrough = value);
    }

    /**
     * Keeps a text on one line, like CSS {@code white-space: nowrap}: a row never shrinks it below its whole
     * width (a button's label). Applies to the text it is set on.
     */
    public Style noWrap(boolean value) {
        return with(b -> b.noWrap = value);
    }

    /** Whether the text stays on one line, if set. */
    public Optional<Boolean> noWrap() {
        return Optional.ofNullable(noWrap);
    }

    /**
     * Lets a row's children flow onto the next line when they do not fit, like CSS {@code flex-wrap: wrap}:
     * for a paragraph of words and styled runs. The gap is only between neighbours on a line, lines touch,
     * and each line is as tall as its tallest child. A child wider than the row sits alone on its line.
     */
    public Style wraps(boolean value) {
        return with(b -> b.wraps = value);
    }

    /** Whether a row's children flow onto further lines, if set. */
    public Optional<Boolean> wraps() {
        return Optional.ofNullable(wraps);
    }

    /**
     * Sets the order in which a row that overflows takes width back from its children: the higher the rank,
     * the earlier the child gives up. Children of the same rank share the loss in proportion to their natural
     * widths, as {@code flex-shrink} does, down to their min-content widths; a child that is still in the way
     * then gives up all of its width (give it {@code clip} so its content does not spill over its neighbours).
     * Only when every ranked child is gone do the children without a rank shrink, as ever. 0 is no rank.
     *
     * @throws IllegalArgumentException if negative
     */
    public Style giveUp(int rank) {
        if (rank < 0) {
            throw new IllegalArgumentException("giveUp must be >= 0, got " + rank);
        }
        return with(b -> b.giveUp = rank);
    }

    /** The give-up rank, if set. */
    public OptionalInt giveUp() {
        return giveUp == null ? OptionalInt.empty() : OptionalInt.of(giveUp);
    }

    /**
     * Keeps the end of a text that does not fit: it stays on one line, and what is cut is its start, replaced
     * by an ellipsis (a file path keeps its file name). Applies to the text it is set on.
     */
    public Style keepEnd(boolean value) {
        return with(b -> b.keepEnd = value);
    }

    /** Whether a text that does not fit keeps its end, if set. */
    public Optional<Boolean> keepEnd() {
        return Optional.ofNullable(keepEnd);
    }

    /**
     * A soft light from above over the background, as on a raised button: the top edge is lightened by
     * {@code value} (0 to 1, as white's opacity), fading to nothing at the bottom. It is drawn over whatever the
     * background is at the moment, so hover and pressed colours keep it. 0 draws nothing.
     *
     * @throws IllegalArgumentException if {@code value} is not between 0 and 1
     */
    public Style sheen(float value) {
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException("sheen must be between 0 and 1, got " + value);
        }
        return with(b -> b.sheen = value);
    }

    /** The light from above over the background, if set. */
    public OptionalDouble sheen() {
        return optional(sheen);
    }

    /**
     * How opaque the box and everything in it are drawn, 0 (invisible) to 1 (the default), as CSS {@code opacity}:
     * the box is drawn as one layer, then blended at this strength. A {@link #transition} animates changes of it.
     * Only the drawing changes: an invisible box still takes its room and the pointer.
     *
     * @throws IllegalArgumentException if {@code value} is not between 0 and 1
     */
    public Style opacity(float value) {
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException("opacity must be between 0 and 1, got " + value);
        }
        return with(b -> b.opacity = value);
    }

    /** The opacity, if set. */
    public OptionalDouble opacity() {
        return optional(opacity);
    }

    /**
     * How the box comes onto the screen: when its node first appears in the tree (by its identity, so a box that
     * only changes, such as a reply whose text grows, does not come in again), it is drawn from {@code from} to its
     * place on {@code from}'s spring. Nothing enters on the first frame of a window, and with reduced motion a box is
     * at its place at once. The runtime does it; the view only says how.
     */
    public Style enter(Offstage from) {
        Objects.requireNonNull(from, "from");
        return with(b -> b.enter = from);
    }

    /** How the box enters, if it does. */
    public Optional<Offstage> enter() {
        return Optional.ofNullable(enter);
    }

    /**
     * How the box leaves the screen: when its node is gone from the tree, the runtime goes on drawing it as it was
     * last drawn, moving to {@code to} on {@code to}'s spring, then forgets it. While it leaves it takes no room
     * and no input: the next view is laid out and answers the pointer as if it were gone. It is drawn over its
     * former siblings, inside the nearest box that is still there. With reduced motion it is gone at once.
     */
    public Style exit(Offstage to) {
        Objects.requireNonNull(to, "to");
        return with(b -> b.exit = to);
    }

    /** How the box leaves, if it does. */
    public Optional<Offstage> exit() {
        return Optional.ofNullable(exit);
    }

    /** Motion that goes on by itself while the box is on screen: a spin, a pulse or a shimmer; see {@link Cycle}. */
    public Style cycle(Cycle value) {
        Objects.requireNonNull(value, "cycle");
        return with(b -> b.cycle = value);
    }

    /** The motion that goes on by itself, if any. */
    public Optional<Cycle> cycle() {
        return Optional.ofNullable(cycle);
    }

    /**
     * The mouse pointer's shape over the box and what is in it, like CSS {@code cursor}: inherited, so the nearest
     * box around the pointer that sets one decides (a text input and an editor's text keep their I-beam, a
     * dragged box its resize arrows). Unset, the pointer is an arrow.
     */
    public Style cursor(Cursor value) {
        Objects.requireNonNull(value, "cursor");
        return with(b -> b.cursor = value);
    }

    /**
     * What a tooltip says when the pointer rests on the box a moment: a short label, one line, drawn near the box by
     * the runtime. Not inherited: the deepest box under the pointer that sets one shows it. Blank text sets none.
     */
    public Style tooltip(String text) {
        Objects.requireNonNull(text, "tooltip");
        return text.isBlank() ? this : with(b -> b.tooltip = text.strip());
    }

    /** The tooltip's text, if set. */
    public Optional<String> tooltip() {
        return Optional.ofNullable(tooltip);
    }

    /**
     * What a screen reader says about the box ({@link Access}): combined over what the style already says, property by
     * property, so {@code role} and {@code label} set apart add up. Not inherited.
     */
    public Style access(Access value) {
        Objects.requireNonNull(value, "access");
        return value.isEmpty() ? this : with(b -> b.access = b.access == null ? value : b.access.combine(value));
    }

    /** This style with {@code role} for screen readers; see {@link #access(Access)}. */
    public Style role(Role role) {
        return access(Access.of(role));
    }

    /** This style named {@code text} for screen readers; blank text sets none. See {@link #access(Access)}. */
    public Style label(String text) {
        return access(Access.empty().label(text));
    }

    /** What a screen reader says about the box, if anything is set. */
    public Optional<Access> access() {
        return Optional.ofNullable(access);
    }

    /** The pointer shape, if set. */
    public Optional<Cursor> cursor() {
        return Optional.ofNullable(cursor);
    }

    /**
     * Whether the user may select the text in the box and what is in it by dragging over it, as in a browser, and
     * copy it: inherited like {@link #cursor}, so the nearest box (or text) around a text that sets it decides, and
     * {@code false} inside a selectable box turns a part off. Unset, text is not selectable. Text inputs and editors
     * select their own text whatever this says.
     */
    public Style selectable(boolean value) {
        return with(b -> b.selectable = value);
    }

    /** Whether text is selectable, if set. */
    public Optional<Boolean> selectable() {
        return Optional.ofNullable(selectable);
    }

    /**
     * Whether a column places only the children near what its nearest scrolling box shows, like CSS
     * {@code content-visibility: auto}: every child is measured, so the column is as tall as all of them and the
     * scrollbar is exact, but a child well outside the view (more than the scrolling box's height above or below it)
     * gets no box, so nothing walks, hits or paints it, except a child that asks to be revealed ({@link #reveal}),
     * which gets one with every child between it and the view. Its children must all be keyed. Not inherited; ignored by a
     * row, a stack, a wrapping or sideways-scrolling column, and by a column with no scrolling box around it.
     */
    public Style windowed(boolean value) {
        return with(b -> b.windowed = value);
    }

    /** Whether a column places only the children near its view, if set. */
    public Optional<Boolean> windowed() {
        return Optional.ofNullable(windowed);
    }

    /**
     * A scrolling box that moves with the pointer: the button held down on it, or on anything inside it that is not
     * pressed, dragged or edited, and moved, scrolls it by as much the other way, like a hand pushing a picture.
     * A press that does not move is still a press, and a double press still a double press. Not inherited.
     */
    public Style pans(boolean value) {
        return with(b -> b.pans = value);
    }

    /** Whether this scrolling box pans with the pointer, if set. */
    public Optional<Boolean> pans() {
        return Optional.ofNullable(pans);
    }

    /** Whether the pointer passes through the box, if set. */
    public Optional<Boolean> passThrough() {
        return Optional.ofNullable(passThrough);
    }

    /** Whether children are clipped to the box's rounded shape, if set. */
    public Optional<Boolean> clip() {
        return Optional.ofNullable(clip);
    }

    /** The padding, if set. */
    public Optional<Insets> padding() {
        return Optional.ofNullable(padding);
    }

    /** The gap between children, if set. */
    public OptionalDouble gap() {
        return optional(gap);
    }

    /** The background colour, if set. */
    public Optional<Color> background() {
        return Optional.ofNullable(background);
    }

    /** The corner radius, if set. */
    public OptionalDouble radius() {
        return optional(radius);
    }

    /** The cross-axis alignment, if set. */
    public Optional<Align> align() {
        return Optional.ofNullable(align);
    }

    /** The text colour, if set. */
    public Optional<Color> color() {
        return Optional.ofNullable(color);
    }

    /** The font size, if set. */
    public OptionalDouble fontSize() {
        return optional(fontSize);
    }

    /** The font weight, if set. */
    public Optional<FontWeight> fontWeight() {
        return Optional.ofNullable(fontWeight);
    }

    /** Whether the text is italic, if set. */
    public Optional<Boolean> italic() {
        return Optional.ofNullable(italic);
    }

    /** The fixed width, if set. */
    public OptionalDouble width() {
        return optional(width);
    }

    /** The fixed height, if set. */
    public OptionalDouble height() {
        return optional(height);
    }

    /** The share of free space, if set. */
    public OptionalDouble grow() {
        return optional(grow);
    }

    /** The border, if set. */
    public Optional<Border> border() {
        return Optional.ofNullable(border);
    }

    /** The shadow, if set. */
    public Optional<Shadow> shadow() {
        return Optional.ofNullable(shadow);
    }

    /** The line height multiple, if set. */
    public OptionalDouble lineHeight() {
        return optional(lineHeight);
    }

    /** The letter spacing, if set. */
    public OptionalDouble letterSpacing() {
        return optional(letterSpacing);
    }

    /** The most lines, if set. */
    public OptionalInt maxLines() {
        return maxLines == null ? OptionalInt.empty() : OptionalInt.of(maxLines);
    }

    /** The widest the node may be, if set. */
    public OptionalDouble maxWidth() {
        return optional(maxWidth);
    }

    /** How narrow a node of fixed width may be made by an overflowing row, if it may be made narrower at all. */
    public OptionalDouble shrinkTo() {
        return optional(shrinkTo);
    }

    /** The tallest the node may be, if set. */
    public OptionalDouble maxHeight() {
        return optional(maxHeight);
    }

    /** The font family, if set. */
    public Optional<String> fontFamily() {
        return Optional.ofNullable(fontFamily);
    }

    /** Which edge a scrolling box keeps in view, if it scrolls. */
    public Optional<ScrollAnchor> scrollY() {
        return Optional.ofNullable(scrollY);
    }

    /** Whether the box scrolls sideways ({@link #scrollX()}). */
    public boolean scrollsX() {
        return Boolean.TRUE.equals(scrollX);
    }

    /** The style combined over this one while the pointer is over the box, if set. */
    public Optional<Style> hover() {
        return Optional.ofNullable(hover);
    }

    /** How colour changes animate, if they do. */
    public Optional<Spring> transition() {
        return Optional.ofNullable(transition);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Style s
                && Objects.equals(padding, s.padding)
                && Objects.equals(gap, s.gap)
                && Objects.equals(background, s.background)
                && Objects.equals(radius, s.radius)
                && align == s.align
                && Objects.equals(color, s.color)
                && Objects.equals(fontSize, s.fontSize)
                && fontWeight == s.fontWeight
                && Objects.equals(italic, s.italic)
                && Objects.equals(width, s.width)
                && Objects.equals(height, s.height)
                && Objects.equals(grow, s.grow)
                && Objects.equals(border, s.border)
                && Objects.equals(shadow, s.shadow)
                && Objects.equals(lineHeight, s.lineHeight)
                && Objects.equals(letterSpacing, s.letterSpacing)
                && Objects.equals(maxLines, s.maxLines)
                && Objects.equals(maxWidth, s.maxWidth)
                && Objects.equals(maxHeight, s.maxHeight)
                && Objects.equals(fontFamily, s.fontFamily)
                && Objects.equals(scrollY, s.scrollY)
                && Objects.equals(scrollX, s.scrollX)
                && Objects.equals(hover, s.hover)
                && Objects.equals(active, s.active)
                && Objects.equals(transition, s.transition)
                && Objects.equals(clip, s.clip)
                && Objects.equals(passThrough, s.passThrough)
                && Objects.equals(reveal, s.reveal)
                && Objects.equals(noWrap, s.noWrap)
                && Objects.equals(wraps, s.wraps)
                && Objects.equals(giveUp, s.giveUp)
                && Objects.equals(shrinkTo, s.shrinkTo)
                && Objects.equals(keepEnd, s.keepEnd)
                && Objects.equals(sheen, s.sheen)
                && Objects.equals(opacity, s.opacity)
                && Objects.equals(enter, s.enter)
                && Objects.equals(exit, s.exit)
                && Objects.equals(cycle, s.cycle)
                && Objects.equals(cursor, s.cursor)
                && Objects.equals(tooltip, s.tooltip)
                && Objects.equals(selectable, s.selectable)
                && Objects.equals(windowed, s.windowed)
                && Objects.equals(pans, s.pans)
                && Objects.equals(access, s.access);
    }

    @Override
    public int hashCode() {
        return Objects.hash(padding, gap, background, radius, align, color, fontSize, fontWeight, italic, width, height, grow,
                border, shadow, lineHeight, letterSpacing, maxLines, maxWidth, maxHeight, fontFamily, scrollY, scrollX, hover, active,
                transition, clip, passThrough, reveal, noWrap, wraps, giveUp, shrinkTo, keepEnd, sheen, opacity, enter, exit, cycle, cursor,
                tooltip, selectable, windowed, pans, access);
    }

    @Override
    public String toString() {
        var b = new StringBuilder("Style[");
        append(b, "padding", padding);
        append(b, "gap", gap);
        append(b, "background", background);
        append(b, "radius", radius);
        append(b, "align", align);
        append(b, "color", color);
        append(b, "fontSize", fontSize);
        append(b, "fontWeight", fontWeight);
        append(b, "italic", italic);
        append(b, "width", width);
        append(b, "height", height);
        append(b, "grow", grow);
        append(b, "border", border);
        append(b, "shadow", shadow);
        append(b, "lineHeight", lineHeight);
        append(b, "letterSpacing", letterSpacing);
        append(b, "maxLines", maxLines);
        append(b, "maxWidth", maxWidth);
        append(b, "maxHeight", maxHeight);
        append(b, "fontFamily", fontFamily);
        append(b, "scrollY", scrollY);
        append(b, "scrollX", scrollX);
        append(b, "hover", hover);
        append(b, "active", active);
        append(b, "transition", transition);
        append(b, "clip", clip);
        append(b, "passThrough", passThrough);
        append(b, "reveal", reveal);
        append(b, "noWrap", noWrap);
        append(b, "wraps", wraps);
        append(b, "giveUp", giveUp);
        append(b, "shrinkTo", shrinkTo);
        append(b, "keepEnd", keepEnd);
        append(b, "sheen", sheen);
        append(b, "opacity", opacity);
        append(b, "enter", enter);
        append(b, "exit", exit);
        append(b, "cycle", cycle);
        append(b, "cursor", cursor);
        append(b, "tooltip", tooltip);
        append(b, "selectable", selectable);
        append(b, "windowed", windowed);
        append(b, "pans", pans);
        append(b, "access", access);
        if (b.charAt(b.length() - 1) == ' ') {
            b.setLength(b.length() - 2);
        }
        return b.append(']').toString();
    }

    /** A copy of this style with {@code change} applied; the builder never escapes the call. */
    private Style with(Consumer<Builder> change) {
        var b = new Builder(this);
        change.accept(b);
        return new Style(b);
    }

    private static OptionalDouble optional(Float value) {
        return value == null ? OptionalDouble.empty() : OptionalDouble.of(value);
    }

    private static void append(StringBuilder b, String name, Object value) {
        if (value != null) {
            b.append(name).append('=').append(value).append(", ");
        }
    }

    private static Float nonNegative(String name, float value) {
        if (!Float.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0, got " + value);
        }
        return value == 0f ? 0f : value; // folds -0.0 into 0.0 so equals() is not surprised
    }

    /** Mutable scratch space for building one style; local to {@link #with} and {@link #EMPTY}. */
    private static final class Builder {
        Insets padding;
        Float gap;
        Color background;
        Float radius;
        Align align;
        Color color;
        Float fontSize;
        FontWeight fontWeight;
        Boolean italic;
        Float width;
        Float height;
        Float grow;
        Border border;
        Shadow shadow;
        Float lineHeight;
        Float letterSpacing;
        Integer maxLines;
        Float maxWidth;
        Float maxHeight;
        String fontFamily;
        ScrollAnchor scrollY;
        Boolean scrollX;
        Style hover;
        Style active;
        Spring transition;
        Boolean clip;
        Boolean passThrough;
        Boolean reveal;
        Boolean noWrap;
        Boolean wraps;
        Integer giveUp;
        Float shrinkTo;
        Boolean keepEnd;
        Float sheen;
        Float opacity;
        Offstage enter;
        Offstage exit;
        Cycle cycle;
        Cursor cursor;
        String tooltip;
        Boolean selectable;
        Boolean windowed;
        Boolean pans;
        Access access;

        Builder() {
        }

        Builder(Style s) {
            padding = s.padding;
            gap = s.gap;
            background = s.background;
            radius = s.radius;
            align = s.align;
            color = s.color;
            fontSize = s.fontSize;
            fontWeight = s.fontWeight;
            italic = s.italic;
            width = s.width;
            height = s.height;
            grow = s.grow;
            border = s.border;
            shadow = s.shadow;
            lineHeight = s.lineHeight;
            letterSpacing = s.letterSpacing;
            maxLines = s.maxLines;
            maxWidth = s.maxWidth;
            maxHeight = s.maxHeight;
            fontFamily = s.fontFamily;
            scrollY = s.scrollY;
            scrollX = s.scrollX;
            hover = s.hover;
            active = s.active;
            transition = s.transition;
            clip = s.clip;
            passThrough = s.passThrough;
            reveal = s.reveal;
            noWrap = s.noWrap;
            wraps = s.wraps;
            giveUp = s.giveUp;
            shrinkTo = s.shrinkTo;
            keepEnd = s.keepEnd;
            sheen = s.sheen;
            opacity = s.opacity;
            enter = s.enter;
            exit = s.exit;
            cycle = s.cycle;
            cursor = s.cursor;
            tooltip = s.tooltip;
            selectable = s.selectable;
            windowed = s.windowed;
            pans = s.pans;
            access = s.access;
        }

        Style build() {
            return new Style(this);
        }
    }
}
