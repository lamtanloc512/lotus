package lotus.core;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The text a box shows a screen reader: the lines it shows as runs of characters, each character with its length,
 * its place and its width, the starts of its words, and the selection.
 *
 * <ul>
 *   <li><b>Runs.</b> A run is a row's text as the box holds it (tabs as tabs), ending in {@code \n} when its line
 *       goes on below, at most {@value #RUN_LIMIT} characters: a longer row is several runs. An editor gives the
 *       rows it shows, a field its value, a terminal its screen; runs are in reading order and never overlap.</li>
 *   <li><b>Characters</b> are what a caret steps over (grapheme clusters). A character's position is its caret's x
 *       from the run's left edge, as the box draws it; its width reaches the next caret, 0 for a line break.</li>
 *   <li><b>Selection.</b> {@code anchor} and {@code focus} are offsets in the box's whole text, as its editing state
 *       holds them; -1 when the box has none (a field without the focus).</li>
 * </ul>
 *
 * <p>Value type: immutable, compared by content.
 *
 * @param runs   the shown runs, in order
 * @param anchor where the selection began, -1 for none
 * @param focus  where the selection ends and the caret is, -1 for none
 */
public record AccessText(List<Run> runs, int anchor, int focus) {

    /** The most characters in one run. */
    public static final int RUN_LIMIT = 255;

    public AccessText {
        runs = List.copyOf(runs);
        if ((anchor < 0) != (focus < 0)) {
            throw new IllegalArgumentException("a selection has both ends or none: " + anchor + ".." + focus);
        }
    }

    /** Whether there is a selection or a caret. */
    public boolean hasSelection() {
        return focus >= 0;
    }

    /**
     * Where offset {@code offset} of the box's text is among the runs: {@code {run, character}}, the character
     * counted in its run, up to the run's length for its end. A position between two runs is the later run's start;
     * empty when no run holds it.
     */
    public Optional<int[]> place(int offset) {
        for (int r = 0; r < runs.size(); r++) {
            var run = runs.get(r);
            if (offset < run.start()) {
                return Optional.empty();
            }
            if (offset < run.end() || offset == run.end() && (r + 1 == runs.size()
                    || runs.get(r + 1).start() != offset)) {
                return Optional.of(new int[] {r, run.characterAt(offset)});
            }
        }
        return Optional.empty();
    }

    /** The offset in the box's text of character {@code character} of run {@code run}; empty when out of range. */
    public Optional<Integer> offset(int run, int character) {
        if (run < 0 || run >= runs.size()) {
            return Optional.empty();
        }
        var r = runs.get(run);
        if (character < 0 || character > r.lengths().length) {
            return Optional.empty();
        }
        return Optional.of(r.offset(character));
    }

    /**
     * One run: a row's characters, or part of them.
     *
     * @param start     where {@code text} begins in the box's text
     * @param text      the characters
     * @param lengths   each character's length in {@code text}'s chars; they add up to its length
     * @param positions each character's caret x, from the left of {@code bounds}
     * @param widths    each character's width
     * @param words     the characters that begin a word, ascending
     * @param bounds    where the run stands, as boxes are laid out (before the offsets of scrolling boxes)
     */
    public record Run(int start, String text, int[] lengths, float[] positions, float[] widths, int[] words,
                      Rect bounds) {

        public Run {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(bounds, "bounds");
            lengths = lengths.clone();
            positions = positions.clone();
            widths = widths.clone();
            words = words.clone();
            if (positions.length != lengths.length || widths.length != lengths.length) {
                throw new IllegalArgumentException("one position and one width per character");
            }
            if (lengths.length > RUN_LIMIT) {
                throw new IllegalArgumentException(lengths.length + " characters in a run, more than " + RUN_LIMIT);
            }
            int sum = 0;
            for (int l : lengths) {
                if (l < 1) {
                    throw new IllegalArgumentException("a character has a length");
                }
                sum += l;
            }
            if (sum != text.length()) {
                throw new IllegalArgumentException("lengths add up to " + sum + ", not " + text.length());
            }
        }

        /** Where the run ends in the box's text. */
        public int end() {
            return start + text.length();
        }

        /** How many characters it has. */
        public int characters() {
            return lengths.length;
        }

        /** Each character's length. */
        @Override
        public int[] lengths() {
            return lengths.clone();
        }

        /** Each character's caret x. */
        @Override
        public float[] positions() {
            return positions.clone();
        }

        /** Each character's width. */
        @Override
        public float[] widths() {
            return widths.clone();
        }

        /** The characters that begin a word. */
        @Override
        public int[] words() {
            return words.clone();
        }

        /** Character {@code i}'s text. */
        public String character(int i) {
            int from = offset(i) - start;
            return text.substring(from, from + lengths[i]);
        }

        /** The character at or before offset {@code offset} of the box's text, counted in the run. */
        int characterAt(int offset) {
            int at = start;
            for (int i = 0; i < lengths.length; i++) {
                if (at + lengths[i] > offset) {
                    return i;
                }
                at += lengths[i];
            }
            return lengths.length;
        }

        /** The offset in the box's text of character {@code i}. */
        int offset(int i) {
            int at = start;
            for (int k = 0; k < i; k++) {
                at += lengths[k];
            }
            return at;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Run r && start == r.start && text.equals(r.text) && bounds.equals(r.bounds)
                    && Arrays.equals(lengths, r.lengths) && Arrays.equals(positions, r.positions)
                    && Arrays.equals(widths, r.widths) && Arrays.equals(words, r.words);
        }

        @Override
        public int hashCode() {
            return Objects.hash(start, text, bounds) * 31 + Arrays.hashCode(lengths);
        }

        @Override
        public String toString() {
            return "Run[" + start + ", \"" + text.replace("\n", "\\n") + "\", " + bounds + "]";
        }
    }
}
