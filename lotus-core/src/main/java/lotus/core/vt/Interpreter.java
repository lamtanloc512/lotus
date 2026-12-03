package lotus.core.vt;

import java.util.Arrays;
import java.util.List;

/**
 * Applies actions to a working copy of a {@link Screen}. Mutable and private to one {@code apply} or
 * {@code resize}; rows are written only when this interpreter's token owns them, so rows shared with
 * earlier screens are copied first.
 */
final class Interpreter {

    private static final String GRAPHICS = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·";
    private static final int G0_GRAPHICS = 1, G1_GRAPHICS = 2, SHIFTED = 4;

    private Screen s;
    private final Object token = new Object();
    private final StringBuilder reply = new StringBuilder();

    private Interpreter(Screen work) {
        this.s = work;
    }

    static Screen.Applied run(Screen from, List<? extends VtAction> actions) {
        var in = new Interpreter(new Screen(from));
        for (var a : actions) {
            in.apply(a);
        }
        in.clamp();
        return new Screen.Applied(in.s, in.reply.toString());
    }

    static Screen resize(Screen from, int cols, int rows) {
        if (from.cols == cols && from.rows == rows) {
            return from;
        }
        var in = new Interpreter(new Screen(from));
        in.resizeBuffer(cols, rows);
        if (in.s.primary != null) {
            var alt = in.s;
            in.s = new Screen(alt.primary);
            in.resizeBuffer(cols, rows);
            alt.primary = in.s;
            in.s = alt;
        }
        in.clamp();
        return in.s;
    }

    private void apply(VtAction a) {
        switch (a) {
            case VtAction.Print p -> print(p.text());
            case VtAction.Execute e -> execute(e.control());
            case VtAction.Csi c -> csi(c);
            case VtAction.Osc o -> osc(o);
            case VtAction.Esc e -> esc(e);
        }
    }

    private void clamp() {
        s.row = Math.max(0, Math.min(s.row, s.rows - 1));
        s.col = Math.max(0, Math.min(s.col, s.cols - 1));
    }

    private boolean mode(Mode m) {
        return (s.modes & m.bit) != 0;
    }

    private long erase() {
        return Attrs.erased(s.pen);
    }

    private Line lineW(int r) {
        Line l = s.lines[r];
        if (l.owner != token) {
            l = l.copy(token);
            s.lines[r] = l;
        }
        return l;
    }

    private Line fresh() {
        return new Line(s.cols, token, erase());
    }

    private void print(String text) {
        for (int i = 0, n = text.length(); i < n; ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            printCp(cp);
        }
    }

    private void printCp(int cp) {
        s.lastChar = cp;
        int width;
        if (cp < 0x7F) {
            int set = s.charsets;
            boolean graphics = (set & SHIFTED) != 0 ? (set & G1_GRAPHICS) != 0 : (set & G0_GRAPHICS) != 0;
            if (graphics && cp >= 0x5F) {
                cp = GRAPHICS.charAt(cp - 0x5F);
            }
            width = 1;
        } else {
            width = Widths.of(cp);
        }
        int joining = s.join;
        s.join = 0;
        if (width == 0) {
            attachMark(cp);
            if (cp == 0x200D) {
                s.join = 1; // a zero width joiner: the next pictograph is part of this one (👩‍👩‍👧)
            } else if (cp == 0xFE0F) {
                widenForEmoji();
            }
            return;
        }
        if (joining == 1 && Character.isExtendedPictographic(cp) || joining == 2 && regional(cp)) {
            attachMark(cp);
            return;
        }
        if (regional(cp)) {
            s.join = 2; // a flag is two regional indicators in one wide cell
        }
        boolean autowrap = mode(Mode.AUTOWRAP);
        if (s.wrapPending) {
            if (autowrap) {
                wrapLine();
            } else {
                s.wrapPending = false;
            }
        }
        if (width == 2) {
            if (s.cols < 2) {
                return;
            }
            if (s.col == s.cols - 1) {
                if (!autowrap) {
                    return;
                }
                lineW(s.row).padded = true;
                wrapLine();
            }
        }
        Line l = lineW(s.row);
        if (mode(Mode.INSERT)) {
            l.insertBlank(s.col, width, erase());
        }
        l.put(s.col, cp, width, s.pen);
        l.link(s.col, width, s.link);
        s.col += width;
        if (s.col >= s.cols) {
            s.col = s.cols - 1;
            s.wrapPending = autowrap;
        }
    }

