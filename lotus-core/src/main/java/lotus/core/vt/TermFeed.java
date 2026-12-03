package lotus.core.vt;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * A terminal fed from the thread that reads its program's output, which hands the UI the newest screen at most once
 * per {@code interval}. Engine (OOP): it owns one mutable reference to a {@link Terminal} value and parses on the
 * caller's thread, so the reader cannot read faster than the parser takes the bytes; the pseudo-terminal's own buffer
 * then fills and the program waits, which is the back-pressure. Nothing queues without bound: what the UI is handed
 * is a {@link Frame}, an immutable value, and a frame replaces the one before.
 *
 * <p>Publishing: {@link #accept} parses, then publishes at once if the last frame went out {@code interval} ago or
 * more, else leaves the work for a flush that a virtual thread runs when the interval is up. So a flood costs the UI
 * one frame per interval whatever the size of the reads, and a lone keystroke's echo goes out at once. With an
 * interval of zero every accept publishes, in order, on the caller's thread (tests and the headless host).
 *
 * <p>Thread-safe: {@link #accept}, {@link #resize}, {@link #flush} and {@link #close} may come from any thread;
 * the parser runs under a lock, and {@code publish} is called under it too, so frames arrive in order. Keep
 * {@code publish} quick and non-blocking (queue the frame as a message).
 */
public final class TermFeed implements AutoCloseable {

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

    private final ReentrantLock lock = new ReentrantLock();
    private final long interval;
    private final LongSupplier clock;
    private final Consumer<Frame> publish;
    private Terminal term;
    private final StringBuilder owed = new StringBuilder();
    private boolean dirty;
    private boolean flushing;
    private boolean closed;
    private long last;

    /**
     * @param start    the terminal before any output
     * @param interval the least time between two frames, in nanoseconds; 0 publishes after every accept
     * @param clock    nanoseconds, as {@link System#nanoTime()}
     * @param publish  takes each frame; called under the feed's lock
     */
    public TermFeed(Terminal start, long interval, LongSupplier clock, Consumer<Frame> publish) {
        this.term = Objects.requireNonNull(start, "start");
        if (interval < 0) {
            throw new IllegalArgumentException("interval " + interval);
        }
        this.interval = interval;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.publish = Objects.requireNonNull(publish, "publish");
        this.last = clock.getAsLong() - interval;
    }

    /** A feed with the system clock. */
    public static TermFeed of(Terminal start, java.time.Duration interval, Consumer<Frame> publish) {
        return new TermFeed(start, interval.toNanos(), System::nanoTime, publish);
    }

    /** Parses {@code len} bytes of {@code bytes} from {@code off}; publishes if a frame is due. */
    public void accept(byte[] bytes, int off, int len) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            term = term.feed(bytes, off, len);
            owed.append(term.reply());
            dirty = true;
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

    /** Publishes what has not been published, now. */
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

    /** Publishes what is pending, then nothing more. Safe to call more than once. */
    @Override
    public void close() {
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

    private void due() {
        long now = clock.getAsLong();
        if (now - last >= interval) {
            send();
        } else if (!flushing) {
            flushing = true;
            long wait = last + interval - now;
            Thread.ofVirtual().name("term-feed-flush").start(() -> {
                try {
                    Thread.sleep(java.time.Duration.ofNanos(wait));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                lock.lock();
                try {
                    flushing = false;
                    if (!closed) {
                        send();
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
