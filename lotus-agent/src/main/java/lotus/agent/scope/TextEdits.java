package lotus.agent.scope;

import java.util.List;
import java.util.Objects;

/**
 * Applies a list of exact-text replacements to one text, in order: each edit works on the result of the one
 * before it, and the whole list is all or nothing. Pure (FP core): no file, no clock, no shared state.
 */
final class TextEdits {

    private TextEdits() {
    }

    /** The outcome of {@link #apply}: the new text, or the reason the first failing edit could not apply. */
    sealed interface Applied permits Applied.Done, Applied.Failed {

        /**
         * The edited text.
         *
         * @param text         the text after the last edit
         * @param replacements how many occurrences were replaced, over all edits
         */
        record Done(String text, int replacements) implements Applied {
            public Done {
                Objects.requireNonNull(text, "text");
            }
        }

        /**
         * A failed edit: nothing is written.
         *
         * @param edit   the failing edit's number, from 1
         * @param reason what is wrong with it, with the count or file detail needed to fix it
         */
        record Failed(int edit, String reason) implements Applied {
            public Failed {
                Objects.requireNonNull(reason, "reason");
            }
        }
    }

    /**
     * Applies {@code edits} to {@code text} in order.
     *
     * @param text  the text before the first edit
     * @param edits the replacements, in order; must not be empty
     * @return the text after the last edit, or the first failing edit
     * @throws NullPointerException if an argument is null or an edit has a null string
     */
    static Applied apply(String text, List<ProjectTools.Edit> edits) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(edits, "edits");
        if (edits.isEmpty()) {
            return new Applied.Failed(0, "no edits given: edits must list at least one replacement");
        }
        var current = text;
        int replacements = 0;
        for (int i = 0; i < edits.size(); i++) {
            var edit = edits.get(i);
            var number = i + 1;
            Objects.requireNonNull(edit, "edit");
            var oldString = Objects.requireNonNull(edit.old_string(), "old_string");
            var newString = Objects.requireNonNull(edit.new_string(), "new_string");
            if (oldString.equals(newString)) {
                return new Applied.Failed(number, "old_string equals new_string, so the edit changes nothing");
            }
            int count = occurrences(current, oldString);
            boolean all = Boolean.TRUE.equals(edit.replace_all());
            if (count == 0) {
                return new Applied.Failed(number, "old_string not found");
            }
            if (count > 1 && !all) {
                return new Applied.Failed(number, "old_string occurs " + count
                        + " times; add context or set replace_all");
            }
            if (all) {
                current = current.replace(oldString, newString);
                replacements += count;
            } else {
                int at = current.indexOf(oldString);
                current = current.substring(0, at) + newString + current.substring(at + oldString.length());
                replacements++;
            }
        }
        return new Applied.Done(current, replacements);
    }

    /** How many times {@code part} occurs in {@code text}, not overlapping; 0 for an empty part. */
    static int occurrences(String text, String part) {
        if (part.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            n++;
        }
        return n;
    }
}