    private static boolean regional(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    /**
     * A variation selector 16 asks for the emoji look of the character before: one that was narrow (❤, ☺) takes two
     * cells, as wide emoji do, when the cell after it is free to take.
     */
    private void widenForEmoji() {
        if (s.wrapPending || s.col < 1 || s.col >= s.cols) {
            return;
        }
        int base = s.col - 1;
        Line l = lineW(s.row);
        int code = l.code(base);
        if (code == Line.TAIL || l.widthAt(base) != 1) {
            return;
        }
        l.put(s.col, ' ', 1, l.attr(base));
        l.cps[s.col] = Line.TAIL;
        s.col++;
        if (s.col >= s.cols) {
            s.col = s.cols - 1;
            s.wrapPending = mode(Mode.AUTOWRAP);
        }
    }

    private void attachMark(int mark) {
        int target = s.wrapPending ? s.col : s.col - 1;
        if (target < 0) {
            return;
        }
        Line l = lineW(s.row);
        if (l.isTail(target)) {
            target--;
        }
        if (target >= 0) {
            l.append(target, mark);
        }
    }

    private void wrapLine() {
        lineW(s.row).wrapped = true;
        s.col = 0;
        s.wrapPending = false;
        index();
    }

    private void index() {
        if (s.row == s.bottom) {
            scrollUp(s.top, s.bottom, 1, s.top == 0);
        } else if (s.row < s.rows - 1) {
            s.row++;
        }
    }

    private void reverseIndex() {
        if (s.row == s.top) {
            scrollDown(s.top, s.bottom, 1);
        } else if (s.row > 0) {
            s.row--;
        }
    }

    /** Removes {@code n} rows at {@code from} and adds blank ones at {@code to}. */
    private void scrollUp(int from, int to, int n, boolean keep) {
        n = Math.min(n, to - from + 1);
        if (n <= 0) {
            return;
        }
        if (keep && s.primary == null) {
            for (int i = 0; i < n; i++) {
                pushScrollback(s.lines[from + i]);
            }
        }
        var gone = n <= 8 ? java.util.Arrays.copyOfRange(s.lines, from, from + n) : null;
        System.arraycopy(s.lines, from + n, s.lines, from, to - from + 1 - n);
        for (int i = to - n + 1; i <= to; i++) {
            var old = gone == null ? null : gone[i - (to - n + 1)];
            s.lines[i] = old != null && old.owner == token && old.cols == s.cols ? old.reset(erase()) : fresh();
        }
    }

    private void scrollDown(int from, int to, int n) {
        n = Math.min(n, to - from + 1);
        if (n <= 0) {
            return;
        }
        System.arraycopy(s.lines, from, s.lines, from + n, to - from + 1 - n);
        for (int i = from; i < from + n; i++) {
            s.lines[i] = fresh();
        }
    }

    private void pushScrollback(Line row) {
        if (s.limit == 0) {
            return;
        }
        s.scrolledOff++;
        Line l = row.frozen();
        if (s.ringOwner != token || s.ring == null) {
            int cap = s.ring == null ? 0 : s.ring.length;
            var copy = new Line[cap];
            for (int i = 0; i < s.ringSize; i++) {
                copy[i] = s.ring[(s.ringHead + i) % cap];
            }
            s.ring = copy;
            s.ringHead = 0;
            s.ringOwner = token;
        }
        if (s.ringSize < s.limit) {
            int cap = s.ring.length;
            if (s.ringSize == cap) {
                int bigger = Math.min(s.limit, Math.max(16, cap * 2));
                var grown = new Line[bigger];
                for (int i = 0; i < s.ringSize; i++) {
                    grown[i] = s.ring[(s.ringHead + i) % cap];
                }
                s.ring = grown;
                s.ringHead = 0;
            }
            s.ring[(s.ringHead + s.ringSize) % s.ring.length] = l;
            s.ringSize++;
        } else {
            s.ring[s.ringHead] = l;
            s.ringHead = (s.ringHead + 1) % s.ring.length;
        }
    }

    private void clearScrollback() {
        s.ring = null;
        s.ringHead = 0;
        s.ringSize = 0;
        s.ringOwner = token;
    }

    private void execute(int c) {
        switch (c) {
            case 0x07 -> s.bells++;
            case 0x08 -> {
                s.col = Math.max(0, s.col - 1);
                s.wrapPending = false;
            }
            case 0x09 -> horizontalTab(1);
            case 0x0A, 0x0B, 0x0C -> lineFeed();
            case 0x0D -> {
                s.col = 0;
                s.wrapPending = false;
            }
            case 0x0E -> s.charsets |= SHIFTED;
            case 0x0F -> s.charsets &= ~SHIFTED;
            case 0x84 -> {
                s.wrapPending = false;
                index();
            }
            case 0x85 -> {
                s.col = 0;
                s.wrapPending = false;
                index();
            }
            case 0x88 -> s.tabs[s.col] = true;
            case 0x8D -> {
                s.wrapPending = false;
                reverseIndex();
            }
            default -> {
            }
        }
    }

    private void lineFeed() {
        s.wrapPending = false;
        index();
        if (mode(Mode.NEWLINE)) {
            s.col = 0;
        }
    }

    private void horizontalTab(int n) {
        for (; n > 0; n--) {
            int c = s.col + 1;
            while (c < s.cols - 1 && !s.tabs[c]) {
                c++;
            }
            s.col = Math.min(c, s.cols - 1);
        }
        s.wrapPending = false;
    }

    private void backTab(int n) {
        for (; n > 0; n--) {
            int c = s.col - 1;
            while (c > 0 && !s.tabs[c]) {
                c--;
            }
            s.col = Math.max(c, 0);
        }
        s.wrapPending = false;
    }

    private void esc(VtAction.Esc e) {
        String im = e.intermediates();
        int f = e.finish();
        if (im.isEmpty()) {
            switch (f) {
                case '7' -> saveCursor();
                case '8' -> restoreCursor();
                case 'D' -> execute(0x84);
                case 'E' -> execute(0x85);
                case 'M' -> execute(0x8D);
                case 'H' -> execute(0x88);
                case 'c' -> reset();
                case '=' -> s.modes |= Mode.APP_KEYPAD.bit;
                case '>' -> s.modes &= ~Mode.APP_KEYPAD.bit;
                default -> {
                }
            }
        } else if (im.equals("(") || im.equals(")")) {
            int bit = im.equals("(") ? G0_GRAPHICS : G1_GRAPHICS;
            s.charsets = f == '0' ? s.charsets | bit : s.charsets & ~bit;
        } else if (im.equals("#") && f == '8') {
            s.top = 0;
            s.bottom = s.rows - 1;
            for (int r = 0; r < s.rows; r++) {
                var l = new Line(s.cols, token, 0);
                l.fill('E');
                s.lines[r] = l;
            }
            s.row = 0;
            s.col = 0;
            s.wrapPending = false;
        }
    }

    private void reset() {
        int limit = s.primary != null ? s.primary.limit : s.limit;
        s = new Screen(Screen.blank(s.cols, s.rows, limit));
    }

    private void softReset() {
        s.pen = 0;
        s.modes = s.modes & ~(Mode.ORIGIN.bit | Mode.INSERT.bit | Mode.APP_CURSOR_KEYS.bit | Mode.APP_KEYPAD.bit)
                | Mode.AUTOWRAP.bit | Mode.CURSOR_VISIBLE.bit;
        s.top = 0;
        s.bottom = s.rows - 1;
        s.saved = null;
        s.charsets = 0;
        s.wrapPending = false;
    }

    private void saveCursor() {
        s.saved = new Screen.Saved(s.row, s.col, s.wrapPending, s.pen, s.charsets, mode(Mode.ORIGIN));
    }

    private void restoreCursor() {
        var v = s.saved;
        if (v == null) {
            s.row = 0;
            s.col = 0;
            s.wrapPending = false;
            s.pen = 0;
            s.charsets = 0;
            s.modes &= ~Mode.ORIGIN.bit;
            return;
        }
        s.row = Math.min(v.row(), s.rows - 1);
        s.col = Math.min(v.col(), s.cols - 1);
        s.wrapPending = v.wrapPending() && s.col == s.cols - 1;
        s.pen = v.pen();
        s.charsets = v.charsets();
        s.modes = v.origin() ? s.modes | Mode.ORIGIN.bit : s.modes & ~Mode.ORIGIN.bit;
    }

    private void osc(VtAction.Osc o) {
        switch (o.command()) {
            case 0, 2 -> s.title = o.data();
            case 7 -> s.cwd = o.data();
            case 8 -> { // OSC 8 ; params ; URI: the text that follows links to URI, until an empty URI
                int semi = o.data().indexOf(';');
                String uri = semi < 0 ? "" : o.data().substring(semi + 1);
                s.link = uri.isEmpty() ? null : uri;
            }
            case 52 -> { // OSC 52 ; selection ; base64: write the clipboard ("?" asks to read it, never answered)
                int semi = o.data().indexOf(';');
                String data = semi < 0 ? o.data() : o.data().substring(semi + 1);
                if (!data.equals("?")) {
                    try {
                        s.clipboard = new String(java.util.Base64.getMimeDecoder().decode(data),
                                java.nio.charset.StandardCharsets.UTF_8);
                        s.clipboards++;
                    } catch (IllegalArgumentException e) {
                        // not base64: nothing to write
                    }
                }
            }
            default -> {
            }
        }
    }

    private void csi(VtAction.Csi c) {
        int f = c.finish();
        if (!c.intermediates().isEmpty()) {
            if (c.intermediates().equals(" ") && f == 'q') {
                s.cursorStyle = Math.min(c.param(0, 0), 6);
            } else if (c.intermediates().equals("!") && f == 'p') {
                softReset();
            } else if (c.intermediates().equals("$") && f == 'p' && (c.marker() == 0 || c.marker() == '?')) {
                int p = c.param(0, 0);
                reply.append(c.marker() == '?' ? "\u001b[?" : "\u001b[").append(p).append(';')
                        .append(modeState(p, c.marker() == '?')).append("$y");
            }
            return;
        }
        switch (c.marker()) {
            case 0 -> plainCsi(c, f);
            case '?' -> privateCsi(c, f);
            case '>' -> {
                if (f == 'c') {
                    reply.append("\u001b[>0;0;0c");
                }
            }
            default -> {
            }
        }
    }

    private void privateCsi(VtAction.Csi c, int f) {
        switch (f) {
            case 'h', 'l' -> {
                for (int p : c.params()) {
                    setPrivateMode(p, f == 'h');
                }
            }
            case 'n' -> {
                if (c.param(0, 0) == 6) {
                    reply.append("\u001b[?").append(reportRow()).append(';').append(s.col + 1).append('R');
                }
            }
            default -> {
            }
        }
    }

    private int reportRow() {
        return (mode(Mode.ORIGIN) ? s.row - s.top : s.row) + 1;
    }

    private void plainCsi(VtAction.Csi c, int f) {
        int n = c.param(0, 1);
        switch (f) {
            case 'A' -> moveRows(-n);
            case 'B', 'e' -> moveRows(n);
            case 'C', 'a' -> moveCol(s.col + n);
            case 'D' -> moveCol(s.col - n);
            case 'E' -> {
                moveRows(n);
                moveCol(0);
            }
            case 'F' -> {
                moveRows(-n);
                moveCol(0);
            }
            case 'G', '`' -> moveCol(n - 1);
            case 'H', 'f' -> moveTo(c.param(0, 1) - 1, c.param(1, 1) - 1);
            case 'd' -> moveTo(n - 1, s.col);
            case 'I' -> horizontalTab(n);
            case 'Z' -> backTab(n);
            case 'J' -> eraseDisplay(c.param(0, 0));
            case 'K' -> eraseLine(c.param(0, 0));
            case 'L' -> insertLines(n);
            case 'M' -> deleteLines(n);
            case '@' -> editChars(n, true);
            case 'P' -> editChars(n, false);
            case 'X' -> {
                lineW(s.row).clear(s.col, s.col + n, erase());
                s.wrapPending = false;
            }
            case 'S' -> scrollUp(s.top, s.bottom, n, s.top == 0);
            case 'T' -> {
                if (c.params().size() <= 1) {
                    scrollDown(s.top, s.bottom, n);
                }
            }
            case 'b' -> {
                if (s.lastChar > 0) {
                    for (int i = Math.min(n, s.cols * s.rows); i > 0; i--) {
                        printCp(s.lastChar);
                    }
                }
            }
            case 'g' -> {
                int p = c.param(0, 0);
                if (p == 0) {
                    s.tabs[s.col] = false;
                } else if (p == 3) {
                    Arrays.fill(s.tabs, false);
                }
            }
            case 'h', 'l' -> {
                for (int p : c.params()) {
                    if (p == 4) {
                        setMode(Mode.INSERT, f == 'h');
                    } else if (p == 20) {
                        setMode(Mode.NEWLINE, f == 'h');
                    }
                }
            }
            case 'm' -> sgr(c);
            case 'n' -> {
                int p = c.param(0, 0);
                if (p == 5) {
                    reply.append("\u001b[0n");
                } else if (p == 6) {
                    reply.append("\u001b[").append(reportRow()).append(';').append(s.col + 1).append('R');
                }
            }
            case 'c' -> {
                if (c.param(0, 0) == 0) {
                    reply.append("\u001b[?62;22c");
                }
            }
            case 'r' -> {
                int t = c.param(0, 1);
                int b = Math.min(c.param(1, s.rows), s.rows);
                if (t < b) {
                    s.top = t - 1;
                    s.bottom = b - 1;
                    homeCursor();
                }
            }
            case 's' -> {
                if (c.params().isEmpty()) {
                    saveCursor();
                }
            }
            case 'u' -> restoreCursor();
            default -> {
            }
        }
    }

    /** DECRQM's answer for mode {@code p}: 1 set, 2 reset, 0 a mode this terminal does not know. */
    private int modeState(int p, boolean priv) {
        if (priv && (p == 47 || p == 1047 || p == 1049)) {
            return s.primary != null ? 1 : 2;
        }
        Mode m = priv ? switch (p) {
            case 1 -> Mode.APP_CURSOR_KEYS;
            case 5 -> Mode.REVERSE_VIDEO;
            case 6 -> Mode.ORIGIN;
            case 7 -> Mode.AUTOWRAP;
            case 25 -> Mode.CURSOR_VISIBLE;
            case 1000 -> Mode.MOUSE_PRESS;
            case 1002 -> Mode.MOUSE_DRAG;
            case 1003 -> Mode.MOUSE_ANY;
            case 1004 -> Mode.FOCUS_EVENTS;
            case 1006 -> Mode.MOUSE_SGR;
            case 1007 -> Mode.ALTERNATE_SCROLL;
            case 2004 -> Mode.BRACKETED_PASTE;
            case 2026 -> Mode.SYNC_OUTPUT;
            default -> null;
        } : switch (p) {
            case 4 -> Mode.INSERT;
            case 20 -> Mode.NEWLINE;
            default -> null;
        };
        return m == null ? 0 : mode(m) ? 1 : 2;
    }

    private void homeCursor() {
        moveTo(0, 0);
    }

    private void setMode(Mode m, boolean on) {
        s.modes = on ? s.modes | m.bit : s.modes & ~m.bit;
    }

    private void setPrivateMode(int p, boolean on) {
        switch (p) {
            case 1 -> setMode(Mode.APP_CURSOR_KEYS, on);
            case 5 -> setMode(Mode.REVERSE_VIDEO, on);
            case 6 -> {
                setMode(Mode.ORIGIN, on);
                homeCursor();
            }
            case 7 -> {
                setMode(Mode.AUTOWRAP, on);
                if (!on) {
                    s.wrapPending = false;
                }
            }
            case 25 -> setMode(Mode.CURSOR_VISIBLE, on);
            case 47, 1047 -> {
                if (on) {
                    enterAlt(false);
                } else {
                    leaveAlt();
                }
            }
            case 1048 -> {
                if (on) {
                    saveCursor();
                } else {
                    restoreCursor();
                }
            }
            case 1049 -> {
                if (on) {
                    enterAlt(true);
                } else {
                    leaveAlt();
                }
            }
            case 1000 -> setMode(Mode.MOUSE_PRESS, on);
            case 1002 -> setMode(Mode.MOUSE_DRAG, on);
            case 1003 -> setMode(Mode.MOUSE_ANY, on);
            case 1004 -> setMode(Mode.FOCUS_EVENTS, on);
            case 1006 -> setMode(Mode.MOUSE_SGR, on);
            case 1007 -> setMode(Mode.ALTERNATE_SCROLL, on);
            case 2004 -> setMode(Mode.BRACKETED_PASTE, on);
            case 2026 -> setMode(Mode.SYNC_OUTPUT, on);
            default -> {
            }
        }
    }

    private void enterAlt(boolean restore) {
        if (s.primary != null) {
            return;
        }
        var stash = s;
        var alt = new Screen(stash);
        var empty = new Line(alt.cols, null, 0);
        Arrays.fill(alt.lines, empty);
        alt.ring = null;
        alt.ringHead = 0;
        alt.ringSize = 0;
        alt.limit = 0;
        alt.top = 0;
        alt.bottom = alt.rows - 1;
        alt.saved = null;
        alt.primary = stash;
        alt.restoreCursor = restore;
        s = alt;
    }

    private void leaveAlt() {
        if (s.primary == null) {
            return;
        }
        var alt = s;
        var p = new Screen(alt.primary);
        p.modes = alt.modes;
        p.title = alt.title;
        p.cursorStyle = alt.cursorStyle;
        if (!alt.restoreCursor) {
            p.row = alt.row;
            p.col = alt.col;
            p.wrapPending = alt.wrapPending;
            p.pen = alt.pen;
            p.charsets = alt.charsets;
        }
        s = p;
    }

    private void moveRows(int delta) {
        s.wrapPending = false;
        if (delta < 0) {
            int limit = s.row >= s.top ? s.top : 0;
            s.row = Math.max(limit, s.row + delta);
        } else {
            int limit = s.row <= s.bottom ? s.bottom : s.rows - 1;
            s.row = Math.min(limit, s.row + delta);
        }
    }

    private void moveCol(int c) {
        s.col = Math.max(0, Math.min(c, s.cols - 1));
        s.wrapPending = false;
    }

    private void moveTo(int r, int c) {
        if (mode(Mode.ORIGIN)) {
            s.row = Math.max(s.top, Math.min(r + s.top, s.bottom));
        } else {
            s.row = Math.max(0, Math.min(r, s.rows - 1));
        }
        moveCol(c);
    }

    private void eraseDisplay(int mode) {
        long e = erase();
        s.wrapPending = false;
        switch (mode) {
            case 0 -> {
                lineW(s.row).clear(s.col, s.cols, e);
                for (int r = s.row + 1; r < s.rows; r++) {
                    s.lines[r] = fresh();
                }
            }
            case 1 -> {
                for (int r = 0; r < s.row; r++) {
                    s.lines[r] = fresh();
                }
                lineW(s.row).clear(0, s.col + 1, e);
            }
            case 2 -> {
                for (int r = 0; r < s.rows; r++) {
                    s.lines[r] = fresh();
                }
            }
            case 3 -> clearScrollback();
            default -> {
            }
        }
    }

    private void eraseLine(int mode) {
        long e = erase();
        switch (mode) {
            case 0 -> lineW(s.row).clear(s.col, s.cols, e);
            case 1 -> lineW(s.row).clear(0, s.col + 1, e);
            case 2 -> s.lines[s.row] = fresh();
            default -> {
            }
        }
        s.wrapPending = false;
    }

    private void insertLines(int n) {
        if (s.row < s.top || s.row > s.bottom) {
            return;
        }
        scrollDown(s.row, s.bottom, n);
        moveCol(0);
    }

    private void deleteLines(int n) {
        if (s.row < s.top || s.row > s.bottom) {
            return;
        }
        scrollUp(s.row, s.bottom, n, false);
        moveCol(0);
    }

    private void editChars(int n, boolean insert) {
        Line l = lineW(s.row);
        if (insert) {
            l.insertBlank(s.col, n, erase());
        } else {
            l.deleteChars(s.col, n, erase());
        }
        s.wrapPending = false;
    }

    private void sgr(VtAction.Csi c) {
        var ps = c.params();
        int n = ps.size();
        if (n == 0) {
            s.pen = 0;
            return;
        }
        long pen = s.pen;
        for (int i = 0; i < n; i++) {
            int p = ps.get(i);
            switch (p) {
                case 0 -> pen = 0;
                case 1 -> pen = Attrs.setFlag(pen, Attrs.BOLD, true);
                case 2 -> pen = Attrs.setFlag(pen, Attrs.FAINT, true);
                case 3 -> pen = Attrs.setFlag(pen, Attrs.ITALIC, true);
                case 4 -> {
                    boolean on = true;
                    if (i + 1 < n && (c.subMask() >> i + 1 & 1) != 0) {
                        on = ps.get(i + 1) != 0;
                        i++;
                    }
                    pen = Attrs.setFlag(pen, Attrs.UNDERLINE, on);
                }
                case 5, 6 -> pen = Attrs.setFlag(pen, Attrs.BLINK, true);
                case 7 -> pen = Attrs.setFlag(pen, Attrs.INVERSE, true);
                case 8 -> pen = Attrs.setFlag(pen, Attrs.INVISIBLE, true);
                case 9 -> pen = Attrs.setFlag(pen, Attrs.STRIKE, true);
                case 21 -> pen = Attrs.setFlag(pen, Attrs.UNDERLINE, true);
                case 22 -> pen = Attrs.setFlag(Attrs.setFlag(pen, Attrs.BOLD, false), Attrs.FAINT, false);
                case 23 -> pen = Attrs.setFlag(pen, Attrs.ITALIC, false);
                case 24 -> pen = Attrs.setFlag(pen, Attrs.UNDERLINE, false);
                case 25 -> pen = Attrs.setFlag(pen, Attrs.BLINK, false);
                case 27 -> pen = Attrs.setFlag(pen, Attrs.INVERSE, false);
                case 28 -> pen = Attrs.setFlag(pen, Attrs.INVISIBLE, false);
                case 29 -> pen = Attrs.setFlag(pen, Attrs.STRIKE, false);
                case 39 -> pen = Attrs.setFg(pen, 0);
                case 49 -> pen = Attrs.setBg(pen, 0);
                case 38, 48, 58 -> {
                    int[] got = extendedColour(c, i);
                    i = got[1];
                    if (got[0] >= 0 && p != 58) {
                        pen = p == 38 ? Attrs.setFg(pen, got[0]) : Attrs.setBg(pen, got[0]);
                    }
                }
                default -> {
                    if (p >= 30 && p <= 37) {
                        pen = Attrs.setFg(pen, 1 << 24 | p - 30);
                    } else if (p >= 40 && p <= 47) {
                        pen = Attrs.setBg(pen, 1 << 24 | p - 40);
                    } else if (p >= 90 && p <= 97) {
                        pen = Attrs.setFg(pen, 1 << 24 | p - 90 + 8);
                    } else if (p >= 100 && p <= 107) {
                        pen = Attrs.setBg(pen, 1 << 24 | p - 100 + 8);
                    }
                }
            }
        }
        s.pen = pen;
    }

    /** Reads the colour that follows a 38, 48 or 58 at {@code i}: {@code {packed or -1, index of the last parameter used}}. */
    private static int[] extendedColour(VtAction.Csi c, int i) {
        var ps = c.params();
        int n = ps.size();
        int mask = c.subMask();
        int j = i + 1;
        if (j >= n) {
            return new int[] {-1, i};
        }
        if ((mask >> j & 1) != 0) {
            int end = j;
            while (end < n && (mask >> end & 1) != 0) {
                end++;
            }
            int kind = ps.get(j);
            int k = end - j;
            if (kind == 5 && k >= 2) {
                return new int[] {1 << 24 | Math.min(ps.get(j + 1), 255), end - 1};
            }
            if (kind == 2 && k >= 4) {
                return new int[] {rgb(ps, k >= 5 ? j + 2 : j + 1), end - 1};
            }
            return new int[] {-1, end - 1};
        }
        int kind = ps.get(j);
        if (kind == 5) {
            return j + 1 < n ? new int[] {1 << 24 | Math.min(ps.get(j + 1), 255), j + 1} : new int[] {-1, n - 1};
        }
        if (kind == 2) {
            return j + 3 < n ? new int[] {rgb(ps, j + 1), j + 3} : new int[] {-1, n - 1};
        }
        return new int[] {-1, i};
    }

    private static int rgb(List<Integer> ps, int at) {
        return 2 << 24 | Math.min(ps.get(at), 255) << 16 | Math.min(ps.get(at + 1), 255) << 8
                | Math.min(ps.get(at + 2), 255);
    }

    /**
     * The primary screen at a new size, as modern terminals resize it: the scrollback and the rows up to the cursor
     * (or the last that holds something) are wrapped again at the new width ({@link Reflow}), and the screen shows the
     * last rows of the result, so the prompt stays at the bottom where it was; growing taller brings rows back from
     * the scrollback. The cursor keeps its character.
     */
    private void reflowBuffer(int cols, int rows) {
        int oldRing = s.ringSize;
        int last = s.row;
        for (int r = s.rows - 1; r > s.row; r--) {
            if (!s.lines[r].isBlank()) {
                last = r;
                break;
            }
        }
        var all = new java.util.ArrayList<Line>(oldRing + last + 1);
        for (int i = 0; i < oldRing; i++) {
            all.add(s.ring[(s.ringHead + i) % s.ring.length]);
        }
        for (int r = 0; r <= last; r++) {
            all.add(s.lines[r]);
        }
        var wrapped = Reflow.wrap(all, oldRing + s.row, s.col, s.wrapPending, cols, token);
        var out = wrapped.rows();
        int total = out.size();
        int top = Math.max(0, Math.max(total - rows, wrapped.cursorRow() - rows + 1));
        top = Math.min(top, wrapped.cursorRow());
        long dropped = s.scrolledOff - oldRing;
        s.ring = null;
        s.ringHead = 0;
        s.ringSize = 0;
        s.ringOwner = token;
        for (int i = Math.max(0, top - s.limit); i < top; i++) {
            pushScrollback(out.get(i));
        }
        s.scrolledOff = dropped + top;
        var lines = new Line[rows];
        for (int r = 0; r < rows; r++) {
            lines[r] = top + r < total ? out.get(top + r) : new Line(cols, token, 0);
        }
        var tabs = java.util.Arrays.copyOf(s.tabs, cols);
        Screen.defaultTabs(cols, Math.min(s.cols, cols), tabs);
        s.tabs = tabs;
        s.lines = lines;
        s.cols = cols;
        s.rows = rows;
        s.row = wrapped.cursorRow() - top;
        s.col = wrapped.cursorCol();
        s.wrapPending = wrapped.pending() && mode(Mode.AUTOWRAP);
        s.top = 0;
        s.bottom = rows - 1;
        clamp();
    }

    private void resizeBuffer(int cols, int rows) {
        if (s.primary == null) {
            reflowBuffer(cols, rows);
            return;
        }
        int oldRows = s.rows;
        var old = s.lines;
        var out = new Line[rows];
        int dropped = 0;
        if (rows < oldRows) {
            int excess = oldRows - rows;
            int blank = 0;
            while (blank < excess && oldRows - 1 - blank > s.row && old[oldRows - 1 - blank].isBlank()) {
                blank++;
            }
            dropped = excess - blank;
            for (int i = 0; i < dropped; i++) {
                pushScrollback(old[i]);
            }
            System.arraycopy(old, dropped, out, 0, rows);
        } else {
            System.arraycopy(old, 0, out, 0, oldRows);
            for (int i = oldRows; i < rows; i++) {
                out[i] = new Line(cols, token, 0);
            }
        }
        if (cols != s.cols) {
            for (int i = 0; i < rows; i++) {
                out[i] = out[i].resized(cols, token);
            }
            var tabs = Arrays.copyOf(s.tabs, cols);
            Screen.defaultTabs(cols, s.cols, tabs);
            s.tabs = tabs;
            s.wrapPending = false;
        }
        s.lines = out;
        s.cols = cols;
        s.rows = rows;
        s.row = Math.max(0, s.row - dropped);
        s.top = 0;
        s.bottom = rows - 1;
        clamp();
    }
}
