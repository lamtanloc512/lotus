package lotus.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lotus.api.Anchor;
import lotus.api.Border;
import lotus.api.Cells;
import lotus.api.Change;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.Delta;
import lotus.api.EditorOptions;
import lotus.api.FoldRanges;
import lotus.api.Handler;
import lotus.api.Highlighter;
import lotus.api.Icon;
import lotus.api.InlineBlock;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.api.Syntax;
import lotus.api.Viewport;
import lotus.motion.Spring;
import lotus.motion.Track;

/**
 * Everything a user does with mouse and keyboard, as one pure state machine: presses ({@link
 * Pointer}), focus, key bindings and text editing. Hosts feed it raw events and perform the effects
 * it returns; they hold no behaviour of their own, so the headless host and a real window act the
 * same.
 *
 * <p><b>Focus.</b> Text inputs and pressable boxes take focus. Tab and Shift+Tab move it in tree
 * order (Tab into a field selects its text); clicking a field focuses it and places the caret;
 * clicking empty space blurs; clicking a button leaves focus where it is (as macOS does, so a Send
 * button keeps the composer focused). A field marked {@code autofocus} takes focus while nothing
 * has it, until the user blurs by clicking away; one that just appeared takes it with its text
 * selected, as Tab gives it, so typing replaces what it was opened with. Focus follows a node by
 * its {@link NodeId}, so it survives re-renders.
 *
 * <p><b>Keys.</b> A focused text input keeps its editing shortcuts ({@link EditKeys}) and typing
 * keys (printable and not a shortcut: without Control or Command, nor Alt off macOS, {@link
 * Keystroke#isShortcut(Platform)}) for itself; while an input method is composing, it keeps every
 * key. Any other key goes to the {@link lotus.api.Handler.OnKey} bindings on the path from the
 * focused node up to the root, deepest first, and the first match sends its message. Unbound, Tab
 * moves focus and Enter or Space presses a focused button.
 *
 * <p><b>Text.</b> Typed text arrives separately from keys ({@link TextInput}), as the operating
 * system's text system produces it, so dead keys and layouts work. Every change to a field's text
 * sends the field's {@code onChange} message; after the next frame, {@link Refresh} adopts whatever
 * value the program kept.
 *
 * <p><b>Scrolling.</b> Each scrolling box ({@link lotus.api.Style#scrollY}) has an offset here,
 * never in the program's state, so scrolling re-places and repaints but never re-runs {@code view}.
 * The wheel scrolls the innermost box under the pointer that can still move that way (then its
 * ancestors). Unbound ↑ ↓ Page Up, Page Down, Home and End scroll the box around the focus, else
 * the one under the pointer, else the first that overflows. Tab scrolls the box around the newly
 * focused node to show it. A box anchored at its {@link lotus.api.ScrollAnchor#END end} stays at
 * its end while the user is there. Every function here works on the tree as placed on screen
 * ({@link #placed}).
 */
public final class Interaction {

  /** The caret's width in logical pixels. */
  public static final float CARET_WIDTH = 1.5f;

  private Interaction() {}

  /**
   * The machine's state.
   *
   * @param pointer the press machine
   * @param focus the focused node, if any
   * @param selecting the mouse button went down in the focused field and is still held
   * @param shortcut the last key was this shortcut: drop its own character if the system still
   *     sends it
   * @param blurred the user clicked away: autofocus stays off
   * @param scroll the scroll position of each box the user scrolled
   * @param hover where the pointer is, if over the window
   * @param motion the clock and everything in motion
   * @param areas each editor's caret, selection, undo history and scroll position, by node; kept
   *     for editors not on screen (a file in another tab) up to {@link #AREAS}
   * @param seen the autofocus fields and editors on screen at the last frame: a new one takes focus
   * @param clicks the last press, to tell double and triple clicks
   * @param rest where the pointer rests, for hovers
   * @param reach the modifier keys held and what they make of the pointer over an editor
   *     (command-click)
   * @param sweep the selection of rendered text ({@link lotus.api.Style#selectable}), and the drag
   *     making it
   * @param <M> the message type
   */
  public record State<M>(
      Pointer.State<M> pointer,
      Optional<Focus> focus,
      boolean selecting,
      Optional<KeyCode> shortcut,
      boolean blurred,
      Map<NodeId, Scroll> scroll,
      Optional<Point> hover,
      Motion motion,
      Map<NodeId, Area> areas,
      Set<NodeId> seen,
      Clicks clicks,
      Rest rest,
      Reach reach,
      Sweep sweep) {
    public State {
      Objects.requireNonNull(pointer, "pointer");
      Objects.requireNonNull(focus, "focus");
      Objects.requireNonNull(shortcut, "shortcut");
      scroll = Map.copyOf(scroll);
      Objects.requireNonNull(hover, "hover");
      Objects.requireNonNull(motion, "motion");
      areas = Map.copyOf(areas);
      seen = Set.copyOf(seen);
      Objects.requireNonNull(clicks, "clicks");
      Objects.requireNonNull(rest, "rest");
      Objects.requireNonNull(reach, "reach");
      Objects.requireNonNull(sweep, "sweep");
    }

    State<M> withSweep(Sweep sweep) {
      return sweep == this.sweep
          ? this
          : new State<>(
              pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen,
              clicks, rest, reach, sweep);
    }

    /** The selection of rendered text, if there is one. */
    public Optional<TextSelection> textSelection() {
      return sweep.selection();
    }

    State<M> withAreas(Map<NodeId, Area> areas) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    State<M> withFocus(Optional<Focus> focus) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    /** The focused editor's state, if an editor has focus. */
    public Optional<Area> area() {
      return focus.map(Focus::id).map(areas::get);
    }

    State<M> withScroll(Map<NodeId, Scroll> scroll) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    State<M> withHover(Optional<Point> hover) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    State<M> withReach(Reach reach) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    State<M> withShortcut(Optional<KeyCode> shortcut) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    /**
     * The strokes of a binding of several that wait for the rest of its keys, empty when none does.
     */
    public List<Keystroke> chord() {
      return reach.chord().map(Chords.Pending::typed).orElse(List.of());
    }

    State<M> withMotion(Motion motion) {
      return new State<>(
          pointer, focus, selecting, shortcut, blurred, scroll, hover, motion, areas, seen, clicks,
          rest, reach, sweep);
    }

    /** The clock, in seconds. */
    public double now() {
      return motion.clock();
    }

    /** {@code true} while a text input has focus: the host turns on the system's text input. */
    public boolean editing() {
      return focus.flatMap(Focus::edit).isPresent() || area().isPresent();
    }
  }

  /**
   * The focused node.
   *
   * @param id where it is
   * @param visible draw the focus ring (focus came from the keyboard, or it is a text field)
   * @param edit the field's editing state, if it is a text input
   */
  public record Focus(NodeId id, boolean visible, Optional<TextEdit> edit) {
    public Focus {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(edit, "edit");
    }
  }

  /**
   * Where a scrolling box is going.
   *
   * @param track its offset (how far its content is moved up) on its way to the target
   * @param pinned it is at its end, so an {@link lotus.api.ScrollAnchor#END}-anchored box follows
   *     new content
   * @param shownAt when it last moved (or appeared overflowing): auto-hiding scrollbars show from
   *     then
   * @param anchor for a box that holds a lazy column, the row at the top of where it is going and
   *     where that row stood in the layout it was chosen in: when a later layout puts the row
   *     elsewhere, the offset moves by as much (ADR 0126)
   */
  public record Scroll(
      Track track, boolean pinned, double shownAt, Optional<Windows.Anchor> anchor) {
    public Scroll {
      Objects.requireNonNull(track, "track");
      Objects.requireNonNull(anchor, "anchor");
    }

    /** Where a box with no lazy column is going. */
    public Scroll(Track track, boolean pinned, double shownAt) {
      this(track, pinned, shownAt, Optional.empty());
    }
  }

  /**
   * Where the pointer rests and since when, for an editor's {@link
   * lotus.api.Node.Editor.Assist#onHover}.
   *
   * @param at where it is, if over the window
   * @param since when it got there
   * @param sent the hover was already reported (or a click cancelled it)
   * @param shown the editor that reported a hover for this rest: told when the pointer moves on
   */
  public record Rest(Optional<Point> at, double since, boolean sent, Optional<NodeId> shown) {
    /** Not over the window. */
    public static final Rest NONE = new Rest(Optional.empty(), 0, true, Optional.empty());
  }

  /**
   * How long the pointer must rest over text before an editor reports a hover, in seconds (VS
   * Code's 300 ms).
   */
  public static final double HOVER_REST = 0.3;

  /**
   * The last press: where, when, and how many came in a row (2 for a double click).
   *
   * @param at when, on the clock
   * @param where where
   * @param count how many presses in a row, near each other and each within {@link #MULTI_CLICK}
   *     seconds
   */
  public record Clicks(double at, Point where, int count) {
    /** No press yet. */
    public static final Clicks NONE = new Clicks(Double.NEGATIVE_INFINITY, Point.of(0, 0), 0);
  }

  /**
   * The modifier keys held, and what holding the platform's command key alone makes of the pointer
   * over an editor that asked for {@link Node.Editor.Links}.
   *
   * @param held the modifier keys down now, as the host last reported them ({@link Held})
   * @param press a command press waiting for its release: the editor and the index of the character
   *     under it
   * @param over where the last {@code onOver} message said the pointer is
   * @param link the pointer is over the link the program shows in that editor: the pointing hand
   * @param shown the mouse pointer's shape the host was last told to show
   * @param chord the strokes of a binding of several, typed and waiting for the rest ({@link
   *     Chords})
   */
  public record Reach(
      Set<Modifier> held,
      Optional<Click> press,
      Optional<Over> over,
      boolean link,
      Cursor shown,
      Optional<Chords.Pending> chord) {
    /** No key held, nothing pressed or reported, the arrow shown, no chord waiting. */
    public static final Reach NONE =
        new Reach(
            Set.of(), Optional.empty(), Optional.empty(), false, Cursor.ARROW, Optional.empty());

    public Reach {
      held = Set.copyOf(held);
      Objects.requireNonNull(press, "press");
      Objects.requireNonNull(over, "over");
      Objects.requireNonNull(shown, "shown");
      Objects.requireNonNull(chord, "chord");
    }

    /** The command key alone is held: Command on macOS, Control elsewhere. */
    boolean command(Platform platform) {
      return held.equals(Set.of(platform.command()));
    }

    Reach held(Set<Modifier> held) {
      return new Reach(held, press, over, link, shown, chord);
    }

    Reach press(Optional<Click> press) {
      return new Reach(held, press, over, link, shown, chord);
    }

    Reach shown(Cursor shown) {
      return new Reach(held, press, over, link, shown, chord);
    }

    Reach chord(Optional<Chords.Pending> chord) {
      return new Reach(held, press, over, link, shown, chord);
    }
  }

  /**
   * The selection of rendered text ({@link lotus.api.Style#selectable}) and the drag that makes it,
   * as a machine: a primary press on selectable text arms a sweep (dropping the selection there
   * was), which becomes a drag once the pointer moves {@link Pointer#SLOP} with the button down,
   * and the press is then no press; a release ends it, the selection kept. A press that does not
   * move stays an ordinary press. A double click selects the word under the pointer and a triple
   * click its paragraph (the texts of the row that wraps with no gap around it, else the text), at
   * once. Value types: immutable and thread-safe.
   */
  public sealed interface Sweep {

    /** No button held on text, nothing selected. */
    Sweep NONE = new Still(Optional.empty());

    /** The selection shown, if any. */
    Optional<TextSelection> selection();

    /** No button held on text; {@code selection} is shown, if any. */
    record Still(Optional<TextSelection> selection) implements Sweep {
      public Still {
        Objects.requireNonNull(selection, "selection");
      }
    }

    /**
     * The button went down at {@code origin} over selectable text, on {@code anchor}; nothing
     * selected yet.
     */
    record Armed(Point origin, TextSelection.Mark anchor) implements Sweep {
      public Armed {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(anchor, "anchor");
      }

      @Override
      public Optional<TextSelection> selection() {
        return Optional.empty();
      }
    }

    /**
     * The button is held and the pointer moved: {@code range} goes from the press to the pointer.
     */
    record Sweeping(TextSelection range) implements Sweep {
      public Sweeping {
        Objects.requireNonNull(range, "range");
      }

      @Override
      public Optional<TextSelection> selection() {
        return Optional.of(range);
      }
    }
  }

  /** A command press: on character {@code index} of editor {@code editor}. */
  public record Click(NodeId editor, int index) {}

  /**
   * The pointer was reported over character {@code index} of editor {@code editor} with the command
   * key held.
   */
  public record Over(NodeId editor, int index) {}

  /** How soon a press must follow the last one to count as a double or triple click, in seconds. */
  public static final double MULTI_CLICK = 0.4;

  /** How far apart, in logical pixels, presses of one multi-click may be. */
  public static final float MULTI_CLICK_DISTANCE = 4;

  /** How many editors' states are kept, the least recently used dropped first. */
  public static final int AREAS = 64;

  /**
   * How many characters of text the kept editors' states may hold between them. An editor that went
   * (a closed tab) keeps its text and undo history until its state is dropped.
   */
  public static final long AREA_CHARS = 32_000_000;

  /**
   * Drops the states of editors unseen the longest while more than {@link #AREAS} are kept or their
   * texts hold more than {@link #AREA_CHARS} characters; the editors on screen at {@code now} keep
   * theirs.
   */
  static void forgetUnseen(Map<NodeId, Area> areas, double now) {
    long chars = 0;
    for (var a : areas.values()) {
      chars += a.edit().text().length();
    }
    if (areas.size() <= AREAS && chars <= AREA_CHARS) {
      return;
    }
    var oldest =
        areas.entrySet().stream()
            .sorted(Comparator.comparingDouble(e -> e.getValue().usedAt()))
            .toList();
    int size = areas.size();
    for (var e : oldest) {
      if ((size <= AREAS && chars <= AREA_CHARS) || e.getValue().usedAt() >= now) {
        break;
      }
      areas.remove(e.getKey());
      size--;
      chars -= e.getValue().edit().text().length();
    }
  }

  /**
   * A press held on an editor's minimap: the pointer's {@code y} in the strip at the press, and the
   * top of the band drawn after it. Held on the band, the pointer keeps its place on it; held off
   * it, the band may be away from the pointer (see {@code MiniScale.drag}).
   */
  public record Hold(float y, float top) {}

