package lotus.core.vt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Paul Williams' DEC ANSI parser (the VT500 state machine) over bytes, with a UTF-8 decoder in front of it.
 * A value: {@link #feed} returns the actions found and the parser to continue with, so a sequence or a
 * character split across two chunks resumes where it stopped.
 *
 * <p>Laws:
 * <ul>
 *   <li>Chunking: for any split of a stream, the actions of the chunks in order equal the actions of the
 *       whole stream, once adjacent {@link VtAction.Print}s are merged.
 *   <li>Totality: any byte sequence parses, with no exception.
 *   <li>Every {@code Print} text is valid Unicode and holds no control character.
 * </ul>
 *
 * <p>Departures from Williams' tables, all to match xterm: BEL ends an OSC string; an {@code ESC} inside
 * a string ends it and starts a new escape, so {@code ESC \} (ST) arrives as a harmless {@code Esc};
 * DCS, SOS, PM and APC strings are consumed and dropped; a character above U+009F inside a control
 * sequence abandons the sequence. Invalid UTF-8 becomes U+FFFD. The machine runs on code points, so the
 * C1 controls arrive as U+0080-U+009F, never as raw bytes.
 *
 * <p>Inside, {@link #feed} copies the parser into a private mutable run and freezes it again: pure from
 * the outside, fast within.
 */
public final class VtParser {

    /** The actions found in a chunk and the parser that continues after it. */
    public record Parsed(VtParser parser, List<VtAction> actions) {
    }

    private enum State { GROUND, ESCAPE, ESC_INTERMEDIATE, CSI_ENTRY, CSI_PARAM, CSI_INTERMEDIATE, CSI_IGNORE, OSC, STRING_IGNORE }

    private static final int MAX_PARAMS = 32;
    private static final int MAX_PARAM = 65535;
    private static final int MAX_OSC = 1 << 16;
    private static final int[] NO_PARAMS = new int[0];

    /** A parser at the start of a stream. */
    public static final VtParser INITIAL = new VtParser(State.GROUND, 0, "", NO_PARAMS, 0, false, false, 0, "", false, 0, 0, 0);

    private final State state;
    private final int marker;
    private final String intermediates;
    private final int[] params;
    private final int cur;
    private final boolean inParams;
    private final boolean nextSub;
    private final int subMask;
    private final String osc;
    private final boolean oscOverflow;
    private final int utf8Cp;
    private final int utf8Need;
    private final int utf8Min;

    private VtParser(State state, int marker, String intermediates, int[] params, int cur, boolean inParams,
            boolean nextSub, int subMask, String osc, boolean oscOverflow, int utf8Cp, int utf8Need, int utf8Min) {
        this.state = state;
        this.marker = marker;
        this.intermediates = intermediates;
        this.params = params;
        this.cur = cur;
        this.inParams = inParams;
        this.nextSub = nextSub;
        this.subMask = subMask;
        this.osc = osc;
        this.oscOverflow = oscOverflow;
        this.utf8Cp = utf8Cp;
        this.utf8Need = utf8Need;
        this.utf8Min = utf8Min;
    }

    public Parsed feed(byte[] bytes) {
        return feed(bytes, 0, bytes.length);
    }

    public Parsed feed(byte[] bytes, int off, int len) {
        Objects.checkFromIndexSize(off, len, bytes.length);
        var run = new Run(this);
        run.run(bytes, off, off + len);
        return new Parsed(run.freeze(), Collections.unmodifiableList(run.out));
    }

    /** The mutable working copy of one {@link #feed}; never escapes it. */
    private static final class Run {
        final ArrayList<VtAction> out = new ArrayList<>();
        State state;
        int marker;
        StringBuilder inter = new StringBuilder();
        int[] params = new int[MAX_PARAMS];
        int nparams;
        int cur;
        boolean inParams, nextSub;
        int subMask;
        final StringBuilder osc = new StringBuilder();
        boolean oscOverflow;
        int utf8Cp, utf8Need, utf8Min;
        char[] text = new char[256];
        int textLen;

        Run(VtParser p) {
            state = p.state;
            marker = p.marker;
            inter.append(p.intermediates);
            nparams = p.params.length;
            System.arraycopy(p.params, 0, params, 0, nparams);
            cur = p.cur;
            inParams = p.inParams;
            nextSub = p.nextSub;
            subMask = p.subMask;
            osc.append(p.osc);
            oscOverflow = p.oscOverflow;
            utf8Cp = p.utf8Cp;
            utf8Need = p.utf8Need;
            utf8Min = p.utf8Min;
        }

        VtParser freeze() {
            boolean idle = state == State.GROUND && utf8Need == 0;
            if (idle) {
                return INITIAL;
            }
            return new VtParser(state, marker, inter.toString(), Arrays.copyOf(params, nparams), cur, inParams,
                    nextSub, subMask, osc.toString(), oscOverflow, utf8Cp, utf8Need, utf8Min);
        }

        void run(byte[] b, int from, int end) {
            int i = from;
            while (i < end) {
                if (state == State.GROUND && utf8Need == 0) {
                    while (i < end) {
                        int c = b[i];
                        if (c >= 0x20 && c < 0x7F) {
                            if (textLen == text.length) {
                                text = Arrays.copyOf(text, textLen * 2);
                            }
                            text[textLen++] = (char) c;
                            i++;
                        } else {
                            break;
                        }
                    }
                    if (i >= end) {
                        break;
                    }
                }
                int c = b[i++] & 0xFF;
                if (utf8Need > 0) {
                    if ((c & 0xC0) == 0x80) {
                        utf8Cp = utf8Cp << 6 | c & 0x3F;
                        if (--utf8Need == 0) {
                            int cp = utf8Cp;
                            boolean ok = cp >= utf8Min && cp <= 0x10FFFF && (cp < 0xD800 || cp > 0xDFFF);
                            step(ok ? cp : 0xFFFD);
                        }
                        continue;
                    }
                    utf8Need = 0;
                    step(0xFFFD);
                }
                if (c < 0x80) {
                    step(c);
                } else if (c < 0xC2) {
                    step(0xFFFD);
                } else if (c < 0xE0) {
                    utf8Cp = c & 0x1F;
                    utf8Need = 1;
                    utf8Min = 0x80;
                } else if (c < 0xF0) {
                    utf8Cp = c & 0x0F;
                    utf8Need = 2;
                    utf8Min = 0x800;
                } else if (c < 0xF5) {
                    utf8Cp = c & 0x07;
                    utf8Need = 3;
                    utf8Min = 0x10000;
                } else {
                    step(0xFFFD);
                }
            }
            flushText();
        }

        void flushText() {
            if (textLen > 0) {
                out.add(new VtAction.Print(new String(text, 0, textLen)));
                textLen = 0;
            }
        }

        void emit(VtAction a) {
            flushText();
            out.add(a);
        }

        void print(int cp) {
            if (textLen + 2 > text.length) {
                text = Arrays.copyOf(text, text.length * 2);
            }
            textLen += Character.toChars(cp, text, textLen);
        }

        void clear() {
            marker = 0;
            inter.setLength(0);
            nparams = 0;
            cur = 0;
            inParams = false;
            nextSub = false;
            subMask = 0;
        }

        void startOsc() {
            osc.setLength(0);
            oscOverflow = false;
            state = State.OSC;
        }

        void endOsc() {
            if (!oscOverflow) {
                emit(oscAction(osc));
            }
            osc.setLength(0);
            oscOverflow = false;
        }

        static VtAction oscAction(CharSequence s) {
            int n = s.length();
            int i = 0;
            int v = 0;
            while (i < n && i < 9 && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                v = v * 10 + s.charAt(i) - '0';
                i++;
            }
            if (i > 0 && (i == n || s.charAt(i) == ';')) {
                return new VtAction.Osc(v, i < n ? s.subSequence(i + 1, n).toString() : "");
            }
            return new VtAction.Osc(-1, s.toString());
        }

        void pushParam() {
            if (nparams < MAX_PARAMS) {
                params[nparams] = cur;
                if (nextSub) {
                    subMask |= 1 << nparams;
                }
                nparams++;
            }
            nextSub = false;
            cur = 0;
        }

        void dispatchCsi(int finish) {
            if (inParams) {
                pushParam();
            }
            var list = new ArrayList<Integer>(nparams);
            for (int i = 0; i < nparams; i++) {
                list.add(params[i]);
            }
            emit(new VtAction.Csi(marker, inter.toString(), Collections.unmodifiableList(list), subMask, finish));
            state = State.GROUND;
        }

        void step(int cp) {
            if (cp >= 0x80 && cp <= 0x9F) {
                c1(cp);
                return;
            }
            switch (cp) {
                case 0x18, 0x1A -> {
                    osc.setLength(0);
                    oscOverflow = false;
                    state = State.GROUND;
                    return;
                }
                case 0x1B -> {
                    leaveString();
                    clear();
                    state = State.ESCAPE;
                    return;
                }
                default -> {
                }
            }
            switch (state) {
                case GROUND -> ground(cp);
                case ESCAPE -> escape(cp);
                case ESC_INTERMEDIATE -> {
                    if (cp < 0x20) {
                        emit(new VtAction.Execute(cp));
                    } else if (cp <= 0x2F) {
                        inter.append((char) cp);
                    } else if (cp <= 0x7E) {
                        emit(new VtAction.Esc(inter.toString(), cp));
                        state = State.GROUND;
                    } else if (cp >= 0xA0) {
                        state = State.GROUND;
                    }
                }
                case CSI_ENTRY, CSI_PARAM -> csiParam(cp);
                case CSI_INTERMEDIATE -> {
                    if (cp < 0x20) {
                        emit(new VtAction.Execute(cp));
                    } else if (cp <= 0x2F) {
                        inter.append((char) cp);
                    } else if (cp <= 0x3F) {
                        state = State.CSI_IGNORE;
                    } else if (cp <= 0x7E) {
                        dispatchCsi(cp);
                    } else if (cp >= 0xA0) {
                        state = State.GROUND;
                    }
                }
                case CSI_IGNORE -> {
                    if (cp < 0x20) {
                        emit(new VtAction.Execute(cp));
                    } else if (cp >= 0x40 && cp <= 0x7E || cp >= 0xA0) {
                        state = State.GROUND;
                    }
                }
                case OSC -> {
                    if (cp == 0x07) {
                        endOsc();
                        state = State.GROUND;
                    } else if (cp >= 0x20 && cp != 0x7F) {
                        if (osc.length() >= MAX_OSC) {
                            oscOverflow = true;
                        } else {
                            osc.appendCodePoint(cp);
                        }
                    }
                }
                case STRING_IGNORE -> {
                }
            }
        }

        void leaveString() {
            if (state == State.OSC) {
                endOsc();
            }
        }

        void c1(int cp) {
            switch (cp) {
                case 0x90, 0x98, 0x9E, 0x9F -> {
                    leaveString();
                    state = State.STRING_IGNORE;
                }
                case 0x9B -> {
                    leaveString();
                    clear();
                    state = State.CSI_ENTRY;
                }
                case 0x9D -> {
                    leaveString();
                    startOsc();
                }
                case 0x9C -> {
                    leaveString();
                    state = State.GROUND;
                }
                default -> {
                    if (state == State.OSC || state == State.STRING_IGNORE) {
                        return;
                    }
                    emit(new VtAction.Execute(cp));
                }
            }
        }

        void ground(int cp) {
            if (cp >= 0x20 && cp != 0x7F) {
                print(cp);
            } else if (cp < 0x20) {
                emit(new VtAction.Execute(cp));
            }
        }

        void escape(int cp) {
            if (cp < 0x20) {
                emit(new VtAction.Execute(cp));
            } else if (cp <= 0x2F) {
                inter.append((char) cp);
                state = State.ESC_INTERMEDIATE;
            } else if (cp == '[') {
                state = State.CSI_ENTRY;
            } else if (cp == ']') {
                startOsc();
            } else if (cp == 'P' || cp == 'X' || cp == '^' || cp == '_') {
                state = State.STRING_IGNORE;
            } else if (cp <= 0x7E) {
                emit(new VtAction.Esc("", cp));
                state = State.GROUND;
            } else if (cp >= 0xA0) {
                state = State.GROUND;
            }
        }

        void csiParam(int cp) {
            if (cp < 0x20) {
                emit(new VtAction.Execute(cp));
            } else if (cp <= 0x2F) {
                inter.append((char) cp);
                state = State.CSI_INTERMEDIATE;
            } else if (cp <= '9') {
                cur = Math.min(cur * 10 + cp - '0', MAX_PARAM);
                inParams = true;
                state = State.CSI_PARAM;
            } else if (cp == ':' || cp == ';') {
                pushParam();
                nextSub = cp == ':';
                inParams = true;
                state = State.CSI_PARAM;
            } else if (cp <= 0x3F) {
                if (state == State.CSI_ENTRY) {
                    marker = cp;
                    state = State.CSI_PARAM;
                } else {
                    state = State.CSI_IGNORE;
                }
            } else if (cp <= 0x7E) {
                dispatchCsi(cp);
            } else if (cp >= 0xA0) {
                state = State.GROUND;
            }
        }
    }
}
