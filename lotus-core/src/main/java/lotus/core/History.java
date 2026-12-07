package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Change;
import lotus.api.Delta;

/**
 * An editor's undo history, a value (task 1.3): each step is the delta an edit made and the delta that undoes
 * it, with the selection before and after. A step holds only the text it touched (an inverse slices what it
 * puts back out of the old rope), so undoing "select all, delete" on a huge file copies nothing. Typing within
 * {@link #JOIN} seconds of the last typing is one step: the deltas compose, {@code forward = a.then(b)} and
 * {@code inverse = b⁻¹.then(a⁻¹)}.
 *
 * <p>Laws ({@code HistoryLawsTest}): undoing a recorded edit gives the text and selection before it; redoing
 * it gives them after; undoing every step of any run of edits gives the first text back, and redoing them all
 * the last.
 *
 * @param undo    steps to undo, the latest last
 * @param redo    steps undone, the latest undone last
 * @param typedAt when typing last added to the latest step, in seconds
 * @param document the document the steps were made in ({@link lotus.api.Node.Editor#document}), if the editor names
 *                 one: an editor showing another document starts a new history
 */
public record History(List<Step> undo, List<Step> redo, double typedAt, Optional<Object> document) {

    /** How close typing must follow typing, in seconds, to join its step. */
    public static final double JOIN = 1.0;

    /** How many steps are kept, the oldest dropped first. */
    public static final int LIMIT = 1000;

    /** Nothing to undo or redo. */
    public static final History EMPTY = new History(List.of(), List.of(), Double.NEGATIVE_INFINITY, Optional.empty());

    public History {
        undo = List.copyOf(undo);
        redo = List.copyOf(redo);
        Objects.requireNonNull(document, "document");
    }

    /** Nothing to undo or redo in {@code document}. */
    public static History of(Optional<Object> document) {
        return document.isEmpty() ? EMPTY : new History(List.of(), List.of(), Double.NEGATIVE_INFINITY, document);
    }

    /**
     * One undoable edit.
     *
     * @param forward      what the edit did
     * @param inverse      what undoes it: {@code forward.invert(before)}
     * @param anchorBefore the selection's anchor before the edit
     * @param caretBefore  its caret before the edit
     * @param anchorAfter  the selection's anchor after the edit
     * @param caretAfter   its caret after the edit
     */
    public record Step(Delta forward, Delta inverse, int anchorBefore, int caretBefore, int anchorAfter,
                       int caretAfter) {
        public Step {
            Objects.requireNonNull(forward, "forward");
            Objects.requireNonNull(inverse, "inverse");
        }
    }

    /**
     * An undo or a redo done.
     *
     * @param history the history after it
     * @param edit    the editor's text and selection after it
     * @param change  what the text went through, for the program
     */
    public record Moved(History history, TextEdit edit, Change change) {
    }

    /** Whether there is a step to undo. */
    public boolean canUndo() {
        return !undo.isEmpty();
    }

    /** Whether there is a step to redo. */
    public boolean canRedo() {
        return !redo.isEmpty();
    }

    /**
     * This history with the edit from {@code before} to {@code after}, which {@code delta} made, as a new step,
     * or joined to the latest one when both are typing within {@link #JOIN} seconds. Clears what could be
     * redone. An edit that changes no text changes nothing.
     */
    public History record(TextEdit before, Delta delta, TextEdit after, boolean typing, double now) {
        if (delta.isIdentity()) {
            return this;
        }
        var step = new Step(delta, delta.invert(before.text()), before.anchor(), before.caret(), after.anchor(),
                after.caret());
        var steps = new ArrayList<>(undo);
        if (typing && now - typedAt < JOIN && !steps.isEmpty()
                && steps.getLast().forward().lengthAfter() == delta.lengthBefore()) {
            var last = steps.removeLast();
            step = new Step(last.forward().then(delta), step.inverse().then(last.inverse()), last.anchorBefore(),
                    last.caretBefore(), after.anchor(), after.caret());
        }
        steps.add(step);
        if (steps.size() > LIMIT) {
            steps.removeFirst();
        }
        return new History(steps, List.of(), typing ? now : Double.NEGATIVE_INFINITY, document);
    }

    /**
     * Undo the latest step on {@code current}, if there is one that fits its text; a history that no longer
     * fits the text (it changed without a step) is dropped.
     */
    public Optional<Moved> undo(TextEdit current) {
        if (undo.isEmpty()) {
            return Optional.empty();
        }
        var step = undo.getLast();
        if (step.inverse().lengthBefore() != current.text().length()) {
            return Optional.empty();
        }
        var change = Change.of(current.text(), step.inverse());
        var redone = new ArrayList<>(redo);
        redone.add(step);
        var edit = at(current, change, step.anchorBefore(), step.caretBefore());
        return Optional.of(new Moved(new History(undo.subList(0, undo.size() - 1), redone, Double.NEGATIVE_INFINITY, document),
                edit, change));
    }

    /** Redo the step undone last on {@code current}, if there is one that fits its text. */
    public Optional<Moved> redo(TextEdit current) {
        if (redo.isEmpty()) {
            return Optional.empty();
        }
        var step = redo.getLast();
        if (step.forward().lengthBefore() != current.text().length()) {
            return Optional.empty();
        }
        var change = Change.of(current.text(), step.forward());
        var undone = new ArrayList<>(undo);
        undone.add(step);
        var edit = at(current, change, step.anchorAfter(), step.caretAfter());
        return Optional.of(new Moved(new History(undone, redo.subList(0, redo.size() - 1), Double.NEGATIVE_INFINITY, document),
                edit, change));
    }

    private static TextEdit at(TextEdit current, Change change, int anchor, int caret) {
        var text = change.after();
        return new TextEdit(text, Math.min(anchor, text.length()), Math.min(caret, text.length()), Optional.empty(),
                current.multiline());
    }
}
