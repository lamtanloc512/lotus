package lotus.core.vt;

import java.util.List;

/**
 * What the parser found in the byte stream, as data. The set is closed: the {@link Screen} switches over
 * it with no default branch.
 *
 * <p>Parameters that are missing or zero are both {@code 0}, because every sequence this module knows
 * treats them alike.
 */
public sealed interface VtAction {

    /**
     * A run of printable characters, valid Unicode (bytes that were not valid UTF-8 became U+FFFD). A run
     * ends wherever the parser's input chunk ends, so one text may arrive as several {@code Print}s.
     */
    record Print(String text) implements VtAction {
    }

    /** A C0 control ({@code 0x00-0x1F}) or C1 control ({@code 0x80-0x9F}) to carry out at once. */
    record Execute(int control) implements VtAction {
    }

    /**
     * A control sequence, {@code ESC [ marker params intermediates final}.
     *
     * @param marker        {@code '?'}, {@code '>'}, {@code '='}, {@code '<'} or {@code 0} for none
     * @param intermediates the bytes {@code 0x20-0x2F} before the final byte, as in {@code "!"} or {@code " "}
     * @param params        up to 32 numbers, each 0 to 65535; colon sub-parameters are flattened in
     * @param subMask       bit {@code i} is set when {@code params[i]} followed a {@code :} instead of a {@code ;}
     * @param finish        the final byte, {@code 0x40-0x7E}
     */
    record Csi(int marker, String intermediates, List<Integer> params, int subMask, int finish) implements VtAction {

        /** Parameter {@code i}, or {@code def} when it is absent or zero. */
        public int param(int i, int def) {
            return i < params.size() && params.get(i) > 0 ? params.get(i) : def;
        }
    }

    /** An operating system command, {@code ESC ] command ; data} ended by BEL or ST; {@code command} is -1 when not a number. */
    record Osc(int command, String data) implements VtAction {
    }

    /** A short escape sequence, {@code ESC intermediates final}, such as {@code ESC 7} or {@code ESC ( 0}. */
    record Esc(String intermediates, int finish) implements VtAction {
    }
}
