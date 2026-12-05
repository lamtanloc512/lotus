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

    /** A recorded frame and its number, owned by whoever holds it until it is closed. */
    private record Frame(long number, Picture picture) implements AutoCloseable {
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
    void submit(Picture picture) {
        var frame = new Frame(++submitted, picture);
        boolean now = resized || _window instanceof WindowMac mac && mac.isInLiveResize();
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
            } finally {
                gpu.unlock();
            }
        }
        presenter.offer(frame);
    }

    private void draw(Frame frame) {
        gpu.lock();
        try {
            if (frame.number() <= drawn || context == null || _width <= 0 || _height <= 0) {
                return;
            }
            drawn = frame.number();
            long pool = autoreleasePoolPush();
            long texture = nextDrawableTexturePtr();
            if (texture == 0) {
                autoreleasePoolPop(pool);
                return;
            }
            try (var target = BackendRenderTarget.makeMetal(_width, _height, texture);
                 var surface = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                         ColorType.BGRA_8888, colorSpace, props)) {
                surface.getCanvas().drawPicture(frame.picture());
                context.flushAndSubmit(surface);
                swapBuffers();
            } finally {
                autoreleasePoolPop(pool);
            }
        } finally {
            gpu.unlock();
        }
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
