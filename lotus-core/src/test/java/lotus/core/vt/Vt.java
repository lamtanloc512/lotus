package lotus.core.vt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Helpers shared by the terminal tests. */
final class Vt {

    private Vt() {
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** A terminal of this size after the text, in which {@code \e} stands for ESC. */
    static Terminal feed(int cols, int rows, String text) {
        return Terminal.of(cols, rows).feed(bytes(text.replace("\\e", "\u001b")));
    }

    static Terminal feed(Terminal t, String text) {
        return t.feed(bytes(text.replace("\\e", "\u001b")));
    }

    static Screen screen(int cols, int rows, String text) {
        return feed(cols, rows, text).screen();
    }

    static List<VtAction> parse(String text) {
        return VtParser.INITIAL.feed(bytes(text.replace("\\e", "\u001b"))).actions();
    }

    static byte[] resource(String name) {
        try (var in = Vt.class.getResourceAsStream("/vt/" + name)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The terminal after the bytes, cut at the given offsets (any order, any repeats, clamped). */
    static Terminal feedCut(Terminal t, byte[] data, List<Integer> cuts) {
        var points = new ArrayList<Integer>();
        points.add(0);
        for (int c : cuts) {
            points.add(Math.floorMod(c, data.length + 1));
        }
        points.add(data.length);
        points.sort(null);
        var replies = new StringBuilder();
        for (int i = 0; i + 1 < points.size(); i++) {
            t = t.feed(data, points.get(i), points.get(i + 1) - points.get(i));
            replies.append(t.reply());
        }
        return new Terminal(t.parser(), t.screen(), replies.toString(), t.actions());
    }

    static byte[] join(List<byte[]> parts) {
        var out = new ByteArrayOutputStream();
        for (var p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    /** Adjacent prints merged, so two chunkings of one stream compare equal. */
    static List<VtAction> merged(List<VtAction> actions) {
        var out = new ArrayList<VtAction>();
        for (var a : actions) {
            if (a instanceof VtAction.Print p && !out.isEmpty() && out.getLast() instanceof VtAction.Print q) {
                out.set(out.size() - 1, new VtAction.Print(q.text() + p.text()));
            } else {
                out.add(a);
            }
        }
        return out;
    }
}
