package lotus.desktop;

import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Draws frames on a thread of its own, newest first: a frame offered while the thread is still drawing the last
 * one waits in a single slot, and a newer offer replaces it. The window never shows a frame older than one it
 * showed, and the UI thread never waits for the GPU.
 *
 * <p>Engine (OOP). {@link #offer}, {@link #offerIfEmpty}, {@link #idle} and {@link #close} may be called from any
 * thread; {@code draw} runs on the presenter's thread, {@code failed} on the thread that met the failure. Laws
 * (`PresenterLawsTest`): every offered frame is closed exactly once, drawn or not; frames are drawn in the order
 * they were offered, each at most once; once the thread is idle, the last frame offered has been drawn;
 * {@link #offerIfEmpty} never replaces a waiting frame; after {@link #close} nothing more is drawn.
 *
 * @param <F> a frame; closing it frees what it holds
 */
final class Presenter<F extends AutoCloseable> implements AutoCloseable {

    private final Consumer<? super F> draw;
    private final Consumer<Throwable> failed;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Thread thread;
    private F waiting; // under lock
    private boolean drawing; // under lock
    private boolean closed; // under lock

    /**
     * Starts the thread, named {@code name}. {@code draw} draws a frame; what it throws goes to {@code failed}, and
     * the next frame is drawn as usual.
     */
    Presenter(String name, Consumer<? super F> draw, Consumer<Throwable> failed) {
        this.draw = Objects.requireNonNull(draw, "draw");
        this.failed = Objects.requireNonNull(failed, "failed");
        this.thread = Thread.ofPlatform().daemon().name(Objects.requireNonNull(name, "name")).unstarted(this::run);
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Hands {@code frame} to the thread, replacing (and closing) a frame still waiting; closes it when closed. */
    void offer(F frame) {
        Objects.requireNonNull(frame, "frame");
        F replaced;
        lock.lock();
        try {
            if (closed) {
                replaced = frame;
            } else {
                replaced = waiting;
                waiting = frame;
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
        free(replaced);
    }

    /**
     * Hands {@code frame} to the thread only if no frame waits there, so it never replaces one; else closes it.
     *
     * @return whether the frame was taken
     */
    boolean offerIfEmpty(F frame) {
        Objects.requireNonNull(frame, "frame");
        boolean taken;
        lock.lock();
        try {
            taken = !closed && waiting == null;
            if (taken) {
                waiting = frame;
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
        if (!taken) {
            free(frame);
        }
        return taken;
    }

    /** Whether no frame waits and none is being drawn. */
    boolean idle() {
        lock.lock();
        try {
            return waiting == null && !drawing;
        } finally {
            lock.unlock();
        }
    }

    /** Closes the frame still waiting and stops the thread once the frame it draws, if any, is done. Idempotent. */
    @Override
    public void close() {
        F dropped;
        lock.lock();
        try {
            closed = true;
            dropped = waiting;
            waiting = null;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        free(dropped);
        if (Thread.currentThread() != thread) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void run() {
        while (true) {
            F frame;
            lock.lock();
            try {
                drawing = false;
                changed.signalAll();
                while (waiting == null && !closed) {
                    changed.awaitUninterruptibly();
                }
                if (closed) {
                    return;
                }
                frame = waiting;
                waiting = null;
                drawing = true;
            } finally {
                lock.unlock();
            }
            try {
                draw.accept(frame);
            } catch (RuntimeException | Error e) {
                failed.accept(e);
            } finally {
                free(frame);
            }
        }
    }

    private void free(F frame) {
        if (frame == null) {
            return;
        }
        try {
            frame.close();
        } catch (Exception e) {
            failed.accept(e);
        }
    }
}
