package lotus.core.vt;

import java.util.List;

/**
 * A parser and a screen together: bytes in, a screen out. A value; the host keeps one per terminal and
 * replaces it with the result of each {@link #feed}.
 *
 * <p>{@code reply} is what the terminal owes the program for the bytes of the last feed (answers to
 * "what are you" and "where is the cursor"); the host writes it to the program's input. {@code actions}
 * are the actions of the last feed, for what the screen does not keep: the host reads OSC 7 (working
 * directory), OSC 52 (clipboard), OSC 9 and 777 (notifications) and the bell (an {@code Execute(7)}) there.
 *
 * <p>Law: feeding a stream in any chunking gives the same {@link #screen()}, and the same replies in
 * total.
 */
public record Terminal(VtParser parser, Screen screen, String reply, List<VtAction> actions) {

    public static Terminal of(int cols, int rows) {
        return of(Screen.blank(cols, rows));
    }

    public static Terminal of(Screen screen) {
        return new Terminal(VtParser.INITIAL, screen, "", List.of());
    }

    public Terminal feed(byte[] bytes) {
        return feed(bytes, 0, bytes.length);
    }

    public Terminal feed(byte[] bytes, int off, int len) {
        var parsed = parser.feed(bytes, off, len);
        var applied = screen.apply(parsed.actions());
        return new Terminal(parsed.parser(), applied.screen(), applied.reply(), parsed.actions());
    }

    public Terminal resize(int cols, int rows) {
        return new Terminal(parser, screen.resize(cols, rows), "", List.of());
    }
}
