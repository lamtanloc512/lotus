package lotus.process;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * The last {@code capacity} bytes of a process's output, and the count of all the bytes it wrote. Value:
 * immutable, {@link #append} returns a new tail.
 *
 * <p>Kept as shared, never-changed chunks, so an append copies only its own bytes (and small chunks are joined),
 * not the whole tail.
 *
 * <p>Laws, with {@code all} the concatenation of every array appended to {@code empty(capacity)}:
 * <ol>
 *   <li>Bounded: {@code bytes().length == min(capacity, total())}.</li>
 *   <li>Suffix: {@code bytes()} equals the last {@code min(capacity, total())} bytes of {@code all}.</li>
 *   <li>Chunking does not matter: {@code t.append(a).append(b).equals(t.append(concat(a, b)))}.</li>
 *   <li>Identity: {@code t.append(new byte[0]).equals(t)}.</li>
 *   <li>Offsets: {@code since(start())} equals {@code bytes()}, {@code since(total())} is empty, and for
 *       {@code start() <= o <= total()}, {@code since(o)} is the last {@code total() - o} bytes.</li>
 * </ol>
 */
public final class OutputTail {

    /** A chunk shorter than this takes the next small append into a new chunk, so a tail holds few chunks. */
    private static final int SMALL = 4096;

    private static final byte[][] NONE = new byte[0][];

    private final int capacity;
    private final long total;
    private final byte[][] chunks;
    private final int skip;
    private final int length;

    private OutputTail(int capacity, long total, byte[][] chunks, int skip, int length) {
        this.capacity = capacity;
        this.total = total;
        this.chunks = chunks;
        this.skip = skip;
        this.length = length;
    }

    /**
     * No output yet, keeping at most {@code capacity} bytes.
     *
     * @throws IllegalArgumentException if {@code capacity} is below 1
     */
    public static OutputTail empty(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("An output tail keeps 1 byte or more, not " + capacity);
        }
        return new OutputTail(capacity, 0, NONE, 0, 0);
    }

    /** This tail after {@code bytes} more of output. {@code bytes} is copied. */
    public OutputTail append(byte[] bytes) {
        if (bytes.length == 0) {
            return this;
        }
        int take = Math.min(bytes.length, capacity);
        var added = Arrays.copyOfRange(bytes, bytes.length - take, bytes.length);
        var list = new ArrayList<byte[]>(chunks.length + 1);
        list.addAll(Arrays.asList(chunks));
        int skipped = skip;
        if (!list.isEmpty() && list.getLast().length < SMALL && take < SMALL) {
            var last = list.removeLast();
            var joined = Arrays.copyOf(last, last.length + take);
            System.arraycopy(added, 0, joined, last.length, take);
            added = joined;
        }
        list.add(added);
        long all = (long) length + take;
        int over = (int) Math.max(0, all - capacity);
        skipped += over;
        while (skipped > 0 && skipped >= list.getFirst().length) {
            skipped -= list.removeFirst().length;
        }
        return new OutputTail(capacity, total + bytes.length, list.toArray(NONE), skipped, (int) (all - over));
    }

    /** The most bytes kept. */
    public int capacity() {
        return capacity;
    }

    /** How many bytes were appended in all. */
    public long total() {
        return total;
    }

    /** The absolute offset of the first byte kept: {@code total() - bytes().length}. */
    public long start() {
        return total - length;
    }

    /** A copy of the bytes kept, oldest first. */
    public byte[] bytes() {
        var out = new byte[length];
        int at = 0;
        for (int i = 0; i < chunks.length; i++) {
            int from = i == 0 ? skip : 0;
            int n = chunks[i].length - from;
            System.arraycopy(chunks[i], from, out, at, n);
            at += n;
        }
        return out;
    }

    /**
     * The bytes kept from absolute offset {@code offset} on: from {@link #start()} when {@code offset} is
     * older, empty when it is {@link #total()} or later. For a reader that remembers how far it got.
     *
     * @throws IllegalArgumentException if {@code offset} is negative
     */
    public byte[] since(long offset) {
        if (offset < 0) {
            throw new IllegalArgumentException("An output offset is 0 or more, not " + offset);
        }
        long from = Math.max(offset, start());
        if (from >= total) {
            return new byte[0];
        }
        var all = bytes();
        return Arrays.copyOfRange(all, (int) (from - start()), all.length);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof OutputTail t
                && capacity == t.capacity && total == t.total && Arrays.equals(bytes(), t.bytes());
    }

    @Override
    public int hashCode() {
        return 31 * (31 * capacity + Long.hashCode(total)) + Arrays.hashCode(bytes());
    }

    @Override
    public String toString() {
        return "OutputTail[capacity=" + capacity + ", total=" + total + ", kept=" + length + "]";
    }
}
