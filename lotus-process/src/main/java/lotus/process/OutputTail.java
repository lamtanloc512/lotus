package lotus.process;

import java.util.Arrays;

/**
 * The last {@code capacity} bytes of a process's output, and the count of all the bytes it wrote. Value:
 * immutable, {@link #append} returns a new tail.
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

    private final int capacity;
    private final long total;
    private final byte[] kept;

    private OutputTail(int capacity, long total, byte[] kept) {
        this.capacity = capacity;
        this.total = total;
        this.kept = kept;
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
        return new OutputTail(capacity, 0, new byte[0]);
    }

    /** This tail after {@code bytes} more of output. {@code bytes} is copied. */
    public OutputTail append(byte[] bytes) {
        if (bytes.length == 0) {
            return this;
        }
        int keep = (int) Math.min(capacity, (long) kept.length + bytes.length);
        int fromBytes = Math.min(bytes.length, keep);
        int fromKept = keep - fromBytes;
        var next = new byte[keep];
        System.arraycopy(kept, kept.length - fromKept, next, 0, fromKept);
        System.arraycopy(bytes, bytes.length - fromBytes, next, fromKept, fromBytes);
        return new OutputTail(capacity, total + bytes.length, next);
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
        return total - kept.length;
    }

    /** A copy of the bytes kept, oldest first. */
    public byte[] bytes() {
        return kept.clone();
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
        return Arrays.copyOfRange(kept, (int) (from - start()), kept.length);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof OutputTail t
                && capacity == t.capacity && total == t.total && Arrays.equals(kept, t.kept);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * capacity + Long.hashCode(total)) + Arrays.hashCode(kept);
    }

    @Override
    public String toString() {
        return "OutputTail[capacity=" + capacity + ", total=" + total + ", kept=" + kept.length + "]";
    }
}
