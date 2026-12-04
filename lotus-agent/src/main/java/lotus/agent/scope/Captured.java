package lotus.agent.scope;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A command's output as it is read, in bounded memory: the first {@code head} bytes and the last {@code tail}, however
 * much the command prints, and how many bytes went between them. A build that prints a gigabyte holds
 * {@code head + tail} bytes.
 *
 * <p>Resource: one reader thread writes while the tool reads; every method is synchronized. Laws
 * ({@code CapturedLawsTest}): {@link #size} counts every byte written; while the output fits, {@link #text} is all of
 * it; past that, it is the first {@code head} bytes, a line saying how much was cut, and the last {@code tail} bytes.
 */
final class Captured extends OutputStream {

    private final byte[] head;
    private final byte[] tail;
    private int held;
    private long size;

    /** A capture keeping {@code head} bytes from the start and {@code tail} from the end, both at least 1. */
    Captured(int head, int tail) {
        if (head < 1 || tail < 1) {
            throw new IllegalArgumentException("head and tail must be positive: " + head + ", " + tail);
        }
        this.head = new byte[head];
        this.tail = new byte[tail];
    }

    @Override
    public synchronized void write(int b) {
        if (held < head.length) {
            head[held++] = (byte) b;
        } else {
            tail[(int) ((size - head.length) % tail.length)] = (byte) b;
        }
        size++;
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        java.util.Objects.checkFromIndexSize(off, len, b.length);
        int first = Math.min(len, head.length - held);
        if (first > 0) {
            System.arraycopy(b, off, head, held, first);
            held += first;
            size += first;
            off += first;
            len -= first;
        }
        if (len > tail.length) {
            size += len - tail.length;
            off += len - tail.length;
            len = tail.length;
        }
        while (len > 0) {
            int at = (int) ((size - head.length) % tail.length);
            int n = Math.min(len, tail.length - at);
            System.arraycopy(b, off, tail, at, n);
            size += n;
            off += n;
            len -= n;
        }
    }

    /** Every byte written, kept or not. */
    synchronized long size() {
        return size;
    }

    /** What is kept, as UTF-8: the whole output while it fits, else its head, a line saying how much went, its tail. */
    synchronized String text() {
        long after = size - held;
        int kept = (int) Math.min(after, tail.length);
        var end = new byte[kept];
        int start = (int) ((after - kept) % tail.length);
        int n = Math.min(kept, tail.length - start);
        System.arraycopy(tail, start, end, 0, n);
        System.arraycopy(tail, 0, end, n, kept - n);
        var first = new String(Arrays.copyOf(head, held), StandardCharsets.UTF_8);
        long cut = after - kept;
        if (cut == 0) {
            var all = Arrays.copyOf(head, held + kept);
            System.arraycopy(end, 0, all, held, kept);
            return new String(all, StandardCharsets.UTF_8);
        }
        return first + "\n... (" + cut + " bytes cut) ...\n" + new String(end, StandardCharsets.UTF_8);
    }
}
