package lotus.api;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import lotus.motion.Spring;

/**
 * An immutable element of a UI tree. Build nodes with a {@link Ui}.
 *
 * <p>Closed set: {@link Box}, {@link Text}, {@link Input}, {@link Editor}, {@link Graphic}, {@link
 * Picture}, {@link Grid}, {@link Spacer} and {@link Keyed}. Switch over it without a {@code
 * default} branch, so adding a kind of node flags every place that must handle it.
 *
 * <p>Value type: immutable and thread-safe if its messages are.
 *
 * @param <M> the message type its handlers produce
 */
public sealed interface Node<M>
    permits Node.Box,
        Node.Text,
        Node.Input,
        Node.Editor,
        Node.Graphic,
        Node.Picture,
        Node.Drawing,
        Node.Grid,
        Node.Spacer,
        Node.Keyed,
        Node.Bind,
        Node.Split {

  /** This node with an identity among its siblings. */
  default Keyed<M> key(Object key) {
    return new Keyed<>(Key.of(key), this);
  }

  /**
   * A container laying out its children along an {@link Axis}.
   *
   * <p>Keyed children must have distinct keys.
   *
   * @param axis the main axis
   * @param children the children, in order
   * @param style the box's style
   * @param handlers the input handlers, in order
   * @param <M> the message type
   */
  record Box<M>(Axis axis, List<Node<M>> children, Style style, List<Handler<M>> handlers)
      implements Node<M> {

    /**
     * @throws IllegalArgumentException if two keyed children share a key
     */
    public Box {
      Objects.requireNonNull(axis, "axis");
      Objects.requireNonNull(style, "style");
      children = Children.of(children);
      handlers = List.copyOf(handlers);
    }

    /** This box with {@code extra} combined over its style. */
    public Box<M> style(Style extra) {
      return new Box<>(axis, children, style.combine(extra), handlers);
    }

    /** The same padding on all four edges. */
    public Box<M> padding(float all) {
      return style(Style.empty().padding(Insets.all(all)));
    }

    /** This box with {@code insets} as padding. */
    public Box<M> padding(Insets insets) {
      return style(Style.empty().padding(insets));
    }

    /** This box with {@code gap} between children. */
    public Box<M> gap(float gap) {
      return style(Style.empty().gap(gap));
    }

    /** This box filled with {@code color}. */
    public Box<M> background(Color color) {
      return style(Style.empty().background(color));
    }

    /** This box with rounded corners. */
    public Box<M> radius(float radius) {
      return style(Style.empty().radius(radius));
    }

    /** This box with children aligned on the cross axis. */
    public Box<M> align(Align align) {
      return style(Style.empty().align(align));
    }

    /** This box at a fixed width, padding included. */
    public Box<M> width(float width) {
      return style(Style.empty().width(width));
    }

    /** This box at a fixed height, padding included. */
    public Box<M> height(float height) {
      return style(Style.empty().height(height));
    }

    /** This box at a fixed size, padding included. */
    public Box<M> size(float width, float height) {
      return style(Style.empty().width(width).height(height));
    }

    /** This box taking {@code grow} shares of its parent's free main-axis space. */
    public Box<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }

    /** This box with a {@code width}-pixel line in {@code color} inside its edges. */
    public Box<M> border(float width, Color color) {
      return style(Style.empty().border(Border.of(width, color)));
    }

    /** This box with {@code shadow} behind it. */
    public Box<M> shadow(Shadow shadow) {
      return style(Style.empty().shadow(shadow));
    }

    /** This box at most {@code width} wide, padding included. */
    public Box<M> maxWidth(float width) {
      return style(Style.empty().maxWidth(width));
    }

    /**
     * This box giving back width down to {@code width} when its row overflows; see {@link
     * Style#shrinkTo}.
     */
    public Box<M> shrinkTo(float width) {
      return style(Style.empty().shrinkTo(width));
    }

    /**
     * This box at most {@code height} tall, padding included; a {@link #scrollY} column scrolls
     * past it.
     */
    public Box<M> maxHeight(float height) {
      return style(Style.empty().maxHeight(height));
    }

    /**
     * Scrolls this column vertically when its content is taller than it, opening at the top; see
     * {@link Style#scrollY}. Give it {@code grow} or a height so it has a bound.
     */
    public Box<M> scrollY() {
      return scrollY(ScrollAnchor.START);
    }

    /** Scrolls this column sideways when a child is wider than it; see {@link Style#scrollX}. */
    public Box<M> scrollX() {
      return style(Style.empty().scrollX());
    }

    /**
     * Scrolls the boxes around this one to show it when its node id first appears; see {@link
     * Style#reveal}. A list's chosen row is keyed by its being chosen, so choosing another scrolls
     * to it.
     */
    public Box<M> revealed() {
      return style(Style.empty().reveal(true));
    }

    /**
     * Lets the pointer through this box (and its children, unless they say otherwise); see {@link
     * Style#passThrough}.
     */
    public Box<M> passThrough(boolean on) {
      return style(Style.empty().passThrough(on));
    }

    /** Lets this row's children flow onto further lines; see {@link Style#wraps}. */
    public Box<M> wraps() {
      return style(Style.empty().wraps(true));
    }

    /**
     * This box giving up its width at {@code rank} when its row overflows; see {@link
     * Style#giveUp}.
     */
    public Box<M> giveUp(int rank) {
      return style(Style.empty().giveUp(rank));
    }

    /** Clips this box's children to its rounded shape; see {@link Style#clip}. */
    public Box<M> clip() {
      return style(Style.empty().clip(true));
    }

    /**
     * Scrolls this column vertically, keeping {@code anchor}'s edge in view; see {@link
     * Style#scrollY}.
     */
    public Box<M> scrollY(ScrollAnchor anchor) {
      return style(Style.empty().scrollY(anchor));
    }

    /**
     * Combines {@code extra} over this box's style while it is pressed; see {@link Style#active}.
     */
    public Box<M> active(Style extra) {
      return style(Style.empty().active(extra));
    }

    /**
     * Combines {@code extra} over this box's style while the pointer is over it; see {@link
     * Style#hover}.
     */
    public Box<M> hover(Style extra) {
      return style(Style.empty().hover(extra));
    }

    /** Hovers this box with every box of {@code group}; see {@link Style#hoverGroup}. */
    public Box<M> hoverGroup(String group) {
      return style(Style.empty().hoverGroup(group));
    }

    /** Animates this box's colour changes on {@code spring}; see {@link Style#transition}. */
    public Box<M> transition(Spring spring) {
      return style(Style.empty().transition(spring));
    }

    /** Draws this box and everything in it at {@code value}, 0 to 1; see {@link Style#opacity}. */
    public Box<M> opacity(float value) {
      return style(Style.empty().opacity(value));
    }

    /** Brings this box in from {@code from} when it first appears; see {@link Style#enter}. */
    public Box<M> enter(Offstage from) {
      return style(Style.empty().enter(from));
    }

    /** Takes this box out to {@code to} when it is gone from the view; see {@link Style#exit}. */
    public Box<M> exit(Offstage to) {
      return style(Style.empty().exit(to));
    }

    /** The mouse pointer's shape over this box and what is in it; see {@link Style#cursor}. */
    public Box<M> cursor(Cursor value) {
      return style(Style.empty().cursor(value));
    }

    /** This box with {@code text} as its tooltip; see {@link Style#tooltip(String)}. */
    public Box<M> tooltip(String text) {
      return style(Style.empty().tooltip(text));
    }

    /**
     * This box with {@code value} for screen readers, over what it says already; see {@link
     * Style#access(Access)}.
     */
    public Box<M> access(Access value) {
      return style(Style.empty().access(value));
    }

    /** This box with {@code role} for screen readers; see {@link Role}. */
    public Box<M> role(Role role) {
      return style(Style.empty().role(role));
    }

    /** This box named {@code text} for screen readers; blank text sets none. */
    public Box<M> label(String text) {
      return style(Style.empty().label(text));
    }

    /**
     * The text in this box selectable by dragging over it, and copied with ⌘C; see {@link
     * Style#selectable}.
     */
    public Box<M> selectable() {
      return style(Style.empty().selectable(true));
    }

    /** This scrolling box moved by dragging it with the pointer; see {@link Style#pans}. */
    public Box<M> pans() {
      return style(Style.empty().pans(true));
    }

    /**
     * This column placing only the children near what its scrolling box shows; see {@link
     * Style#windowed}.
     */
    public Box<M> windowed() {
      return style(Style.empty().windowed(true));
    }

    /**
     * This column drawing and placing only the rows of its split near what its scrolling box shows;
     * see {@link Style#lazy}.
     */
    public Box<M> lazy() {
      return style(Style.empty().lazy(true));
    }

    /** Keeps this box moving by itself while on screen; see {@link Style#cycle}. */
    public Box<M> cycle(Cycle value) {
      return style(Style.empty().cycle(value));
    }

    /** This box, sending {@code message} when pressed. */
    public Box<M> onPress(M message) {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(new Handler.OnPress<>(message));
      return new Box<>(axis, children, style, more);
    }

    /** Sends {@code toMessage} of each step as this box is dragged; see {@link Handler.OnDrag}. */
    public Box<M> onDrag(Axis axis, Function<Drag, ? extends M> toMessage) {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(new Handler.OnDrag<>(axis, toMessage));
      return new Box<>(axis(), children, style, more);
    }

    /** Sends {@code message} on a double click on this box; see {@link Handler.OnDoublePress}. */
    public Box<M> onDoublePress(M message) {
      return handler(new Handler.OnDoublePress<>(message));
    }

    /**
     * Sends {@code message} when pressed with exactly {@code modifiers} held; see {@link
     * Handler.OnPressHeld}.
     */
    public Box<M> onPressHeld(String modifiers, M message) {
      return handler(new Handler.OnPressHeld<>(modifiers, message));
    }

    /**
     * Sends {@code message} when the middle button goes down on this box; see {@link
     * Handler.OnMiddlePress}.
     */
    public Box<M> onMiddlePress(M message) {
      return handler(new Handler.OnMiddlePress<>(message));
    }

    /**
     * Sends {@code toMessage} of the point when the user asks for a menu here; see {@link
     * Handler.OnContextMenu}.
     */
    public Box<M> onContextMenu(Function<Anchor, ? extends M> toMessage) {
      return handler(new Handler.OnContextMenu<>(toMessage));
    }

    /**
     * Sends {@code toMessage} of this box's place when the user asks for a menu on it; see {@link
     * Handler.OnContextMenu}.
     */
    public Box<M> onContextMenuAt(Function<Anchor, ? extends M> toMessage) {
      return handler(new Handler.OnContextMenu<>(toMessage, true));
    }

    /**
     * This box, sending {@code toMessage} of its place when pressed; see {@link Handler.OnPressAt}.
     */
    public Box<M> onPressAt(Function<Anchor, ? extends M> toMessage) {
      return handler(new Handler.OnPressAt<>(toMessage));
    }

    /**
     * Sends {@code toMessage} of whether the pointer is on this box as it comes and goes; see
     * {@link Handler.OnHoverChange}.
     */
    public Box<M> onHoverChange(Function<Boolean, ? extends M> toMessage) {
      return handler(new Handler.OnHoverChange<>(toMessage));
    }

    /**
     * Sends {@code toMessage} of each step of a zoom gesture over this box; see {@link
     * Handler.OnZoom}.
     */
    public Box<M> onZoom(Function<Pinch, ? extends M> toMessage) {
      return handler(new Handler.OnZoom<>(toMessage));
    }

    /**
     * Pressing this box presses {@code keystroke} for the focused node; see {@link
     * Handler.PressKeys}.
     */
    public Box<M> pressKeys(String keystroke) {
      return handler(new Handler.PressKeys<>(keystroke));
    }

    private Box<M> handler(Handler<M> h) {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(h);
      return new Box<>(axis, children, style, more);
    }

    /** Dragging this box's empty parts moves the window; see {@link Handler.DragWindow}. */
    public Box<M> dragWindow() {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(new Handler.DragWindow<>());
      return new Box<>(axis, children, style, more);
    }

    /**
     * Sends {@code message} when {@code keystroke} is pressed with focus on or inside this box; see
     * {@link Handler.OnKey}. The keystroke is written like {@code mod-s} or {@code shift-tab},
     * where {@code mod} is Command on macOS and Control elsewhere.
     *
     * @throws IllegalArgumentException if {@code keystroke} cannot be read
     */
    public Box<M> onKey(String keystroke, M message) {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(new Handler.OnKey<>(keystroke, message));
      return new Box<>(axis, children, style, more);
    }

    /**
     * Sends what {@code toMessage} makes of the keystrokes a binding of several strokes is waiting
     * for; see {@link Handler.OnChord}.
     */
    public Box<M> onChord(Function<List<Keystroke>, ? extends M> toMessage) {
      var more = new ArrayList<Handler<M>>(handlers.size() + 1);
      more.addAll(handlers);
      more.add(new Handler.OnChord<>(toMessage));
      return new Box<>(axis, children, style, more);
    }
  }

  /**
   * A run of text.
   *
   * @param content the text
   * @param style the text's style
   * @param <M> the message type
   */
  record Text<M>(String content, Style style) implements Node<M> {

    public Text {
      Objects.requireNonNull(content, "content");
      Objects.requireNonNull(style, "style");
    }

    /** This text with {@code extra} combined over its style. */
    public Text<M> style(Style extra) {
      return new Text<>(content, style.combine(extra));
    }

    /** This text at {@code size} logical pixels. */
    public Text<M> fontSize(float size) {
      return style(Style.empty().fontSize(size));
    }

    /** This text at {@code weight}. */
    public Text<M> fontWeight(FontWeight weight) {
      return style(Style.empty().fontWeight(weight));
    }

    /** This text in {@code color}. */
    public Text<M> color(Color color) {
      return style(Style.empty().color(color));
    }

    /** This text at a fixed width. */
    public Text<M> width(float width) {
      return style(Style.empty().width(width));
    }

    /** This text taking {@code grow} shares of its parent's free main-axis space. */
    public Text<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }

    /** This text in the font family {@code family}. */
    public Text<M> fontFamily(String family) {
      return style(Style.empty().fontFamily(family));
    }

    /** This text with lines {@code multiple} times the font size apart. */
    public Text<M> lineHeight(float multiple) {
      return style(Style.empty().lineHeight(multiple));
    }

    /** This text with {@code spacing} extra pixels after every character. */
    public Text<M> letterSpacing(float spacing) {
      return style(Style.empty().letterSpacing(spacing));
    }

    /** The mouse pointer's shape over this text; see {@link Style#cursor}. */
    public Text<M> cursor(Cursor value) {
      return style(Style.empty().cursor(value));
    }

    /**
     * This text selectable by dragging over it, and copied with ⌘C; see {@link Style#selectable}.
     */
    public Text<M> selectable() {
      return style(Style.empty().selectable(true));
    }

    /** This text on one line, never shrunk below its width in a row; see {@link Style#noWrap}. */
    public Text<M> noWrap() {
      return style(Style.empty().noWrap(true));
    }

    /**
     * This text giving up its width at {@code rank} when its row overflows; see {@link
     * Style#giveUp}.
     */
    public Text<M> giveUp(int rank) {
      return style(Style.empty().giveUp(rank));
    }

    /** This text on one line, cut at its start when it does not fit; see {@link Style#keepEnd}. */
    public Text<M> keepEnd() {
      return style(Style.empty().keepEnd(true));
    }

    /** This text cut to {@code lines} lines, ending in an ellipsis if cut. */
    public Text<M> maxLines(int lines) {
      return style(Style.empty().maxLines(lines));
    }

    /** This text wrapping at most {@code width} wide. */
    public Text<M> maxWidth(float width) {
      return style(Style.empty().maxWidth(width));
    }
  }

  /**
   * A single-line text field. The value lives in the program's state: each edit sends {@code
   * onChange.apply(newValue)}, and the field shows whatever value the next view passes back (a
   * controlled input). The caret, the selection and IME composition belong to the runtime, which
   * keeps them while the field is focused. Focusable; Tab reaches it in tree order.
   *
   * <p>Value type, but {@code onChange} is compared by identity.
   *
   * @param value the text shown
   * @param placeholder shown, in {@code placeholderStyle}, while {@code value} is empty
   * @param style text style and sizing of the field's text
   * @param placeholderStyle combined over {@code style} for the placeholder
   * @param onChange the message for a new value
   * @param autofocus take focus when the window opens, if nothing else has it
   * @param <M> the message type
   */
  record Input<M>(
      String value,
      String placeholder,
      Style style,
      Style placeholderStyle,
      Function<? super String, ? extends M> onChange,
      boolean autofocus)
      implements Node<M> {

    public Input {
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(placeholder, "placeholder");
      Objects.requireNonNull(style, "style");
      Objects.requireNonNull(placeholderStyle, "placeholderStyle");
      Objects.requireNonNull(onChange, "onChange");
      if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
        throw new IllegalArgumentException("a single-line input cannot hold a line break");
      }
    }

    /** The message for the value {@code text}. */
    public M change(String text) {
      return Objects.requireNonNull(onChange.apply(text), "onChange returned null");
    }

    /** This input with {@code extra} combined over its style. */
    public Input<M> style(Style extra) {
      return new Input<>(
          value, placeholder, style.combine(extra), placeholderStyle, onChange, autofocus);
    }

    /** This input with {@code extra} combined over its placeholder style. */
    public Input<M> placeholderStyle(Style extra) {
      return new Input<>(
          value, placeholder, style, placeholderStyle.combine(extra), onChange, autofocus);
    }

    /**
     * This input, taking focus when the window opens if nothing else has it ({@code true}) or not.
     */
    public Input<M> autofocus(boolean on) {
      return new Input<>(value, placeholder, style, placeholderStyle, onChange, on);
    }

    /** Sets the font size. */
    public Input<M> fontSize(float size) {
      return style(Style.empty().fontSize(size));
    }

    /** Sets the text colour. */
    public Input<M> color(Color color) {
      return style(Style.empty().color(color));
    }

    /** Sets the font family. */
    public Input<M> fontFamily(String family) {
      return style(Style.empty().fontFamily(family));
    }

    /** Sets the line height, as a multiple of the font size. */
    public Input<M> lineHeight(float multiple) {
      return style(Style.empty().lineHeight(multiple));
    }

    /** Grows along the parent's main axis. */
    public Input<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }

    /** Sets a fixed width. */
    public Input<M> width(float width) {
      return style(Style.empty().width(width));
    }
  }

  /**
   * A multi-line text editor that fills its box and scrolls itself, drawing only the lines on
   * screen, so large files stay fast. Like {@link Input}, it is controlled: the text lives in the
   * program's state and each edit sends {@code onChange.apply(newText)}; the runtime owns the
   * caret, the selection, undo and the scroll position, and keeps them per editor (by node id) even
   * while another file is shown.
   *
   * <p>Give it a bound: {@code grow} in a column, or a fixed size. Its text is laid out on one line
   * per line of text (no wrapping), tabs every {@code 4} columns; set a monospaced font in {@code
   * style}.
   *
   * <p>Value type, but the functions are compared by identity.
   *
   * @param text the text, lines separated by {@code \n}
   * @param style font, size, line height and colour of the text
   * @param gutter style of the line numbers (colour, background); line numbers are drawn when
   *     {@code lineNumbers}
   * @param onChange the message for an edit: the text before it and what it replaced
   * @param onCaret the message for a caret that moved (for a status bar), if wanted
   * @param marks ranges to highlight (find results), drawn in {@code markStyle}'s background
   * @param markStyle how marks look
   * @param select a selection the program asks for (find, go to line), applied once per token
   * @param lineNumbers draw the line-number gutter
   * @param autofocus take focus when it appears
   * @param highlighter colours the text by language ({@link Highlighter#NONE} for plain text)
   * @param syntax the pairs of its language ({@link Syntax#NONE} for plain text)
   * @param <M> the message type
   */
  record Editor<M>(
      Rope text,
      Style style,
      Style gutter,
      Function<? super Change, ? extends M> onChange,
      Optional<Function<? super Position, ? extends M>> onCaret,
      List<TextRange> marks,
      Style markStyle,
      Style matchStyle,
      Optional<Selection> select,
      boolean lineNumbers,
      boolean autofocus,
      Highlighter highlighter,
      Indent indent,
      Optional<M> submit,
      boolean lists,
      Assist<M> assist,
      Syntax syntax)
      implements Node<M> {

    /**
     * What a code editor adds for a language's tools: underlines for problems, where the caret is
     * on screen (so a completion list can open there), what the pointer rests on (for a hover
     * card), and keys the program takes from the editor while it shows such a list.
     *
     * @param squiggles wavy underlines
     * @param onCaretAt sends where the caret is drawn whenever it moves: its line's top-left
     *     corner, one line high
     * @param onHover sends the text index and the place when the pointer rests over text a moment
     *     (0.3 s); then, once, {@link #HOVER_LEFT} when the pointer goes where it is neither over
     *     the text nor over a box with {@link Handler.OnHoverChange} (the hover's card): onto the
     *     line numbers, the minimap, other parts of the page, outside the window; or {@link
     *     #HOVER_ENDED} when a press or the wheel ends the hover
     * @param captures keystrokes sent as messages instead of editing, while present (Up, Down,
     *     Enter and Escape for an open completion list)
     * @param minimap the file in miniature at the editor's right, the visible part marked; a click
     *     scrolls there
     * @param onHoverMove while a hover is open, sends each new index the pointer moves to along the
     *     text, also when it comes back to the text from a card
     * @param links following a name with the pointer while the platform's command key is held; see
     *     {@link Links}
     * @param gutterMarks thin bars in the line-number gutter and ticks in the minimap, for what
     *     differs from a saved version; see {@link GutterMark}
     * @param ghost text shown after the caret that the editor does not hold, as a predicted
     *     completion; see {@link Ghost}
     * @param wrap long lines wrap onto more rows; see {@link Editor#wrap}
     * @param folding lines can be folded by indentation; see {@link Editor#folding}
     * @param readOnly the text cannot be edited by the user; see {@link Editor#readOnly}
     * @param tint a span drawn with a soft background, as editors tint the name under the pointer;
     *     see {@link Tint}
     * @param onView sends the {@link Viewport} each time the folds or the line at the top change (a
     *     scroll, a fold), never for the first one an editor has, so a program can keep where the
     *     user left a file
     * @param inline rows between lines, tinted lines and presses on the gutter's bars; see {@link
     *     Inline}
     * @param onPasteFiles what the paste key sends, instead of pasting text, when the clipboard
     *     holds files or a picture: the files, a picture written to a file of its own; see {@link
     *     Editor#onPasteFiles}
     * @param options how it looks and behaves as the user set it; see {@link EditorOptions}
     * @param onZoom what the wheel sends with the platform's command key held, instead of
     *     scrolling: 1 for a step larger (the wheel turned up), -1 for a step smaller; see {@link
     *     Editor#onZoom}
     * @param notes one line of text each, drawn faintly after the end of its index's line, as
     *     problems are noted beside their lines; see {@link Editor#notes}
     * @param document the document the editor shows, if the program names one; ids are compared
     *     with {@code equals}, and a different one starts the editor afresh; see {@link
     *     Editor#document}
     * @param structure what the language's syntax says of the text: where its lines fold and the
     *     ranges a selection grows through; see {@link Structure}
     * @param <M> the message type
     */
    public record Assist<M>(
        List<Squiggle> squiggles,
        Optional<Function<Anchor, ? extends M>> onCaretAt,
        Optional<BiFunction<Integer, Anchor, ? extends M>> onHover,
        Map<String, M> captures,
        boolean minimap,
        Optional<BiFunction<Integer, Anchor, ? extends M>> onHoverMove,
        Links<M> links,
        List<GutterMark> gutterMarks,
        Optional<Ghost> ghost,
        boolean wrap,
        boolean folding,
        boolean readOnly,
        Optional<Tint> tint,
        Optional<Function<? super Viewport, ? extends M>> onView,
        Inline<M> inline,
        Optional<Function<? super List<Path>, ? extends M>> onPasteFiles,
        EditorOptions options,
        Optional<Function<Integer, ? extends M>> onZoom,
        List<Ghost> notes,
        Optional<Object> document,
        Structure<M> structure) {
      public Assist {
        Objects.requireNonNull(structure, "structure");
        Objects.requireNonNull(document, "document");
        notes = List.copyOf(notes);
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(onZoom, "onZoom");
        Objects.requireNonNull(inline, "inline");
        Objects.requireNonNull(onPasteFiles, "onPasteFiles");
        Objects.requireNonNull(onView, "onView");
        Objects.requireNonNull(tint, "tint");
        Objects.requireNonNull(ghost, "ghost");
        squiggles = List.copyOf(squiggles);
        gutterMarks = List.copyOf(gutterMarks);
        Objects.requireNonNull(links, "links");
        Objects.requireNonNull(onCaretAt, "onCaretAt");
        Objects.requireNonNull(onHover, "onHover");
        Objects.requireNonNull(onHoverMove, "onHoverMove");
        captures = Map.copyOf(captures);
        for (var k : captures.keySet()) {
          Keystroke.parse(k, Platform.MAC); // fail now, not at the first key press
        }
      }

      /** The index {@link #onHover} gets when the pointer left the text. */
      public static final int HOVER_LEFT = -1;

      /** The index {@link #onHover} gets when a press or the wheel ended the hover. */
      public static final int HOVER_ENDED = -2;

      /** Nothing added. */
      public static <M> Assist<M> none() {
        return new Assist<>(
            List.of(),
            Optional.empty(),
            Optional.empty(),
            Map.of(),
            false,
            Optional.empty(),
            Links.none(),
            List.of(),
            Optional.empty(),
            false,
            false,
            false,
            Optional.empty(),
            Optional.empty(),
            Inline.none(),
            Optional.empty(),
            EditorOptions.DEFAULT,
            Optional.empty(),
            List.of(),
            Optional.empty(),
            Structure.none());
      }
    }

    /**
     * What a language's syntax says of an editor's text, from a language server today: where its
     * lines fold, and the ranges Expand Selection grows a selection through. With none of it an
     * editor folds by indentation and grows selections by its own structural rules (words, strings,
     * brackets, lines, indented blocks, the document).
     *
     * <p>Expand Selection (⌃⇧⌘→, Shift+Alt+→) grows every selection one step; Shrink Selection
     * (⌃⇧⌘←, Shift+Alt+←) gives back the one before. The editor remembers the ranges each selection
     * went through, so each further step asks nothing; any edit or caret move forgets them. When it
     * has none, an editor with {@code onAsk} sends it once and waits for the program's {@code
     * answer} to that very question; an editor without grows by its own rules at once.
     *
     * @param folds the ranges its lines fold by ({@link FoldRanges#NONE}: by indentation)
     * @param onAsk what to send when Expand Selection needs ranges it does not have
     * @param answer the program's answer to the last question, applied once
     * @param <M> the message type
     */
    public record Structure<M>(
        FoldRanges folds,
        Optional<Function<? super SelectionRanges.Ask, ? extends M>> onAsk,
        Optional<SelectionRanges> answer) {
      public Structure {
        Objects.requireNonNull(folds, "folds");
        Objects.requireNonNull(onAsk, "onAsk");
        Objects.requireNonNull(answer, "answer");
      }

      /** Nothing from the language: folds by indentation, selections grow by the editor's rules. */
      public static <M> Structure<M> none() {
        return new Structure<>(FoldRanges.NONE, Optional.empty(), Optional.empty());
      }
    }

    /**
     * What an editor shows inline with its text that is not the text, as editors show a change
     * against a saved version where it is: rows between lines ({@link InlineBlock}), whole lines on
     * a background ({@link LineTint}), and what a press on a bar of the gutter ({@link GutterMark})
     * sends. With none of them an editor lays out and draws exactly as without.
     *
     * @param blocks rows shown between lines, read-only, never holding the caret
     * @param lineTints lines drawn on a background across the text area
     * @param onGutterMark sends the mark whose bar or triangle a press lands on; with it, the
     *     pointer over a bar is the pointing hand and the bar widens
     * @param inlays text drawn inside lines that is not the text ({@link Inlay}), sorted by index
     * @param paints styles laid over the highlighter's colours ({@link Paints})
     * @param buttons buttons in the gutter, each on its line's number ({@link GutterButton})
     * @param <M> the message type
     */
    public record Inline<M>(
        List<InlineBlock<M>> blocks,
        List<LineTint> lineTints,
        Optional<Function<? super GutterMark, ? extends M>> onGutterMark,
        List<Inlay> inlays,
        Paints paints,
        List<GutterButton<M>> buttons) {
      public Inline {
        blocks = List.copyOf(blocks);
        buttons = List.copyOf(buttons);
        lineTints = List.copyOf(lineTints);
        Objects.requireNonNull(onGutterMark, "onGutterMark");
        Objects.requireNonNull(paints, "paints");
        if (!sorted(inlays)) {
          var copy = new ArrayList<>(inlays);
          copy.sort(Comparator.comparingInt(Inlay::at));
          inlays = copy;
        }
        inlays = List.copyOf(inlays);
      }

      private static boolean sorted(List<Inlay> inlays) {
        for (int i = 1; i < inlays.size(); i++) {
          if (inlays.get(i).at() < inlays.get(i - 1).at()) {
            return false;
          }
        }
        return true;
      }

      /** Nothing inline. */
      public static <M> Inline<M> none() {
        return new Inline<>(
            List.of(), List.of(), Optional.empty(), List.of(), Paints.NONE, List.of());
      }

      /**
       * Whether there is anything: no blocks, tints, press handler, inlays, paints or buttons means
       * none.
       */
      public boolean isEmpty() {
        return blocks.isEmpty()
            && lineTints.isEmpty()
            && onGutterMark.isEmpty()
            && inlays.isEmpty()
            && paints.isEmpty()
            && buttons.isEmpty();
      }
    }

    /**
     * Following a name with the pointer, as in other code editors: with the platform's command key
     * held alone (Command on macOS, Control on Windows and Linux; Control-click on macOS stays the
     * context menu), a click on a character goes where that name points, and the name under the
     * pointer shows as a link.
     *
     * <p>Both messages carry the index of the character under the pointer, never an index past a
     * line's last character, in the line numbers or on the minimap, and the place of its line (as
     * {@link Assist#onHover} does). What counts as a name is the program's to decide from that
     * index.
     *
     * @param onClick sends the index when the command key is held and the primary button goes down
     *     and comes up on the same character without selecting: the caret has been placed where the
     *     plain click would place it, and no selection started. A drag that begins with the key
     *     held still selects; double and triple clicks behave as without the key. The editor does
     *     nothing of this without it
     * @param onOver while the command key is held alone and the pointer is over a character, sends
     *     its index each time it changes (also when the key goes down with the pointer there);
     *     then, once, {@link Links#LINK_OFF} when the key is released or the pointer is no longer
     *     over a character
     * @param shown the range to show as a link now (the view sets it from what {@code onOver}
     *     sent): underlined in {@code look}'s colour, and the pointer is a pointing hand while the
     *     command key is held over it
     * @param look how the link looks: its colour is the underline's, the accent when unset
     * @param <M> the message type
     */
    public record Links<M>(
        Optional<BiFunction<Integer, Anchor, ? extends M>> onClick,
        Optional<BiFunction<Integer, Anchor, ? extends M>> onOver,
        Optional<TextRange> shown,
        Style look) {
      public Links {
        Objects.requireNonNull(onClick, "onClick");
        Objects.requireNonNull(onOver, "onOver");
        Objects.requireNonNull(shown, "shown");
        Objects.requireNonNull(look, "look");
      }

      /** What {@code onOver} gets when the key was released or the pointer left the text. */
      public static final int LINK_OFF = -1;

      /** Nothing asked: the editor treats the command key as no key at all. */
      public static <M> Links<M> none() {
        return new Links<>(Optional.empty(), Optional.empty(), Optional.empty(), Style.empty());
      }

      /** {@code true} when the program wants to hear about the command key at all. */
      public boolean asked() {
        return onClick.isPresent() || onOver.isPresent() || shown.isPresent();
      }
    }

    public Editor {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(style, "style");
      Objects.requireNonNull(gutter, "gutter");
      Objects.requireNonNull(onChange, "onChange");
      Objects.requireNonNull(onCaret, "onCaret");
      marks = List.copyOf(marks);
      Objects.requireNonNull(markStyle, "markStyle");
      Objects.requireNonNull(matchStyle, "matchStyle");
      Objects.requireNonNull(select, "select");
      Objects.requireNonNull(highlighter, "highlighter");
      Objects.requireNonNull(indent, "indent");
      Objects.requireNonNull(submit, "submit");
      Objects.requireNonNull(assist, "assist");
      Objects.requireNonNull(syntax, "syntax");
    }

    /** The message for the edit {@code change}. */
    public M change(Change change) {
      return Objects.requireNonNull(onChange.apply(change), "onChange returned null");
    }

    /** This editor with {@code extra} combined over its text style. */
    public Editor<M> style(Style extra) {
      return new Editor<>(
          text,
          style.combine(extra),
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /**
     * This editor named {@code text} for screen readers (the file it shows, what is typed in it);
     * blank sets none.
     */
    public Editor<M> label(String text) {
      return style(Style.empty().label(text));
    }

    /** This editor with {@code extra} combined over its gutter style. */
    public Editor<M> gutter(Style extra) {
      return new Editor<>(
          text,
          style,
          gutter.combine(extra),
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Sends {@code onCaret.apply(position)} whenever the caret or selection moves. */
    public Editor<M> onCaret(Function<? super Position, ? extends M> onCaret) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          Optional.of(onCaret),
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Highlights {@code ranges} with {@code look}'s background. */
    public Editor<M> marks(List<TextRange> ranges, Style look) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          ranges,
          markStyle.combine(look),
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /**
     * Draws a bracket the caret touches and its partner with {@code look}'s background (see {@link
     * Syntax}, which says which characters are brackets; how they look is the view's to say, like
     * {@link #marks}).
     */
    public Editor<M> matchStyle(Style look) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle.combine(look),
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Asks the editor to select and reveal {@code range}, once per {@code token}. */
    public Editor<M> select(TextRange range, Object token) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          Optional.of(new Selection(range, token)),
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Draws line numbers ({@code true}) or not. */
    public Editor<M> lineNumbers(boolean on) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          on,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Takes focus when shown, if nothing else has it ({@code true}) or not. */
    public Editor<M> autofocus(boolean on) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          on,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Colours the text with {@code h}. */
    public Editor<M> highlight(Highlighter h) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          h,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Indents with {@code i}: its unit for Tab, block openers for Enter, its guides. */
    public Editor<M> indent(Indent i) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          i,
          submit,
          lists,
          assist,
          syntax);
    }

    /** Knows its language's pairs as {@code s} says: closes them as typed; see {@link Syntax}. */
    public Editor<M> syntax(Syntax s) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          s);
    }

    /**
     * Bars beside the line numbers for runs of lines (what changed since the last commit), in each
     * mark's own colour, and ticks for them in the minimap. They sit inside the gutter, so the text
     * never moves when marks come and go; see {@link GutterMark}.
     */
    public Editor<M> gutterMarks(List<GutterMark> marks) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              marks,
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Shows {@code ghost} (none: nothing) faintly after the caret, without holding it; see {@link
     * Ghost}.
     */
    public Editor<M> ghost(Optional<Ghost> ghost) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              ghost,
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Wavy underlines, for problems a language server found; see {@link Squiggle}. */
    public Editor<M> squiggles(List<Squiggle> lines) {
      return withAssist(
          new Assist<>(
              lines,
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Sends {@code onCaretAt} of where the caret is drawn whenever it moves; see {@link Assist}.
     */
    public Editor<M> onCaretAt(Function<Anchor, ? extends M> onCaretAt) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              Optional.of(onCaretAt),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Sends {@code onHover} of the index and place the pointer rests on; see {@link Assist}. */
    public Editor<M> onHover(BiFunction<Integer, Anchor, ? extends M> onHover) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              Optional.of(onHover),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Sends {@code onHoverMove} of each new index the pointer moves to while a hover is open; see
     * {@link Assist}.
     */
    public Editor<M> onHoverMove(BiFunction<Integer, Anchor, ? extends M> onHoverMove) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              Optional.of(onHoverMove),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Sends {@code onClick} of the index of a command-click; see {@link Links}. */
    public Editor<M> onCommandClick(BiFunction<Integer, Anchor, ? extends M> onClick) {
      var l = assist.links();
      return withLinks(new Links<>(Optional.of(onClick), l.onOver(), l.shown(), l.look()));
    }

    /**
     * Sends {@code onOver} of the index under the pointer while the command key is held; see {@link
     * Links}.
     */
    public Editor<M> onCommandOver(BiFunction<Integer, Anchor, ? extends M> onOver) {
      var l = assist.links();
      return withLinks(new Links<>(l.onClick(), Optional.of(onOver), l.shown(), l.look()));
    }

    /**
     * Shows {@code range} as a link in {@code look}'s colour (none: no link); see {@link Links}.
     */
    public Editor<M> link(Optional<TextRange> range, Style look) {
      var l = assist.links();
      return withLinks(new Links<>(l.onClick(), l.onOver(), range, l.look().combine(look)));
    }

    private Editor<M> withLinks(Links<M> links) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              links,
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * The paste key sends {@code onFiles} of the clipboard's files instead of pasting text when the
     * clipboard holds files (copied in the file manager) or a picture (a screenshot), which the
     * platform writes to a file of its own first; with neither, the text is pasted as always. See
     * {@link Assist}.
     */
    public Editor<M> onPasteFiles(Function<? super List<Path>, ? extends M> onFiles) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              Optional.of(onFiles),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Looks and behaves as {@code o} says; see {@link EditorOptions}. */
    public Editor<M> options(EditorOptions o) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              o,
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * The wheel with the platform's command key held sends {@code onZoom} of 1 (turned up: larger)
     * or -1 (smaller) instead of scrolling, once per event; see {@link Assist}.
     */
    public Editor<M> onZoom(Function<Integer, ? extends M> onZoom) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              Optional.of(onZoom),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Draws each note faintly after the end of the line its index is on, in its colour, a little
     * apart from the text; the first note of a line wins. They move nothing and take no input; see
     * {@link Assist}.
     */
    public Editor<M> notes(List<Ghost> notes) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              notes,
              assist.document(),
              assist.structure()));
    }

    /** Takes {@code keys} (keystroke to message) from the editor while set; see {@link Assist}. */
    public Editor<M> captures(Map<String, M> keys) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              keys,
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Shows the file in miniature at the editor's right ({@code on}); see {@link Assist}. */
    public Editor<M> minimap(boolean on) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              on,
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Wraps lines longer than the editor is wide onto more rows ({@code on}), after the last space
     * that fits; the line number stays on a line's first row, and the editor no longer scrolls
     * sideways.
     */
    public Editor<M> wrap(boolean on) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              on,
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Lets the lines under a line that is indented less be folded away ({@code on}): a marker in
     * the gutter folds or unfolds them, as do ⌥⌘[ and ⌥⌘] (Ctrl+Alt+[ and ]), and ⇧⌥⌘[ ⇧⌥⌘] fold or
     * unfold them all. Folds are the runtime's, like scrolling; a caret that goes into a fold opens
     * it.
     */
    public Editor<M> folding(boolean on) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              on,
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Refuses every edit by the user ({@code on}): typing, pasting, cutting, deleting, undo and
     * redo do nothing, and the keys for them are left to the bindings around the editor. The caret,
     * the selection, Copy, Select All, the scroll, find and {@link Links} work as in any editor;
     * the program can still replace the text.
     */
    public Editor<M> readOnly(boolean on) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              on,
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * The document this editor shows is {@code id}. One editor (one key) can show several documents
     * in turn, as a composer shows each conversation's draft: when {@code id} changes, the editor
     * starts afresh on the new text, its undo history empty, no IME composition, the caret at the
     * end; focus stays with the editor. Law: undo never brings back text typed while another
     * document was shown. Ids are compared with {@code equals}, and only the last one is kept:
     * showing A, then B, then A again starts B and then A afresh. Without one, the editor is one
     * document.
     */
    public Editor<M> document(Object id) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              Optional.of(Objects.requireNonNull(id, "id")),
              assist.structure()));
    }

    /**
     * Tints {@code tint}'s span (none: nothing) behind its text, as the name under the pointer is;
     * see {@link Tint}.
     */
    public Editor<M> tint(Optional<Tint> tint) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              tint,
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Sends {@code onView} of the editor's {@link Viewport} each time the line at its top or its
     * closed folds change; not for the first one it has, which the program asked for or knows to be
     * the start.
     */
    public Editor<M> onView(Function<? super Viewport, ? extends M> onView) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              Optional.of(onView),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /** Shows {@code blocks} between the lines; see {@link InlineBlock}. */
    public Editor<M> blocks(List<InlineBlock<M>> blocks) {
      var i = assist.inline();
      return withInline(
          new Inline<>(
              blocks, i.lineTints(), i.onGutterMark(), i.inlays(), i.paints(), i.buttons()));
    }

    /** Draws {@code tints}' lines on their backgrounds; see {@link LineTint}. */
    public Editor<M> lineTints(List<LineTint> tints) {
      var i = assist.inline();
      return withInline(
          new Inline<>(i.blocks(), tints, i.onGutterMark(), i.inlays(), i.paints(), i.buttons()));
    }

    /**
     * Sends {@code onPress} of the {@link GutterMark} whose bar a press lands on; see {@link
     * Inline}.
     */
    public Editor<M> onGutterMark(Function<? super GutterMark, ? extends M> onPress) {
      var i = assist.inline();
      return withInline(
          new Inline<>(
              i.blocks(),
              i.lineTints(),
              Optional.of(onPress),
              i.inlays(),
              i.paints(),
              i.buttons()));
    }

    /** Draws {@code inlays} inside the lines, before their indices; see {@link Inlay}. */
    public Editor<M> inlays(List<Inlay> inlays) {
      var i = assist.inline();
      return withInline(
          new Inline<>(
              i.blocks(), i.lineTints(), i.onGutterMark(), inlays, i.paints(), i.buttons()));
    }

    /** Lays {@code paints} over the highlighter's colours; see {@link Paints}. */
    public Editor<M> paints(Paints paints) {
      var i = assist.inline();
      return withInline(
          new Inline<>(
              i.blocks(), i.lineTints(), i.onGutterMark(), i.inlays(), paints, i.buttons()));
    }

    /** Puts {@code buttons} in the gutter, each on its line's number; see {@link GutterButton}. */
    public Editor<M> gutterButtons(List<GutterButton<M>> buttons) {
      var i = assist.inline();
      return withInline(
          new Inline<>(
              i.blocks(), i.lineTints(), i.onGutterMark(), i.inlays(), i.paints(), buttons));
    }

    /**
     * Folds lines by {@code folds} (a language server's folding ranges) instead of by indentation;
     * {@link FoldRanges#NONE} folds by indentation again. Closed folds stay as they are.
     */
    public Editor<M> foldRanges(FoldRanges folds) {
      var x = assist.structure();
      return withStructure(new Structure<>(folds, x.onAsk(), x.answer()));
    }

    /**
     * Sends {@code ask} when Expand Selection needs ranges it does not have; the program answers
     * with {@link #selectionRanges}. See {@link Structure}.
     */
    public Editor<M> onSelectionRanges(Function<? super SelectionRanges.Ask, ? extends M> ask) {
      var x = assist.structure();
      return withStructure(new Structure<>(x.folds(), Optional.of(ask), x.answer()));
    }

    /** The program's answer to the editor's last {@link SelectionRanges.Ask}, applied once. */
    public Editor<M> selectionRanges(Optional<SelectionRanges> answer) {
      var x = assist.structure();
      return withStructure(new Structure<>(x.folds(), x.onAsk(), answer));
    }

    private Editor<M> withStructure(Structure<M> structure) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              assist.inline(),
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              structure));
    }

    private Editor<M> withInline(Inline<M> inline) {
      return withAssist(
          new Assist<>(
              assist.squiggles(),
              assist.onCaretAt(),
              assist.onHover(),
              assist.captures(),
              assist.minimap(),
              assist.onHoverMove(),
              assist.links(),
              assist.gutterMarks(),
              assist.ghost(),
              assist.wrap(),
              assist.folding(),
              assist.readOnly(),
              assist.tint(),
              assist.onView(),
              inline,
              assist.onPasteFiles(),
              assist.options(),
              assist.onZoom(),
              assist.notes(),
              assist.document(),
              assist.structure()));
    }

    /**
     * Asks the editor to be as it was left, once per {@code token}: {@code range} selected (its
     * caret at the start when {@code backwards}), the folds of {@code view} closed and its top line
     * at the top; not centred, since the user had put it there.
     */
    public Editor<M> restore(TextRange range, boolean backwards, Viewport view, Object token) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          Optional.of(new Selection(range, token, backwards, Optional.of(view))),
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          assist,
          syntax);
    }

    private Editor<M> withAssist(Assist<M> a) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          lists,
          a,
          syntax);
    }

    /** Enter sends {@code message} (a chat box); Shift+Enter breaks the line. */
    public Editor<M> onSubmit(M message) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          Optional.of(message),
          lists,
          assist,
          syntax);
    }

    /**
     * Continues {@code - }, {@code * } and {@code 1. } lists on a new line ({@code true}) or not.
     */
    public Editor<M> lists(boolean on) {
      return new Editor<>(
          text,
          style,
          gutter,
          onChange,
          onCaret,
          marks,
          markStyle,
          matchStyle,
          select,
          lineNumbers,
          autofocus,
          highlighter,
          indent,
          submit,
          on,
          assist,
          syntax);
    }

    /** Grows along the parent's main axis. */
    public Editor<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }
  }

  /**
   * A vector icon: {@code icon}'s paths scaled to a square of {@code style}'s width (or height, or
   * font size; 16 when none is set), stroked in its colour (the text colour when unset). Not
   * interactive itself: wrap it in a box to press it.
   *
   * @param icon the vector data
   * @param style size, colour and box properties
   * @param <M> the message type
   */
  record Graphic<M>(Icon icon, Style style) implements Node<M> {

    public Graphic {
      Objects.requireNonNull(icon, "icon");
      Objects.requireNonNull(style, "style");
    }

    /** The side of the square it is drawn in, in logical pixels. */
    public float size() {
      return (float) style.width().orElse(style.height().orElse(style.fontSize().orElse(16)));
    }

    /** This icon at {@code side} logical pixels square. */
    public Graphic<M> size(float side) {
      return new Graphic<>(icon, style.combine(Style.empty().width(side).height(side)));
    }

    /** This icon stroked in {@code colour}. */
    public Graphic<M> color(Color colour) {
      return new Graphic<>(icon, style.combine(Style.empty().color(colour)));
    }

    /** This icon with {@code extra} combined over its style. */
    public Graphic<M> style(Style extra) {
      return new Graphic<>(icon, style.combine(extra));
    }
  }

  /**
   * A picture: an {@link Image} drawn inside its box, keeping its proportions, centred, never
   * outside the box.
   *
   * <p>Layout sizes it like any leaf, from its natural size (one logical pixel per picture pixel):
   *
   * <ul>
   *   <li>nothing set: its natural size, scaled down to the width it is given when wider;
   *   <li>only {@code width}: that width, and the height that keeps its proportions;
   *   <li>only {@code height}: that height, and the width that keeps its proportions, at most the
   *       width it is given;
   *   <li>both, {@code grow}, or a stretching parent: the box it is given.
   * </ul>
   *
   * In a box of other proportions the picture is drawn as {@code fit} says and centred; the style's
   * background fills the part it covers (so transparent pixels show it), the rest of the box stays
   * clear. Not interactive itself: wrap it in a box to press it.
   *
   * <p>Value type. The image is compared by its bytes, which is quick for the same instance.
   *
   * @param image the picture
   * @param fit how it fills a box of other proportions
   * @param style size, grow and the background behind it
   * @param <M> the message type
   */
  record Picture<M>(Image image, Fit fit, Style style) implements Node<M> {

    /** How a picture fills a box of other proportions, as CSS {@code object-fit} names it. */
    public enum Fit {
      /** As large as fits in the box: scaled up or down. */
      CONTAIN,
      /** As {@link #CONTAIN}, but never larger than its natural size. */
      SCALE_DOWN
    }

    public Picture {
      Objects.requireNonNull(image, "image");
      Objects.requireNonNull(fit, "fit");
      Objects.requireNonNull(style, "style");
    }

    /** This picture with {@code extra} combined over its style. */
    public Picture<M> style(Style extra) {
      return new Picture<>(image, fit, style.combine(extra));
    }

    /** This picture filling a box of other proportions as {@code f} says. */
    public Picture<M> fit(Fit f) {
      return new Picture<>(image, f, style);
    }

    /** This picture at a fixed width; its height follows unless set. */
    public Picture<M> width(float width) {
      return style(Style.empty().width(width));
    }

    /** This picture at a fixed height; its width follows unless set. */
    public Picture<M> height(float height) {
      return style(Style.empty().height(height));
    }

    /** This picture in a box of {@code width} by {@code height}. */
    public Picture<M> size(float width, float height) {
      return style(Style.empty().width(width).height(height));
    }

    /** This picture taking {@code grow} shares of its parent's free main-axis space. */
    public Picture<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }

    /** This picture over {@code color} where it is transparent. */
    public Picture<M> background(Color color) {
      return style(Style.empty().background(color));
    }
  }

  /**
   * A {@link lotus.api.Drawing}: at its natural size, scaled down as a whole (labels too) to the
   * width it gets, keeping its proportions; sized and placed in a box as a {@link Picture} is,
   * drawn centred. Not interactive itself. Its labels take the style's font family.
   *
   * @param drawing what it shows
   * @param style size, grow, font family and a background
   * @param <M> the message type
   */
  record Drawing<M>(lotus.api.Drawing drawing, Style style) implements Node<M> {

    public Drawing {
      Objects.requireNonNull(drawing, "drawing");
      Objects.requireNonNull(style, "style");
    }

    /** This drawing with {@code extra} combined over its style. */
    public Drawing<M> style(Style extra) {
      return new Drawing<>(drawing, style.combine(extra));
    }

    /** This drawing taking {@code grow} shares of its parent's free main-axis space. */
    public Drawing<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }
  }

  /**
   * A grid of character cells that takes the keyboard: a terminal's screen. The program draws the
   * cells ({@link Cells}, in the style's font, which should be monospaced) and hears raw input; the
   * runtime places the runs on the cell grid, draws the cursor, focuses the grid on a click and on
   * Tab, and maps the pointer to cells.
   *
   * <p>With the grid focused, each key goes first to {@code on.key()}; a key it returns nothing for
   * goes on to the bindings around it, except the platform's paste key, which reads the clipboard
   * into {@code on.paste()}. Typed text (an input method's too) comes as {@code on.text()}. The
   * grid's size in whole cells follows its box: when it differs from the cells' size, each frame
   * sends {@code on.resize()} until the program draws cells of that size, so a program must answer
   * it. A grid without handlers ignores the keyboard and the pointer.
   *
   * @param cells what it shows
   * @param on what it does with input
   * @param style its font, size, colours (the background is the cells' own) and box
   * @param <M> the message type
   */
  record Grid<M>(Cells cells, On<M> on, Style style) implements Node<M> {

    public Grid {
      Objects.requireNonNull(cells, "cells");
      Objects.requireNonNull(on, "on");
      Objects.requireNonNull(style, "style");
    }

    /**
     * A grid's handlers. Value type.
     *
     * @param key a key with the grid focused; nothing lets it go on to the bindings around
     * @param text typed text
     * @param paste the clipboard's text, on the platform's paste key
     * @param resize the size in whole cells the grid's box holds, (columns, rows)
     * @param mouse the pointer on the grid, in cells; nothing lets the runtime go on (the wheel
     *     scrolls)
     * @param autofocus whether it takes focus when it appears
     * @param focus the grid took the focus ({@code true}) or lost it ({@code false})
     * @param compose what an input method is composing while the grid has the focus ({@code ""}
     *     when it stops); the text it commits comes as {@code text}
     * @param <M> the message type
     */
    public record On<M>(
        Optional<Function<Keystroke, Optional<M>>> key,
        Optional<Function<String, M>> text,
        Optional<Function<String, M>> paste,
        Optional<BiFunction<Integer, Integer, M>> resize,
        Optional<Function<Cells.Mouse, Optional<M>>> mouse,
        boolean autofocus,
        Optional<Function<Boolean, M>> focus,
        Optional<Function<String, M>> compose) {
      public On {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(paste, "paste");
        Objects.requireNonNull(resize, "resize");
        Objects.requireNonNull(mouse, "mouse");
        Objects.requireNonNull(focus, "focus");
        Objects.requireNonNull(compose, "compose");
      }

      /** Without focus or composition handlers. */
      public On(
          Optional<Function<Keystroke, Optional<M>>> key,
          Optional<Function<String, M>> text,
          Optional<Function<String, M>> paste,
          Optional<BiFunction<Integer, Integer, M>> resize,
          Optional<Function<Cells.Mouse, Optional<M>>> mouse,
          boolean autofocus) {
        this(key, text, paste, resize, mouse, autofocus, Optional.empty(), Optional.empty());
      }

      /** No handlers: the grid only shows. */
      public static <M> On<M> none() {
        return new On<>(
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            false);
      }

      /**
       * Whether the grid takes focus: it hears keys, text, pastes or the mouse (a press focuses it,
       * so its drags and release reach it and the copy key acts on what it selected).
       */
      public boolean focusable() {
        return key.isPresent() || text.isPresent() || paste.isPresent() || mouse.isPresent();
      }
    }

    /** This grid with {@code extra} combined over its style. */
    public Grid<M> style(Style extra) {
      return new Grid<>(cells, on, style.combine(extra));
    }

    /** This grid taking {@code grow} shares of its parent's free main-axis space. */
    public Grid<M> grow(float grow) {
      return style(Style.empty().grow(grow));
    }

    /** This grid hearing each key first, while focused. */
    public Grid<M> onKey(Function<Keystroke, Optional<M>> f) {
      return new Grid<>(
          cells,
          new On<>(
              Optional.of(f),
              on.text(),
              on.paste(),
              on.resize(),
              on.mouse(),
              on.autofocus(),
              on.focus(),
              on.compose()),
          style);
    }

    /** This grid hearing typed text, while focused. */
    public Grid<M> onText(Function<String, M> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              Optional.of(f),
              on.paste(),
              on.resize(),
              on.mouse(),
              on.autofocus(),
              on.focus(),
              on.compose()),
          style);
    }

    /** This grid taking the clipboard's text on the platform's paste key, while focused. */
    public Grid<M> onPaste(Function<String, M> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              Optional.of(f),
              on.resize(),
              on.mouse(),
              on.autofocus(),
              on.focus(),
              on.compose()),
          style);
    }

    /**
     * This grid told its size in whole cells, (columns, rows), when its box holds other than its
     * cells.
     */
    public Grid<M> onResize(BiFunction<Integer, Integer, M> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              on.paste(),
              Optional.of(f),
              on.mouse(),
              on.autofocus(),
              on.focus(),
              on.compose()),
          style);
    }

    /** This grid hearing the pointer, in cells. */
    public Grid<M> onMouse(Function<Cells.Mouse, Optional<M>> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              on.paste(),
              on.resize(),
              Optional.of(f),
              on.autofocus(),
              on.focus(),
              on.compose()),
          style);
    }

    /** This grid taking focus when it appears. */
    public Grid<M> autofocus() {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              on.paste(),
              on.resize(),
              on.mouse(),
              true,
              on.focus(),
              on.compose()),
          style);
    }

    /**
     * This grid told when it takes the focus ({@code true}) and when it loses it ({@code false}).
     */
    public Grid<M> onFocus(Function<Boolean, M> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              on.paste(),
              on.resize(),
              on.mouse(),
              on.autofocus(),
              Optional.of(f),
              on.compose()),
          style);
    }

    /**
     * This grid told what an input method composes while it has the focus (Vietnamese Telex,
     * Pinyin), so it can show it at its cursor; {@code ""} when composing stops. The committed text
     * still comes to {@link #onText}.
     */
    public Grid<M> onCompose(Function<String, M> f) {
      return new Grid<>(
          cells,
          new On<>(
              on.key(),
              on.text(),
              on.paste(),
              on.resize(),
              on.mouse(),
              on.autofocus(),
              on.focus(),
              Optional.of(f)),
          style);
    }
  }

  /**
   * Flexible empty space that takes a share of the free space on its parent's main axis.
   *
   * @param grow its share of the free space, relative to other spacers
   * @param <M> the message type
   */
  record Spacer<M>(float grow) implements Node<M> {

    /**
     * @throws IllegalArgumentException if {@code grow} is not positive and finite
     */
    public Spacer {
      if (!Float.isFinite(grow) || grow <= 0) {
        throw new IllegalArgumentException("spacer grow must be finite and > 0, got " + grow);
      }
    }
  }

  /**
   * A part of the tree drawn from one value: the runtime calls {@code render} only when {@code
   * value} differs from the one this place had in the last frame, and otherwise keeps the node it
   * drew then, the same instance, so layout and painting take it over whole. The value is what the
   * part reads of the state, a selector's answer: equal values must draw equal nodes. Its place is
   * its path from the root, so key it where its siblings come from a collection.
   *
   * <p>Laws: a tree with binds is shown as the tree with each bind replaced by {@code
   * render(value)}; at a place whose value is equal to the last frame's, the node is the last
   * frame's instance.
   *
   * <p>The runtime replaces every bind before layout ({@code lotus.core.Binds}); layout, painting
   * and the accessibility tree never see one.
   *
   * @param value what the part is drawn from, compared with {@link Object#equals}
   * @param render draws the part from {@code value}; never returns a keyed node (key the bind
   *     instead)
   * @param <M> the message type
   */
  record Bind<M>(Object value, Function<Object, Node<M>> render) implements Node<M> {

    public Bind {
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(render, "render");
    }
  }

  /**
   * A run of a box's children drawn from a list, one per item, keyed by {@code key}: the runtime
   * draws an item only when it is new, or another instance than the one its key had in the last
   * frame, or when {@code context} or whether it is the last item changed; every other child is the
   * last frame's instance. A list that is the same instance with an equal context costs nothing.
   * Only a box's child; the runtime puts the drawn children in its place ({@code
   * lotus.core.Binds}).
   *
   * <p>Laws: a box holding a split is shown as the box holding {@code render(item,
   * context).key(key(item))} for each item in order; an item drawn again from the same instance,
   * context and place at the end gives the last frame's node.
   *
   * @param items the items, in order; their keys are distinct
   * @param key an item's identity among the box's children
   * @param context what every item is drawn from besides itself, compared with {@link
   *     Object#equals}
   * @param redraws the items drawn again on every frame (a clock in them, say)
   * @param render draws an item; never returns a keyed node
   * @param reveal the key of the row a {@link Style#lazy lazy} column draws and places wherever its
   *     view is, so a row drawn {@link Box#revealed revealed} can be scrolled to; ignored elsewhere
   * @param <M> the message type
   */
  record Split<M>(
      List<?> items,
      Function<Object, ?> key,
      Object context,
      Predicate<Object> redraws,
      BiFunction<Object, Object, Node<M>> render,
      Optional<Object> reveal)
      implements Node<M> {

    public Split {
      Objects.requireNonNull(items, "items");
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(redraws, "redraws");
      Objects.requireNonNull(render, "render");
      Objects.requireNonNull(reveal, "reveal");
    }

    /** A split that asks no row to be revealed. */
    public Split(
        List<?> items,
        Function<Object, ?> key,
        Object context,
        Predicate<Object> redraws,
        BiFunction<Object, Object, Node<M>> render) {
      this(items, key, context, redraws, render, Optional.empty());
    }

    /**
     * This split with the row keyed {@code key} drawn and placed by a lazy column wherever its view
     * is ({@link Style#lazy}): what lets the runtime scroll to a row it has not drawn.
     */
    public Split<M> reveal(Object key) {
      return new Split<>(items, this.key, context, redraws, render, Optional.of(key));
    }
  }

  /**
   * A node with an identity among its siblings.
   *
   * @param key the identity
   * @param node the keyed node; never itself {@code Keyed}
   * @param <M> the message type
   */
  record Keyed<M>(Key key, Node<M> node) implements Node<M> {

    /**
     * @throws IllegalArgumentException if {@code node} is already keyed
     */
    public Keyed {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(node, "node");
      if (node instanceof Keyed<M> inner) {
        throw new IllegalArgumentException(
            "node is already keyed with "
                + inner.key().value()
                + "; call key() on the unkeyed node");
      }
    }

    /** The same node with a different key. */
    @Override
    public Keyed<M> key(Object key) {
      return new Keyed<>(Key.of(key), node);
    }
  }
}
