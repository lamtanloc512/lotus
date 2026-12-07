package lotus.core.vt;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * A terminal fed from the thread that reads its program's output, which hands the UI the newest screen at most once
 * per {@code interval}. Engine (OOP): it owns one mutable reference to a {@link Terminal} value. Nothing queues
 * without bound and the UI thread never parses: what the UI is handed is a {@link Frame}, an immutable value, and a
 * frame replaces the one before.
 *
 * <p>With an interval above zero, {@link #accept} copies the bytes into a bounded buffer ({@link #BUFFER}) and a
 * parser thread of the feed's own takes everything waiting in one go, so reading and parsing overlap and a parse
 * covers many reads. When the buffer is full, {@code accept} waits: the reader stops reading, the pseudo-terminal's
 * own buffer fills and the program waits, which is the back-pressure; so a Ctrl-C finds at most a buffer's worth
 * of output still to parse. After a parse the frame goes out from a flush when the interval since the last is up, and
 * never sooner than {@code settle} after the parse: a flood costs the UI one frame per interval, and a program that
 * redraws in several writes (a shell that clears the lines under its prompt, then writes them again) is shown whole,
 * never with the lines it is about to write again cleared.
 *
 * <p>With an interval of zero, every {@code accept} parses and publishes on the caller's thread, in order: no
 * thread, no buffer, deterministic (tests and the headless host).
 *
 * <p>Thread-safe: {@link #accept} from one reader thread at a time; {@link #resize}, {@link #flush} and
 * {@link #close} from any thread. {@code publish} is called under the feed's lock, so frames arrive in order; keep
 * it quick and non-blocking (queue the frame as a message).
 */
public final class TermFeed implements AutoCloseable {

    /** The bytes read but not yet parsed that a feed holds before its reader waits. */
    public static final int BUFFER = 256 * 1024;

    /** How long a frame waits for the rest of what a program writes at once, in nanoseconds: 3 ms. */
    public static final long SETTLE = 3_000_000L;

    /** The longest a program's synchronized update (mode 2026) holds the frame back, in nanoseconds. */
    static final long SYNC_LIMIT = 150_000_000L;

    /** The most bytes one parse takes. */
    private static final int SLICE = 64 * 1024;

    /**
     * What the UI is handed.
     *
     * @param terminal the parser and screen now (with no actions, which a coalesced frame could not keep)
     * @param replies  what the terminal owes the program since the last frame (answers to DA, DSR, DECRQM), in order
     */
    public record Frame(Terminal terminal, String replies) {
        public Frame {
            Objects.requireNonNull(terminal, "terminal");
            Objects.requireNonNull(replies, "replies");
        }
    }

    /** Guards the terminal, the frames and the flush. */
    private final ReentrantLock lock = new ReentrantLock();
    /** Guards the buffer. */
    private final ReentrantLock buffer = new ReentrantLock();
    private final Condition waiting = buffer.newCondition();
    private final Condition room = buffer.newCondition();
    private final long interval;
    private final long settle;
    private final LongSupplier clock;
    private final Consumer<Frame> publish;
    private final Thread parser;
    private Terminal term;
    private final StringBuilder owed = new StringBuilder();
    private boolean dirty;
    private boolean flushing;
    private boolean closed;
    private long last;
    private long syncSince = -1;
    private byte[] bytes;
    private int head;
    private int size;
    private boolean ending;

    /**
     * @param start    the terminal before any output
     * @param interval the least time between two frames, in nanoseconds; 0 parses and publishes in every accept
     * @param clock    nanoseconds, as {@link System#nanoTime()}
     * @param publish  takes each frame; called under the feed's lock
     */
    public TermFeed(Terminal start, long interval, LongSupplier clock, Consumer<Frame> publish) {
        this(start, interval, Math.min(interval, SETTLE), clock, publish);
    }

    /**
     * @param start    the terminal before any output
     * @param interval the least time between two frames, in nanoseconds; 0 parses and publishes in every accept
     * @param settle   the least time from a parse to its frame, in nanoseconds; ignored with no interval
     * @param clock    nanoseconds, as {@link System#nanoTime()}
     * @param publish  takes each frame; called under the feed's lock
     */
    public TermFeed(Terminal start, long interval, long settle, LongSupplier clock, Consumer<Frame> publish) {
        if (settle < 0) {
            throw new IllegalArgumentException("settle " + settle);
        }
        this.settle = settle;
        this.term = Objects.requireNonNull(start, "start");
        if (interval < 0) {
            throw new IllegalArgumentException("interval " + interval);
        }
        this.interval = interval;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.publish = Objects.requireNonNull(publish, "publish");
        this.last = clock.getAsLong() - interval;
        this.parser = interval == 0 ? null : Thread.ofVirtual().name("term-feed").start(this::parse);
    }

    /** A feed with the system clock. */
    public static TermFeed of(Terminal start, java.time.Duration interval, Consumer<Frame> publish) {
        return new TermFeed(start, interval.toNanos(), System::nanoTime, publish);
    }

    /**
     * Takes {@code len} bytes of {@code bytes} from {@code off}: parsed now with no interval, else copied for the
     * parser, waiting while the buffer is full.
     */
    public void accept(byte[] data, int off, int len) {
        Objects.checkFromIndexSize(off, len, data.length);
        if (parser == null) {
            parsed(data, off, len);
            return;
        }
        buffer.lock();
        try {
            if (bytes == null) {
                bytes = new byte[BUFFER];
            }
            while (len > 0 && !ending) {
                while (size == bytes.length && !ending) {
                    room.awaitUninterruptibly();
                }
                int tail = (head + size) % bytes.length;
                int n = Math.min(len, Math.min(bytes.length - size, bytes.length - tail));
                if (n > 0) {
                    System.arraycopy(data, off, bytes, tail, n);
                    size += n;
                    off += n;
                    len -= n;
                    waiting.signal();
                }
            }
        } finally {
            buffer.unlock();
        }
    }

    /** The parser thread: everything waiting, parsed in slices, until the feed closes and the buffer is empty. */
    private void parse() {
        var slice = new byte[SLICE];
        while (true) {
            int n;
            buffer.lock();
            try {
                while (size == 0 && !ending) {
                    waiting.awaitUninterruptibly();
                }
                if (size == 0) {
                    return;
                }
                n = Math.min(size, slice.length);
                int first = Math.min(n, bytes.length - head);
                System.arraycopy(bytes, head, slice, 0, first);
                System.arraycopy(bytes, 0, slice, first, n - first);
                head = (head + n) % bytes.length;
                size -= n;
                room.signalAll();
            } finally {
                buffer.unlock();
            }
            parsed(slice, 0, n);
        }
    }

    private void parsed(byte[] data, int off, int len) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            term = term.feed(data, off, len);
            owed.append(term.reply());
            dirty = true;
            if (!term.screen().mode(Mode.SYNC_OUTPUT)) {
                syncSince = -1;
            } else if (syncSince < 0) {
                syncSince = clock.getAsLong();
            }
            due();
        } finally {
            lock.unlock();
        }
    }

    /** Resizes the screen and publishes at once. */
    public void resize(int cols, int rows) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            var screen = term.screen();
            if (screen.cols() != cols || screen.rows() != rows) {
                term = term.resize(cols, rows);
                dirty = true;
            }
            send();
        } finally {
            lock.unlock();
        }
    }

    /** Replaces the screen with {@code change}'s and publishes at once (⌘K's clear, which the program never sees). */
    public void change(java.util.function.UnaryOperator<Screen> change) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            var next = change.apply(term.screen());
            if (next != term.screen()) {
                term = new Terminal(term.parser(), next, "", List.of());
                dirty = true;
            }
            send();
        } finally {
            lock.unlock();
        }
    }

    /** Publishes what has been parsed and not published, now. */
    public void flush() {
        lock.lock();
        try {
            if (!closed) {
                send();
            }
        } finally {
            lock.unlock();
        }
    }

    /** The terminal as parsed so far. */
    public Terminal terminal() {
        lock.lock();
        try {
            return term;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Parses what waits, publishes it, then takes nothing more. Waits for the parser thread; safe to call more than
     * once.
     */
    @Override
    public void close() {
        if (parser != null) {
            buffer.lock();
            try {
                ending = true;
                waiting.signalAll();
                room.signalAll();
            } finally {
                buffer.unlock();
            }
            if (Thread.currentThread() != parser) {
                try {
                    parser.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        lock.lock();
        try {
            if (!closed) {
                send();
                closed = true;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Publishes now if a frame is due, else when it will be. A program in a synchronized update (mode 2026, with an
     * interval above zero) is not shown half drawn: its frame waits for the update's end, or {@link #SYNC_LIMIT}.
     */
    private void due() {
        if (!dirty && owed.isEmpty()) {
            return;
        }
        long now = clock.getAsLong();
        long wait = interval > 0 ? Math.max(last + interval - now, settle) : 0;
        if (interval > 0 && syncSince >= 0) {
            wait = Math.max(wait, syncSince + SYNC_LIMIT - now);
        }
        if (wait <= 0) {
            send();
        } else if (!flushing) {
            flushing = true;
            long sleep = wait;
            Thread.ofVirtual().name("term-feed-flush").start(() -> {
                try {
                    Thread.sleep(java.time.Duration.ofNanos(sleep));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                lock.lock();
                try {
                    flushing = false;
                    if (closed) {
                        return;
                    }
                    if (syncSince >= 0 && clock.getAsLong() - syncSince < SYNC_LIMIT) {
                        due(); // still mid-update: wait on
                    } else {
                        send(); // the interval is up
                    }
                } finally {
                    lock.unlock();
                }
            });
        }
    }

    private void send() {
        if (!dirty && owed.isEmpty()) {
            return;
        }
        last = clock.getAsLong();
        dirty = false;
        var frame = new Frame(new Terminal(term.parser(), term.screen(), "", List.of()), owed.toString());
        owed.setLength(0);
        publish.accept(frame);
    }
}
