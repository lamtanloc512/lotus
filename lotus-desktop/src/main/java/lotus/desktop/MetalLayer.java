package lotus.desktop;

import io.github.humbleui.jwm.LayerMetal;
import io.github.humbleui.jwm.LayerSkija;
import io.github.humbleui.jwm.Window;
import io.github.humbleui.jwm.WindowMac;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.PixelGeometry;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import io.github.humbleui.skija.SurfaceProps;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * A window's Metal layer that draws on a render thread: the UI thread records a frame as a {@link Picture} and
 * {@link #submit}s it; the render thread waits for a drawable, replays the picture into it on the GPU and presents
 * it, while the UI thread goes on with the next event. A frame that belongs to a new size (a resize, or a drag of
 * the window's edge) is drawn on the UI thread instead and presented with the window's Core Animation transaction,
 * so the window and its content change size together.
 *
 * <p>Resource (OOP). The GPU context, the drawable and the layer's size are used under one lock, by one thread at a
 * time: the render thread, or the UI thread for a frame it draws itself. {@link #submit}, {@link #attach},
 * {@link #resize}, {@link #reconfigure} and {@link #close} are UI thread only. Frames are numbered as they are
 * submitted, and one older than the last drawn is dropped. Closing stops the render thread first. {@code
 * -Dlotus.renderThread=false} keeps every frame on the UI thread (JWM's own {@code LayerMetalSkija}).
 */
final class MetalLayer extends LayerMetal {

    /**
     * A recorded frame and its number, owned by whoever holds it until it is closed; {@code recordNanos} and
     * {@code submittedAt} ({@link System#nanoTime}) and {@code path} are for the render log.
     */
    private record Frame(long number, Picture picture, long recordNanos, long submittedAt, String path)
            implements AutoCloseable {
        @Override
        public void close() {
            picture.close();
        }
    }

    private final Consumer<Throwable> failed;
    private final ReentrantLock gpu = new ReentrantLock();
    private final SurfaceProps props = new SurfaceProps(PixelGeometry.UNKNOWN);
    private DirectContext context; // under gpu
    private ColorSpace colorSpace; // under gpu
    private Presenter<Frame> presenter;
    private long submitted; // UI thread
    private long drawn; // under gpu
    private boolean resized; // UI thread
    private boolean transactional; // UI thread
    private boolean liveResize; // UI thread, for the render log

    /** {@code -Dlotus.renderLog=true}: a line per frame (path, size, where its time went) and per change of mode. */
    static final boolean LOG = Boolean.getBoolean("lotus.renderLog");

    /** A layer whose render thread reports what fails while drawing to {@code failed}, from that thread. */
    MetalLayer(Consumer<Throwable> failed) {
        this.failed = Objects.requireNonNull(failed, "failed");
    }

    /** Whether windows draw on a render thread (the default) rather than on the UI thread. */
    static boolean enabled() {
        return !"false".equals(System.getProperty("lotus.renderThread"));
    }

    @Override
    public void attach(Window window) {
        super.attach(window);
        setPresentsWithTransaction(false);
        setDisplaySyncEnabled(true);
        context = DirectContext.makeMetal(getDevicePtr(), getQueuePtr());
        presenter = new Presenter<>("lotus-render", this::draw, failed);
        if (LOG) {
            setLogging(true);
            log("Metal layer attached: frames drawn on the lotus-render thread, display sync on");
        }
    }

    @Override
    public void resize(int width, int height) {
        gpu.lock();
        try {
            super.resize(width, height);
        } finally {
            gpu.unlock();
        }
        resized = true;
        if (LOG) {
            log("resize to " + width + "x" + height);
        }
    }

    @Override
    public void reconfigure() {
        gpu.lock();
        try {
            if (colorSpace != null) {
                colorSpace.close();
                colorSpace = null;
            }
            super.reconfigure();
        } finally {
            gpu.unlock();
        }
    }

    /** JWM's frame event draws nothing here: the host records the frame and {@link #submit}s it. */
    @Override
    public void frame() {
    }

    /**
     * Draws {@code picture}, recorded at the layer's size in device pixels, and takes it over. A frame after a
     * resize or during a drag of the window's edge is drawn now, on this thread; any other goes to the render
     * thread, replacing a frame still waiting there.
     */
    void submit(Picture picture, long recordNanos) {
        boolean live = _window instanceof WindowMac mac && mac.isInLiveResize();
        boolean now = resized || live;
        if (LOG && live != liveResize) {
            log(live ? "live resize starts" : "live resize ends");
        }
        liveResize = live;
        var frame = new Frame(++submitted, picture, recordNanos, System.nanoTime(),
                !now ? "thread" : live ? "ui:live-resize" : "ui:resize");
        resized = false;
        if (colorSpace == null) {
            var space = LayerSkija.windowColorSpace(_window);
            gpu.lock();
            try {
                colorSpace = space;
            } finally {
                gpu.unlock();
            }
        }
        if (now) {
            gpu.lock();
            try (frame) {
                if (!transactional) {
                    setPresentsWithTransaction(true);
                    transactional = true;
                    if (LOG) {
                        log("presents with the window's transaction");
                    }
                }
                draw(frame);
            } finally {
                gpu.unlock();
            }
            return;
        }
        if (transactional) {
            gpu.lock();
            try {
                setPresentsWithTransaction(false);
                transactional = false;
                if (LOG) {
                    log("presents through the command buffer");
                }
            } finally {
                gpu.unlock();
            }
        }
        presenter.offer(frame);
    }

    private void draw(Frame frame) {
        long start = System.nanoTime();
        gpu.lock();
        try {
            long locked = System.nanoTime();
            if (frame.number() <= drawn || context == null || _width <= 0 || _height <= 0) {
                if (LOG) {
                    log("frame " + frame.number() + " skipped: " + (frame.number() <= drawn ? "older than frame "
                            + drawn : context == null ? "no context" : "size " + _width + "x" + _height));
                }
                return;
            }
            long dropped = frame.number() - drawn - 1;
            drawn = frame.number();
            long pool = autoreleasePoolPush();
            long texture = nextDrawableTexturePtr();
            long acquired = System.nanoTime();
            if (texture == 0) {
                autoreleasePoolPop(pool);
                if (LOG) {
                    log("frame " + frame.number() + " skipped: no drawable");
                }
                return;
            }
            long replayed;
            try (var target = BackendRenderTarget.makeMetal(_width, _height, texture);
                 var surface = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                         ColorType.BGRA_8888, colorSpace, props)) {
                surface.getCanvas().drawPicture(frame.picture());
                context.flushAndSubmit(surface);
                replayed = System.nanoTime();
                swapBuffers();
            } finally {
                autoreleasePoolPop(pool);
            }
            if (LOG) {
                long end = System.nanoTime();
                log(String.format(java.util.Locale.ROOT, "frame %d %s %dx%d record %.2f queued %.2f lock %.2f"
                                + " drawable %.2f draw+flush %.2f present %.2f total %.2f ms dropped %d",
                        frame.number(), frame.path(), _width, _height, ms(frame.recordNanos()),
                        ms(start - frame.submittedAt()), ms(locked - start), ms(acquired - locked),
                        ms(replayed - acquired), ms(end - replayed), ms(end - frame.submittedAt() + frame.recordNanos()),
                        dropped));
            }
        } finally {
            gpu.unlock();
        }
    }

    private static double ms(long nanos) {
        return nanos / 1e6;
    }

    private static void log(String text) {
        lotus.core.Report.line("render: " + text);
    }

    @Override
    public void close() {
        if (isClosed()) {
            return;
        }
        if (presenter != null) {
            presenter.close();
        }
        gpu.lock();
        try {
            if (context != null) {
                context.abandon();
                context.close();
                context = null;
            }
            if (colorSpace != null) {
                colorSpace.close();
                colorSpace = null;
            }
        } finally {
            gpu.unlock();
        }
        super.close();
    }
}