  /**
   * One editor's state, which the runtime owns and the program never sees.
   *
   * @param edit text, selection and IME composition
   * @param history what can be undone and redone, as deltas
   * @param goal the display column ↑ and ↓ aim for, or -1
   * @param scrollX how far the text is scrolled left
   * @param scrollY how far the text is scrolled up
   * @param applied the token of the last {@link lotus.api.Selection} applied
   * @param usedAt when it was last on screen
   * @param grab while the button is held on the minimap: where it was pressed, and the band then
   * @param extra the selections beside {@code edit}'s own, the primary (task 1.6): carets added
   *     with ⌘D, ⌥⌘↑ ⌥⌘↓, an Option-click or a column drag; empty for one selection
   * @param box while a column selection is dragged (Shift and Option held at the press): where it
   *     began
   * @param folds the folds closed (task 1.9), by header line; they move with the text
   * @param told where the caret stood in the window when the program was last told ({@code
   *     onCaretAt}), so a caret the layout moved (a panel opened beside the editor) is told again
   * @param climb where Expand and Shrink Selection are: the ranges each selection grew through, or
   *     the question waiting for them ({@link Climb})
   */
  public record Area(
      TextEdit edit,
      History history,
      int goal,
      float scrollX,
      float scrollY,
      Optional<Object> applied,
      double usedAt,
      Optional<Hold> grab,
      List<Selections.Range> extra,
      Optional<Integer> box,
      List<DisplayMap.Fold> folds,
      Optional<Anchor> told,
      Climb.State climb) {
    public Area {
      Objects.requireNonNull(climb, "climb");
      Objects.requireNonNull(told, "told");
      folds = List.copyOf(folds);
      Objects.requireNonNull(edit, "edit");
      Objects.requireNonNull(history, "history");
      Objects.requireNonNull(applied, "applied");
      Objects.requireNonNull(grab, "grab");
      extra = List.copyOf(extra);
      Objects.requireNonNull(box, "box");
    }

    /** An area that never expanded a selection. */
    Area(
        TextEdit edit,
        History history,
        int goal,
        float scrollX,
        float scrollY,
        Optional<Object> applied,
        double usedAt,
        Optional<Hold> grab,
        List<Selections.Range> extra,
        Optional<Integer> box,
        List<DisplayMap.Fold> folds,
        Optional<Anchor> told) {
      this(
          edit,
          history,
          goal,
          scrollX,
          scrollY,
          applied,
          usedAt,
          grab,
          extra,
          box,
          folds,
          told,
          Climb.IDLE);
    }

    /** With Expand and Shrink Selection at {@code climb}. */
    Area climbing(Climb.State climb) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** An area whose caret was never told. */
    Area(
        TextEdit edit,
        History history,
        int goal,
        float scrollX,
        float scrollY,
        Optional<Object> applied,
        double usedAt,
        Optional<Hold> grab,
        List<Selections.Range> extra,
        Optional<Integer> box,
        List<DisplayMap.Fold> folds) {
      this(
          edit,
          history,
          goal,
          scrollX,
          scrollY,
          applied,
          usedAt,
          grab,
          extra,
          box,
          folds,
          Optional.empty());
    }

    /** With the caret told at {@code told}. */
    Area told(Optional<Anchor> told) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** An area with nothing folded. */
    Area(
        TextEdit edit,
        History history,
        int goal,
        float scrollX,
        float scrollY,
        Optional<Object> applied,
        double usedAt,
        Optional<Hold> grab,
        List<Selections.Range> extra,
        Optional<Integer> box) {
      this(edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, List.of());
    }

    /** An area with one selection. */
    Area(
        TextEdit edit,
        History history,
        int goal,
        float scrollX,
        float scrollY,
        Optional<Object> applied,
        double usedAt,
        Optional<Hold> grab) {
      this(
          edit,
          history,
          goal,
          scrollX,
          scrollY,
          applied,
          usedAt,
          grab,
          List.of(),
          Optional.empty());
    }

    /** With {@code folds} closed. */
    Area folded(List<DisplayMap.Fold> folds) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** An area with one selection that holds nothing on the minimap. */
    Area(
        TextEdit edit,
        History history,
        int goal,
        float scrollX,
        float scrollY,
        Optional<Object> applied,
        double usedAt) {
      this(edit, history, goal, scrollX, scrollY, applied, usedAt, Optional.empty());
    }

    /** These selections: {@code edit}'s own, the primary, and {@code extra}. */
    Area selections(TextEdit edit, List<Selections.Range> extra) {
      return new Area(
          edit, history, -1, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** One selection again: the primary. */
    Area single() {
      return extra.isEmpty() && box.isEmpty()
          ? this
          : new Area(
              edit,
              history,
              goal,
              scrollX,
              scrollY,
              applied,
              usedAt,
              grab,
              List.of(),
              Optional.empty(),
              folds,
              told,
              climb);
    }

    Area boxFrom(Optional<Integer> box) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** A fresh editor on {@code text}: caret at the start, nothing to undo. */
    static Area of(Rope text, double now) {
      return of(text, now, Optional.empty());
    }

    /** A fresh editor on {@code text} of {@code document}: caret at the start, nothing to undo. */
    static Area of(Rope text, double now, Optional<Object> document) {
      return new Area(
          TextEdit.multiline(text), History.of(document), -1, 0, 0, Optional.empty(), now);
    }

    /**
     * An editor turned to {@code document}, on its {@code text}: caret at the end, nothing to undo,
     * no composition, no column kept for ↑ and ↓; the frame that adopts it scrolls the caret into
     * view.
     */
    static Area opened(Rope text, double now, Optional<Object> document) {
      var edit = TextEdit.multiline(text);
      return new Area(
          edit.select(text.length(), text.length()),
          History.of(document),
          -1,
          0,
          0,
          Optional.empty(),
          now);
    }

    Area with(TextEdit edit) {
      return new Area(
          edit, history, -1, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }

    /** Used last at {@code now}. */
    Area used(double now) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, now, grab, extra, box, folds, told,
          climb);
    }

    Area scrolled(float x, float y) {
      return new Area(
          edit, history, goal, x, y, applied, usedAt, grab, extra, box, folds, told, climb);
    }

    Area grabbing(Optional<Hold> grab) {
      return new Area(
          edit, history, goal, scrollX, scrollY, applied, usedAt, grab, extra, box, folds, told,
          climb);
    }
  }

  /** A colour the runtime animates: a box's background or border. */
  public enum Part {
    BACKGROUND,
    BORDER
  }

  /** Which colour of which node. */
  public record PaintKey(NodeId id, Part part) {}

  /**
   * Time and what moves with it.
   *
   * @param clock now, in seconds; hosts advance it with {@link Tick}
   * @param colors the colours in motion (or at rest after a transition), by node and part
   * @param caretSince when the caret last moved: it shows solid for a moment, then blinks
   * @param reduce reduced motion: every transition and smooth scroll jumps to its end, nothing
   *     enters or leaves, and every {@link lotus.api.Cycle} holds its resting value
   * @param opacities the opacities in motion (or at rest after a transition), by node
   * @param stage the boxes entering, on screen and leaving
   */
  public record Motion(
      double clock,
      Map<PaintKey, ColorTrack> colors,
      double caretSince,
      boolean reduce,
      Map<NodeId, Track> opacities,
      Stage stage) {
    public Motion {
      colors = Map.copyOf(colors);
      opacities = Map.copyOf(opacities);
      Objects.requireNonNull(stage, "stage");
    }

    /** Nothing fading or on stage yet. */
    public Motion(
        double clock, Map<PaintKey, ColorTrack> colors, double caretSince, boolean reduce) {
      this(clock, colors, caretSince, reduce, Map.of(), Stage.EMPTY);
    }

    /** The same motion with the clock at {@code now}. */
    Motion at(double now) {
      return new Motion(now, colors, caretSince, reduce, opacities, stage);
    }
  }

  /** Raw input, in logical pixels. */
  public sealed interface Event
      permits PointerInput,
          Wheel,
          Pinch,
          KeyDown,
          TextInput,
          Compose,
          Paste,
          Refresh,
          Tick,
          Held,
          Read {}

  /** Time passed: the clock is now {@code now} seconds (any origin, never going back). */
  public record Tick(double now) implements Event {}

  /**
   * The wheel or trackpad scrolled by ({@code dx}, {@code dy}) logical pixels over {@code at};
   * positive {@code dy} moves toward the end (content goes up), as dragging a scrollbar down does.
   * {@code stepped} when it turned by notches (a mouse wheel, not a trackpad): an editor or a
   * scrolling box then glides to where the notch takes it ({@link #GLIDE}) instead of jumping
   * there.
   */
  public record Wheel(Point at, float dx, float dy, boolean stepped) implements Event {
    /** A wheel that scrolls by exact amounts, as a trackpad does. */
    public Wheel(Point at, float dx, float dy) {
      this(at, dx, dy, false);
    }
  }

  /**
   * A trackpad pinch over {@code at}: what is there should grow by {@code factor} (more than 1
   * larger). The deepest box under it with {@link lotus.api.Handler.OnZoom} hears it; nothing else
   * does.
   */
  public record Pinch(Point at, float factor) implements Event {
    public Pinch {
      if (!(factor > 0) || !Float.isFinite(factor)) {
        throw new IllegalArgumentException("factor must be positive: " + factor);
      }
    }
  }

  /**
   * How much a box that zooms grows per logical pixel the wheel turns up with the command key held.
   */
  static final float WHEEL_ZOOM = 0.006f;

  /**
   * The modifier keys held now, whenever the host learns it: with each mouse event (they carry the
   * keys) and with each key event, modifier keys alone included. A key released while the window is
   * not in front is never seen, so a host sends an empty set when the window loses focus.
   */
  public record Held(Set<Modifier> modifiers) implements Event {
    public Held {
      modifiers = Set.copyOf(modifiers);
    }
  }

  /**
   * A screen reader asked the node at {@code target} for {@code action}. Each action does what the
   * user's own input does, through the same paths: {@link AccessAction#CLICK} sends what a press
   * with no key held sends, {@link AccessAction#FOCUS} focuses the node as Tab does (the ring
   * shown) and scrolls it into view, {@link AccessAction#SCROLL_INTO_VIEW} scrolls the boxes around
   * it until it shows, and {@link AccessAction#SHOW_CONTEXT_MENU} sends its menu's message anchored
   * at its middle, as a right click there does. {@link AccessAction#SET_TEXT_SELECTION} focuses a
   * field or an editor as Tab does and selects {@link Select}'s range in it (a read-only editor
   * too), as a drag does; {@link AccessAction#REPLACE_SELECTED_TEXT} focuses it and puts {@link
   * Replace}'s text in place of its selection, as committed typing does (a read-only editor takes
   * none). A node gone from the tree, one that cannot do the action, or data of the wrong kind
   * changes nothing.
   *
   * @param data what the action needs beside its target: {@link #NONE}, a {@link Select} or a
   *     {@link Replace}
   */
  public record Read(AccessAction action, NodeId target, Data data) implements Event {
    /** No data. */
    public static final Data NONE = new Nothing();

    public Read {
      Objects.requireNonNull(action, "action");
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(data, "data");
    }

    /** An action that needs nothing beside its target. */
    public Read(AccessAction action, NodeId target) {
      this(action, target, NONE);
    }

    /** What an action needs beside its target. */
    public sealed interface Data permits Nothing, Select, Replace {}

    /** Nothing. */
    public record Nothing() implements Data {}

    /**
     * A selection, as offsets in the box's whole text: from {@code anchor} to {@code focus}, where
     * the caret is; equal for a caret alone.
     */
    public record Select(int anchor, int focus) implements Data {}

    /** Text to put in place of the selection. */
    public record Replace(String text) implements Data {
      public Replace {
        Objects.requireNonNull(text, "text");
      }
    }
  }

  /** A mouse event. */
  public record PointerInput(Pointer.Event event) implements Event {}

  /** A key went down (repeats arrive as further key downs). */
  public record KeyDown(Keystroke keystroke) implements Event {}

  /**
   * The text system committed {@code text}, replacing {@code [replaceStart, replaceEnd)} of the
   * field when that is a valid range (negative when it is not).
   */
  public record TextInput(String text, int replaceStart, int replaceEnd) implements Event {
    public TextInput {
      Objects.requireNonNull(text, "text");
    }

    /** Plain typing: {@code text} at the caret. */
    public static TextInput of(String text) {
      return new TextInput(text, -1, -1);
    }
  }

  /**
   * An input method shows {@code text} uncommitted, its cursor at {@code cursor}; empty text
   * cancels.
   */
  public record Compose(String text, int cursor, int replaceStart, int replaceEnd)
      implements Event {
    public Compose {
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * The clipboard, answering a {@link RequestPaste}: its text, and the files it holds (copied in
   * the file manager, or a picture the host wrote to a file of its own).
   */
  public record Paste(String text, List<Path> files) implements Event {
    public Paste {
      Objects.requireNonNull(text, "text");
      files = List.copyOf(files);
    }

    /** The clipboard's text alone. */
    public Paste(String text) {
      this(text, List.of());
    }
  }

  /**
   * A new frame is on screen: forget nodes that are gone, adopt the program's values, autofocus.
   */
  public record Refresh() implements Event {}

  /**
   * Something for the host to do.
   *
   * @param <M> the message type
   */
  public sealed interface Effect<M>
      permits Send, SetCursor, Copy, RequestPaste, TextInputEnabled, MoveWindow, HidePointer {}

  /**
   * Hide the pointer until it moves, as text is typed into an editor that asks so ({@link
   * lotus.api.EditorOptions#hideMouse}).
   */
  public record HidePointer<M>() implements Effect<M> {}

  /**
   * The pointer went down on the empty part of a {@link lotus.api.Handler.DragWindow} box: let the
   * window follow it, or zoom the window on a double click.
   *
   * @param clicks the presses in a row, 2 for a double click
   */
  public record MoveWindow<M>(int clicks) implements Effect<M> {}

  /** Queue {@code message} for the next frame. */
  public record Send<M>(M message) implements Effect<M> {}

  /** Show {@code cursor}. */
  public record SetCursor<M>(Cursor cursor) implements Effect<M> {}

  /** Put {@code text} on the clipboard. */
  public record Copy<M>(String text) implements Effect<M> {}

  /**
   * Read the clipboard and feed it back as {@link Paste}: its text, and with {@code files} (the
   * focused editor takes pasted files) the files it holds, a picture written to a file of its own.
   */
  public record RequestPaste<M>(boolean files) implements Effect<M> {

    /** For text alone. */
    public RequestPaste() {
      this(false);
    }
  }

  /** Turn the system's text input (and IME) on while a field is focused, off otherwise. */
  public record TextInputEnabled<M>(boolean enabled) implements Effect<M> {}

  /**
   * The next state and its effects.
   *
   * @param state the next state
   * @param effects what the host must do, in order
   * @param <M> the message type
   */
  public record Step<M>(State<M> state, List<Effect<M>> effects) {
    public Step {
      Objects.requireNonNull(state, "state");
      effects = List.copyOf(effects);
    }
  }

  /** Nothing focused, nothing pressed, the clock at 0, full motion. */
  public static <M> State<M> initial() {
    return initial(false);
  }

  /**
   * Like {@link #initial()}; with {@code reduceMotion} every transition and smooth scroll jumps to
   * its end.
   */
  public static <M> State<M> initial(boolean reduceMotion) {
    return new State<>(
        Pointer.initial(),
        Optional.empty(),
        false,
        Optional.empty(),
        false,
        Map.of(),
        Optional.empty(),
        new Motion(0, Map.of(), 0, reduceMotion),
        Map.of(),
        Set.of(),
        Clicks.NONE,
        Rest.NONE,
        Reach.NONE,
        Sweep.NONE);
  }

  /**
   * Feeds {@code event} to the machine in {@code state}.
   *
   * @param measured the frame on screen
   * @param text measures text, to map clicks to caret positions
   * @param platform whose editing shortcuts apply
   */
  public static <M> Step<M> step(
      State<M> state, Event event, Measured<M> laidOut, TextMeasurer text, Platform platform) {
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(event, "event");
    Objects.requireNonNull(laidOut, "laidOut");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(platform, "platform");
    var out = new ArrayList<Effect<M>>();
    var measured = placed(state, laidOut);
    State<M> next =
        switch (event) {
          case PointerInput(Pointer.Down(var at))
              when thumbAt(state, laidOut, measured, at, platform, text).isPresent() ->
              grab(state, thumbAt(state, laidOut, measured, at, platform, text).get(), at, laidOut);
          case PointerInput(Pointer.Move(var at))
              when state.pointer() instanceof Pointer.Thumbing<M> held ->
              thumbed(state, held, at, laidOut, measured, platform, text)
                  .withHover(Optional.of(at));
          case PointerInput(var e) -> {
            var keys = new ArrayList<String>();
            var start =
                state.pointer() instanceof Pointer.Panning<M> p && e instanceof Pointer.Move(var at)
                    ? panned(
                        state, p.target(), at.x() - p.last().x(), at.y() - p.last().y(), laidOut)
                    : state;
            if (e instanceof Pointer.Move(var at) && start.pointer() instanceof Pointer.Idle<M>) {
              start = nearThumb(start, at, laidOut, measured, platform, text);
            }
            var after =
                pointer(start, held(start, e, measured), measured, text, platform, out, keys);
            for (var k : keys) { // a menu item's Cut, Copy or Paste, for the focused field
              after =
                  key(
                      after,
                      Keystroke.parse(k, platform),
                      laidOut,
                      placed(after, laidOut),
                      platform,
                      text,
                      out);
            }
            yield after;
          }
          case Wheel(var at, var dx, var dy, var stepped) -> {
            if (gridWheel(at, dy, measured, text, out)) {
              yield state; // a grid that hears the wheel scrolls itself
            }
            var zoom = zoom(state, at, dy, measured, platform);
            if (zoom.isPresent()) {
              out.add(new Send<>(zoom.get()));
              yield state;
            }
            var scrolled = wheel(state, at, dx, dy, stepped, laidOut, measured, text);
            yield dx == 0 && dy == 0 ? scrolled : endHoverOnScroll(scrolled, at, measured, out);
          }
          case Pinch(var at, var factor) -> {
            Pointer.zoomAt(measured, at, factor).ifPresent(message -> out.add(new Send<>(message)));
            yield state;
          }
          case KeyDown(var k) -> key(state, k, laidOut, measured, platform, text, out);
          case TextInput(var t, var start, var end)
              when focusedGrid(state, measured).isPresent() -> {
            boolean stray = state.shortcut().map(k -> k.token().equalsIgnoreCase(t)).orElse(false);
            var grid = focusedGrid(state, measured).get();
            if (!stray && !t.isEmpty()) {
              grid.on().text().ifPresent(f -> out.add(new Send<>(f.apply(t))));
            }
            yield new State<>(
                state.pointer(),
                state.focus(),
                state.selecting(),
                Optional.empty(),
                state.blurred(),
                state.scroll(),
                state.hover(),
                state.motion(),
                state.areas(),
                state.seen(),
                state.clicks(),
                state.rest(),
                state.reach(),
                state.sweep());
          }
          case TextInput(var t, var start, var end) -> {
            var typed =
                new State<>(
                    state.pointer(),
                    state.focus(),
                    state.selecting(),
                    Optional.empty(),
                    state.blurred(),
                    state.scroll(),
                    state.hover(),
                    state.motion(),
                    state.areas(),
                    state.seen(),
                    state.clicks(),
                    state.rest(),
                    state.reach(),
                    state.sweep());
            boolean stray = state.shortcut().map(k -> k.token().equalsIgnoreCase(t)).orElse(false);
            if (!stray && !t.isEmpty() && hides(state, measured, false)) {
              out.add(new HidePointer<>());
            }
            yield stray || enterEcho(state, measured, t)
                ? typed
                : edit(
                    typed,
                    measured,
                    text,
                    out,
                    true,
                    e -> e.commit(t, start, end),
                    (e, ed) ->
                        start < 0 && e.composition().isEmpty()
                            ? e.type(t, ed.indent(), ed.syntax(), ed.assist().options())
                            : e.commit(t, start, end));
          }
          case Compose(var t, var cursor, var start, var end)
              when focusedGrid(state, measured).isPresent() -> {
            // a grid shows what is composed itself (at its cursor); the commit comes as text
            focusedGrid(state, measured)
                .get()
                .on()
                .compose()
                .ifPresent(f -> out.add(new Send<>(f.apply(t))));
            yield state;
          }
          case Paste(var t, var files)
              when !files.isEmpty() && pasteFiles(state, measured).isPresent() -> {
            out.add(new Send<>(pasteFiles(state, measured).get().apply(files)));
            yield state;
          }
          case Paste(var t, var files) when focusedGrid(state, measured).isPresent() -> {
            var pasted =
                files.isEmpty()
                    ? t
                    : shellWords(files.stream().map(Path::toString).toList(), platform);
            focusedGrid(state, measured)
                .get()
                .on()
                .paste()
                .ifPresent(f -> out.add(new Send<>(f.apply(pasted))));
            yield state;
          }
          case Compose(var t, var cursor, var start, var end) ->
              edit(
                  single(state),
                  measured,
                  text,
                  out,
                  false,
                  e -> e.compose(t, cursor, start, end)); // an input method composes at one place
          case Paste(var t, var files) -> paste(state, measured, text, out, t);
          case Refresh() -> refresh(state, laidOut, measured, text);
          case Held(var modifiers) -> state.withReach(state.reach().held(modifiers));
          case Read(var action, var target, var data) ->
              read(state, action, target, data, laidOut, measured, text, out);
          case Tick(var now) ->
              chordDue(
                  hover(
                      glided(
                          state.withMotion(state.motion().at(Math.max(now, state.now()))), state),
                      measured,
                      text,
                      out),
                  measured,
                  platform,
                  out);
        };
    next = sync(next, state, laidOut);
    if (event instanceof Refresh) {
      next = revealed(state, next, laidOut);
    }
    next = chordKept(next);
    chordTold(state, next, laidOut, out);
    next = caret(state, next, placed(next, laidOut), text, out);
    viewed(state, next, placed(next, laidOut), text, out);
    next = links(next, placed(next, laidOut), text, platform, out);
    next = showCursor(next, placed(next, laidOut), text, out);
    if (event instanceof Refresh) {
      resizeGrids(placed(next, laidOut), text, out);
    }
    gridFocus(state, measured, next, placed(next, laidOut), out);
    boolean typing = next.editing() || focusedGrid(next, placed(next, laidOut)).isPresent();
    boolean typed = state.editing() || focusedGrid(state, measured).isPresent();
    if (typing != typed) {
      out.add(new TextInputEnabled<>(typing));
    }
    return new Step<>(next, out);
  }

  // ---- grids --------------------------------------------------------------------------------

  /** Tells a grid that hears its focus when it took it or lost it in this step. */
  private static <M> void gridFocus(
      State<M> before, Measured<M> then, State<M> after, Measured<M> now, List<Effect<M>> out) {
    var was = before.focus().map(Focus::id);
    var is = after.focus().map(Focus::id);
    if (was.equals(is)) {
      return;
    }
    was.flatMap(id -> FocusTree.find(then, id))
        .flatMap(FocusTree.Target::grid)
        .flatMap(g -> g.on().focus())
        .ifPresent(f -> out.add(new Send<>(f.apply(false))));
    is.flatMap(id -> FocusTree.find(now, id))
        .flatMap(FocusTree.Target::grid)
        .flatMap(g -> g.on().focus())
        .ifPresent(f -> out.add(new Send<>(f.apply(true))));
  }

  /** The focused grid, if the focus is on one that hears keys. */
  private static <M> Optional<Node.Grid<M>> focusedGrid(State<M> s, Measured<M> measured) {
    return s.focus()
        .flatMap(f -> FocusTree.find(measured, f.id()))
        .flatMap(FocusTree.Target::grid)
        .filter(g -> g.on().focusable());
  }

  /**
   * Tells {@code target}'s grid what the pointer did at {@code at} (in the plane where it was laid
   * out), in cells, if it listens.
   */
  private static <M> void gridMouse(
      FocusTree.Target<M> target,
      Point at,
      TextMeasurer text,
      BiFunction<Integer, Integer, Cells.Mouse> make,
      List<Effect<M>> out) {
    var g = target.grid().orElseThrow();
    if (g.on().mouse().isEmpty()) {
      return;
    }
    var cell = Grids.cellAt(g, target.box().bounds(), Grids.metrics(g, text), at);
    g.on().mouse().get().apply(make.apply(cell[0], cell[1])).ifPresent(m -> out.add(new Send<>(m)));
  }

  /** The wheel over a grid that hears it: its message, in rows; whether the grid took it. */
  private static <M> boolean gridWheel(
      Point at, float dy, Measured<M> measured, TextMeasurer text, List<Effect<M>> out) {
    if (dy == 0) {
      return false;
    }
    var over =
        FocusTree.at(measured, at).filter(t -> t.grid().flatMap(g -> g.on().mouse()).isPresent());
    if (over.isEmpty()) {
      return false;
    }
    var g = over.get().grid().get();
    var m = Grids.metrics(g, text);
    var cell = Grids.cellAt(g, measured.screen(over.get()), m, at);
    var message =
        g.on().mouse().get().apply(new Cells.Mouse.Wheel(cell[0], cell[1], dy / m.height()));
    message.ifPresent(x -> out.add(new Send<>(x)));
    return message.isPresent();
  }

  /** Each grid whose box holds other than its cells is told the size it holds. */
  private static <M> void resizeGrids(Measured<M> placed, TextMeasurer text, List<Effect<M>> out) {
    for (var box : placed.index().grids().reversed()) {
      var g = (Node.Grid<M>) box.content();
      var size = Grids.capacity(g, box.bounds(), Grids.metrics(g, text));
      if (size[0] != g.cells().columns() || size[1] != g.cells().rows()) {
        out.add(new Send<>(g.on().resize().get().apply(size[0], size[1])));
      }
    }
  }

  // ---- mouse ------------------------------------------------------------------------------

  /**
   * Whether the focused editor hides the pointer as text is typed, or ({@code action}) as a key
   * edits or moves.
   */
  private static <M> boolean hides(State<M> s, Measured<M> measured, boolean action) {
    return s.focus()
        .flatMap(f -> FocusTree.find(measured, f.id()))
        .flatMap(FocusTree.Target::editor)
        .map(ed -> ed.assist().options().hideMouse())
        .filter(h ->
            h == EditorOptions.HideMouse.ON_TYPING_AND_ACTION
                || h == EditorOptions.HideMouse.ON_TYPING && !action)
        .isPresent();
  }

  /** After the pointer rested over an editor's text long enough, sends its hover message once. */
  private static <M> State<M> hover(
      State<M> s, Measured<M> measured, TextMeasurer text, List<Effect<M>> out) {
    var rest = s.rest();
    if (rest.sent()
        || rest.at().isEmpty()
        || s.now() - rest.since() < restFor(measured, rest.at().get())) {
      return s;
    }
    var at = rest.at().get();
    var done =
        new State<>(
            s.pointer(),
            s.focus(),
            s.selecting(),
            s.shortcut(),
            s.blurred(),
            s.scroll(),
            s.hover(),
            s.motion(),
            s.areas(),
            s.seen(),
            s.clicks(),
            new Rest(rest.at(), rest.since(), true, rest.shown()),
            s.reach(),
            s.sweep());
    var hit = FocusTree.at(measured, at);
    if (hit.isEmpty()
        || hit.get().editor().isEmpty()
        || hit.get().editor().get().assist().onHover().isEmpty()) {
      return done;
    }
    var target = hit.get();
    var spot = spotAt(s, measured, text, target, at);
    if (spot.isEmpty()) {
      return done; // over the line numbers
    }
    out.add(new Send<>(hoverMessage(target, spot.get())));
    return new State<>(
        s.pointer(),
        s.focus(),
        s.selecting(),
        s.shortcut(),
        s.blurred(),
        s.scroll(),
        s.hover(),
        s.motion(),
        s.areas(),
        s.seen(),
        s.clicks(),
        new Rest(rest.at(), rest.since(), true, Optional.of(target.id())),
        s.reach(),
        s.sweep());
  }

  /**
   * How long the pointer must rest at {@code at} for a hover: the editor's {@link
   * lotus.api.EditorOptions#hoverDelay}.
   */
  private static <M> double restFor(Measured<M> measured, Point at) {
    return FocusTree.at(measured, at)
        .flatMap(FocusTree.Target::editor)
        .map(ed -> ed.assist().options().hoverDelay())
        .orElse(HOVER_REST);
  }

  /**
   * Where the pointer is over an editor's text: the index under it and the place of its line, for a
   * hover message.
   */
  private record Spot(int index, Anchor anchor) {}

  /**
   * The {@link Spot} under {@code at} in the editor {@code target}, unless it is over the line
   * numbers or the minimap.
   */
  private static <M> Optional<Spot> spotAt(
      State<M> s, Measured<M> measured, TextMeasurer text, FocusTree.Target<M> target, Point at) {
    return spotAt(s, measured, text, target, at, false);
  }

  /**
   * Like {@link #spotAt(State, Measured, TextMeasurer, FocusTree.Target, Point)}; with {@code
   * exact} the index is of the character under {@code at} ({@link Editors#charAt}), and there is no
   * spot past a line's last character.
   */
  private static <M> Optional<Spot> spotAt(
      State<M> s,
      Measured<M> measured,
      TextMeasurer text,
      FocusTree.Target<M> target,
      Point at,
      boolean exact) {
    var ed = target.editor().orElseThrow();
    var area = areaFor(s, target.id(), ed);
    var lines = Lines.of(area.edit().shown());
    var m = Editors.metrics(ed, lines.count(), text);
    var box = measured.screen(target);
    if (at.x() < box.x() + m.textLeft()
        || Editors.miniArea(ed, box).filter(a -> a.contains(at)).isPresent()) {
      return Optional.empty();
    }
    var found =
        exact
            ? Editors.charAt(Editors.map(area, m, box), area, m, box, at, text)
            : OptionalInt.of(Editors.indexAt(Editors.map(area, m, box), area, m, box, at, text));
    if (found.isEmpty()) {
      return Optional.empty();
    }
    int index = found.getAsInt();
    var window = measured.root().bounds();
    var map = Editors.map(area, m, box);
    float top = box.y() + Editors.top(map, map.rowOf(index), m) - area.scrollY();
    return Optional.of(
        new Spot(
            index, new Anchor(at.x(), top, window.width(), window.height(), 0, m.lineHeight())));
  }

  /** A box with a {@link lotus.api.Handler.OnHoverChange} handler, and the handler. */
  private record Watcher<M>(LayoutBox<M> box, Handler.OnHoverChange<M> handler) {}

  /**
   * The boxes under {@code at}, outermost first, that want to know when the pointer enters or
   * leaves them.
   */
  private static <M> List<Watcher<M>> watchersAt(Measured<M> measured, Optional<Point> at) {
    var out = new ArrayList<Watcher<M>>();
    for (var box : at.map(p -> HitTest.path(measured, p)).orElse(List.of())) {
      if (box.content() instanceof Node.Box<M> b) {
        for (var h : b.handlers()) {
          if (h instanceof Handler.OnHoverChange<M> change) {
            out.add(new Watcher<>(box, change));
          }
        }
      }
    }
    return out;
  }

  private static <M> M hoverMessage(FocusTree.Target<M> target, Spot spot) {
    return Objects.requireNonNull(
        target
            .editor()
            .orElseThrow()
            .assist()
            .onHover()
            .orElseThrow()
            .apply(spot.index(), spot.anchor()),
        "onHover returned null");
  }

  private static <M> State<M> pointer(
      State<M> s,
      Pointer.Event e,
      Measured<M> measured,
      TextMeasurer text,
      Platform platform,
      List<Effect<M>> out,
      List<String> keys) {
    var press = Pointer.step(s.pointer(), e, measured, s.reach().held(), platform);
    for (var effect : press.effects()) {
      switch (effect) {
        case Pointer.Send<M>(var message) -> out.add(new Send<>(message));
        case Pointer.PressKeys<M>(var keystroke) -> keys.add(keystroke);
      }
    }
    var focus = s.focus();
    boolean selecting = s.selecting();
    boolean blurred = s.blurred();
    var reach =
        e instanceof Pointer.Down
            ? s.reach().press(Optional.empty()).chord(Optional.empty())
            : s.reach();
    var hover =
        switch (e) {
          case Pointer.Move(var at) -> Optional.of(at);
          case Pointer.Down(var at) -> Optional.of(at);
          case Pointer.Up(var at) -> Optional.of(at);
          case Pointer.SecondaryDown(var at) -> Optional.of(at);
          case Pointer.MiddleDown(var at) -> Optional.of(at);
          case Pointer.Leave _ -> Optional.<Point>empty();
        };
    var clicks = s.clicks();
    if (e instanceof Pointer.Down(var at)) {
      var last = clicks;
      boolean again =
          s.now() - last.at() <= MULTI_CLICK
              && Math.abs(at.x() - last.where().x()) <= MULTI_CLICK_DISTANCE
              && Math.abs(at.y() - last.where().y()) <= MULTI_CLICK_DISTANCE;
      clicks = new Clicks(s.now(), at, again ? last.count() % 3 + 1 : 1);
    }
    int count = clicks.count();
    if (e
        instanceof
        Pointer.Down) { // a press while one is held (its release never came) starts afresh
      s = released(s);
    }
    boolean grabbing = grabbed(s).isPresent();
    if (count == 2
        && e instanceof Pointer.Down(var at)
        && !(press.state() instanceof Pointer.Dragging<M>)) {
      Pointer.doublePressAt(measured, at).ifPresent(message -> out.add(new Send<>(message)));
    }
    switch (e) {
      case Pointer.Down _ when press.state() instanceof Pointer.Dragging<M> -> {
        // a drag (a splitter) leaves focus and selection where they are
      }
      case Pointer.Down(var at) -> {
        var hit = FocusTree.at(measured, at);
        var field = hit.flatMap(FocusTree.Target::input);
        var editor = hit.flatMap(FocusTree.Target::editor);
        var strip =
            hit.flatMap(FocusTree.Target::editor)
                .flatMap(ed -> Editors.miniArea(ed, measured.screen(hit.get())))
                .filter(a -> a.contains(at));
        if (hit.isPresent()
            && editor.isPresent()
            && strip.isPresent()) { // the minimap: scroll there
          var target = hit.get();
          var area = areaFor(s, target.id(), editor.get());
          var lines = Lines.of(area.edit().shown());
          var m = Editors.metrics(editor.get(), lines.count(), text);
          var scale =
              Editors.miniScale(
                  Editors.map(area, m, measured.screen(target)), m, measured.screen(target));
          float y = at.y() - strip.get().y();
          float off = miniOffset(s, target.id());
          float to = scale.press(area.scrollY(), y + off);
          var areas = new HashMap<>(s.areas());
          areas.put(
              target.id(),
              area.scrolled(area.scrollX(), to)
                  .grabbing(Optional.of(new Hold(y, scale.bandTop(to)))));
          s = s.withAreas(areas);
          float kept = scale.shift(area.scrollY()) + off - scale.shift(to);
          if (to != area.scrollY() && kept != 0 && !s.motion().reduce()) {
            var scroll = new HashMap<>(s.scroll());
            scroll.put(Scrolling.mini(target.id()), new Scroll(Track.at(kept), false, s.now()));
            s = s.withScroll(scroll);
          }
          focus =
              Optional.of(
                  new Focus(target.id(), focus.map(Focus::visible).orElse(true), Optional.empty()));
          selecting = false;
          blurred = false;
        } else if (hit.isPresent()
            && editor.isPresent()
            && inlinePress(s, hit.get(), editor.get(), local(measured, hit.get(), at), text)
                .isPresent()) {
          inlinePress(s, hit.get(), editor.get(), local(measured, hit.get(), at), text)
              .get()
              .ifPresent(msg -> out.add(new Send<>(msg)));
          focus =
              Optional.of(
                  new Focus(
                      hit.get().id(), focus.map(Focus::visible).orElse(true), Optional.empty()));
          selecting = false;
          blurred = false;
        } else if (hit.isPresent()
            && editor.isPresent()
            && foldClick(s, hit.get(), editor.get(), local(measured, hit.get(), at), text)
                .isPresent()) { // a fold marker
          var target = hit.get();
          var areas = new HashMap<>(s.areas());
          areas.put(
              target.id(),
              foldClick(s, target, editor.get(), local(measured, target, at), text).get());
          s = s.withAreas(areas);
          focus =
              Optional.of(
                  new Focus(target.id(), focus.map(Focus::visible).orElse(true), Optional.empty()));
          selecting = false;
          blurred = false;
        } else if (hit.isPresent() && editor.isPresent()) {
          var target = hit.get();
          var area = areaFor(s, target.id(), editor.get());
          var lines = Lines.of(area.edit().shown());
          var m = Editors.metrics(editor.get(), lines.count(), text);
          int index =
              Editors.indexAt(
                  Editors.map(area, m, measured.screen(target)),
                  area,
                  m,
                  measured.screen(target),
                  at,
                  text);
          var held = s.reach().held();
          var areas = new HashMap<>(s.areas());
          var options = editor.get().assist().options();
          if (count == 1
              && held.equals(Set.of(options.addsCaret(platform)))
              && s.focus().map(f -> f.id().equals(target.id())).orElse(false)) {
            // Option-click: one more caret (task 1.6)
            var all =
                Multi.selections(area.edit(), area.extra()).add(Selections.Range.caret(index));
            var r = Multi.split(area.edit().text(), all, true);
            areas.put(target.id(), area.selections(r.primary(), r.extra()));
          } else if (count == 1 && held.equals(Set.of(Modifier.ALT, Modifier.SHIFT))) {
            // Shift-Option press: a column selection, dragged from here
            areas.put(
                target.id(),
                area.single()
                    .with(area.edit().placeCaret(index, false))
                    .boxFrom(Optional.of(index)));
          } else {
            var placed = area.edit().placeCaret(index, false);
            if (count == 2) {
              placed = placed.selectWord(index);
            } else if (count == 3) {
              placed = placed.selectLine(index);
            }
            areas.put(target.id(), area.single().with(placed));
          }
          s = s.withAreas(areas);
          focus = Optional.of(new Focus(target.id(), true, Optional.empty()));
          selecting = count == 1;
          blurred = false;
          if (count == 1
              && held.equals(Set.of(options.followsLinks(platform)))
              && editor.get().assist().links().onClick().isPresent()) {
            reach =
                reach.press(
                    spotAt(s, measured, text, target, at, true)
                        .map(spot -> new Click(target.id(), spot.index())));
          }
        } else if (hit.isPresent() && field.isPresent()) {
          var target = hit.get();
          var edit =
              focus
                  .filter(f -> f.id().equals(target.id()))
                  .flatMap(Focus::edit)
                  .orElseGet(() -> TextEdit.of(field.get().value()));
          int index = indexAt(target.box(), field.get(), edit, local(measured, target, at), text);
          edit = edit.placeCaret(index, false);
          if (count == 2) {
            edit = edit.selectWord(index);
          } else if (count == 3) {
            edit = edit.selectAll();
          }
          focus = Optional.of(new Focus(target.id(), true, Optional.of(edit)));
          selecting = true;
          blurred = false;
        } else if (hit.isPresent() && hit.get().grid().isPresent()) {
          var target = hit.get();
          if (target.grid().get().on().focusable()) {
            focus = Optional.of(new Focus(target.id(), false, Optional.empty()));
            blurred = false;
            selecting = true;
          }
          var held = s.reach().held();
          int clicked = count;
          gridMouse(
              target,
              local(measured, target, at),
              text,
              (row, column) -> new Cells.Mouse.Press(row, column, clicked, held),
              out);
        } else if (HitTest.pressableAt(measured, at).isEmpty()) {
          boolean drags =
              HitTest.path(measured, at).stream()
                  .anyMatch(b ->
                      b.content() instanceof Node.Box<M> box
                          && box.handlers().stream()
                              .anyMatch(h -> h instanceof Handler.DragWindow<M>));
          if (drags) { // a title bar: the window moves, focus stays where it was
            out.add(new MoveWindow<>(count));
          } else {
            focus = Optional.empty();
            blurred = true;
          }
        }
      }
      case Pointer.Move(var at) when grabbing -> { // the band follows the pointer
        s = unheld(s, grabbed(s).get().getKey());
        var grab = grabbed(s).get();
        var target = FocusTree.find(measured, grab.getKey());
        if (target.isPresent() && target.get().editor().isPresent()) {
          var area = grab.getValue();
          var lines = Lines.of(area.edit().shown());
          var m = Editors.metrics(target.get().editor().get(), lines.count(), text);
          var box = measured.screen(target.get());
          float to =
              Editors.miniScale(Editors.map(area, m, box), m, box)
                  .drag(at.y() - box.y(), area.grab().get(), miniOffset(s, grab.getKey()));
          var areas = new HashMap<>(s.areas());
          areas.put(grab.getKey(), area.scrolled(area.scrollX(), to));
          s = s.withAreas(areas);
        }
      }
      case Pointer.Move(var at) -> {
        if (selecting && focus.isPresent()) {
          var f = focus.get();
          var target = FocusTree.find(measured, f.id());
          if (target.isPresent() && target.get().grid().isPresent()) {
            gridMouse(
                target.get(), local(measured, target.get(), at), text, Cells.Mouse.Drag::new, out);
          }
          var area = s.areas().get(f.id());
          if (target.isPresent() && target.get().editor().isPresent() && area != null) {
            var ed = target.get().editor().get();
            var lines = Lines.of(area.edit().shown());
            var m = Editors.metrics(ed, lines.count(), text);
            var box = measured.screen(target.get());
            int index = Editors.indexAt(Editors.map(area, m, box), area, m, box, at, text);
            var areas = new HashMap<>(s.areas());
            if (area.box().isPresent()) { // a column selection
              var r =
                  Multi.split(
                      area.edit().text(),
                      Multi.column(area.edit().text(), area.box().get(), index),
                      true);
              areas.put(
                  f.id(), Editors.reveal(area.selections(r.primary(), r.extra()), m, box, text));
            } else {
              areas.put(
                  f.id(),
                  Editors.reveal(area.with(area.edit().placeCaret(index, true)), m, box, text));
            }
            s = s.withAreas(areas);
          }
          if (target.isPresent() && target.get().input().isPresent() && f.edit().isPresent()) {
            var edit = f.edit().get();
            int index =
                indexAt(
                    target.get().box(),
                    target.get().input().get(),
                    edit,
                    local(measured, target.get(), at),
                    text);
            focus =
                Optional.of(
                    new Focus(f.id(), f.visible(), Optional.of(edit.placeCaret(index, true))));
          }
        }
      }
      case Pointer.SecondaryDown(
              var at) -> { // a field under a menu takes focus, so its Cut and Paste act on it
        var hit =
            FocusTree.at(measured, at).filter(t -> t.input().isPresent() || t.editor().isPresent());
        if (hit.isPresent() && focus.map(f -> !f.id().equals(hit.get().id())).orElse(true)) {
          var target = hit.get();
          if (target.editor().isPresent()) {
            var area = areaFor(s, target.id(), target.editor().get());
            var lines = Lines.of(area.edit().shown());
            var m = Editors.metrics(target.editor().get(), lines.count(), text);
            int index =
                Editors.indexAt(
                    Editors.map(area, m, measured.screen(target)),
                    area,
                    m,
                    measured.screen(target),
                    at,
                    text);
            var areas = new HashMap<>(s.areas());
            areas.put(target.id(), area.single().with(area.edit().placeCaret(index, false)));
            s = s.withAreas(areas);
            focus = Optional.of(new Focus(target.id(), true, Optional.empty()));
          } else {
            var edit = TextEdit.of(target.input().get().value());
            edit =
                edit.placeCaret(
                    indexAt(
                        target.box(),
                        target.input().get(),
                        edit,
                        local(measured, target, at),
                        text),
                    false);
            focus = Optional.of(new Focus(target.id(), true, Optional.of(edit)));
          }
          blurred = false;
        }
        selecting = false;
      }
      case Pointer.Up(var at) -> {
        var areasNow = s.areas();
        var dragged = focus.map(f -> areasNow.get(f.id())).filter(a -> a.box().isPresent());
        if (dragged.isPresent()) { // the column selection is made
          var areas = new HashMap<>(s.areas());
          areas.put(focus.get().id(), dragged.get().boxFrom(Optional.empty()));
          s = s.withAreas(areas);
        }
        if (selecting && focus.isPresent()) {
          FocusTree.find(measured, focus.get().id())
              .filter(t -> t.grid().isPresent())
              .ifPresent(
                  t -> gridMouse(t, local(measured, t, at), text, Cells.Mouse.Release::new, out));
        }
        selecting = false;
      }
      case Pointer.Leave _ -> selecting = false;
      case Pointer.MiddleDown _ -> {
        // the middle button only sends its message: focus and selection stay
      }
    }
    var swept = sweep(s, e, press.state(), count, measured, text);
    var sweep = swept.sweep();
    if (e instanceof Pointer.Up(var at)) {
      s = released(s);
      commandClick(s, reach.press(), at, measured, text, out);
    }
    if (e instanceof Pointer.Up || e instanceof Pointer.Leave) {
      reach = reach.press(Optional.empty());
    }
    var rest =
        switch (e) {
          case Pointer.Move _ when grabbing -> new Rest(hover, s.now(), true, Optional.empty());
          case Pointer.Move(var at) ->
              s.rest().at().equals(Optional.of(at))
                  ? s.rest()
                  : new Rest(Optional.of(at), s.now(), false, s.rest().shown());
          case Pointer.Leave _ -> Rest.NONE;
          default ->
              new Rest(
                  hover,
                  s.now(),
                  true, // a click: no hover until the pointer moves; one open stays if it is on its
                  // card
                  watchersAt(measured, hover).isEmpty() ? Optional.empty() : s.rest().shown());
        };
    if (e instanceof Pointer.Move || e instanceof Pointer.Leave) {
      var was = watchersAt(measured, s.hover());
      var now = watchersAt(measured, hover);
      for (var w : was) {
        if (now.stream().noneMatch(n -> n.box() == w.box())) {
          out.add(new Send<>(w.handler().message(false)));
        }
      }
      for (var w : now) {
        if (was.stream().noneMatch(n -> n.box() == w.box())) {
          out.add(new Send<>(w.handler().message(true)));
        }
      }
    }
    if (e instanceof Pointer.Move(var at) && rest.shown().isPresent()) {
      // a hover is open: moving along the editor's text reports each new index; it ends when the
      // pointer
      // is neither on that text nor on a box that watches the pointer (the card)
      var current = s;
      var shown = FocusTree.find(measured, rest.shown().get()).filter(t -> t.editor().isPresent());
      var over =
          FocusTree.at(measured, at)
              .filter(t -> shown.isPresent() && t.id().equals(shown.get().id()))
              .flatMap(t -> spotAt(current, measured, text, t, at));
      if (over.isPresent()) {
        var before = s.hover().flatMap(p -> spotAt(current, measured, text, shown.get(), p));
        if (before.isEmpty() || before.get().index() != over.get().index()) {
          shown
              .get()
              .editor()
              .get()
              .assist()
              .onHoverMove()
              .ifPresent(f ->
                  out.add(
                      new Send<>(
                          Objects.requireNonNull(
                              f.apply(over.get().index(), over.get().anchor()),
                              "onHoverMove returned null"))));
        }
      } else if (watchersAt(measured, hover).isEmpty()) {
        rest = new Rest(rest.at(), rest.since(), rest.sent(), Optional.empty());
      }
    }
    if (s.rest().shown().isPresent()
        && rest.shown().isEmpty()) { // the pointer left what it hovered: say so
      FocusTree.find(measured, s.rest().shown().get())
          .flatMap(FocusTree.Target::editor)
          .flatMap(ed -> ed.assist().onHover())
          .ifPresent(f -> {
            var w = measured.root().bounds();
            out.add(
                new Send<>(
                    Objects.requireNonNull(
                        f.apply(
                            e instanceof Pointer.Move || e instanceof Pointer.Leave
                                ? Node.Editor.Assist.HOVER_LEFT
                                : Node.Editor.Assist.HOVER_ENDED,
                            new Anchor(0, 0, w.width(), w.height())),
                        "onHover returned null")));
          });
    }
    return new State<>(
        swept.pointer(),
        focus,
        selecting,
        s.shortcut(),
        blurred,
        s.scroll(),
        hover,
        s.motion(),
        s.areas(),
        s.seen(),
        clicks,
        rest,
        reach,
        sweep);
  }

  /**
   * The selection of rendered text after a pointer event, and the press machine's state beside it.
   */
  private record Swept<M>(Sweep sweep, Pointer.State<M> pointer) {}

  /**
   * Where the selection of rendered text goes on pointer event {@code e}, after the press machine
   * went to {@code pressed}: see {@link Sweep}. A sweep that starts takes the press from the press
   * machine, so the node pressed sends nothing when the button comes up.
   */
  private static <M> Swept<M> sweep(
      State<M> s,
      Pointer.Event e,
      Pointer.State<M> pressed,
      int count,
      Measured<M> measured,
      TextMeasurer text) {
    var sweep = s.sweep();
    return switch (e) {
      case Pointer.Down _ when pressed instanceof Pointer.Dragging<M> ->
          new Swept<>(sweep, pressed);
      case Pointer.Down(var at) -> {
        var hit = FocusTree.at(measured, at);
        if (hit.isPresent()
            && (hit.get().input().isPresent()
                || hit.get().editor().isPresent()
                || hit.get().grid().isPresent())) {
          yield new Swept<>(Sweep.NONE, pressed);
        }
        var mark = TextSelections.pressAt(measured, at, text);
        if (mark.isEmpty()) {
          yield new Swept<>(Sweep.NONE, pressed);
        }
        var chosen =
            count > 1
                ? TextSelections.clicked(measured, hit.get(), at, mark.get(), count, text)
                : Optional.<TextSelection>empty();
        if (chosen.isPresent()) {
          yield new Swept<>(new Sweep.Still(chosen), pressed);
        }
        yield new Swept<>(new Sweep.Armed(at, mark.get()), pressed);
      }
      case Pointer.Move(var at) ->
          switch (sweep) {
            case Sweep.Armed _ when pressed instanceof Pointer.Dragging<M> ->
                new Swept<>(Sweep.NONE, pressed);
            case Sweep.Armed(var origin, var anchor)
                when Math.hypot(at.x() - origin.x(), at.y() - origin.y()) >= Pointer.SLOP ->
                new Swept<>(
                    new Sweep.Sweeping(
                        new TextSelection(anchor, reached(measured, at, anchor, text))),
                    Pointer.initial());
            case Sweep.Sweeping(var range) ->
                new Swept<>(
                    new Sweep.Sweeping(
                        new TextSelection(
                            range.anchor(), reached(measured, at, range.focus(), text))),
                    pressed);
            default -> new Swept<>(sweep, pressed);
          };
      case Pointer.Up(var at) ->
          switch (sweep) {
            case Sweep.Armed _ -> new Swept<>(Sweep.NONE, pressed);
            case Sweep.Sweeping(var range) -> {
              var done =
                  new TextSelection(range.anchor(), reached(measured, at, range.focus(), text));
              yield new Swept<>(
                  done.isEmpty() ? Sweep.NONE : new Sweep.Still(Optional.of(done)), pressed);
            }
            case Sweep.Still _ -> new Swept<>(sweep, pressed);
          };
      case Pointer.SecondaryDown _, Pointer.MiddleDown _, Pointer.Leave _ ->
          new Swept<>(sweep, pressed);
    };
  }

  /**
   * The place a drag reaches with the pointer at {@code at}; where it was when no selectable text
   * is left.
   */
  private static <M> TextSelection.Mark reached(
      Measured<M> measured, Point at, TextSelection.Mark was, TextMeasurer text) {
    var pieces = TextSelections.pieces(measured);
    return pieces.isEmpty() ? was : TextSelections.markAt(pieces, at, text);
  }

  /**
   * The button came up at {@code at} after a command press: if it came up on the same character of
   * the same editor and nothing is selected, that is a command-click, and the editor's {@code
   * onClick} hears of it.
   */
  private static <M> void commandClick(
      State<M> s,
      Optional<Click> press,
      Point at,
      Measured<M> measured,
      TextMeasurer text,
      List<Effect<M>> out) {
    var target =
        press
            .flatMap(p -> FocusTree.find(measured, p.editor()))
            .filter(t -> t.editor().isPresent());
    var area = press.map(Click::editor).map(s.areas()::get);
    if (target.isEmpty() || area.isEmpty() || area.get().edit().hasSelection()) {
      return;
    }
    spotAt(s, measured, text, target.get(), at, true)
        .filter(spot -> spot.index() == press.get().index())
        .ifPresent(spot ->
            target
                .get()
                .editor()
                .get()
                .assist()
                .links()
                .onClick()
                .ifPresent(f ->
                    out.add(
                        new Send<>(
                            Objects.requireNonNull(
                                f.apply(spot.index(), spot.anchor()), "onClick returned null")))));
  }

  /**
   * With the command key held alone, tells an editor that asked where the pointer is over its text
   * (each new character, then {@link Node.Editor.Links#LINK_OFF}) and notes whether the pointer is
   * over the link the program shows, which {@link #cursor} makes the pointing hand. Runs after
   * every event, so a key event, a mouse event, a wheel or a new frame all update it; nothing
   * polls.
   */
  private static <M> State<M> links(
      State<M> s, Measured<M> placed, TextMeasurer text, Platform platform, List<Effect<M>> out) {
    var reach = s.reach();
    boolean command =
        reach.held().size() == 1
            && (reach.held().contains(platform.command()) || reach.held().contains(Modifier.ALT));
    if (!command && reach.over().isEmpty() && !reach.link()) {
      return s;
    }
    var at = s.hover().filter(_ -> command);
    var target =
        at.flatMap(p -> FocusTree.at(placed, p))
            .filter(t ->
                t.editor().isPresent()
                    && t.editor().get().assist().links().asked()
                    && reach
                        .held()
                        .equals(
                            Set.of(t.editor().get().assist().options().followsLinks(platform))));
    var spot = target.flatMap(t -> spotAt(s, placed, text, t, at.get(), true));
    var over = spot.map(sp -> new Over(target.get().id(), sp.index()));
    if (!over.equals(reach.over())) {
      reach
          .over()
          .filter(o -> over.isEmpty() || !over.get().editor().equals(o.editor()))
          .ifPresent(o ->
              FocusTree.find(placed, o.editor())
                  .flatMap(FocusTree.Target::editor)
                  .flatMap(ed -> ed.assist().links().onOver())
                  .ifPresent(f -> {
                    var w = placed.root().bounds();
                    out.add(
                        new Send<>(
                            Objects.requireNonNull(
                                f.apply(
                                    Node.Editor.Links.LINK_OFF,
                                    new Anchor(0, 0, w.width(), w.height())),
                                "onOver returned null")));
                  }));
      spot.flatMap(sp ->
              target
                  .get()
                  .editor()
                  .get()
                  .assist()
                  .links()
                  .onOver()
                  .map(f ->
                      Objects.requireNonNull(
                          f.apply(sp.index(), sp.anchor()), "onOver returned null")))
          .ifPresent(m -> out.add(new Send<>(m)));
    }
    boolean link =
        spot.isPresent()
            && target
                .get()
                .editor()
                .get()
                .assist()
                .links()
                .shown()
                .filter(r -> r.start() <= spot.get().index() && spot.get().index() < r.end())
                .isPresent();
    return s.withReach(
        new Reach(reach.held(), reach.press(), over, link, reach.shown(), reach.chord()));
  }

  /**
   * The mouse pointer's shape in {@code s} over the frame {@code placed}: a pure function of the
   * two. A drag keeps the shape it began with; so does a selection dragged with the button held in
   * a text field; with the pointer outside the window it is the arrow; over the link the command
   * key makes in an editor it is the pointing hand; else {@link Cursors} reads it off the frame at
   * the pointer.
   *
   * @param s the interaction state
   * @param placed the frame as it stands on screen ({@link #placed})
   * @param text measures text, to tell an editor's text from its line numbers
   */
  public static <M> Cursor cursor(State<M> s, Measured<M> placed, TextMeasurer text) {
    if (s.pointer() instanceof Pointer.Dragging<M> d) {
      return Pointer.shape(d);
    }
    if (s.selecting() || s.sweep() instanceof Sweep.Sweeping) {
      return Cursor.TEXT;
    }
    if (s.hover().isEmpty()) {
      return Cursor.ARROW;
    }
    if (s.reach().link() || onMark(s, placed, text, s.hover().get())) {
      return Cursor.HAND;
    }
    return Cursors.at(placed, s.hover().get(), at -> onText(s, placed, text, at));
  }

  /** Whether {@code at} is on a gutter bar a press on which does something. */
  private static <M> boolean onMark(State<M> s, Measured<M> placed, TextMeasurer text, Point at) {
    return FocusTree.at(placed, at)
        .flatMap(t ->
            t.editor()
                .filter(ed ->
                    ed.assist().inline().onGutterMark().isPresent()
                        || !ed.assist().inline().buttons().isEmpty())
                .flatMap(ed -> {
                  var area = areaFor(s, t.id(), ed);
                  var m = Editors.metrics(ed, Lines.of(area.edit().shown()).count(), text);
                  return Editors.markAt(ed, area, m, placed.screen(t), at)
                      .<Object>map(x -> x)
                      .or(() -> Editors.buttonAt(ed, area, m, placed.screen(t), at));
                }))
        .isPresent();
  }

  /**
   * Whether {@code at} is on the text of the editor under it: not on its line numbers or its
   * minimap.
   */
  private static <M> boolean onText(State<M> s, Measured<M> placed, TextMeasurer text, Point at) {
    return FocusTree.at(placed, at)
        .flatMap(t ->
            t.editor()
                .map(ed -> {
                  var area = s.areas().get(t.id());
                  int lines =
                      area != null ? Lines.of(area.edit().shown()).count() : ed.text().lineCount();
                  var box = placed.screen(t);
                  var m = Editors.metrics(ed, lines, text);
                  return at.x() >= box.x() + m.textLeft()
                      && Editors.miniArea(ed, box).filter(a -> a.contains(at)).isEmpty()
                      && (area == null || !Editors.onBlock(ed, area, m, box, at));
                }))
        .orElse(false);
  }

  /**
   * Tells the host the shape {@link #cursor} gives when it is not the one it was told last. Runs
   * after every event, so a frame that changes under a still pointer is covered too.
   */
  private static <M> State<M> showCursor(
      State<M> s, Measured<M> placed, TextMeasurer text, List<Effect<M>> out) {
    var wanted = cursor(s, placed, text);
    if (wanted == s.reach().shown()) {
      return s;
    }
    out.add(new SetCursor<>(wanted));
    return s.withReach(s.reach().shown(wanted));
  }

  /** The editor whose minimap the button is held on, with its state. */
  private static <M> Optional<Map.Entry<NodeId, Area>> grabbed(State<M> s) {
    return s.areas().entrySet().stream().filter(en -> en.getValue().grab().isPresent()).findFirst();
  }

  /**
   * {@code e} as the rest of the machine sees it: while the button is held on a minimap, a move
   * beyond its strip counts as at the nearest point of the strip, so nothing else under the pointer
   * reacts. The band scrolls the same, as the scroll clamps at the ends.
   */
  private static <M> Pointer.Event held(State<M> s, Pointer.Event e, Measured<M> measured) {
    if (!(e instanceof Pointer.Move(var at))) {
      return e;
    }
    return grabbed(s)
        .flatMap(g -> FocusTree.find(measured, g.getKey()))
        .flatMap(t ->
            t.editor()
                .flatMap(ed -> Editors.miniArea(ed, measured.screen(t)))
                .map(strip -> {
                  var box = measured.screen(t);
                  return (Pointer.Event)
                      new Pointer.Move(
                          Point.of(
                              Math.clamp(at.x(), strip.x(), strip.x() + strip.width()),
                              Math.clamp(at.y(), box.y(), box.y() + box.height())));
                }))
        .orElse(e);
  }

  /** {@code s} with no minimap held. */
  private static <M> State<M> released(State<M> s) {
    var held = grabbed(s);
    if (held.isEmpty()) {
      return s;
    }
    var areas = new HashMap<>(s.areas());
    areas.put(held.get().getKey(), held.get().getValue().grabbing(Optional.empty()));
    return eased(s.withAreas(areas), held.get().getKey());
  }

  /**
   * How far editor {@code id}'s miniature is drawn from where its scroll puts it, now: 0 unless a
   * press on its minimap holds it still or it eases back.
   */
  static float miniOffset(State<?> s, NodeId id) {
    var held = s.scroll().get(Scrolling.mini(id));
    return held == null ? 0 : (float) held.track().value(s.now());
  }

  /**
   * {@code s} with editor {@code id}'s minimap offset gone, if a press holds it: a drag moves the
   * band from where the scroll puts it, so it reaches both ends of the file.
   */
  private static <M> State<M> unheld(State<M> s, NodeId id) {
    var key = Scrolling.mini(id);
    var held = s.scroll().get(key);
    if (held == null || held.track().to() == 0) {
      return s;
    }
    var scroll = new HashMap<>(s.scroll());
    scroll.remove(key);
    return s.withScroll(scroll);
  }

  /** {@code s} with editor {@code id}'s minimap offset easing to 0, if it is held. */
  private static <M> State<M> eased(State<M> s, NodeId id) {
    var key = Scrolling.mini(id);
    var held = s.scroll().get(key);
    if (held == null || held.track().to() == 0) {
      return s;
    }
    double now = s.now();
    var scroll = new HashMap<>(s.scroll());
    scroll.put(key, new Scroll(held.track().with(now, GLIDE).retarget(now, 0), false, now));
    return s.withScroll(scroll);
  }

  /**
   * {@code at}, a point on screen, in the plane where {@code target} was laid out in {@code frame}.
   */
  private static <M> Point local(Measured<M> frame, FocusTree.Target<M> target, Point at) {
    var shift = frame.offsets().shift(target.path(), target.path().size() - 1);
    return shift[0] == 0 && shift[1] == 0 ? at : new Point(at.x() + shift[0], at.y() + shift[1]);
  }

  /**
   * {@code r}, a rectangle in the plane where {@code target} was laid out in {@code frame}, on
   * screen.
   */
  private static <M> Rect onScreen(Measured<M> frame, FocusTree.Target<M> target, Rect r) {
    var shift = frame.offsets().shift(target.path(), target.path().size() - 1);
    return shift[0] == 0 && shift[1] == 0
        ? r
        : new Rect(r.x() - shift[0], r.y() - shift[1], r.width(), r.height());
  }

  /**
   * The index in {@code field} under {@code at}, a point in the plane where {@code box} was laid
   * out.
   */
  private static <M> int indexAt(
      LayoutBox<M> box, Node.Input<M> field, TextEdit edit, Point at, TextMeasurer text) {
    var spec = TextSpec.of(field.style()).singleLine();
    float x = at.x() - box.bounds().x() + scroll(box, field, edit, text);
    return text.indexAt(edit.text().toString(), spec, x);
  }

  // ---- keys -------------------------------------------------------------------------------

  private static <M> State<M> key(
      State<M> s,
      Keystroke k,
      Measured<M> laidOut,
      Measured<M> measured,
      Platform platform,
      TextMeasurer text,
      List<Effect<M>> out) {
    var state =
        new State<>(
            s.pointer(),
            s.focus(),
            s.selecting(),
            k.isShortcut(platform) ? Optional.of(k.key()) : Optional.<KeyCode>empty(),
            s.blurred(),
            s.scroll(),
            s.hover(),
            s.motion(),
            s.areas(),
            s.seen(),
            s.clicks(),
            s.rest(),
            s.reach(),
            s.sweep());
    var target = state.focus().flatMap(f -> FocusTree.find(measured, f.id()));
    var edit = state.focus().flatMap(Focus::edit);
    var field = target.flatMap(FocusTree.Target::input);
    var editor = target.flatMap(FocusTree.Target::editor);
    var area = state.area();
    var copied = copiedText(state, k, measured, platform);
    if (copied.isPresent()) {
      out.add(new Copy<>(copied.get()));
      return state;
    }
    var chorded = chord(state, k, target, measured, platform, out);
    if (chorded.isPresent()) {
      return chorded.get();
    }
    if (editor.isPresent() && area.isPresent()) {
      if (area.get().edit().composing()) {
        return state;
      }
      var ed = editor.get();
      for (var capture :
          ed.assist().captures().entrySet()) { // a completion list's Up, Down, Enter, Escape
        if (Keystroke.parse(capture.getKey(), platform).equals(k)) {
          out.add(new Send<>(capture.getValue()));
          return state;
        }
      }
      if (k.key() == KeyCode.ESCAPE && k.modifiers().isEmpty() && !area.get().extra().isEmpty()) {
        return put(state, target.get().id(), area.get().single()); // back to one selection
      }
      boolean enter = k.key() == KeyCode.ENTER;
      if (enter
          && ed.submit().isPresent()
          && (k.modifiers().isEmpty()
              || k.modifiers()
                  .equals(Set.of(platform.command())))) { // a chat box: Enter or ⌘Enter sends
        out.add(new Send<>(ed.submit().get()));
        return state;
      }
      if (enter
          && k.modifiers().equals(Set.of(Modifier.SHIFT))
          && (ed.submit().isPresent() || ed.lists())) { // Shift+Enter breaks the line
        return applyArea(state, new EditKeys.Newline(), area.get(), ed, target.get(), text, out);
      }
      var command = EditKeys.of(k, platform, true).filter(c -> offered(c, ed));
      if (command.isPresent()) {
        if (hides(state, measured, true)) {
          out.add(new HidePointer<>());
        }
        return applyArea(state, command.get(), area.get(), editor.get(), target.get(), text, out);
      }
      if (k.key().printable() && !k.isShortcut(platform)) {
        return state;
      }
    }
    if (field.isPresent() && edit.isPresent()) {
      if (edit.get().composing()) {
        return state; // the input method owns the keys until it commits
      }
      var command = EditKeys.of(k, platform);
      if (command.isPresent()) {
        return apply(state, command.get(), edit.get(), field.get(), out);
      }
      if (k.key().printable() && !k.isShortcut(platform)) {
        return state; // its text arrives as TextInput
      }
    }
    var grid = target.flatMap(FocusTree.Target::grid);
    if (grid.isPresent()) {
      var on = grid.get().on();
      if (on.paste().isPresent()
          && EditKeys.of(k, platform).filter(EditKeys.Paste.class::isInstance).isPresent()) {
        out.add(new RequestPaste<>(true));
        return state;
      }
      var heard = on.key().flatMap(f -> f.apply(k));
      if (heard.isPresent()) {
        out.add(new Send<>(heard.get()));
        return state;
      }
      if (on.text().isPresent() && k.key().printable() && !k.isShortcut(platform)) {
        return state; // its text arrives as TextInput
      }
    }
    for (var binding : FocusTree.bindings(measured, target)) {
      if (binding.matches(k, platform)) {
        out.add(new Send<>(binding.message()));
        return state;
      }
    }
    var mods = k.modifiers();
    if (k.key() == KeyCode.ESCAPE && mods.isEmpty() && state.textSelection().isPresent()) {
      return state.withSweep(Sweep.NONE);
    }
    if (k.key() == KeyCode.TAB && (mods.isEmpty() || mods.equals(Set.of(Modifier.SHIFT)))) {
      return traverse(state, laidOut, measured, !k.has(Modifier.SHIFT));
    }
    if ((k.key() == KeyCode.ENTER || k.key() == KeyCode.SPACE)
        && mods.isEmpty()
        && target.isPresent()
        && HitTest.pressable(target.get().box())) {
      out.add(
          new Send<>(
              HitTest.pressMessage(
                      target.get().box(), measured.screen(target.get()), measured.root().bounds())
                  .orElseThrow()));
      return state;
    }
    if (mods.isEmpty()) {
      return scrollKey(state, k.key(), target, laidOut, measured);
    }
    return state;
  }

  // ---- chords -----------------------------------------------------------------------------

  /**
   * A key that is part of a binding of several strokes, or the start of one: waits for the rest,
   * completes the binding, or (when one waits already) cancels it. A key that starts nothing is
   * left to the rest of {@link #key}. While one waits the next key is always taken: it never types,
   * and an unknown one only cancels the chord.
   */
  private static <M> Optional<State<M>> chord(
      State<M> s,
      Keystroke k,
      Optional<FocusTree.Target<M>> target,
      Measured<M> measured,
      Platform platform,
      List<Effect<M>> out) {
    boolean composing =
        s.focus().flatMap(Focus::edit).map(TextEdit::composing).orElse(false)
            || s.area().map(a -> a.edit().composing()).orElse(false);
    if (composing) {
      return Optional.empty();
    }
    var focusId = s.focus().map(Focus::id);
    var waiting = s.reach().chord().filter(c -> c.focus().equals(focusId));
    if (waiting.isEmpty()
        && target
            .flatMap(FocusTree.Target::grid)
            .flatMap(g -> g.on().key().flatMap(f -> f.apply(k)))
            .isPresent()) {
      return Optional.empty(); // a terminal's own keys come before the window's chords
    }
    var typed = new ArrayList<Keystroke>(waiting.map(Chords.Pending::typed).orElse(List.of()));
    typed.add(k);
    boolean cancel = waiting.isPresent() && k.key() == KeyCode.ESCAPE && k.modifiers().isEmpty();
    var outcome =
        cancel
            ? new Chords.Miss<M>()
            : Chords.resolve(FocusTree.keyGroups(measured, target), typed, platform);
    var taken = s.withShortcut(Optional.of(k.key()));
    return switch (outcome) {
      case Chords.Wait<M> _ ->
          Optional.of(
              taken.withReach(
                  taken.reach().chord(Optional.of(new Chords.Pending(typed, s.now(), focusId)))));
      case Chords.Fire<M>(var binding) when waiting.isPresent() -> {
        out.add(new Send<>(binding.message()));
        yield Optional.of(taken.withReach(taken.reach().chord(Optional.empty())));
      }
      case Chords.Fire<M> _, Chords.Miss<M> _ ->
          waiting.isPresent()
              ? Optional.of(taken.withReach(taken.reach().chord(Optional.empty())))
              : Optional.empty();
    };
  }

  /**
   * After {@link Chords#REST} with no further stroke, the binding for exactly the waiting strokes
   * fires, if there is one.
   */
  private static <M> State<M> chordDue(
      State<M> s, Measured<M> measured, Platform platform, List<Effect<M>> out) {
    var waiting = s.reach().chord();
    if (waiting.isEmpty() || !Chords.due(waiting.get(), s.now())) {
      return s;
    }
    var target = s.focus().flatMap(f -> FocusTree.find(measured, f.id()));
    Chords.firstExact(FocusTree.keyGroups(measured, target), waiting.get().typed(), platform)
        .ifPresent(b -> out.add(new Send<>(b.message())));
    return s.withReach(s.reach().chord(Optional.empty()));
  }

  /** A waiting chord never outlives a change of focus. */
  private static <M> State<M> chordKept(State<M> s) {
    var waiting = s.reach().chord();
    if (waiting.isEmpty() || waiting.get().focus().equals(s.focus().map(Focus::id))) {
      return s;
    }
    return s.withReach(s.reach().chord(Optional.empty()));
  }

  /** Tells the program's {@link lotus.api.Handler.OnChord} when the waiting strokes changed. */
  private static <M> void chordTold(
      State<M> before, State<M> after, Measured<M> laidOut, List<Effect<M>> out) {
    if (before.chord().equals(after.chord())) {
      return;
    }
    FocusTree.chordSink(laidOut)
        .ifPresent(sink -> out.add(new Send<>(sink.message(after.chord()))));
  }

  /**
   * What Copy ({@code k}) puts on the clipboard from the selection of rendered text: its text, when
   * it holds some and no focused field or editor has a selection of its own (that one is copied as
   * before).
   */
  private static <M> Optional<String> copiedText(
      State<M> s, Keystroke k, Measured<M> measured, Platform platform) {
    var selection = s.textSelection();
    if (selection.isEmpty()
        || selection.get().isEmpty()
        || EditKeys.of(k, platform).filter(EditKeys.Copy.class::isInstance).isEmpty()) {
      return Optional.empty();
    }
    boolean own =
        s.focus().flatMap(Focus::edit).map(TextEdit::hasSelection).orElse(false)
            || s.area().map(a -> a.edit().hasSelection() || !a.extra().isEmpty()).orElse(false);
    if (own) {
      return Optional.empty();
    }
    var copied =
        TextSelections.copied(
            TextSelections.parts(TextSelections.pieces(measured), selection.get()));
    return copied.isEmpty() ? Optional.empty() : Optional.of(copied);
  }

  /**
   * Whether editor {@code ed} takes {@code command}: the commands that need what its language says
   * are for editors given it; elsewhere the key goes on up to the bindings of the boxes around the
   * editor.
   */
  private static boolean offered(EditKeys.Command command, Node.Editor<?> ed) {
    if (ed.assist().readOnly() && changesText(command)) {
      return false; // the key goes on, as if the editor were not there
    }
    return switch (command) {
      case EditKeys.GoToBracket _ -> !ed.syntax().brackets().isEmpty();
      case EditKeys.ToggleComment _ -> !(ed.syntax().comment() instanceof Syntax.Comment.None);
      case EditKeys.Fold _ -> ed.assist().folding() && ed.lineNumbers();
      default -> true;
    };
  }

  /** Whether {@code command} can change the text: what a read-only editor does not take. */
  private static boolean changesText(EditKeys.Command command) {
    return switch (command) {
      case EditKeys.Delete _,
          EditKeys.Cut _,
          EditKeys.Paste _,
          EditKeys.Newline _,
          EditKeys.Indent _,
          EditKeys.Outdent _,
          EditKeys.Undo _,
          EditKeys.Redo _,
          EditKeys.MoveLine _,
          EditKeys.DuplicateLines _,
          EditKeys.DeleteLines _,
          EditKeys.JoinLines _,
          EditKeys.ToggleComment _,
          EditKeys.NewlineBelow _,
          EditKeys.NewlineAbove _,
          EditKeys.IndentLines _ ->
          true;
      case EditKeys.Move _,
          EditKeys.MoveLines _,
          EditKeys.SelectAll _,
          EditKeys.Copy _,
          EditKeys.GoToBracket _,
          EditKeys.AddNextMatch _,
          EditKeys.SelectAllMatches _,
          EditKeys.AddCaret _,
          EditKeys.Fold _,
          EditKeys.SelectLine _,
          EditKeys.ExpandSelection _,
          EditKeys.ShrinkSelection _ ->
          false;
    };
  }

  private static <M> State<M> apply(
      State<M> s,
      EditKeys.Command command,
      TextEdit edit,
      Node.Input<M> field,
      List<Effect<M>> out) {
    var next =
        switch (command) {
          case EditKeys.Move(var direction, var unit, var extend) ->
              edit.move(direction, unit, extend);
          case EditKeys.Delete(var direction, var unit) -> edit.delete(direction, unit);
          case EditKeys.SelectAll() -> edit.selectAll();
          case EditKeys.Copy() -> {
            if (edit.hasSelection()) {
              out.add(new Copy<>(edit.selected()));
            }
            yield edit;
          }
          case EditKeys.Cut() -> {
            if (!edit.hasSelection()) {
              yield edit;
            }
            out.add(new Copy<>(edit.selected()));
            yield edit.insert("");
          }
          case EditKeys.Paste() -> {
            out.add(new RequestPaste<>());
            yield edit;
          }
          case EditKeys.MoveLines _,
              EditKeys.Newline _,
              EditKeys.Indent _,
              EditKeys.Outdent _,
              EditKeys.Undo _,
              EditKeys.Redo _,
              EditKeys.MoveLine _,
              EditKeys.DuplicateLines _,
              EditKeys.DeleteLines _,
              EditKeys.JoinLines _,
              EditKeys.GoToBracket _,
              EditKeys.ToggleComment _,
              EditKeys.AddNextMatch _,
              EditKeys.SelectAllMatches _,
              EditKeys.AddCaret _,
              EditKeys.Fold _,
              EditKeys.SelectLine _,
              EditKeys.NewlineBelow _,
              EditKeys.NewlineAbove _,
              EditKeys.IndentLines _,
              EditKeys.ExpandSelection _,
              EditKeys.ShrinkSelection _ ->
              edit; // single-line fields never get these
        };
    return withEdit(s, next, edit, field, out);
  }

  private static <M> State<M> traverse(
      State<M> s, Measured<M> laidOut, Measured<M> measured, boolean forward) {
    var all = FocusTree.focusables(measured);
    if (all.isEmpty()) {
      return s;
    }
    int at = -1;
    if (s.focus().isPresent()) {
      for (int i = 0; i < all.size(); i++) {
        if (all.get(i).id().equals(s.focus().get().id())) {
          at = i;
          break;
        }
      }
    }
    int n = all.size();
    int to = forward ? (at + 1) % n : (at < 0 ? n - 1 : (at - 1 + n) % n);
    return focusOn(s, all.get(to), laidOut);
  }

  /**
   * Keyboard focus on {@code target}, its ring shown and a field's text selected, scrolled into
   * view.
   */
  private static <M> State<M> focusOn(State<M> s, FocusTree.Target<M> target, Measured<M> laidOut) {
    var edit = target.input().map(in -> TextEdit.selectingAll(in.value()));
    var focused =
        new State<>(
            s.pointer(),
            Optional.of(new Focus(target.id(), true, edit)),
            false,
            s.shortcut(),
            false,
            s.scroll(),
            s.hover(),
            s.motion(),
            s.areas(),
            s.seen(),
            s.clicks(),
            s.rest(),
            s.reach(),
            s.sweep());
    return reveal(focused, target, laidOut);
  }

  // ---- screen readers ---------------------------------------------------------------------

  /**
   * What the text boxes of {@code state} show a screen reader ({@link AccessTree.Texts}): a focused
   * field's value and caret, each editor's shown rows and selection, each terminal's screen and
   * cursor, placed as the painter places them with {@code text}. Equal for the same editing states,
   * so an unchanged frame builds no new tree.
   */
  public static AccessTree.Texts texts(State<?> state, TextMeasurer text) {
    return new AccessTexts(state.areas(), state.focus(), text);
  }

  private static <M> State<M> read(
      State<M> s,
      AccessAction action,
      NodeId id,
      Read.Data data,
      Measured<M> laidOut,
      Measured<M> measured,
      TextMeasurer text,
      List<Effect<M>> out) {
    var found = FocusTree.find(measured, id);
    if (found.isEmpty()) {
      return s;
    }
    var target = found.get();
    var box = target.box();
    return switch (action) {
      case CLICK -> {
        if (HitTest.pressable(box)) {
          HitTest.pressMessage(box, measured.screen(target), measured.root().bounds())
              .ifPresent(m -> out.add(new Send<>(m)));
        }
        yield s;
      }
      case FOCUS -> FocusTree.focusable(box) ? focusOn(s, target, laidOut) : s;
      case SCROLL_INTO_VIEW -> reveal(s, target, laidOut);
      case SHOW_CONTEXT_MENU -> {
        if (box.content() instanceof Node.Box<M> b) {
          var at = measured.screen(target);
          var window = measured.root().bounds();
          for (var h : b.handlers()) {
            if (h instanceof Handler.OnContextMenu<M> menu) {
              out.add(
                  new Send<>(
                      menu.message(
                          menu.whole()
                              ? new Anchor(
                                  at.x(),
                                  at.y(),
                                  window.width(),
                                  window.height(),
                                  at.width(),
                                  at.height())
                              : new Anchor(
                                  at.x() + at.width() / 2,
                                  at.y() + at.height() / 2,
                                  window.width(),
                                  window.height()))));
              break;
            }
          }
        }
        yield s;
      }
      case SET_TEXT_SELECTION ->
          data instanceof Read.Select(var anchor, var head)
              ? selectRead(s, target, anchor, head, laidOut, measured, text, out)
              : s;
      case REPLACE_SELECTED_TEXT -> {
        if (!(data instanceof Read.Replace(var t)) || !textBox(target)) {
          yield s;
        }
        yield edit(
            single(focusedOn(s, target, laidOut)),
            measured,
            text,
            out,
            true,
            e -> e.commit(t, -1, -1));
      }
    };
  }

  private static boolean textBox(FocusTree.Target<?> target) {
    return target.input().isPresent() || target.editor().isPresent();
  }

  /** {@code s} with {@code target} focused, as Tab would focus it, unless it already is. */
  private static <M> State<M> focusedOn(
      State<M> s, FocusTree.Target<M> target, Measured<M> laidOut) {
    boolean already = s.focus().map(Focus::id).filter(target.id()::equals).isPresent();
    return already || !FocusTree.focusable(target.box()) ? s : focusOn(s, target, laidOut);
  }

  /**
   * A reader's selection in a field or an editor: focused, then selected from {@code anchor} to
   * {@code head}.
   */
  private static <M> State<M> selectRead(
      State<M> s,
      FocusTree.Target<M> target,
      int anchor,
      int head,
      Measured<M> laidOut,
      Measured<M> measured,
      TextMeasurer text,
      List<Effect<M>> out) {
    if (!textBox(target)) {
      return s;
    }
    var on = single(focusedOn(s, target, laidOut));
    if (on.focus().map(Focus::id).filter(target.id()::equals).isEmpty()) {
      return s;
    }
    var ed = target.editor();
    var area = on.area();
    if (ed.isPresent() && area.isPresent()) {
      var before = area.get();
      return areaEdited(
          on, before, before.edit().select(anchor, head), false, target, ed.get(), text, out);
    }
    var edit = on.focus().flatMap(Focus::edit);
    if (edit.isEmpty() || target.input().isEmpty()) {
      return on;
    }
    return withEdit(on, edit.get().select(anchor, head), edit.get(), target.input().get(), out);
  }

  // ---- text -------------------------------------------------------------------------------

  private static <M> State<M> edit(
      State<M> s,
      Measured<M> measured,
      TextMeasurer text,
      List<Effect<M>> out,
      boolean typing,
      UnaryOperator<TextEdit> change) {
    return edit(s, measured, text, out, typing, change, (e, _) -> change.apply(e));
  }

  /**
   * As above, with {@code inEditor} for the change in an editor, which knows its indent and syntax.
   */
  private static <M> State<M> edit(
      State<M> s,
      Measured<M> measured,
      TextMeasurer text,
      List<Effect<M>> out,
      boolean typing,
      UnaryOperator<TextEdit> change,
      BiFunction<TextEdit, Node.Editor<M>, TextEdit> inEditor) {
    var area = s.area();
    var editor = s.focus().flatMap(f -> FocusTree.find(measured, f.id()));
    if (area.isPresent() && editor.isPresent() && editor.get().editor().isPresent()) {
      var before = area.get();
      var ed = editor.get().editor().get();
      if (ed.assist().readOnly()) {
        return s; // typed, pasted or composed text goes nowhere
      }
      if (!before.extra().isEmpty()) { // typed, pasted or committed at every selection
        var result = Multi.apply(before.edit(), before.extra(), e -> inEditor.apply(e, ed));
        return areaEdited(
            s, before, result.primary(), result.extra(), typing, editor.get(), ed, text, out);
      }
      var next = inEditor.apply(before.edit(), ed);
      return areaEdited(s, before, next, typing, editor.get(), ed, text, out);
    }
    var focus = s.focus();
    var edit = focus.flatMap(Focus::edit);
    var field =
        focus.flatMap(f -> FocusTree.find(measured, f.id())).flatMap(FocusTree.Target::input);
    if (edit.isEmpty() || field.isEmpty()) {
      return s;
    }
    return withEdit(s, change.apply(edit.get()), edit.get(), field.get(), out);
  }

  /** The focused editor with one selection, its primary. */
  private static <M> State<M> single(State<M> s) {
    var area = s.area();
    return area.isEmpty() || area.get().extra().isEmpty()
        ? s
        : put(s, s.focus().orElseThrow().id(), area.get().single());
  }

  /**
   * {@code t} pasted at every selection; with as many lines as there are selections, a line at each
   * (the selections Copy joined come back where they were).
   */
  private static <M> State<M> paste(
      State<M> s, Measured<M> measured, TextMeasurer text, List<Effect<M>> out, String t) {
    var area = s.area();
    if (area.isPresent() && !area.get().extra().isEmpty() && !readOnly(s, measured)) {
      var parts = t.split("\n", -1);
      int count = Multi.selections(area.get().edit(), area.get().extra()).ranges().size();
      if (parts.length == count) {
        var editor = s.focus().flatMap(f -> FocusTree.find(measured, f.id()));
        if (editor.isPresent() && editor.get().editor().isPresent()) {
          var result =
              Multi.apply(area.get().edit(), area.get().extra(), (i, e) -> e.insert(parts[i]));
          return areaEdited(
              s,
              area.get(),
              result.primary(),
              result.extra(),
              false,
              editor.get(),
              editor.get().editor().get(),
              text,
              out);
        }
      }
    }
    return edit(
        s,
        measured,
        text,
        out,
        false,
        e -> e.insert(t),
        (e, ed) -> ed.assist().options().indentPaste() ? e.pasteIndented(t) : e.insert(t));
  }

  /**
   * Files pasted into a grid (a terminal), as {@code platform}'s shell reads them, one space
   * between them. On macOS and Linux each path has its spaces and the shell's special characters
   * escaped by a backslash, and each control character (a line break, a tab) put in single quotes,
   * where the shell keeps it as it is rather than ending the command or dropping it. On Windows,
   * whose paths use the backslash as their separator, a path with a space or a character cmd or
   * PowerShell acts on is put in double quotes as the C runtime reads a command line (backslashes
   * kept, those before a quote doubled), and any other path is left as it is.
   *
   * <p>Law ({@code ShellWordsLawsTest}): the words, read back by the platform's rules, are the
   * paths.
   */
  public static String shellWords(List<String> files, Platform platform) {
    var out = new StringBuilder();
    for (int f = 0; f < files.size(); f++) {
      var file = files.get(f);
      if (f > 0) {
        out.append(' ');
      }
      if (platform == Platform.WINDOWS) {
        quoteForWindows(file, out);
        continue;
      }
      for (int i = 0; i < file.length(); i++) {
        char c = file.charAt(i);
        if (Character.isISOControl(c)) {
          out.append('\'').append(c).append('\'');
          continue;
        }
        if (" '\"\\$`!&*()[]{}<>|;?~#".indexOf(c) >= 0) {
          out.append('\\');
        }
        out.append(c);
      }
    }
    return out.toString();
  }

  private static void quoteForWindows(String file, StringBuilder out) {
    boolean plain = !file.isEmpty();
    for (int i = 0; i < file.length() && plain; i++) {
      plain = " \t\"&()[]{}^=;!'+,`~$#@%|<>".indexOf(file.charAt(i)) < 0;
    }
    if (plain) {
      out.append(file);
      return;
    }
    out.append('"');
    int slashes = 0;
    for (int i = 0; i < file.length(); i++) {
      char c = file.charAt(i);
      if (c == '\\') {
        slashes++;
        continue;
      }
      out.append("\\".repeat(c == '"' ? slashes * 2 + 1 : slashes));
      slashes = 0;
      out.append(c);
    }
    out.append("\\".repeat(slashes * 2)).append('"');
  }

  /** What the focused editor makes of pasted files, when it takes them. */
  private static <M> Optional<Function<List<Path>, M>> pasteFiles(
      State<M> s, Measured<M> measured) {
    return s.focus()
        .flatMap(f -> FocusTree.find(measured, f.id()))
        .flatMap(FocusTree.Target::editor)
        .flatMap(e ->
            e.assist().onPasteFiles().map(f -> (Function<List<Path>, M>) files -> f.apply(files)));
  }

  /** Whether the focused node is an editor that refuses edits. */
  private static <M> boolean readOnly(State<M> s, Measured<M> measured) {
    return s.focus()
        .flatMap(f -> FocusTree.find(measured, f.id()))
        .flatMap(FocusTree.Target::editor)
        .map(e -> e.assist().readOnly())
        .orElse(false);
  }

  private static <M> State<M> withEdit(
      State<M> s, TextEdit next, TextEdit before, Node.Input<M> field, List<Effect<M>> out) {
    if (!next.text().equals(before.text())) {
      out.add(new Send<>(field.change(next.text().toString())));
    }
    var f = s.focus().orElseThrow();
    return new State<>(
        s.pointer(),
        Optional.of(new Focus(f.id(), f.visible(), Optional.of(next))),
        s.selecting(),
        s.shortcut(),
        s.blurred(),
        s.scroll(),
        s.hover(),
        s.motion(),
        s.areas(),
        s.seen(),
        s.clicks(),
        s.rest(),
        s.reach(),
        s.sweep());
  }

  // ---- editors ----------------------------------------------------------------------------

  /** The edit that turned {@code before} into {@code after}, as one replacement. */
  private static Change changed(Rope before, Rope after) {
    return Change.of(before, Delta.diff(before, after));
  }

  /** The state of editor {@code ed} at {@code id}: kept, or fresh on its text. */
  private static <M> Area areaFor(State<M> s, NodeId id, Node.Editor<M> ed) {
    var area = s.areas().get(id);
    return area != null ? area : Area.of(ed.text(), s.now(), ed.assist().document());
  }

  /** One editing command on the focused editor. */
  private static <M> State<M> applyArea(
      State<M> s,
      EditKeys.Command command,
      Area area,
      Node.Editor<M> ed,
      FocusTree.Target<M> target,
      TextMeasurer text,
      List<Effect<M>> out) {
    var box = target.box().bounds();
    var m = Editors.metrics(ed, Lines.of(area.edit().text()).count(), text);
    switch (command) { // the selections (task 1.6)
      case EditKeys.AddNextMatch() -> {
        var match = Multi.nextMatch(area.edit(), area.extra());
        if (match.isEmpty()) {
          return s;
        }
        var all = Multi.selections(area.edit(), area.extra()).add(match.get());
        return selected(s, area, Multi.split(area.edit().text(), all, true), target, m, text);
      }
      case EditKeys.SelectAllMatches() -> {
        var matches = Multi.allMatches(area.edit());
        if (matches.isEmpty()) {
          return s;
        }
        int primary = 0;
        for (int i = 0; i < matches.size(); i++) {
          if (matches.get(i).start() <= area.edit().caret()
              && area.edit().caret() <= matches.get(i).end()) {
            primary = i;
          }
        }
        return selected(
            s,
            area,
            Multi.split(area.edit().text(), Selections.of(matches, primary), true),
            target,
            m,
            text);
      }
      case EditKeys.Fold(var close, var all) -> {
        var lines = Lines.of(area.edit().text());
        var given = ed.assist().structure().folds();
        int line = lines.lineOf(area.edit().caret());
        List<DisplayMap.Fold> folds;
        if (all) {
          folds = close ? Folds.all(given, lines) : List.of();
        } else if (close) {
          var f = Folds.around(given, lines, line);
          if (f.isEmpty() || area.folds().contains(f.get())) {
            return s;
          }
          folds = new ArrayList<>(area.folds());
          folds.add(f.get());
        } else {
          folds = Folds.open(area.folds(), line);
        }
        return put(s, target.id(), Editors.reveal(foldedTo(area.single(), folds), m, box, text));
      }
      case EditKeys.ExpandSelection() -> {
        var structure = ed.assist().structure();
        var step =
            Climb.expand(
                area.climb(),
                area.edit().text(),
                Multi.selections(area.edit(), area.extra()),
                structure.onAsk().isPresent(),
                s.now());
        if (step.ask().isPresent()) {
          M ask = structure.onAsk().get().apply(step.ask().get());
          out.add(new Send<>(Objects.requireNonNull(ask, "onSelectionRanges returned null")));
        }
        return put(s, target.id(), climbed(area, step, m, box, text));
      }
      case EditKeys.ShrinkSelection() -> {
        var step =
            Climb.shrink(
                area.climb(), area.edit().text(), Multi.selections(area.edit(), area.extra()));
        return put(s, target.id(), climbed(area, step, m, box, text));
      }
      case EditKeys.AddCaret(var down) -> {
        var caret = Multi.caretBeside(area.edit(), area.extra(), down);
        if (caret.isEmpty()) {
          return s;
        }
        var all = Multi.selections(area.edit(), area.extra()).add(caret.get());
        return selected(s, area, Multi.split(area.edit().text(), all, true), target, m, text);
      }
      default -> {}
    }
    if (!area.extra().isEmpty()) {
      var multi = applyMulti(s, command, area, ed, target, m, text, out);
      if (multi.isPresent()) {
        return multi.get();
      }
      area = area.single(); // the commands for one selection act on the primary
    }
    var edit = area.edit();
    var lines = Lines.of(edit.text());
    switch (command) {
      case EditKeys.Undo() -> {
        var undone = area.history().undo(edit);
        if (undone.isEmpty()) {
          return s;
        }
        var next =
            new Area(
                    undone.get().edit(),
                    undone.get().history(),
                    -1,
                    area.scrollX(),
                    area.scrollY(),
                    area.applied(),
                    area.usedAt())
                .folded(
                    revealed(
                        Folds.map(
                            area.folds(),
                            edit.text(),
                            undone.get().change().delta(),
                            undone.get().edit().text()),
                        undone.get().edit(),
                        List.of()))
                .told(area.told());
        out.add(new Send<>(ed.change(undone.get().change())));
        return put(s, target.id(), Editors.reveal(next, m, box, text));
      }
      case EditKeys.Redo() -> {
        var redone = area.history().redo(edit);
        if (redone.isEmpty()) {
          return s;
        }
        var next =
            new Area(
                    redone.get().edit(),
                    redone.get().history(),
                    -1,
                    area.scrollX(),
                    area.scrollY(),
                    area.applied(),
                    area.usedAt())
                .folded(
                    revealed(
                        Folds.map(
                            area.folds(),
                            edit.text(),
                            redone.get().change().delta(),
                            redone.get().edit().text()),
                        redone.get().edit(),
                        List.of()))
                .told(area.told());
        out.add(new Send<>(ed.change(redone.get().change())));
        return put(s, target.id(), Editors.reveal(next, m, box, text));
      }
      case EditKeys.MoveLines(var n, var pages, var extend) -> {
        var map = Editors.map(area, m, box);
        int k = pages ? n * Editors.page(m, box) : n;
        int goal =
            area.goal() >= 0
                ? area.goal()
                : map.identity() ? lines.column(edit.caret()) : map.column(edit.caret());
        var moved =
            map.identity()
                ? edit.moveVertically(k, goal, extend) // rows: wrapped or folded
                : edit.placeCaret(Editors.moveRows(map, edit.caret(), k, goal), extend);
        var next = area.with(moved);
        next =
            new Area(
                    next.edit(),
                    next.history(),
                    goal,
                    next.scrollX(),
                    next.scrollY(),
                    next.applied(),
                    next.usedAt())
                .folded(next.folds())
                .told(next.told());
        return put(s, target.id(), Editors.reveal(next, m, box, text));
      }
      case EditKeys.Copy() -> {
        if (edit.hasSelection()) {
          out.add(new Copy<>(edit.selected()));
        }
        return s;
      }
      case EditKeys.Paste() -> {
        out.add(new RequestPaste<>(ed.assist().onPasteFiles().isPresent()));
        return s;
      }
      default -> {}
    }
    var next =
        switch (command) {
          case EditKeys.Move(var direction, var unit, var extend) ->
              edit.move(direction, unit, extend);
          case EditKeys.Delete(var direction, var unit) ->
              direction == TextEdit.Direction.BACKWARD && unit == TextEdit.Unit.CHARACTER
                  ? edit.backspace(ed.indent(), ed.syntax())
                  : edit.delete(direction, unit);
          case EditKeys.SelectAll() -> edit.selectAll();
          case EditKeys.Cut() -> {
            if (!edit.hasSelection()) {
              yield edit;
            }
            out.add(new Copy<>(edit.selected()));
            yield edit.insert("");
          }
          case EditKeys.Newline() ->
              ed.lists()
                  ? edit.newlineInList()
                  : edit.newline(ed.indent(), ed.syntax(), ed.assist().options());
          case EditKeys.Indent() -> edit.indent(ed.indent());
          case EditKeys.Outdent() -> edit.outdent(ed.indent());
          case EditKeys.IndentLines() -> edit.indentLines(ed.indent());
          case EditKeys.SelectLine() -> edit.selectLines();
          case EditKeys.NewlineBelow() -> edit.newlineBelow(ed.indent());
          case EditKeys.NewlineAbove() -> edit.newlineAbove();
          case EditKeys.MoveLine(var down) -> edit.moveLines(down);
          case EditKeys.DuplicateLines(var down) -> edit.duplicateLines(down);
          case EditKeys.DeleteLines() -> edit.deleteLines();
          case EditKeys.JoinLines() -> edit.joinLines();
          case EditKeys.GoToBracket() -> edit.goToBracket(ed.syntax());
          case EditKeys.ToggleComment() -> edit.toggleComment(ed.syntax().comment());
          default -> edit;
        };
    boolean typing =
        command instanceof EditKeys.Delete(var _, var unit) && unit == TextEdit.Unit.CHARACTER;
    return areaEdited(s, area, next, typing, target, ed, text, out);
  }

  /**
   * What a press at {@code at} on an editor's inline parts sends: the message for the gutter bar or
   * the block's button it lands on, or nothing for a block's row elsewhere. Empty when it lands on
   * none of them, so it is a press on the text or the gutter as usual.
   */
  private static <M> Optional<Optional<M>> inlinePress(
      State<M> s, FocusTree.Target<M> target, Node.Editor<M> ed, Point at, TextMeasurer text) {
    var inline = ed.assist().inline();
    if (inline.blocks().isEmpty()
        && inline.onGutterMark().isEmpty()
        && inline.buttons().isEmpty()) {
      return Optional.empty();
    }
    var area = areaFor(s, target.id(), ed);
    var m = Editors.metrics(ed, Lines.of(area.edit().shown()).count(), text);
    var box = target.box().bounds();
    var button = Editors.buttonAt(ed, area, m, box, at);
    if (button.isPresent()) {
      return Optional.of(Optional.of(button.get().onPress()));
    }
    var mark = Editors.markAt(ed, area, m, box, at);
    if (mark.isPresent()) {
      M msg = inline.onGutterMark().get().apply(mark.get());
      return Optional.of(Optional.of(Objects.requireNonNull(msg, "onGutterMark returned null")));
    }
    var action = Editors.actionAt(ed, area, m, box, at, text);
    if (action.isPresent()) {
      return Optional.of(action);
    }
    return at.x() >= box.x() + m.gutter() && Editors.onBlock(ed, area, m, box, at)
        ? Optional.of(Optional.empty())
        : Optional.empty();
  }

  /**
   * The editor after a press at {@code at} on a fold marker in its gutter (task 1.9): the fold that
   * line heads closed, or opened if it was closed; a press on the {@code ⋯} after a closed fold's
   * header opens it. Empty when the press is not on a marker that does something.
   */
  private static <M> Optional<Area> foldClick(
      State<M> s, FocusTree.Target<M> target, Node.Editor<M> ed, Point at, TextMeasurer text) {
    if (!ed.assist().folding() || !ed.lineNumbers()) {
      return Optional.empty();
    }
    var area = areaFor(s, target.id(), ed);
    var lines = Lines.of(area.edit().shown());
    var m = Editors.metrics(ed, lines.count(), text);
    var box = target.box().bounds();
    var map = Editors.map(area, m, box);
    int row = map.rowOnScreen(Editors.screenRow(area, m, box, at));
    if (row < 0) {
      return Optional.empty();
    }
    var r = map.row(row);
    var closed = area.folds().stream().filter(f -> f.header() == r.line()).findFirst();
    boolean onMarker =
        r.first(lines)
            && Editors.foldMarker(map, m, box, area, row).filter(c -> c.contains(at)).isPresent();
    boolean onEllipsis =
        closed.isPresent()
            && r.end() == lines.end(r.line())
            && Editors.ellipsis(box, m, area, map, row, text).contains(at);
    if (!onMarker && !onEllipsis) {
      return Optional.empty();
    }
    if (closed.isPresent()) {
      var folds = new ArrayList<>(area.folds());
      folds.remove(closed.get());
      return Optional.of(area.folded(folds));
    }
    return Folds.at(ed.assist().structure().folds(), lines, r.line())
        .map(f -> {
          var folds = new ArrayList<>(area.folds());
          folds.add(f);
          return foldedTo(area.single(), folds);
        });
  }

  /**
   * {@code area} with {@code folds} closed; a caret a fold now hides goes to the end of the
   * outermost such fold's header line, where the marker is.
   */
  static Area foldedTo(Area area, List<DisplayMap.Fold> folds) {
    var rope = area.edit().text();
    int line = rope.lineOf(area.edit().caret());
    var outer =
        folds.stream()
            .filter(f -> line > f.header() && line <= f.last())
            .min(Comparator.comparingInt(DisplayMap.Fold::header));
    var edit =
        outer.map(f -> area.edit().placeCaret(rope.lineEnd(f.header()), false)).orElse(area.edit());
    return area.with(edit).folded(folds);
  }

  /**
   * {@code folds} without those that hide a caret of {@code edit} or of {@code extra}: a caret
   * opens its fold.
   */
  static List<DisplayMap.Fold> revealed(
      List<DisplayMap.Fold> folds, TextEdit edit, List<Selections.Range> extra) {
    if (folds.isEmpty()) {
      return folds;
    }
    var rope = edit.text();
    var out = Folds.reveal(folds, rope.lineOf(edit.caret()));
    for (var r : extra) {
      out = Folds.reveal(out, rope.lineOf(Math.min(r.head(), rope.length())));
    }
    return out;
  }

  /**
   * {@code area} after Expand or Shrink Selection's {@code step}: its new selections shown, the
   * folds that hide them opened.
   */
  private static Area climbed(
      Area area, Climb.Step step, Editors.Metrics m, Rect box, TextMeasurer text) {
    var next = area.climbing(step.state());
    if (step.select().isEmpty()) {
      return next;
    }
    var split = Multi.split(area.edit().text(), step.select().get(), true);
    next = next.selections(split.primary(), split.extra());
    next = next.folded(revealed(next.folds(), split.primary(), split.extra()));
    return Editors.reveal(next, m, box, text);
  }

  /** The focused editor's selections became {@code result}, its text unchanged. */
  private static <M> State<M> selected(
      State<M> s,
      Area area,
      Multi.Result result,
      FocusTree.Target<M> target,
      Editors.Metrics m,
      TextMeasurer text) {
    var next = area.selections(result.primary(), result.extra());
    return put(s, target.id(), Editors.reveal(next, m, target.box().bounds(), text));
  }

  /**
   * {@code command} at every selection of an editor that has several, if it is one that acts at
   * each: moves, deletions, line breaks, indents, Copy, Cut and Paste. Empty for the rest, which
   * act on the primary alone.
   */
  private static <M> Optional<State<M>> applyMulti(
      State<M> s,
      EditKeys.Command command,
      Area area,
      Node.Editor<M> ed,
      FocusTree.Target<M> target,
      Editors.Metrics m,
      TextMeasurer text,
      List<Effect<M>> out) {
    var edit = area.edit();
    var box = target.box().bounds();
    UnaryOperator<TextEdit> op =
        switch (command) {
          case EditKeys.Move(var direction, var unit, var extend) ->
              e -> e.move(direction, unit, extend);
          case EditKeys.MoveLines(var n, var pages, var extend) -> {
            var map = Editors.map(area, m, box);
            int k = pages ? n * Editors.page(m, box) : n;
            yield map.identity()
                ? e -> e.moveVertically(k, Lines.of(e.text()).column(e.caret()), extend)
                : e ->
                    e.placeCaret(
                        Editors.moveRows(map, e.caret(), k, map.column(e.caret())), extend);
          }
          case EditKeys.Delete(var direction, var unit) ->
              direction == TextEdit.Direction.BACKWARD && unit == TextEdit.Unit.CHARACTER
                  ? e -> e.backspace(ed.indent(), ed.syntax())
                  : e -> e.delete(direction, unit);
          case EditKeys.Newline() ->
              ed.lists()
                  ? TextEdit::newlineInList
                  : e -> e.newline(ed.indent(), ed.syntax(), ed.assist().options());
          case EditKeys.Indent() -> e -> e.indent(ed.indent());
          case EditKeys.Outdent() -> e -> e.outdent(ed.indent());
          case EditKeys.Cut() -> e -> e.hasSelection() ? e.insert("") : e;
          default -> null;
        };
    switch (command) {
      case EditKeys.Copy() -> {
        out.add(new Copy<>(String.join("\n", Multi.selected(edit, area.extra()))));
        return Optional.of(s);
      }
      case EditKeys.Paste() -> {
        out.add(new RequestPaste<>(ed.assist().onPasteFiles().isPresent()));
        return Optional.of(s);
      }
      case EditKeys.Cut() ->
          out.add(new Copy<>(String.join("\n", Multi.selected(edit, area.extra()))));
      default -> {}
    }
    if (op == null) {
      return Optional.empty();
    }
    var result = Multi.apply(edit, area.extra(), op);
    if (result.primary().text().equals(edit.text())) {
      return Optional.of(selected(s, area, result, target, m, text));
    }
    boolean typing =
        command instanceof EditKeys.Delete(var _, var unit) && unit == TextEdit.Unit.CHARACTER;
    return Optional.of(
        areaEdited(s, area, result.primary(), result.extra(), typing, target, ed, text, out));
  }

  /**
   * The focused editor's edit became {@code next}: record undo (typing within a second is one
   * step), tell the program about new text, and keep the caret in view.
   */
  private static <M> State<M> areaEdited(
      State<M> s,
      Area before,
      TextEdit next,
      boolean typing,
      FocusTree.Target<M> target,
      Node.Editor<M> ed,
      TextMeasurer text,
      List<Effect<M>> out) {
    return areaEdited(s, before, next, List.of(), typing, target, ed, text, out);
  }

  /** As above, with {@code extra} the selections beside the primary after the edit. */
  private static <M> State<M> areaEdited(
      State<M> s,
      Area before,
      TextEdit next,
      List<Selections.Range> extra,
      boolean typing,
      FocusTree.Target<M> target,
      Node.Editor<M> ed,
      TextMeasurer text,
      List<Effect<M>> out) {
    if (ed.assist().readOnly() && !next.text().equals(before.edit().text())) {
      return s; // the last line of defence: no command, in whatever way it was reached, changes the
      // text
    }
    var history = before.history();
    var folds = before.folds();
    if (!next.text().equals(before.edit().text())) {
      var change = changed(before.edit().text(), next.text());
      out.add(new Send<>(ed.change(change)));
      history = history.record(before.edit(), change.delta(), next, typing, s.now());
      folds = Folds.map(folds, before.edit().text(), change.delta(), next.text());
    }
    var area =
        new Area(
            next,
            history,
            -1,
            before.scrollX(),
            before.scrollY(),
            before.applied(),
            before.usedAt(),
            Optional.empty(),
            extra,
            Optional.empty(),
            revealed(folds, next, extra),
            before.told());
    var m = Editors.metrics(ed, Lines.of(next.shown()).count(), text);
    return put(s, target.id(), Editors.reveal(area, m, target.box().bounds(), text));
  }

  private static <M> State<M> put(State<M> s, NodeId id, Area area) {
    var areas = new HashMap<>(s.areas());
    areas.put(id, area);
    return s.withAreas(areas);
  }

  /**
   * Tells the program where an editor's caret is whenever it moved: the focused one as the user
   * types, and any other when the program moved it (find selecting a match while the find field has
   * focus). The focused editor's place in the window is told again when the layout moved it.
   */
  private static <M> State<M> caret(
      State<M> before, State<M> after, Measured<M> placed, TextMeasurer text, List<Effect<M>> out) {
    var focusedBefore = before.focus().map(Focus::id);
    var told = new HashMap<NodeId, Area>();
    for (var t : FocusTree.focusables(placed)) {
      if (t.editor().isEmpty()
          || t.editor().get().onCaret().isEmpty()
              && t.editor().get().assist().onCaretAt().isEmpty()) {
        continue;
      }
      var now = after.areas().get(t.id());
      if (now == null) {
        continue;
      }
      var then = before.areas().get(t.id());
      boolean focused = after.focus().map(Focus::id).equals(Optional.of(t.id()));
      boolean gotFocus = focused && !focusedBefore.equals(Optional.of(t.id()));
      // an editor that appears tells its caret only when it has the focus: one beside it says
      // nothing yet
      boolean moved =
          then == null
              ? focused
              : !then.edit().text().equals(now.edit().text())
                  || then.edit().caret() != now.edit().caret()
                  || then.edit().anchor() != now.edit().anchor();
      var ed = t.editor().get();
      boolean shifted = focused && now.told().isPresent() && ed.assist().onCaretAt().isPresent();
      if (!(moved || gotFocus || shifted)) {
        continue;
      }
      Optional<Anchor> at =
          ed.assist()
              .onCaretAt()
              .map(f -> {
                var r = onScreen(placed, t, Editors.caretRect(t.box(), ed, now, text));
                var window = placed.root().bounds();
                return new Anchor(r.x(), r.y(), window.width(), window.height(), 0, r.height());
              });
      if (!(moved || gotFocus) && at.equals(now.told())) {
        continue;
      }
      if (moved || gotFocus) {
        ed.onCaret()
            .ifPresent(f ->
                out.add(
                    new Send<>(
                        Objects.requireNonNull(
                            f.apply(Editors.position(now.edit())), "onCaret returned null"))));
      }
      ed.assist()
          .onCaretAt()
          .ifPresent(f ->
              out.add(
                  new Send<>(
                      Objects.requireNonNull(f.apply(at.get()), "onCaretAt returned null"))));
      if (!at.equals(now.told())) {
        told.put(t.id(), now.told(at));
      }
    }
    if (told.isEmpty()) {
      return after;
    }
    var areas = new HashMap<>(after.areas());
    areas.putAll(told);
    return after.withAreas(areas);
  }

  // ---- frames -----------------------------------------------------------------------------

  /**
   * Whether {@code t} is only a line break sent to the focused editor: the text a host sends for
   * the Enter press its key event already meant (a submit in a chat box, a newline elsewhere),
   * which must not be typed as well — typed after the submit it would put the sent text back in the
   * box. A longer text holding a break is a composition or a commit, kept as it is.
   */
  private static <M> boolean enterEcho(State<M> s, Measured<M> measured, String t) {
    if (!t.equals("\r") && !t.equals("\n") && !t.equals("\r\n")) {
      return false;
    }
    return s.focus()
        .flatMap(f -> FocusTree.find(measured, f.id()))
        .flatMap(FocusTree.Target::editor)
        .isPresent();
  }

  /**
   * Whether a refresh would leave {@code area} as it is but for its time of use: the editor shows
   * the same text, asks for no selection not yet applied, and the area is not scrolled, so it stays
   * in range whatever its size.
   */
  private static <M> boolean settled(Area area, Node.Editor<M> ed) {
    return area.scrollX() == 0
        && area.scrollY() == 0
        && ed.select().map(r -> area.applied().equals(Optional.of(r.token()))).orElse(true)
        && !(area.climb() instanceof Climb.Asking && ed.assist().structure().answer().isPresent())
        && area.edit().text().equals(ed.text());
  }

  private static <M> State<M> refresh(
      State<M> s, Measured<M> laidOut, Measured<M> measured, TextMeasurer text) {
    var focus =
        s.focus()
            .flatMap(f ->
                FocusTree.find(measured, f.id())
                    .filter(t -> FocusTree.focusable(t.box()))
                    .map(t ->
                        new Focus(
                            f.id(),
                            f.visible(),
                            t.input()
                                .map(in ->
                                    f.edit()
                                        .map(e -> e.adopt(in.value()))
                                        .orElseGet(() -> TextEdit.of(in.value()))))));
    // autofocus: a field or editor that just appeared takes focus (a find bar opening); with
    // nothing
    // focused, the first one there does (the editor again, once the find bar closes)
    var autofocus =
        FocusTree.focusables(measured).stream()
            .filter(t ->
                t.input().map(Node.Input::autofocus).orElse(false)
                    || t.editor().map(Node.Editor::autofocus).orElse(false)
                    || t.grid().map(g -> g.on().autofocus()).orElse(false))
            .toList();
    var seenBefore = s.seen();
    var appeared = autofocus.stream().filter(t -> !seenBefore.contains(t.id())).findFirst();
    var seen =
        autofocus.stream().map(FocusTree.Target::id).collect(Collectors.toCollection(HashSet::new));
    var revealing = FocusTree.revealing(measured);
    revealing.forEach(t -> seen.add(t.id()));
    if (appeared.isPresent() && !(s.seen().isEmpty() && focus.isPresent())) {
      var t = appeared.get(); // a grid shows its own cursor, no ring
      focus =
          Optional.of(
              new Focus(
                  t.id(),
                  t.grid().isEmpty(),
                  t.input().map(in -> TextEdit.selectingAll(in.value()))));
    } else if (focus.isEmpty() && !s.blurred() && !autofocus.isEmpty()) {
      var t = autofocus.getFirst();
      focus =
          Optional.of(
              new Focus(t.id(), t.grid().isEmpty(), t.input().map(in -> TextEdit.of(in.value()))));
    }
    // editors: adopt the program's text, apply its selection requests, keep scrolling in range
    var areas = new HashMap<>(s.areas());
    for (var t : FocusTree.focusables(measured)) {
      if (t.editor().isEmpty()) {
        continue;
      }
      var ed = t.editor().get();
      var known = s.areas().get(t.id());
      var document = ed.assist().document();
      boolean other = known != null && !known.history().document().equals(document);
      if (known != null && !other && settled(known, ed)) {
        areas.put(t.id(), known.usedAt() == s.now() ? known : known.used(s.now()));
        continue;
      }
      var area = other ? Area.opened(ed.text(), s.now(), document) : areaFor(s, t.id(), ed);
      var grab = area.grab();
      var adopted = area.edit().adopt(ed.text());
      if (s.areas().containsKey(t.id()) && !other && !adopted.text().equals(area.edit().text())) {
        // the program changed the text (replace all, a reload): one more step to undo
        var history =
            area.history()
                .record(
                    area.edit(),
                    Delta.diff(area.edit().text(), adopted.text()),
                    adopted,
                    false,
                    s.now());
        area =
            new Area(
                    adopted,
                    history,
                    -1,
                    area.scrollX(),
                    area.scrollY(),
                    area.applied(),
                    area.usedAt())
                .folded(
                    Folds.map(
                        area.folds(),
                        area.edit().text(),
                        Delta.diff(area.edit().text(), adopted.text()),
                        adopted.text()))
                .told(area.told());
      } else {
        area = area.with(adopted);
      }
      area =
          new Area(
              area.edit(),
              area.history(),
              s.areas().containsKey(t.id()) && !other ? s.areas().get(t.id()).goal() : -1,
              area.scrollX(),
              area.scrollY(),
              area.applied(),
              s.now(),
              Optional.empty(),
              area.extra(),
              area.box(),
              area.folds(),
              area.told(),
              area.climb());
      var lines = Lines.of(area.edit().shown());
      var m = Editors.metrics(ed, lines.count(), text);
      var box = t.box().bounds();
      if (other) {
        area = Editors.reveal(area, m, box, text);
      }
      var request = ed.select();
      if (request.isPresent() && !area.applied().equals(Optional.of(request.get().token()))) {
        var r = request.get().range();
        int length = area.edit().text().length();
        int from = Math.min(r.start(), length);
        int to = Math.min(r.end(), length);
        var selected =
            request.get().backwards() ? area.edit().select(to, from) : area.edit().select(from, to);
        var opened = area.single().with(selected); // a find opens the fold it lands in
        if (request.get().view().isPresent()) {
          area =
              restored(
                  opened,
                  selected,
                  request.get().view().get(),
                  ed.assist().structure().folds(),
                  m,
                  box,
                  text);
        } else {
          area =
              Editors.centre(
                  opened.folded(revealed(opened.folds(), selected, List.of())), m, box, text);
        }
        area =
            new Area(
                    area.edit(),
                    area.history(),
                    -1,
                    area.scrollX(),
                    area.scrollY(),
                    Optional.of(request.get().token()),
                    area.usedAt())
                .folded(area.folds())
                .told(area.told());
      }
      var answer = ed.assist().structure().answer();
      if (answer.isPresent() && area.climb() instanceof Climb.Asking) {
        var step =
            Climb.answered(
                area.climb(),
                area.edit().text(),
                Multi.selections(area.edit(), area.extra()),
                answer.get());
        area = climbed(area, step, m, box, text);
      }
      areas.put(t.id(), Editors.clamp(area.grabbing(grab), m, box));
    }
    forgetUnseen(areas, s.now());
    s = s.withAreas(areas);
    var out =
        new State<>(
            s.pointer(),
            focus,
            s.selecting() && focus.isPresent(),
            s.shortcut(),
            s.blurred(),
            s.scroll(),
            s.hover(),
            s.motion(),
            s.areas(),
            seen,
            s.clicks(),
            s.rest(),
            s.reach(),
            TextSelections.kept(s.sweep(), measured));
    return out;
  }

  /**
   * {@code next} with the first box that asks to be revealed and was not in {@code before}'s frame
   * scrolled into view: a list's chosen row, moved by the keyboard. Done once the scroll targets
   * followed the new frame, so a box that follows its end does not undo it.
   */
  private static <M> State<M> revealed(State<M> before, State<M> next, Measured<M> laidOut) {
    var seen = before.seen();
    for (var t : FocusTree.revealing(placed(next, laidOut))) {
      if (!seen.contains(t.id())) {
        return reveal(next, t, laidOut);
      }
    }
    return next;
  }

  /**
   * {@code area} put back as {@code view} left it: those of its folds that still head one closed
   * (the selection {@code selected} opens any it lies in), and its top line at the top, as far as
   * the text goes.
   */
  private static Area restored(
      Area area,
      TextEdit selected,
      Viewport view,
      FoldRanges given,
      Editors.Metrics m,
      Rect box,
      TextMeasurer text) {
    var lines = Lines.of(selected.shown());
    var folds = new ArrayList<DisplayMap.Fold>();
    for (int header : view.folds()) {
      if (header < lines.count()) {
        Folds.at(given, lines, header).ifPresent(folds::add);
      }
    }
    var closed = area.folded(revealed(folds, selected, List.of()));
    var map = Editors.map(closed, m, box);
    int top = Math.min(view.top(), lines.count() - 1);
    return Editors.clamp(
        closed.scrolled(closed.scrollX(), Editors.top(map, map.firstRow(top), m)), m, box);
  }

  /**
   * Tells the program each editor's {@link lotus.api.Viewport} when it changed, as {@link #caret}
   * does the caret: the line at the top and the closed folds. An editor seen for the first time
   * says nothing.
   */
  private static <M> void viewed(
      State<M> before, State<M> after, Measured<M> placed, TextMeasurer text, List<Effect<M>> out) {
    for (var t : FocusTree.focusables(placed)) {
      if (t.editor().isEmpty() || t.editor().get().assist().onView().isEmpty()) {
        continue;
      }
      var then = before.areas().get(t.id());
      var now = after.areas().get(t.id());
      if (then == null
          || now == null
          || then.scrollY() == now.scrollY()
              && then.folds().equals(now.folds())
              && then.edit().text() == now.edit().text()) {
        continue;
      }
      var ed = t.editor().get();
      var box = t.box().bounds();
      var was = viewport(then, ed, box, text);
      var is = viewport(now, ed, box, text);
      if (!was.equals(is)) {
        out.add(
            new Send<>(
                Objects.requireNonNull(
                    ed.assist().onView().get().apply(is), "onView returned null")));
      }
    }
  }

  private static Viewport viewport(Area area, Node.Editor<?> ed, Rect box, TextMeasurer text) {
    var m = Editors.metrics(ed, Lines.of(area.edit().shown()).count(), text);
    var map = Editors.map(area, m, box);
    int row = map.atOrBelow((int) Math.floor(area.scrollY() / m.lineHeight()));
    return new Viewport(
        map.row(row).line(),
        m.folding() ? area.folds().stream().map(DisplayMap.Fold::header).toList() : List.of());
  }

  // ---- scrolling ----------------------------------------------------------------------------

  /** How far one ↑ or ↓ scrolls. */
  public static final float LINE = 40;

  /**
   * The frame on screen: {@code laidOut} with every scrolling box's offset ({@link
   * Scrolling#place}). Paint this, and hit-test this; where a box stands on screen is {@link
   * Measured#screen}.
   */
  public static <M> Measured<M> placed(State<M> state, Measured<M> laidOut) {
    var boxes = Scrolling.boxes(laidOut);
    if (boxes.isEmpty()) {
      return laidOut;
    }
    var offsets = new HashMap<NodeId, Float>();
    boxes.forEach((id, box) -> {
      offsets.put(id, offset(state, id, box) - Scrolling.slack(box, false));
      if (Scrolling.sideways(box)) {
        offsets.put(Scrolling.across(id), offsetX(state, id, box) - Scrolling.slack(box, true));
      }
    });
    return Scrolling.place(laidOut, offsets);
  }

  /**
   * How far each scrolling box of {@code state} stands on screen now, for laying out windowed
   * columns ({@link Loop#window}): a scroll that moves on its own moves the window with each step
   * of the clock. Pure.
   */
  public static Windows windows(State<?> state) {
    var scroll = state.scroll();
    if (scroll.isEmpty()) {
      return Windows.NONE;
    }
    double now = state.now();
    var offsets = new HashMap<NodeId, Float>(scroll.size() * 2);
    scroll.forEach((id, at) -> {
      var track = at.track();
      offsets.put(id, (float) (track.settled(now, 0.1) ? track.to() : track.value(now)));
    });
    return new Windows(offsets);
  }

  /**
   * How far sideways scrolling box {@code box} (laid out unscrolled) stands on screen for {@code
   * state}.
   */
  static float offsetX(State<?> state, NodeId id, LayoutBox<?> box) {
    var at = state.scroll().get(Scrolling.across(id));
    return at == null
        ? Scrolling.slack(box, true)
        : (float) Math.clamp(at.track().to(), 0, Scrolling.maxOffsetX(box));
  }

  /** How smooth scrolling moves: quick, no bounce. */
  public static final Spring SCROLL = new Spring(0.35, 0);

  /** How an editor or a scrolling box glides to where a mouse wheel's notches take it. */
  public static final Spring GLIDE = new Spring(0.15, 0);

  /**
   * {@code s} with every editor's glide moved on to {@code s}'s time: the editor's offset follows
   * its glide's track, and a glide ends when it settles or when something else moved the editor
   * since {@code before} (a key that revealed the caret, a scrollbar drag, a click).
   */
  private static <M> State<M> glided(State<M> s, State<M> before) {
    HashMap<NodeId, Scroll> scroll = null;
    HashMap<NodeId, Area> areas = null;
    double now = s.now();
    for (var e : s.scroll().entrySet()) {
      var held = Scrolling.minied(e.getKey());
      if (held != null) {
        var track = e.getValue().track();
        if (!s.areas().containsKey(held) || track.to() == 0 && track.settled(now, 0.1)) {
          if (scroll == null) {
            scroll = new HashMap<>(s.scroll());
            areas = new HashMap<>(s.areas());
          }
          scroll.remove(e.getKey());
        }
        continue;
      }
      var id = Scrolling.glided(e.getKey());
      if (id == null) {
        continue;
      }
      if (scroll == null) {
        scroll = new HashMap<>(s.scroll());
        areas = new HashMap<>(s.areas());
      }
      var track = e.getValue().track();
      var area = areas.get(id);
      if (area == null || Math.abs(area.scrollY() - (float) track.value(before.now())) > 0.5f) {
        scroll.remove(e.getKey());
        continue;
      }
      boolean settled = track.settled(now, 0.1);
      areas.put(
          id, area.scrolled(area.scrollX(), (float) (settled ? track.to() : track.value(now))));
      if (settled) {
        scroll.remove(e.getKey());
      }
    }
    return scroll == null ? s : s.withAreas(areas).withScroll(scroll);
  }

  /** Where scrolling box {@code box} (laid out unscrolled) stands on screen for {@code state}. */
  static float offset(State<?> state, NodeId id, LayoutBox<?> box) {
    float max = Scrolling.maxOffset(box);
    var at = state.scroll().get(id);
    if (at == null) {
      return Scrolling.anchor(box).orElse(ScrollAnchor.START) == ScrollAnchor.END
          ? max
          : Scrolling.slack(box, false);
    }
    var track = at.track();
    double now = state.now();
    // a settled track shows exactly its target, so offsets come to rest on whole values
    return (float) Math.clamp(track.settled(now, 0.1) ? track.to() : track.value(now), 0, max);
  }

  /** Where scrolling box {@code box} is going: the offset it will rest at. */
  static float target(State<?> state, NodeId id, LayoutBox<?> box) {
    float max = Scrolling.maxOffset(box);
    var at = state.scroll().get(id);
    if (at == null) {
      return Scrolling.anchor(box).orElse(ScrollAnchor.START) == ScrollAnchor.END
          ? max
          : Scrolling.slack(box, false);
    }
    return (float) Math.clamp(at.track().to(), 0, max);
  }

  /**
   * Scrolls {@code box} to {@code to}: along {@code motion}'s spring, or at once when it is empty
   * (a trackpad, a pan, a scrollbar drag).
   */
  private static <M> State<M> scrollTo(
      State<M> s, NodeId id, LayoutBox<M> box, float to, Optional<Spring> motion) {
    float max = Scrolling.maxOffset(box);
    float clamped = Math.clamp(to, 0, max);
    double now = s.now();
    var old = s.scroll().get(id);
    Track track;
    if (motion.isEmpty() || s.motion().reduce()) {
      track = Track.at(clamped);
    } else {
      var from = old != null ? old.track() : Track.at(offset(s, id, box));
      track = from.with(now, motion.get()).retarget(now, clamped);
    }
    var scroll = new HashMap<>(s.scroll());
    // at the end within half a pixel, or within half the range when it is that small (so the start
    // is not
    // the end too)
    scroll.put(
        id,
        new Scroll(
            track,
            clamped >= max - Math.min(0.5f, max / 2),
            now,
            old == null ? Optional.empty() : old.anchor()));
    return s.withScroll(scroll);
  }

  /**
   * The wheel moved the text under an editor's open hover: the hover ends, and stays off until the
   * pointer moves.
   */
  private static <M> State<M> endHoverOnScroll(
      State<M> s, Point at, Measured<M> measured, List<Effect<M>> out) {
    var shown =
        s.rest()
            .shown()
            .flatMap(id -> FocusTree.find(measured, id))
            .filter(t -> t.editor().isPresent());
    if (shown.isEmpty()
        || FocusTree.at(measured, at).filter(t -> t.id().equals(shown.get().id())).isEmpty()) {
      return s;
    }
    var w = measured.root().bounds();
    out.add(
        new Send<>(
            Objects.requireNonNull(
                shown
                    .get()
                    .editor()
                    .get()
                    .assist()
                    .onHover()
                    .orElseThrow()
                    .apply(Node.Editor.Assist.HOVER_ENDED, new Anchor(0, 0, w.width(), w.height())),
                "onHover returned null")));
    return new State<>(
        s.pointer(),
        s.focus(),
        s.selecting(),
        s.shortcut(),
        s.blurred(),
        s.scroll(),
        s.hover(),
        s.motion(),
        s.areas(),
        s.seen(),
        s.clicks(),
        new Rest(s.rest().at(), s.rest().since(), true, Optional.empty()),
        s.reach(),
        s.sweep());
  }

  /**
   * The message of a wheel turned over an editor that zooms ({@link Node.Editor#onZoom}) with the
   * platform's command key held alone: 1 turned up, -1 down.
   */
  private static <M> Optional<M> zoom(
      State<M> s, Point at, float dy, Measured<M> measured, Platform platform) {
    if (dy == 0 || !s.reach().command(platform)) {
      return Optional.empty();
    }
    var editor =
        FocusTree.at(measured, at)
            .flatMap(FocusTree.Target::editor)
            .flatMap(ed -> ed.assist().onZoom());
    if (editor.isPresent()) {
      return editor.map(
          f -> Objects.requireNonNull(f.apply(dy < 0 ? 1 : -1), "onZoom returned null"));
    }
    return Pointer.zoomAt(measured, at, (float) Math.exp(-dy * WHEEL_ZOOM));
  }

  private static <M> State<M> wheel(
      State<M> s,
      Point at,
      float dx,
      float dy,
      boolean stepped,
      Measured<M> laidOut,
      Measured<M> measured,
      TextMeasurer text) {
    if (dy == 0 && dx == 0) {
      return s;
    }
    boolean glides = stepped && dy != 0 && !s.motion().reduce();
    var over = FocusTree.at(measured, at);
    if (over.isPresent() && over.get().editor().isPresent()) {
      var id = over.get().id();
      var ed = over.get().editor().get();
      var area = areaFor(s, id, ed);
      var m = Editors.metrics(ed, Lines.of(area.edit().shown()).count(), text);
      var o = ed.assist().options();
      float speed = s.reach().held().contains(Modifier.ALT) ? o.fastScrollSpeed() : o.scrollSpeed();
      var glide = s.scroll().get(Scrolling.glide(id));
      float fromY = glides && glide != null ? (float) glide.track().to() : area.scrollY();
      var moved =
          Editors.clamp(
              area.scrolled(area.scrollX() + dx * speed, fromY + dy * speed),
              m,
              over.get().box().bounds());
      if (moved.scrollX() != area.scrollX() || moved.scrollY() != fromY) {
        var areas = new HashMap<>(s.areas());
        if (glides) {
          double now = s.now();
          var track =
              (glide != null ? glide.track() : Track.at(area.scrollY()))
                  .with(now, GLIDE)
                  .retarget(now, moved.scrollY());
          var scroll = new HashMap<>(s.scroll());
          scroll.put(Scrolling.glide(id), new Scroll(track, false, now));
          areas.put(id, area.scrolled(moved.scrollX(), area.scrollY()));
          return s.withAreas(areas).withScroll(scroll);
        }
        areas.put(id, moved);
        if (glide == null) {
          return s.withAreas(areas);
        }
        var scroll = new HashMap<>(s.scroll());
        scroll.remove(Scrolling.glide(id));
        return s.withAreas(areas).withScroll(scroll);
      }
    }
    var boxes = Scrolling.boxes(laidOut);
    var hit = FocusTree.at(measured, at);
    if (hit.isEmpty()) {
      return s;
    }
    var steps = hit.get().id().steps();
    var state = dx == 0 ? s : wheelX(s, steps, dx, boxes);
    if (dy == 0) {
      return state;
    }
    for (int depth = steps.size(); depth >= 0; depth--) {
      var id = new NodeId(steps.subList(0, depth));
      var box = boxes.get(id);
      if (box == null) {
        continue;
      }
      float from = glides ? target(state, id, box) : offset(state, id, box);
      float to = Math.clamp(from + dy, 0, Scrolling.maxOffset(box));
      if (to != from) {
        return scrollTo(state, id, box, to, glides ? Optional.of(GLIDE) : Optional.empty());
      }
    }
    return state;
  }

  /**
   * The pointer moved by {@code dx}, {@code dy} while panning the box {@code id} names ({@link
   * Pointer.Panning}): it scrolls the other way by as much, at once, within its range, as a hand
   * pushing what it shows.
   */
  private static <M> State<M> panned(
      State<M> s, NodeId id, float dx, float dy, Measured<M> laidOut) {
    var box = Scrolling.boxes(laidOut).get(id);
    if (box == null) {
      return s;
    }
    var state = s;
    if (dy != 0 && Scrolling.anchor(box).isPresent()) {
      float from = offset(state, id, box);
      float to = Math.clamp(from - dy, 0, Scrolling.maxOffset(box));
      if (to != from) {
        state = scrollTo(state, id, box, to, Optional.empty());
      }
    }
    if (dx != 0 && Scrolling.sideways(box)) {
      float from = offsetX(state, id, box);
      float to = Math.clamp(from - dx, 0, Scrolling.maxOffsetX(box));
      if (to != from) {
        var scroll = new HashMap<>(state.scroll());
        scroll.put(Scrolling.across(id), new Scroll(Track.at(to), false, state.now()));
        state = state.withScroll(scroll);
      }
    }
    return state;
  }

  /**
   * The innermost box around {@code steps} that scrolls sideways and can still move by {@code dx},
   * moved.
   */
  private static <M> State<M> wheelX(
      State<M> s, List<Object> steps, float dx, Map<NodeId, LayoutBox<M>> boxes) {
    for (int depth = steps.size(); depth >= 0; depth--) {
      var id = new NodeId(steps.subList(0, depth));
      var box = boxes.get(id);
      if (box == null || !Scrolling.sideways(box)) {
        continue;
      }
      float from = offsetX(s, id, box);
      float to = Math.clamp(from + dx, 0, Scrolling.maxOffsetX(box));
      if (to != from) {
        var scroll = new HashMap<>(s.scroll());
        scroll.put(Scrolling.across(id), new Scroll(Track.at(to), false, s.now()));
        return s.withScroll(scroll);
      }
    }
    return s;
  }

  private static <M> State<M> scrollKey(
      State<M> s,
      KeyCode key,
      Optional<FocusTree.Target<M>> focused,
      Measured<M> laidOut,
      Measured<M> measured) {
    var boxes = Scrolling.boxes(laidOut);
    var id =
        focused
            .flatMap(t -> enclosing(t.id(), boxes))
            .or(() ->
                s.hover()
                    .flatMap(p -> FocusTree.at(measured, p))
                    .flatMap(t -> enclosing(t.id(), boxes)))
            .or(() ->
                boxes.entrySet().stream()
                    .filter(e -> Scrolling.maxOffset(e.getValue()) > 0)
                    .map(Map.Entry::getKey)
                    .findFirst());
    if (id.isEmpty()) {
      return s;
    }
    var box = boxes.get(id.get());
    float from =
        target(s, id.get(), box); // repeated keys add up, even while the last one still moves
    float page = Math.max(LINE, box.bounds().height() - LINE);
    float to =
        switch (key) {
          case UP -> from - LINE;
          case DOWN -> from + LINE;
          case PAGE_UP -> from - page;
          case PAGE_DOWN -> from + page;
          case HOME -> 0;
          case END -> Float.POSITIVE_INFINITY;
          default -> from;
        };
    return to == from ? s : scrollTo(s, id.get(), box, to, Optional.of(SCROLL));
  }

  /** The innermost scrolling box at or above {@code id}. */
  private static <M> Optional<NodeId> enclosing(NodeId id, Map<NodeId, LayoutBox<M>> boxes) {
    var steps = id.steps();
    for (int depth = steps.size(); depth >= 0; depth--) {
      var candidate = new NodeId(steps.subList(0, depth));
      if (boxes.containsKey(candidate) && Scrolling.maxOffset(boxes.get(candidate)) > 0) {
        return Optional.of(candidate);
      }
    }
    return Optional.empty();
  }

  /** Scrolls the boxes around {@code target}, innermost first, until it is in view. */
  private static <M> State<M> reveal(State<M> s, FocusTree.Target<M> target, Measured<M> laidOut) {
    var boxes = Scrolling.boxes(laidOut);
    var steps = target.id().steps();
    var state = s;
    for (int depth = steps.size() - 1; depth >= 0; depth--) {
      var id = new NodeId(steps.subList(0, depth));
      var box = boxes.get(id);
      if (box != null && Scrolling.maxOffsetX(box) > 0) {
        state = revealAcross(state, id, box, target, laidOut);
      }
      if (box == null || Scrolling.maxOffset(box) == 0) {
        continue;
      }
      var placed = placed(state, laidOut);
      var shown = placed.screen(FocusTree.find(placed, target.id()).orElseThrow());
      var view = placed.screen(FocusTree.find(placed, id).orElseThrow());
      // measure where the node will rest, not where it is mid-scroll
      float from = target(state, id, box);
      float shift = from - offset(state, id, box);
      float top = shown.y() - shift;
      float bottom = shown.bottom() - shift;
      float to = from;
      if (top < view.y()) {
        to = from - (view.y() - top);
      } else if (bottom > view.bottom()) {
        to = from + Math.min(bottom - view.bottom(), top - view.y());
      }
      if (to != from) {
        state = anchored(scrollTo(state, id, box, to, Optional.of(SCROLL)), id, laidOut);
      }
    }
    return state;
  }

  /**
   * {@code s} with the scrolling box {@code id}'s anchor chosen where it is going in {@code
   * laidOut}, the layout its target was worked out in, when a lazy column is in it (ADR 0126): so a
   * later layout that places that row elsewhere moves the target by as much.
   */
  private static <M> State<M> anchored(State<M> s, NodeId id, Measured<M> laidOut) {
    var lazy = lazies(laidOut).get(id);
    var at = s.scroll().get(id);
    if (lazy == null || at == null) {
      return s;
    }
    var chosen = lazy.anchorAt((float) Math.max(0, at.track().to()));
    if (chosen.isEmpty()) {
      return s;
    }
    var scroll = new HashMap<>(s.scroll());
    scroll.put(id, new Scroll(at.track(), at.pinned(), at.shownAt(), chosen));
    return s.withScroll(scroll);
  }

  /**
   * {@code s} with the box {@code id}, which scrolls sideways, moved the least that shows {@code
   * target} whole, or its left edge when it is wider than the box; sideways offsets move at once,
   * as the wheel moves them.
   */
  private static <M> State<M> revealAcross(
      State<M> s, NodeId id, LayoutBox<M> box, FocusTree.Target<M> target, Measured<M> laidOut) {
    var placed = placed(s, laidOut);
    var shown = placed.screen(FocusTree.find(placed, target.id()).orElseThrow());
    var view = placed.screen(FocusTree.find(placed, id).orElseThrow());
    float from = offsetX(s, id, box);
    float to = from;
    if (shown.x() < view.x()) {
      to = from - (view.x() - shown.x());
    } else if (shown.right() > view.right()) {
      to = from + Math.min(shown.right() - view.right(), shown.x() - view.x());
    }
    to = Math.clamp(to, 0, Scrolling.maxOffsetX(box));
    if (to == from) {
      return s;
    }
    var scroll = new HashMap<>(s.scroll());
    scroll.put(Scrolling.across(id), new Scroll(Track.at(to), false, s.now()));
    return new State<>(
        s.pointer(),
        s.focus(),
        s.selecting(),
        s.shortcut(),
        s.blurred(),
        scroll,
        s.hover(),
        s.motion(),
        s.areas(),
        s.seen(),
        s.clicks(),
        s.rest(),
        s.reach(),
        s.sweep());
  }

  // ---- what to draw -----------------------------------------------------------------------

  /**
   * Everything the painter needs for one frame: the tree as placed on screen and what the runtime
   * draws over and into it.
   *
   * @param placed the tree on screen: laid out, then scrolled ({@link #placed}); paint this one,
   *     since {@code field} and {@code styles} refer to its nodes by identity
   * @param ring the focus ring, around the focused node (for a field, around the nearest bordered
   *     box that holds it), when focus is visible
   * @param field the focused text input as it must be drawn
   * @param scrollbars the thumb of each scrolling box whose content overflows, with its opacity
   * @param styles styles the runtime combines over a node's own for this frame (hover, and colours
   *     in transition), by placed node, compared by identity
   * @param editors each editor on screen as it must be drawn, by placed node, compared by identity
   * @param layers how boxes in motion are drawn, by placed node, compared by identity
   * @param shades the boxes leaving, by the placed node they are drawn in, compared by identity
   * @param selected the rectangles the selection of rendered text lights up on each text inside the
   *     window, one per line, by placed node, compared by identity; drawn behind the text's glyphs
   * @implNote the four maps of placed nodes are the overlay's own: a caller hands over maps it has
   *     just made, comparing those boxes by identity, and does not change them afterwards, so they
   *     become read-only views of them rather than copies. A frame's overlay is made and drawn at
   *     once, and copying five identity maps was the largest allocation a frame made.
   */
  public record Overlay(
      Measured<?> placed,
      Optional<Ring> ring,
      Optional<Field> field,
      List<Scrollbar> scrollbars,
      Map<LayoutBox<?>, Style> styles,
      Map<LayoutBox<?>, EditorView> editors,
      Map<LayoutBox<?>, Stage.Layer> layers,
      Map<LayoutBox<?>, List<Stage.Shade>> shades,
      Map<LayoutBox<?>, List<Rect>> selected,
      Optional<Tip> tip) {

    public Overlay {
      Objects.requireNonNull(tip, "tip");
      Objects.requireNonNull(placed, "placed");
      Objects.requireNonNull(ring, "ring");
      Objects.requireNonNull(field, "field");
      scrollbars = List.copyOf(scrollbars);
      styles = Collections.unmodifiableMap(styles);
      editors = Collections.unmodifiableMap(editors);
      layers = Collections.unmodifiableMap(layers);
      shades = Collections.unmodifiableMap(shades);
      selected = selected.isEmpty() ? Map.of() : Collections.unmodifiableMap(selected);
    }

    /** A frame with no tooltip. */
    public Overlay(
        Measured<?> placed,
        Optional<Ring> ring,
        Optional<Field> field,
        List<Scrollbar> scrollbars,
        Map<LayoutBox<?>, Style> styles,
        Map<LayoutBox<?>, EditorView> editors,
        Map<LayoutBox<?>, Stage.Layer> layers,
        Map<LayoutBox<?>, List<Stage.Shade>> shades,
        Map<LayoutBox<?>, List<Rect>> selected) {
      this(
          placed,
          ring,
          field,
          scrollbars,
          styles,
          editors,
          layers,
          shades,
          selected,
          Optional.empty());
    }

    /** A frame with no text selected. */
    public Overlay(
        Measured<?> placed,
        Optional<Ring> ring,
        Optional<Field> field,
        List<Scrollbar> scrollbars,
        Map<LayoutBox<?>, Style> styles,
        Map<LayoutBox<?>, EditorView> editors,
        Map<LayoutBox<?>, Stage.Layer> layers,
        Map<LayoutBox<?>, List<Stage.Shade>> shades) {
      this(placed, ring, field, scrollbars, styles, editors, layers, shades, Map.of());
    }

    /** A frame with nothing fading, moving or leaving. */
    public Overlay(
        Measured<?> placed,
        Optional<Ring> ring,
        Optional<Field> field,
        List<Scrollbar> scrollbars,
        Map<LayoutBox<?>, Style> styles,
        Map<LayoutBox<?>, EditorView> editors) {
      this(placed, ring, field, scrollbars, styles, editors, Map.of(), Map.of());
    }

    /** {@code measured} as it is, with nothing over it. */
    public static Overlay of(Measured<?> measured) {
      return new Overlay(
          measured, Optional.empty(), Optional.empty(), List.of(), Map.of(), Map.of());
    }

    /** The style to paint {@code box} with: its own, with the runtime's on top. */
    public Style styleOf(LayoutBox<?> box, Style own) {
      var extra = styles.get(box);
      return extra == null ? own : own.combine(extra);
    }

    /**
     * How to draw {@code box} and everything in it this frame: the runtime's layer (fading,
     * entering, turning, pulsing, shimmering), else its style's opacity.
     */
    public Stage.Layer layerOf(LayoutBox<?> box) {
      return layerOf(layers, box);
    }

    private static Stage.Layer layerOf(Map<LayoutBox<?>, Stage.Layer> layers, LayoutBox<?> box) {
      var layer = layers.get(box);
      if (layer != null) {
        return layer;
      }
      if (box.content() instanceof Node.Box<?> b && b.style().opacity().isPresent()) {
        return new Stage.Layer(
            (float) b.style().opacity().getAsDouble(), 0, 0, 1, 0, Optional.empty());
      }
      return Stage.Layer.NONE;
    }

    /**
     * The selected spans of the text {@code box}, one per line, to draw behind its glyphs; none
     * mostly.
     */
    public List<Rect> selectedIn(LayoutBox<?> box) {
      var lit = selected.get(box);
      return lit == null ? List.of() : lit;
    }

    /** The boxes leaving that are drawn inside {@code box}, after its children. */
    public List<Stage.Shade> shadesIn(LayoutBox<?> box) {
      return shades.getOrDefault(box, List.of());
    }
  }

  /**
   * An editor as drawn this frame, in window coordinates: only the lines on screen.
   *
   * @param box its placed node
   * @param spec its text's font
   * @param lineHeight one line's height
   * @param gutter the line-number gutter's width (0 without numbers)
   * @param left where line text starts, scrolling included
   * @param rows the visible lines
   * @param selection selected spans, one per line
   * @param marks marked spans (find results)
   * @param brackets the bracket at the caret and its partner, when the caret touches one
   * @param caret the caret, when focused and in the visible half of its blink
   * @param composition the underline under text an input method is composing
   * @param guides indent guides, one hairline per level per visible line, when the editor's {@link
   *     lotus.api.Indent} has a guide colour
   * @param squiggles wavy underlines, for problems
   * @param links the spans shown as a link ({@link Node.Editor.Links#shown}), one per visible line
   * @param minimap the file in miniature at the right, when the editor shows one
   * @param bars the gutter's diff bars ({@link lotus.api.GutterMark}), inside the gutter at its
   *     right edge, for the visible lines; none without line numbers
   * @param carets the carets of the selections beside the primary (task 1.6), blinking with {@code
   *     caret}
   * @param ellipses the markers after folded lines (task 1.9), where the hidden lines would be
   * @param tints the span {@link lotus.api.Tint} names, one rectangle per line, behind the text
   * @param gutterView the gutter's columns: where the numbers end, the fold column, the pointer
   *     over it
   * @param ghost the text shown but not held ({@link lotus.api.Ghost}), where it is drawn, when its
   *     line is visible
   * @param bands whole visible rows on a background, under everything else: the rows of {@link
   *     lotus.api.InlineBlock}s and the lines of {@link lotus.api.LineTint}s, from the gutter's
   *     edge to the text area's right edge
   * @param blockRows the visible rows of the blocks, their text from {@code left} as a row's
   * @param toolbars the blocks' buttons, at the right end of each block's first row, when it shows
   * @param lane without a minimap, the file's diff marks in a lane at the editor's right edge,
   *     scaled to its height, so a change shows before it is scrolled to
   * @param pills the backgrounds of the visible {@link lotus.api.Inlay}s and {@link
   *     lotus.api.Paints} that ask for one, behind their text
   */
  public record EditorView(
      LayoutBox<?> box,
      TextSpec spec,
      float lineHeight,
      float gutter,
      float left,
      List<Row> rows,
      List<Rect> selection,
      List<Rect> marks,
      List<Rect> brackets,
      Optional<Rect> caret,
      List<Rect> carets,
      Optional<Rect> composition,
      List<Rect> guides,
      List<Wave> squiggles,
      List<Rect> links,
      Optional<Minimap> minimap,
      List<Bar> bars,
      Optional<GhostText> ghost,
      List<Rect> ellipses,
      GutterView gutterView,
      List<Rect> tints,
      List<Band> bands,
      List<BlockRow> blockRows,
      List<Toolbar> toolbars,
      Decorations decorations,
      List<Bar> lane,
      List<Band> pills) {
    public EditorView {
      lane = List.copyOf(lane);
      pills = List.copyOf(pills);
      Objects.requireNonNull(decorations, "decorations");
      bands = List.copyOf(bands);
      blockRows = List.copyOf(blockRows);
      toolbars = List.copyOf(toolbars);
      tints = List.copyOf(tints);
      Objects.requireNonNull(gutterView, "gutterView");
      ellipses = List.copyOf(ellipses);
      Objects.requireNonNull(ghost, "ghost");
      carets = List.copyOf(carets);
      bars = List.copyOf(bars);
      links = List.copyOf(links);
      squiggles = List.copyOf(squiggles);
      Objects.requireNonNull(minimap, "minimap");
      rows = List.copyOf(rows);
      selection = List.copyOf(selection);
      marks = List.copyOf(marks);
      brackets = List.copyOf(brackets);
      guides = List.copyOf(guides);
    }
  }

  /**
   * What an editor's {@link lotus.api.EditorOptions} add to its picture, in window coordinates.
   *
   * @param line the caret's line, across the text, while nothing is selected
   * @param gutterLine the caret's line across the gutter, while nothing is selected
   * @param activeRow the index in the view's rows of the caret's row; -1 when it is off screen
   * @param labels the gutter's label of each of the view's rows, when they are not the line
   *     numbers; empty when they are
   * @param spaces the cells of the spaces to show as dots
   * @param tabs the cells of the tabs to show as arrows
   * @param rulers the vertical rulers, one pixel wide
   * @param caret the caret's shape
   * @param notes the {@link Node.Editor#notes} on screen, after their lines
   */
  public record Decorations(
      Optional<Rect> line,
      Optional<Rect> gutterLine,
      int activeRow,
      List<String> labels,
      List<Rect> spaces,
      List<Rect> tabs,
      List<Rect> rulers,
      EditorOptions.Caret caret,
      List<GhostText> notes) {
    public Decorations {
      notes = List.copyOf(notes);
      Objects.requireNonNull(line, "line");
      Objects.requireNonNull(gutterLine, "gutterLine");
      labels = List.copyOf(labels);
      spaces = List.copyOf(spaces);
      tabs = List.copyOf(tabs);
      rulers = List.copyOf(rulers);
      Objects.requireNonNull(caret, "caret");
    }
  }

  /**
   * The columns of an editor's gutter, in window coordinates: the diff bars at its left edge, the
   * numbers right-aligned to {@code numbersRight}, and after them the fold column, whose chevrons
   * are the folds' markers.
   *
   * @param numbersRight where the line numbers end
   * @param folds the fold column (zero width when lines do not fold)
   * @param hovered the pointer is over the gutter: the chevrons of open folds show, faintly
   * @param hot the cell of the fold marker the pointer is on, if it is on one
   */
  public record GutterView(
      float numbersRight,
      Rect folds,
      boolean hovered,
      Optional<Rect> hot,
      List<GutterIcon> buttons) {
    public GutterView {
      Objects.requireNonNull(folds, "folds");
      Objects.requireNonNull(hot, "hot");
      buttons = List.copyOf(buttons);
    }
  }

  /**
   * A {@link lotus.api.GutterButton} as drawn: the cell over its line's number, its icon and colour
   * (the numbers' when empty), and whether the pointer is on it.
   */
  public record GutterIcon(Rect cell, Icon icon, Optional<Color> color, boolean hot) {
    public GutterIcon {
      Objects.requireNonNull(cell, "cell");
      Objects.requireNonNull(icon, "icon");
      Objects.requireNonNull(color, "color");
    }
  }

  /**
   * An editor's minimap: its strip, a block per run of characters (in its syntax colour, if any),
   * and the band of what the editor shows now.
   *
   * @param area the strip
   * @param blocks the miniature text
   * @param viewport the visible part
   * @param ticks the gutter's diff bars in miniature, along the strip's left edge
   */
  public record Minimap(Rect area, List<Block> blocks, Rect viewport, List<Bar> ticks) {
    public Minimap {
      blocks = List.copyOf(blocks);
      ticks = List.copyOf(ticks);
    }
  }

  /**
   * A diff bar as drawn: in the gutter, or in the minimap.
   *
   * @param rect where it is, in window coordinates; for a {@code point}, the small zone around the
   *     boundary between two lines
   * @param color its colour
   * @param point lines were removed here: drawn as a small triangle, not a bar
   * @param hot the pointer is on it and a press on it does something: drawn a little wider, or the
   *     triangle brighter
   */
  public record Bar(Rect rect, Color color, boolean point, boolean hot) {}

  /**
   * A strip of an editor on a background of its own: a block's row, or a tinted line.
   *
   * @param rect where, in window coordinates
   * @param color its colour
   */
  public record Band(Rect rect, Color color) {}

  /**
   * A row of an {@link lotus.api.InlineBlock} as drawn.
   *
   * @param y its top
   * @param text what it shows, tabs expanded
   * @param runs its syntax colours, in indices of {@code text}
   * @param color its text's colour, when the block sets one (then {@code runs} is empty)
   * @param stop where its text stops on the right: before the block's buttons on its first row,
   *     else nowhere
   */
  public record BlockRow(
      float y, String text, List<Highlighter.Token> runs, Optional<Color> color, float stop) {
    public BlockRow {
      runs = List.copyOf(runs);
    }
  }

  /**
   * A block's buttons as drawn: a small bar over the right end of its first row.
   *
   * @param rect the bar
   * @param look the block's {@code actionStyle}
   * @param spec the labels' font
   * @param buttons its buttons, left to right
   * @param block the block they are of
   */
  public record Toolbar(
      Rect rect, Style look, TextSpec spec, List<Button> buttons, InlineBlock<?> block) {
    public Toolbar {
      buttons = List.copyOf(buttons);
    }
  }

  /**
   * A block's button as drawn.
   *
   * @param rect where it is
   * @param icon its picture, drawn in place of the label when present
   * @param label its label
   * @param hot the pointer is on it
   */
  public record Button(Rect rect, Optional<Icon> icon, String label, boolean hot) {}

  /**
   * A {@link lotus.api.Ghost} as drawn: its text from {@code x} on the line whose top is {@code y}.
   *
   * @param x where it starts, in window coordinates
   * @param y its line's top, as a {@link Row}'s
   * @param text what is shown
   * @param color its colour
   */
  public record GhostText(float x, float y, String text, Color color) {
    public GhostText {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(color, "color");
    }
  }

  /** One run of characters in a minimap, and its colour when its syntax has one. */
  public record Block(Rect rect, Optional<Color> color) {}

  /**
   * A wavy underline: the span it runs under, one per line, and its colour.
   *
   * @param span the underlined span of one line
   * @param color its colour
   */
  public record Wave(Rect span, Color color) {}

  /**
   * One visible row of an editor: a line, or part of one when lines wrap.
   *
   * @param number its line's number, from 1
   * @param text its text, tabs expanded
   * @param y its top
   * @param runs its syntax colours, in indices of {@code text}
   * @param continued a wrapped line's later row, which shows no number
   * @param fold the fold marker in its gutter
   * @param x where {@code text} starts, from the start of the row: 0, but for a long row, of which
   *     {@code text} is only the part on screen
   */
  public record Row(
      int number,
      String text,
      float y,
      List<Highlighter.Token> runs,
      boolean continued,
      FoldMark fold,
      float x) {
    public Row {
      runs = List.copyOf(runs);
      Objects.requireNonNull(fold, "fold");
    }

    /** A line's only row, with no fold marker. */
    public Row(int number, String text, float y, List<Highlighter.Token> runs) {
      this(number, text, y, runs, false, FoldMark.NONE, 0);
    }
  }

  /** A row's fold marker (task 1.9): none, a fold that can close, or a closed one. */
  public enum FoldMark {
    NONE,
    OPEN,
    FOLDED
  }

  /**
   * A scrollbar thumb.
   *
   * @param bounds where it is
   * @param alpha how visible: auto-hiding bars (macOS) fade out after scrolling stops
   * @param within the layer it is drawn in, when its box is inside one
   */
  public record Scrollbar(Rect bounds, float alpha, Optional<Within> within) {
    public Scrollbar {
      Objects.requireNonNull(bounds, "bounds");
      Objects.requireNonNull(within, "within");
    }

    /** A thumb drawn over the whole frame. */
    public Scrollbar(Rect bounds, float alpha) {
      this(bounds, alpha, Optional.empty());
    }
  }

  /**
   * A focus ring.
   *
   * @param bounds the box it surrounds
   * @param radius that box's corner radius
   * @param within the layer it is drawn in, when its box is inside one
   */
  public record Ring(Rect bounds, float radius, Optional<Within> within) {
    public Ring {
      Objects.requireNonNull(bounds, "bounds");
      Objects.requireNonNull(within, "within");
    }

    /** A ring drawn over the whole frame. */
    public Ring(Rect bounds, float radius) {
      this(bounds, radius, Optional.empty());
    }
  }

  /**
   * The innermost box drawn as a layer this frame ({@link Overlay#layerOf} not plain: entering,
   * fading, moving, scaled) around something the runtime draws over the tree (a focus ring, a
   * scrollbar). That thing is drawn in the box's layer after its children, so it comes, goes and
   * moves with the box and never shows before it.
   *
   * <p>Law: {@code bounds} moved by {@code (dx, dy)} is where it goes in the coordinates {@code
   * box} is painted in, which differ from the screen by the offsets of the boxes scrolling around
   * it.
   *
   * @param box the layered box, compared by identity
   * @param dx what to add to an x on screen
   * @param dy what to add to a y on screen
   */
  public record Within(LayoutBox<?> box, float dx, float dy) {
    public Within {
      Objects.requireNonNull(box, "box");
    }
  }

  /**
   * The innermost box of {@code path[0..i]} drawn as a layer in {@code layers}, with the shift from
   * the screen into the coordinates it is painted in; empty when none is.
   */
  private static <M> Optional<Within> within(
      Measured<M> measured,
      Map<LayoutBox<?>, Stage.Layer> layers,
      List<? extends LayoutBox<M>> path,
      int i) {
    for (int j = Math.min(i, path.size() - 1); j >= 0; j--) {
      var box = path.get(j);
      if (!Overlay.layerOf(layers, box).plain()) {
        var screen = measured.screen(path, j);
        var own = box.bounds();
        return Optional.of(new Within(box, own.x() - screen.x(), own.y() - screen.y()));
      }
    }
    return Optional.empty();
  }

  /**
   * The focused text input, drawn from its editing state instead of its node.
   *
   * @param box the input's placed node (compare by identity)
   * @param shown the text, with any composition in place
   * @param scroll how far the text is shifted left so the caret stays visible
   * @param caret the caret
   * @param selection the selection, when there is one
   * @param composition the underline under composed text
   * @param caretOn the caret is in the visible half of its blink
   */
  public record Field(
      LayoutBox<?> box,
      String shown,
      float scroll,
      Rect caret,
      Optional<Rect> selection,
      Optional<Rect> composition,
      boolean caretOn) {}

  /** The scrollbar thumb's width, and its gap to the box's right edge, in logical pixels. */
  public static final float SCROLLBAR = 6;

  /** How long the caret stays on, then off, in seconds. */
  public static final double BLINK = 0.5;

  /**
   * The scrollbar of one scrolling box whose content overflows: the box {@code id}, sideways
   * ({@code across}) or not, its thumb {@code bar} at {@code alpha}, the {@code strip} along the
   * box's edge a press grabs it in, and the {@code track} the thumb's start moves along from {@code
   * start}, over which the offset goes from 0 to {@code max}; {@code editor} is the editor it
   * scrolls, when the box is one (an editor without a minimap).
   */
  record Thumb(
      NodeId id,
      boolean across,
      Rect bar,
      float alpha,
      Rect strip,
      float start,
      float track,
      float max,
      Optional<Node.Editor<?>> editor) {
    Thumb(
        NodeId id,
        boolean across,
        Rect bar,
        float alpha,
        Rect strip,
        float start,
        float track,
        float max) {
      this(id, across, bar, alpha, strip, start, track, max, Optional.empty());
    }
  }

  /** The extra width, beside a thumb's own, of the strip a press grabs it in. */
  static final float GRIP = 2;

  /**
   * Every scrollbar of {@code laidOut} placed as {@code measured}, not covered by a box drawn over
   * it, with the opacity it shows at (0 for one hidden on macOS until the box scrolls), then, with
   * {@code editors}, those of the editors that have no minimap, shown on macOS while the pointer is
   * over the editor. Pure.
   */
  static <M> List<Thumb> thumbs(
      State<M> state,
      Measured<M> laidOut,
      Measured<M> measured,
      Platform platform,
      TextMeasurer text,
      boolean editors) {
    double now = state.now();
    var out = new ArrayList<Thumb>();
    Scrolling.boxes(laidOut)
        .forEach((id, box) -> {
          float max = Scrolling.maxOffset(box);
          var found = FocusTree.find(measured, id);
          var b =
              measured.offsets().isEmpty()
                  ? box.bounds()
                  : found.map(measured::screen).orElse(box.bounds());
          var path = found.map(FocusTree.Target::path).orElse(List.of());
          if (max > 0 && b.height() > 2 * SCROLLBAR) {
            float alpha = platform == Platform.MAC ? shown(state.scroll().get(id), now) : 1;
            float track = b.height() - 4;
            float length = Math.max(2 * SCROLLBAR, track * b.height() / (b.height() + max));
            float top = b.y() + 2 + (track - length) * offset(state, id, box) / max;
            var bar = new Rect(b.right() - SCROLLBAR - 2, top, SCROLLBAR, length);
            if (!covered(path, bar)) {
              out.add(
                  new Thumb(
                      id,
                      false,
                      bar,
                      alpha,
                      new Rect(
                          b.right() - SCROLLBAR - 2 - GRIP,
                          b.y(),
                          SCROLLBAR + 2 + GRIP,
                          b.height()),
                      b.y() + 2,
                      track - length,
                      max));
            }
          }
          float maxX = Scrolling.maxOffsetX(box);
          if (maxX > 0 && b.width() > 2 * SCROLLBAR) {
            float alpha =
                platform == Platform.MAC ? shown(state.scroll().get(Scrolling.across(id)), now) : 1;
            float track = b.width() - 4;
            float length = Math.max(2 * SCROLLBAR, track * b.width() / (b.width() + maxX));
            float left = b.x() + 2 + (track - length) * offsetX(state, id, box) / maxX;
            var bar = new Rect(left, b.bottom() - SCROLLBAR - 2, length, SCROLLBAR);
            if (!covered(path, bar)) {
              out.add(
                  new Thumb(
                      id,
                      true,
                      bar,
                      alpha,
                      new Rect(
                          b.x(),
                          b.bottom() - SCROLLBAR - 2 - GRIP,
                          b.width(),
                          SCROLLBAR + 2 + GRIP),
                      b.x() + 2,
                      track - length,
                      maxX));
            }
          }
        });
    if (editors) {
      for (var target : FocusTree.focusables(measured)) {
        if (target.editor().isPresent()) {
          editorThumbs(state, target, target.editor().get(), measured, platform, text, out);
        }
      }
    }
    return out;
  }

  /**
   * The thumbs of {@code ed}, an editor without a minimap whose text overflows it, added to {@code
   * out}: the sideways one runs under the text only, from the end of the line numbers.
   */
  private static <M> void editorThumbs(
      State<M> state,
      FocusTree.Target<M> target,
      Node.Editor<M> ed,
      Measured<M> measured,
      Platform platform,
      TextMeasurer text,
      List<Thumb> out) {
    var b = measured.screen(target);
    if (Editors.miniArea(ed, b).isPresent()
        || b.height() <= 2 * SCROLLBAR
        || b.width() <= 2 * SCROLLBAR) {
      return;
    }
    boolean held = state.pointer() instanceof Pointer.Thumbing<M> t && t.box().equals(target.id());
    float alpha =
        platform != Platform.MAC || held || state.hover().filter(b::contains).isPresent() ? 1 : 0;
    var area = areaFor(state, target.id(), ed);
    var m = Editors.metrics(ed, Lines.of(area.edit().shown()).count(), text);
    var map = Editors.map(area, m, b);
    float max = Editors.maxY(map, m, b);
    float maxX = Editors.maxX(map, m, b);
    var path = target.path();
    Optional<Node.Editor<?>> editor = Optional.of(ed);
    if (max > 0) {
      float track = b.height() - 4 - (maxX > 0 ? SCROLLBAR + 2 : 0);
      float length = Math.max(2 * SCROLLBAR, track * b.height() / (b.height() + max));
      float top = b.y() + 2 + (track - length) * Math.clamp(area.scrollY() / max, 0, 1);
      var bar = new Rect(b.right() - SCROLLBAR - 2, top, SCROLLBAR, length);
      if (!covered(path, bar)) {
        out.add(
            new Thumb(
                target.id(),
                false,
                bar,
                alpha,
                new Rect(b.right() - SCROLLBAR - 2 - GRIP, b.y(), SCROLLBAR + 2 + GRIP, b.height()),
                b.y() + 2,
                track - length,
                max,
                editor));
      }
    }
    float from = Math.min(b.x() + m.gutter(), b.right() - 4 * SCROLLBAR);
    float wide = b.right() - from;
    if (maxX > 0) {
      float track = wide - 4 - (max > 0 ? SCROLLBAR + 2 : 0);
      float length = Math.max(2 * SCROLLBAR, track * wide / (wide + maxX));
      float left = from + 2 + (track - length) * Math.clamp(area.scrollX() / maxX, 0, 1);
      var bar = new Rect(left, b.bottom() - SCROLLBAR - 2, length, SCROLLBAR);
      if (!covered(path, bar)) {
        out.add(
            new Thumb(
                target.id(),
                true,
                bar,
                alpha,
                new Rect(
                    from,
                    b.bottom() - SCROLLBAR - 2 - GRIP,
                    wide - (max > 0 ? SCROLLBAR + 2 + GRIP : 0),
                    SCROLLBAR + 2 + GRIP),
                from + 2,
                track - length,
                maxX,
                editor));
      }
    }
  }

  /** How opaque an auto-hiding scrollbar is when its box last scrolled as {@code at} says. */
  private static float shown(Scroll at, double now) {
    double since = at == null ? Double.POSITIVE_INFINITY : now - at.shownAt();
    return (float) Math.clamp(1 - (since - SCROLLBAR_STAYS) / SCROLLBAR_FADES, 0, 1);
  }

  /**
   * The scrollbar a press at {@code at} grabs: the innermost box's whose strip holds it, shown or,
   * on macOS, shown once the pointer came near it.
   */
  static <M> Optional<Thumb> thumbAt(
      State<M> state,
      Measured<M> laidOut,
      Measured<M> measured,
      Point at,
      Platform platform,
      TextMeasurer text) {
    Thumb best = null;
    for (var thumb : thumbs(state, laidOut, measured, platform, text, true)) {
      if (thumb.alpha() > 0
          && thumb.strip().contains(at)
          && (best == null || thumb.id().steps().size() > best.id().steps().size())) {
        best = thumb;
      }
    }
    return Optional.ofNullable(best);
  }

  /**
   * A press on a scrollbar: the box keeps its offset when the press lands on the thumb, else moves
   * so the thumb's middle comes under the pointer; either way the pointer holds the thumb where it
   * took it until the button comes up.
   */
  private static <M> State<M> grab(State<M> s, Thumb thumb, Point at, Measured<M> laidOut) {
    float along = thumb.across() ? at.x() : at.y();
    float from = thumb.across() ? thumb.bar().x() : thumb.bar().y();
    float length = thumb.across() ? thumb.bar().width() : thumb.bar().height();
    float grip = along - from;
    var held = s;
    if (grip < 0 || grip > length) {
      grip = length / 2;
      held = thumbTo(s, thumb, along - grip, laidOut);
    }
    return new State<>(
        new Pointer.Thumbing<>(thumb.id(), thumb.across(), grip),
        held.focus(),
        held.selecting(),
        held.shortcut(),
        held.blurred(),
        held.scroll(),
        Optional.of(at),
        held.motion(),
        held.areas(),
        held.seen(),
        held.clicks(),
        held.rest(),
        held.reach(),
        held.sweep());
  }

  /** {@code s} with {@code thumb}'s box scrolled so its thumb starts at {@code edge}, at once. */
  private static <M> State<M> thumbTo(State<M> s, Thumb thumb, float edge, Measured<M> laidOut) {
    if (thumb.editor().isPresent()) {
      float to =
          thumb.track() <= 0
              ? 0
              : Math.clamp((edge - thumb.start()) / thumb.track(), 0, 1) * thumb.max();
      var was = s.areas().get(thumb.id());
      var area = was != null ? was : Area.of(thumb.editor().get().text(), s.now());
      var areas = new HashMap<>(s.areas());
      areas.put(
          thumb.id(),
          thumb.across() ? area.scrolled(to, area.scrollY()) : area.scrolled(area.scrollX(), to));
      return s.withAreas(areas);
    }
    var box = Scrolling.boxes(laidOut).get(thumb.id());
    if (box == null) {
      return s;
    }
    float to =
        thumb.track() <= 0
            ? 0
            : Math.clamp((edge - thumb.start()) / thumb.track(), 0, 1) * thumb.max();
    if (thumb.across()) {
      var scroll = new HashMap<>(s.scroll());
      scroll.put(Scrolling.across(thumb.id()), new Scroll(Track.at(to), false, s.now()));
      return s.withScroll(scroll);
    }
    return scrollTo(s, thumb.id(), box, to, Optional.empty());
  }

  /**
   * The thumb held as {@code held} says, the pointer now at {@code at}: its box scrolled to follow.
   */
  private static <M> State<M> thumbed(
      State<M> s,
      Pointer.Thumbing<M> held,
      Point at,
      Measured<M> laidOut,
      Measured<M> measured,
      Platform platform,
      TextMeasurer text) {
    for (var thumb : thumbs(s, laidOut, measured, platform, text, true)) {
      if (thumb.id().equals(held.box()) && thumb.across() == held.across()) {
        return thumbTo(s, thumb, (held.across() ? at.x() : at.y()) - held.grip(), laidOut);
      }
    }
    return s;
  }

  /**
   * On macOS, where scrollbars hide: the pointer over a scrollbar's strip shows it, as the system's
   * own appear when the pointer comes to them, so it can be grabbed.
   */
  private static <M> State<M> nearThumb(
      State<M> s,
      Point at,
      Measured<M> laidOut,
      Measured<M> measured,
      Platform platform,
      TextMeasurer text) {
    if (platform != Platform.MAC) {
      return s;
    }
    Map<NodeId, Scroll> scroll = null;
    for (var thumb : thumbs(s, laidOut, measured, platform, text, false)) {
      if (!thumb.strip().contains(at)) {
        continue;
      }
      var key = thumb.across() ? Scrolling.across(thumb.id()) : thumb.id();
      var was = s.scroll().get(key);
      if (was != null && s.now() - was.shownAt() < SCROLLBAR_STAYS) {
        continue;
      }
      if (scroll == null) {
        scroll = new HashMap<>(s.scroll());
      }
      var box = Scrolling.boxes(laidOut).get(thumb.id());
      float now = thumb.across() ? offsetX(s, thumb.id(), box) : offset(s, thumb.id(), box);
      scroll.put(
          key,
          was != null
              ? new Scroll(was.track(), was.pinned(), s.now(), was.anchor())
              : new Scroll(
                  Track.at(now),
                  !thumb.across() && now >= thumb.max() - Math.min(0.5f, thumb.max() / 2),
                  s.now()));
    }
    return scroll == null ? s : s.withScroll(scroll);
  }

  /**
   * How long an auto-hiding scrollbar stays after scrolling stops, then how long it fades, in
   * seconds.
   */
  public static final double SCROLLBAR_STAYS = 1.0;

  /** How long an auto-hiding scrollbar fades out, in seconds. */
  public static final double SCROLLBAR_FADES = 0.3;

  /**
   * The frame for {@code state}: the tree placed on screen and everything over it. {@code laidOut}
   * is the tree laid out unscrolled; scrollbars hide themselves on macOS, as its own do, and stay
   * elsewhere. Pure.
   */
  public static <M> Overlay overlay(
      State<M> state, Measured<M> laidOut, TextMeasurer text, Platform platform) {
    var measured = placed(state, laidOut);
    double now = state.now();
    var layers = layers(state, measured);
    var bars = new ArrayList<Scrollbar>();
    for (var thumb : thumbs(state, laidOut, measured, platform, text, true)) {
      if (thumb.alpha() > 0) {
        var within =
            FocusTree.find(measured, thumb.id())
                .flatMap(t -> within(measured, layers, t.path(), t.path().size() - 1));
        bars.add(new Scrollbar(thumb.bar(), thumb.alpha(), within));
      }
    }
    var styles = styles(state, measured);
    boolean blinkOn =
        Math.floorMod((long) Math.floor((now - state.motion().caretSince()) / BLINK), 2L) == 0;
    var editors = new IdentityHashMap<LayoutBox<?>, EditorView>();
    var window = measured.root().bounds();
    for (var t : FocusTree.focusables(measured)) {
      if (t.editor().isEmpty()) {
        continue;
      }
      var at = measured.screen(t);
      if (at.bottom() < window.y()
          || at.y() > window.bottom()
          || at.right() < window.x()
          || at.x() > window.right()) {
        continue; // out of the window: nothing of it is drawn, so its lines are not worked out
      }
      var ed = t.editor().get();
      var area = areaFor(state, t.id(), ed);
      boolean focused = state.focus().map(Focus::id).equals(Optional.of(t.id()));
      editors.put(
          t.box(),
          Editors.view(
              t.id(),
              t.box(),
              ed,
              area,
              miniOffset(state, t.id()),
              focused,
              blinkOn,
              state.hover().map(p -> local(measured, t, p)),
              text));
    }
    for (var g : state.motion().stage().ghosts()) { // an editor leaving shows the lines it showed
      ghostEditors(state, g.box(), new ArrayList<>(g.id().steps()), editors, text);
    }
    var shades = Stage.shades(state.motion().stage(), now, measured);
    var selected =
        state
            .textSelection()
            .filter(t -> !t.isEmpty())
            .map(t -> TextSelections.highlights(measured, t, text))
            .orElse(Map.of());
    var target = state.focus().flatMap(f -> FocusTree.find(measured, f.id()));
    if (target.isEmpty()) {
      return new Overlay(
          measured,
          Optional.empty(),
          Optional.empty(),
          bars,
          styles,
          editors,
          layers,
          shades,
          selected,
          tip(state, measured));
    }
    var focus = state.focus().get();
    // editors draw no ring; nor does a node a layer covers (a dialog over the page)
    Optional<Ring> ring =
        focus.visible() && target.get().editor().isEmpty() && !covered(measured, target.get())
            ? Optional.of(ring(measured, layers, target.get()))
            : Optional.empty();
    boolean caretOn =
        Math.floorMod((long) Math.floor((now - state.motion().caretSince()) / BLINK), 2L) == 0;
    var field =
        target
            .get()
            .input()
            .flatMap(in -> focus.edit().map(e -> field(target.get().box(), in, e, text, caretOn)));
    return new Overlay(
        measured,
        ring,
        field,
        bars,
        styles,
        editors,
        layers,
        shades,
        selected,
        tip(state, measured));
  }

  /**
   * Where the focused field's or editor's caret stands on screen in {@code frame} (made by {@link
   * #overlay} for {@code state}), for the input methods' candidate window. Pure.
   */
  @SuppressWarnings("unchecked")
  public static <M> Optional<Rect> caretOnScreen(State<M> state, Overlay frame) {
    var placed = (Measured<M>) frame.placed();
    var target = state.focus().flatMap(f -> FocusTree.find(placed, f.id()));
    Optional<Rect> caret =
        frame
            .field()
            .map(Field::caret)
            .or(() ->
                target
                    .map(t -> frame.editors().get(t.box()))
                    .flatMap(v -> v == null ? Optional.empty() : v.caret()))
            .or(() ->
                frame.editors().values().stream().flatMap(v -> v.caret().stream()).findFirst());
    return caret.map(c -> target.map(t -> onScreen(placed, t, c)).orElse(c));
  }

  /** How long the pointer rests on a box before its tooltip shows, in seconds. */
  public static final double TOOLTIP_REST = 0.5;

  /**
   * A tooltip to draw: its text, the box it is about (it goes under the box, or over it when there
   * is no room under it) and the window's bounds, which it stays inside.
   */
  public record Tip(String text, Rect box, Rect window) {
    public Tip {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(box, "box");
      Objects.requireNonNull(window, "window");
    }
  }

  /**
   * The tooltip of the deepest box under the resting pointer that has one ({@link
   * Style#tooltip()}), once the pointer has rested {@link #TOOLTIP_REST} and no press came since it
   * stopped; none while a button is held. Pure.
   */
  static <M> Optional<Tip> tip(State<M> s, Measured<M> placed) {
    var rest = s.rest();
    if (rest.at().isEmpty()
        || s.now() - rest.since() < TOOLTIP_REST
        || s.clicks().at() >= rest.since()
        || !(s.pointer() instanceof Pointer.Idle<M>)) {
      return Optional.empty();
    }
    var path = HitTest.path(placed, rest.at().get());
    int i = tipped(path);
    return i < 0
        ? Optional.empty()
        : Optional.of(
            new Tip(
                styleOf(path.get(i).content()).tooltip().orElseThrow(),
                placed.screen(path, i),
                placed.root().bounds()));
  }

  /** The deepest box of {@code path} with a tooltip, or -1. */
  private static <M> int tipped(List<LayoutBox<M>> path) {
    for (int i = path.size() - 1; i >= 0; i--) {
      if (styleOf(path.get(i).content()).tooltip().isPresent()) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Whether something drawn after the scrolling box at the end of {@code path} (a later sibling of
   * the box or of an ancestor: a dialog, a menu, a scrim over it) paints a background where its
   * thumb {@code bar} would be: the thumb is drawn over the whole tree, so it would show through
   * that layer. Pure.
   */
  static <M> boolean covered(List<LayoutBox<M>> path, Rect bar) {
    var at = bar.center();
    for (int i = path.size() - 2; i >= 0; i--) {
      var siblings = path.get(i).children();
      int self = siblings.indexOf(path.get(i + 1));
      for (int k = self + 1; k > 0 && k < siblings.size(); k++) {
        if (paints(siblings.get(k), at)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Whether {@code box} or a box inside it (within its bounds) fills a background under {@code at}.
   */
  private static boolean paints(LayoutBox<?> box, Point at) {
    if (!box.bounds().contains(at)) {
      return false;
    }
    if (styleOf(box.node()).background().filter(c -> c.alpha() > 0).isPresent()) {
      return true;
    }
    for (var c : box.children()) {
      if (paints(c, at)) {
        return true;
      }
    }
    return false;
  }

  private static Style styleOf(Node<?> node) {
    return switch (node) {
      case Node.Box<?> b -> b.style();
      case Node.Keyed<?>(var k, var inner) -> styleOf(inner);
      default -> Style.empty();
    };
  }

  /** The editors inside a box that is leaving, drawn from their kept state, unfocused. */
  private static <M> void ghostEditors(
      State<M> state,
      LayoutBox<?> box,
      List<Object> steps,
      Map<LayoutBox<?>, EditorView> editors,
      TextMeasurer text) {
    if (box.content() instanceof Node.Editor<?> ed) {
      var id = new NodeId(steps);
      var area = state.areas().get(id);
      editors.put(
          box,
          Editors.view(
              id,
              box,
              ed,
              area != null ? area : Area.of(ed.text(), state.now()),
              0,
              false,
              false,
              Optional.empty(),
              text));
    }
    for (int i = 0; i < box.children().size(); i++) {
      steps.add(Scrolling.step(box.children().get(i), i));
      ghostEditors(state, box.children().get(i), steps, editors, text);
      steps.removeLast();
    }
  }

  /**
   * How each box is drawn beyond its style this frame: its opacity (a transition's, else its
   * style's with hover).
   */
  private static <M> Map<LayoutBox<?>, Stage.Layer> layers(State<M> state, Measured<M> placed) {
    var motion = state.motion();
    double now = motion.clock();
    var hovered = hovered(state, placed);
    return Stage.layers(
        motion.stage(),
        now,
        motion.reduce(),
        placed,
        (id, box, b) -> {
          var track = motion.opacities().get(id);
          if (track != null) {
            return (float)
                Math.clamp(track.settled(now, Stage.SETTLED) ? track.to() : track.value(now), 0, 1);
          }
          return (float)
              presented(b.style(), hovered.contains(id), pressed(state, box)).opacity().orElse(1);
        });
  }

  /**
   * When the picture next changes by itself, in clock seconds: now while anything moves or a box
   * that {@linkplain lotus.api.Cycle cycles} is visible (inside the window and its clipping boxes,
   * not under an opaque box drawn after it), unless every such box is a flipbook, which asks for
   * the instant its page turns; else the next caret blink or scrollbar fade; empty when nothing
   * will change until the next event. Hosts draw a frame then, and sleep until then otherwise.
   */
  public static <M> OptionalDouble nextFrameAt(
      State<M> state, Measured<M> laidOut, Platform platform) {
    double now = state.now();
    if (moving(state, laidOut, platform)) {
      return OptionalDouble.of(now);
    }
    var cycle = Stage.nextCycle(placed(state, laidOut), now, state.motion().reduce());
    if (cycle.isPresent() && cycle.getAsDouble() <= now) {
      return cycle;
    }
    double next = cycle.orElse(Double.POSITIVE_INFINITY);
    if (platform == Platform.MAC) {
      for (var e : Scrolling.boxes(laidOut).entrySet()) {
        var at = state.scroll().get(e.getKey());
        if (at != null
            && Scrolling.maxOffset(e.getValue()) > 0
            && now < at.shownAt() + SCROLLBAR_STAYS) {
          next = Math.min(next, at.shownAt() + SCROLLBAR_STAYS);
        }
        var across = state.scroll().get(Scrolling.across(e.getKey()));
        if (across != null
            && Scrolling.maxOffsetX(e.getValue()) > 0
            && now < across.shownAt() + SCROLLBAR_STAYS) {
          next = Math.min(next, across.shownAt() + SCROLLBAR_STAYS);
        }
      }
    }
    if (!state.rest().sent() && state.rest().at().isPresent()) {
      next =
          Math.min(
              next,
              state.rest().since() + restFor(placed(state, laidOut), state.rest().at().get()));
    }
    if (state.reach().chord().isPresent()) {
      next = Math.min(next, state.reach().chord().get().since() + Chords.REST);
    }
    var rest = state.rest();
    if (rest.at().isPresent()
        && now < rest.since() + TOOLTIP_REST
        && state.clicks().at() < rest.since()
        && tipped(HitTest.path(placed(state, laidOut), rest.at().get())) >= 0) {
      next = Math.min(next, rest.since() + TOOLTIP_REST);
    }
    if (state.editing()) {
      double since = now - state.motion().caretSince();
      next = Math.min(next, state.motion().caretSince() + BLINK * (Math.floor(since / BLINK) + 1));
    }
    return Double.isInfinite(next) ? OptionalDouble.empty() : OptionalDouble.of(next);
  }

  /**
   * {@code true} while something is in motion that comes to rest: a smooth scroll, a colour or
   * opacity transition, a box entering or leaving, or (on macOS) a scrollbar fading. The caret's
   * blink and a {@link lotus.api.Cycle} do not count: they never end.
   */
  public static <M> boolean moving(State<M> state, Measured<M> laidOut, Platform platform) {
    double now = state.now();
    for (var e : state.scroll().entrySet()) {
      if ((Scrolling.glided(e.getKey()) != null || Scrolling.minied(e.getKey()) != null)
          && !e.getValue().track().settled(now, 0.1)) {
        return true;
      }
    }
    for (var e : Scrolling.boxes(laidOut).entrySet()) {
      var across = state.scroll().get(Scrolling.across(e.getKey()));
      if (platform == Platform.MAC
          && across != null
          && Scrolling.maxOffsetX(e.getValue()) > 0
          && now - across.shownAt() >= SCROLLBAR_STAYS
          && now - across.shownAt() < SCROLLBAR_STAYS + SCROLLBAR_FADES) {
        return true;
      }
      var at = state.scroll().get(e.getKey());
      if (at == null) {
        continue;
      }
      if (!at.track().settled(now, 0.1)) {
        return true;
      }
      double since = now - at.shownAt();
      if (platform == Platform.MAC
          && Scrolling.maxOffset(e.getValue()) > 0
          && since >= SCROLLBAR_STAYS
          && since < SCROLLBAR_STAYS + SCROLLBAR_FADES) {
        return true;
      }
    }
    for (var track : state.motion().colors().values()) {
      if (!track.settled(now)) {
        return true;
      }
    }
    for (var track : state.motion().opacities().values()) {
      if (!track.settled(now, Stage.SETTLED)) {
        return true;
      }
    }
    return Stage.moving(state.motion().stage(), now);
  }

  // ---- motion -----------------------------------------------------------------------------

  /**
   * Brings motion up to date after {@code next} replaced {@code before}: scroll targets follow the
   * content, colour tracks head for each box's style (with its hover style while the pointer is
   * over it), and the caret restarts its blink when it moved.
   */
  private static <M> State<M> sync(State<M> next, State<M> before, Measured<M> laidOut) {
    double now = next.now();
    boolean reduce = next.motion().reduce();
    boolean caretMoved = !next.focus().equals(before.focus()) || !next.area().equals(before.area());
    double caretSince = caretMoved ? now : next.motion().caretSince();
    var pressing = next.pointer() instanceof Pointer.Pressing<M> p ? p.target().content() : null;
    var last = syncMemo ? lastSync : null;
    if (last != null
        && last.laidOut() == laidOut
        && next.scroll() == last.scroll()
        && next.motion().colors() == last.colors()
        && next.motion().opacities() == last.opacities()
        && last.pressing() == pressing
        && last.reduce() == reduce
        && last.hover().equals(next.hover())) {
      @SuppressWarnings("unchecked")
      var placed = (Measured<M>) last.placed();
      var stage = Stage.sync(next.motion().stage(), now, reduce, laidOut, placed);
      return next.withMotion(
          new Motion(now, last.colors(), caretSince, reduce, last.opacities(), stage));
    }
    // scrolling: forget boxes that are gone, keep targets in range, END boxes follow their end;
    // a box with a lazy column keeps the row at its top where it was (ADR 0126)
    var boxes = Scrolling.boxes(laidOut);
    var lazies = lazies(laidOut);
    var scroll = new HashMap<NodeId, Scroll>();
    boxes.forEach((id, box) -> {
      var across = next.scroll().get(Scrolling.across(id));
      if (across != null && Scrolling.sideways(box)) {
        float to = Math.clamp((float) across.track().to(), 0, Scrolling.maxOffsetX(box));
        scroll.put(Scrolling.across(id), new Scroll(Track.at(to), false, across.shownAt()));
      }
      if (Scrolling.anchor(box).isEmpty()) {
        return;
      }
      float max = Scrolling.maxOffset(box);
      boolean end = Scrolling.anchor(box).orElse(ScrollAnchor.START) == ScrollAnchor.END;
      var at = next.scroll().get(id);
      var lazy = lazies.get(id);
      if (at == null) {
        if (max > 0) { // it overflows for the first time: show where it is, briefly
          float start = end ? max : Scrolling.slack(box, false);
          scroll.put(
              id,
              new Scroll(
                  Track.at(start),
                  end,
                  now,
                  lazy == null ? Optional.empty() : lazy.anchorAt(start)));
        }
        return;
      }
      var track = at.track();
      double shownAt = at.shownAt();
      var anchor = at.anchor();
      if (lazy != null) {
        if (anchor.isPresent() && !(end && at.pinned())) {
          var held = anchor.get();
          var top = lazy.top(held);
          if (top.isPresent()) {
            track = shifted(track, top.getAsDouble() - held.top());
            anchor =
                Optional.of(
                    new Windows.Anchor(held.key(), held.index(), (float) top.getAsDouble()));
          }
        }
        var chosen = lazy.anchorAt((float) Math.clamp(track.to(), 0, max));
        if (chosen.isPresent()) {
          anchor = chosen;
        }
      }
      double goal = end && at.pinned() ? max : Math.clamp(track.to(), 0, max);
      if (goal != track.to()) {
        track = reduce ? Track.at(goal) : track.with(now, SCROLL).retarget(now, goal);
        shownAt = now;
      }
      scroll.put(id, new Scroll(track, at.pinned(), shownAt, anchor));
    });
    for (var e : next.scroll().entrySet()) {
      var editor = Scrolling.glided(e.getKey());
      if (editor == null) {
        editor = Scrolling.minied(e.getKey());
      }
      if (editor != null && next.areas().containsKey(editor)) {
        scroll.put(e.getKey(), e.getValue());
      }
    }
    // colours: transitions head for the box's style, hover included
    var placed = placed(next.withScroll(scroll), laidOut);
    var hovered = hovered(next, placed);
    var colors = new HashMap<PaintKey, ColorTrack>();
    var opacities = new HashMap<NodeId, Track>();
    for (var spot : placed.index().styled()) {
      var id = spot.id();
      var box = spot.box();
      if (!(box.content() instanceof Node.Box<M> b) || b.style().transition().isEmpty()) {
        continue;
      }
      var style = presented(b.style(), hovered.contains(id), pressed(next, box));
      var spring = b.style().transition().get();
      for (var part : Part.values()) {
        var goal = color(style, part);
        var key = new PaintKey(id, part);
        var old = next.motion().colors().get(key);
        colors.put(
            key, old == null || reduce ? ColorTrack.at(goal) : old.retarget(now, goal, spring));
      }
      double fade = style.opacity().orElse(1);
      var old = next.motion().opacities().get(id);
      if (old != null || Stage.fades(b.style())) { // most boxes never fade: they keep no track
        opacities.put(
            id,
            old == null || reduce
                ? Track.at(fade)
                : old.to() == fade ? old : old.with(now, spring).retarget(now, fade));
      }
    }
    var stage = Stage.sync(next.motion().stage(), now, reduce, laidOut, placed);
    var synced =
        next.withScroll(scroll)
            .withMotion(new Motion(now, colors, caretSince, reduce, opacities, stage));
    lastSync =
        new Synced(
            laidOut,
            synced.scroll(),
            synced.motion().colors(),
            synced.motion().opacities(),
            pressing,
            reduce,
            next.hover(),
            placed);
    return synced;
  }

  /** The lazy columns of {@code laidOut}, by the scrolling box each is in; the first of a box. */
  private static Map<NodeId, Windows.Placed> lazies(Measured<?> laidOut) {
    Map<NodeId, Windows.Placed> out = null;
    for (var w : laidOut.windows()) {
      if (w.lazy()) {
        if (out == null) {
          out = new HashMap<>();
        }
        out.putIfAbsent(w.scroller(), w);
      }
    }
    return out == null ? Map.of() : out;
  }

  /**
   * {@code track} with everything it shows moved down by {@code by}: its start, its end and where
   * it is now, its speed kept. What keeps a row still when the rows above it change height.
   */
  private static Track shifted(Track track, double by) {
    if (Math.abs(by) < 0.01) {
      return track;
    }
    return new Track(
        track.from() + by, track.to() + by, track.velocity(), track.start(), track.spring());
  }

  /**
   * What {@link #sync} last worked out, and from what: the same laid-out tree, the scroll offsets
   * and colour tracks it gave (the same instances, so nothing changed them since), the same pressed
   * node, pointer and motion setting give the same offsets and tracks, so only the stage and the
   * clock are brought up to date. A track retargeted to the goal it already has follows the same
   * curve, so taking the earlier one changes nothing. Compared by identity; shared by every
   * machine, as a later run only misses.
   */
  private record Synced(
      Measured<?> laidOut,
      Map<NodeId, Scroll> scroll,
      Map<PaintKey, ColorTrack> colors,
      Map<NodeId, Track> opacities,
      Object pressing,
      boolean reduce,
      Optional<Point> hover,
      Measured<?> placed) {}

  private static volatile Synced lastSync;

  /** Off in a test that checks the memo of {@link #sync} changes nothing (`MotionTest`). */
  static volatile boolean syncMemo = true;

  /**
   * The ids of the boxes under the pointer, and of every box that shares a {@link Style#hoverGroup}
   * with one of them.
   */
  private static <M> Set<NodeId> hovered(State<M> state, Measured<M> placed) {
    var out = new HashSet<NodeId>();
    var at = state.hover().flatMap(p -> FocusTree.at(placed, p));
    if (at.isEmpty()) {
      return out;
    }
    var steps = at.get().id().steps();
    for (int depth = 0; depth <= steps.size(); depth++) {
      out.add(new NodeId(steps.subList(0, depth)));
    }
    Set<String> groups = null;
    for (var box : at.get().path()) {
      if (box.content() instanceof Node.Box<M> b && b.style().hoverGroup().isPresent()) {
        if (groups == null) {
          groups = new HashSet<>();
        }
        groups.add(b.style().hoverGroup().get());
      }
    }
    if (groups != null) {
      for (var spot : placed.index().styled()) {
        if (spot.box().content() instanceof Node.Box<M> b
            && b.style().hoverGroup().filter(groups::contains).isPresent()) {
          out.add(spot.id());
        }
      }
    }
    return out;
  }

  private static Style presented(Style own, boolean hovered, boolean pressed) {
    var out = hovered && own.hover().isPresent() ? own.combine(own.hover().get()) : own;
    return pressed && own.active().isPresent() ? out.combine(own.active().get()) : out;
  }

  /**
   * {@code true} while the pointer holds {@code box} down (the same node, pressed this frame or
   * since).
   */
  private static <M> boolean pressed(State<M> state, LayoutBox<?> box) {
    return state.pointer() instanceof Pointer.Pressing<M> p
        && p.target().content() == box.content();
  }

  private static Color color(Style style, Part part) {
    return switch (part) {
      case BACKGROUND -> style.background().orElse(Color.TRANSPARENT);
      case BORDER -> style.border().map(Border::color).orElse(Color.TRANSPARENT);
    };
  }

  /** What the runtime puts over each box's style this frame: hover, and colours mid-transition. */
  private static <M> Map<LayoutBox<?>, Style> styles(State<M> state, Measured<M> placed) {
    var hovered = hovered(state, placed);
    var out = new IdentityHashMap<LayoutBox<?>, Style>();
    double now = state.now();
    for (var spot : placed.index().styled()) {
      var id = spot.id();
      var box = spot.box();
      if (!(box.content() instanceof Node.Box<M> b)) {
        continue;
      }
      var own = b.style();
      boolean hover = hovered.contains(id) && own.hover().isPresent();
      boolean down = pressed(state, box) && own.active().isPresent();
      var over = hover ? own.hover().get() : Style.empty();
      if (down) {
        over = over.combine(own.active().get());
      }
      if (own.transition().isEmpty()) {
        if (hover || down) {
          out.put(box, over);
        }
        continue;
      }
      var extra = over;
      var bg = state.motion().colors().get(new PaintKey(id, Part.BACKGROUND));
      if (bg != null) {
        extra = extra.background(bg.value(now));
      }
      var border = state.motion().colors().get(new PaintKey(id, Part.BORDER));
      var width = presented(own, hover, down).border().map(Border::width).orElse(0f);
      if (border != null && width > 0) {
        extra = extra.border(Border.of(width, border.value(now)));
      }
      if (!extra.equals(Style.empty())) {
        out.put(box, extra);
      }
    }
    return out;
  }

  /** Whether a later layer hides {@code box}: what is on top at its centre is not inside it. */
  private static <M> boolean covered(Measured<M> measured, FocusTree.Target<M> target) {
    var b = measured.screen(target);
    var path = HitTest.path(measured, Point.of(b.x() + b.width() / 2, b.y() + b.height() / 2));
    return !path.isEmpty() && !path.contains(target.box());
  }

  private static <M> Ring ring(
      Measured<M> measured, Map<LayoutBox<?>, Stage.Layer> layers, FocusTree.Target<M> target) {
    var path = target.path();
    if (target.input().isPresent()) {
      for (int i = path.size() - 2; i >= 0; i--) {
        if (path.get(i).content() instanceof Node.Box<M> b && b.style().border().isPresent()) {
          return new Ring(
              measured.screen(path, i),
              (float) b.style().radius().orElse(0),
              within(measured, layers, path, i));
        }
      }
    }
    var box = target.box();
    float radius =
        box.content() instanceof Node.Box<M> b ? (float) b.style().radius().orElse(0) : 0;
    return new Ring(
        measured.screen(target), radius, within(measured, layers, path, path.size() - 1));
  }

  private static <M> Field field(
      LayoutBox<M> box, Node.Input<M> in, TextEdit edit, TextMeasurer text, boolean caretOn) {
    var spec = TextSpec.of(in.style()).singleLine();
    var shown = edit.shown().toString();
    var b = box.bounds();
    float scroll = scroll(box, in, edit, text);
    float caretX = text.caretX(shown, spec, edit.shownCaret());
    var caret = new Rect(b.x() + caretX - scroll, b.y(), CARET_WIDTH, b.height());
    Optional<Rect> selection = Optional.empty();
    if (edit.hasSelection() && !edit.composing()) {
      float from = text.caretX(shown, spec, edit.selectionStart()) - scroll;
      float to = text.caretX(shown, spec, edit.selectionEnd()) - scroll;
      float left = Math.max(0, from);
      float right = Math.min(b.width(), to);
      if (right > left) {
        selection = Optional.of(new Rect(b.x() + left, b.y(), right - left, b.height()));
      }
    }
    var composition =
        edit.composition()
            .map(c -> {
              float from = text.caretX(shown, spec, c.start()) - scroll;
              float to = text.caretX(shown, spec, c.start() + c.text().length()) - scroll;
              return new Rect(
                  b.x() + Math.max(0, from),
                  b.bottom() - 1,
                  Math.max(0, Math.min(b.width(), to) - from),
                  1);
            });
    return new Field(box, shown, scroll, caret, selection, composition, caretOn);
  }

  /** How far to shift the text left so the caret is inside the field. */
  static <M> float scroll(LayoutBox<M> box, Node.Input<M> in, TextEdit edit, TextMeasurer text) {
    var spec = TextSpec.of(in.style()).singleLine();
    float caretX = text.caretX(edit.shown().toString(), spec, edit.shownCaret());
    return Math.max(0, caretX + CARET_WIDTH - box.bounds().width());
  }
}
