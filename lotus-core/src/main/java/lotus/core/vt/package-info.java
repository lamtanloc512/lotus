/**
 * A terminal emulator with no I/O and no UI: bytes in, a screen value out. For the built-in terminal.
 *
 * <p>Three layers, each a pure value:
 * <ul>
 *   <li>{@link lotus.core.vt.VtParser} turns bytes into {@link lotus.core.vt.VtAction}s: Paul Williams' DEC
 *       ANSI state machine, with a UTF-8 decoder that survives a character split across two chunks.
 *   <li>{@link lotus.core.vt.Screen} applies actions: a grid of cells with attributes, the cursor, the
 *       scroll region, the alternate screen, the title, a bounded scrollback. It returns a new screen and
 *       shares the rows it did not touch.
 *   <li>{@link lotus.core.vt.Terminal} is the two together, with what the host needs to write back to the
 *       program ({@code reply}) and the actions of the last feed.
 * </ul>
 * The host owns the pty, the threads and the clock; it calls {@code terminal = terminal.feed(bytes)} for
 * each read and {@code terminal.resize(cols, rows)} for each window size, and writes {@code reply} to the
 * pty. Laws (all jqwik properties in {@code VtLawsTest}): any chunking of a stream gives the same screen
 * and replies; any bytes parse and apply without an exception and leave the cursor in the grid; plain text
 * reads back as itself; resize keeps the grid and the cursor sound; the alternate screen restores the
 * primary one; {@code ESC c} gives a blank screen; {@code apply} never changes its input.
 *
 * <h2>Supported</h2>
 * <p>Controls (C0, and C1 when it arrives as U+0080 to U+009F): BS, HT, LF, VT, FF, CR, SO, SI, IND, NEL,
 * HTS, RI. BEL, NUL and the rest are accepted and have no effect on the screen (BEL is in
 * {@code Terminal.actions()} for the host).
 *
 * <p>Escape sequences: {@code ESC 7} and {@code ESC 8} (DECSC and DECRC), {@code ESC D}, {@code E},
 * {@code M}, {@code H}, {@code ESC c} (RIS), {@code ESC =} and {@code ESC >} (keypad mode),
 * {@code ESC ( 0}, {@code ESC ( B}, {@code ESC ) 0}, {@code ESC ) B} (DEC line drawing in G0 and G1, with
 * SO and SI), {@code ESC # 8} (DECALN).
 *
 * <p>Control sequences: ICH {@code @}, CUU {@code A}, CUD {@code B}, CUF {@code C}, CUB {@code D}, CNL
 * {@code E}, CPL {@code F}, CHA {@code G}, CUP {@code H}, CHT {@code I}, ED {@code J} (0 to 3), EL
 * {@code K}, IL {@code L}, DL {@code M}, DCH {@code P}, SU {@code S}, SD {@code T}, ECH {@code X}, CBT
 * {@code Z}, HPA {@code `}, HPR {@code a}, REP {@code b}, VPA {@code d}, VPR {@code e}, HVP {@code f}, TBC
 * {@code g}, SM and RM {@code h} {@code l}, SGR {@code m}, DSR {@code n} (5 and 6, also {@code ?6}), DA
 * {@code c} and {@code > c}, DECSTBM {@code r}, SCOSC {@code s}, SCORC {@code u}, DECSCUSR {@code SP q},
 * DECSTR {@code ! p}.
 *
 * <p>SGR: reset, bold, faint, italic, underline (also {@code 4:n} and double underline as underline), blink,
 * inverse, invisible, strike, their resets, the 8 and 16 ANSI colours, {@code 38} and {@code 48} with
 * {@code 5;n} (256 colours) or {@code 2;r;g;b} (true colour) in the semicolon and the colon forms, and the
 * defaults {@code 39} and {@code 49}. Erasing uses the current background (back-colour erase), as xterm
 * does and as vim, less and htop rely on.
 *
 * <p>Modes (see {@link lotus.core.vt.Mode}): IRM 4, LNM 20; private 1 (application cursor keys), 5, 6
 * (origin), 7 (autowrap), 25 (cursor visible), 47, 1047 and 1049 (alternate screen), 1048, 1000, 1002, 1003,
 * 1004, 1006, 1007, 2004 (bracketed paste), 2026 (synchronized output). The screen records them; the host
 * reads {@code Screen.modes()} to encode keys and mouse events.
 *
 * <p>OSC 0 and 2 set the title. Every other OSC reaches the host through {@code Terminal.actions()}.
 *
 * <p>Text: valid UTF-8 only (a bad byte becomes U+FFFD). Wide characters (East Asian wide and emoji
 * presentation) take two cells; combining marks, ZWJ and variation selectors attach to the cell before
 * them. A wide character that does not fit at the right edge wraps whole. Autowrap uses the VT100
 * "last column" state ({@link lotus.core.vt.Cursor#pendingWrap}), as zsh, vim and ncurses expect.
 *
 * <p>Replies: DA {@code ESC [ ? 62 ; 22 c}, secondary DA {@code ESC [ > 0 ; 0 ; 0 c}, DSR 5 and 6.
 *
 * <h2>Left out</h2>
 * <ul>
 *   <li>DCS, SOS, PM and APC strings (sixel, tmux passthrough, kitty graphics, XTGETTCAP, DECRQSS) are
 *       consumed and dropped.
 *   <li>Reflow on resize: columns are cut or padded, wrapped rows stay as they are (the {@code wrapped}
 *       flag is kept for a later reflow). Growing a screen does not pull rows back from the scrollback.
 *   <li>The alternate screen's contents are not kept between two visits (mode 47 and 1047 behave like
 *       1049 without the cursor save); it has no scrollback.
 *   <li>Left and right margins (DECLRMM), double-width and double-height lines, DECCOLM, soft scroll,
 *       character sets other than ASCII and DEC line drawing (the others read as ASCII), 8-bit controls as raw bytes (UTF-8 mode only),
 *       the mouse encodings other than the SGR flag (the host encodes), OSC 4, 10 and 11 colour queries,
 *       DECRQM, XTWINOPS ({@code CSI t}), the icon title and the title stack, hyperlinks (OSC 8),
 *       underline colour (SGR 58 is read and dropped), overline, and any bell handling beyond reporting it.
 *   <li>Rectangular operations (DECCRA, DECFRA, DECERA).
 * </ul>
 * Unknown or unsupported sequences are parsed to the end and ignored, never an exception.
 *
 * <p>Speed: {@code VtBench} (test sources) measures it; on an Apple M-series laptop the parser alone takes
 * 230 to 610 MB/s and parser plus screen about 90 to 110 MB/s.
 */
package lotus.core.vt;
