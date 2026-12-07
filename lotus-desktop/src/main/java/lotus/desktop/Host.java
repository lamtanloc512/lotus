package lotus.desktop;

import io.github.humbleui.jwm.App;
import io.github.humbleui.jwm.Event;
import io.github.humbleui.jwm.Clipboard;
import io.github.humbleui.jwm.ClipboardEntry;
import io.github.humbleui.jwm.ClipboardFormat;
import io.github.humbleui.jwm.EventFrame;
import io.github.humbleui.jwm.EventKey;
import io.github.humbleui.jwm.EventMouseButton;
import io.github.humbleui.jwm.EventTextInput;
import io.github.humbleui.jwm.EventTextInputMarked;
import io.github.humbleui.jwm.EventMouseMove;
import io.github.humbleui.jwm.EventMouseScroll;
import io.github.humbleui.jwm.EventWindowCloseRequest;
import io.github.humbleui.jwm.EventWindowFocusOut;
import io.github.humbleui.jwm.EventWindowResize;
import io.github.humbleui.jwm.EventWindowScreenChange;
import io.github.humbleui.jwm.Layer;
import io.github.humbleui.jwm.MouseButton;
import io.github.humbleui.jwm.TextInputClient;
import io.github.humbleui.jwm.Window;
import io.github.humbleui.jwm.skija.EventFrameSkija;
import io.github.humbleui.jwm.skija.LayerD3D12Skija;
import io.github.humbleui.jwm.skija.LayerGLSkija;
import io.github.humbleui.jwm.skija.LayerMetalSkija;
import io.github.humbleui.jwm.skija.LayerRasterSkija;
import java.util.function.Consumer;
import io.github.humbleui.types.IRange;
import io.github.humbleui.types.IRect;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Fault;
import lotus.core.Interaction;
import lotus.core.Probe;
import lotus.core.Report;
import lotus.core.Watchdog;
import lotus.core.Loop;
import lotus.core.Point;
import lotus.core.Pointer;
import lotus.core.Size;
import lotus.render.Painter;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;

/**
 * One window and the loop behind it: turns JWM events into pointer events, messages and frames.
 *
 * <p>Imperative shell (OOP): owns the native window. It translates JWM events into {@link Interaction}
 * events and performs the effects that come back (messages, cursor, clipboard, the system's text input);
 * every decision is the machine's. Every method runs on JWM's UI thread except the loop's wake callback and the
 * render thread's failure callback, which hop onto it. On macOS the frame is recorded here and drawn by the
 * window's render thread ({@link MetalLayer}). Coordinates from JWM are device pixels; the loop works in logical
 * pixels, device / scale.
 *
 * <p>Nothing that throws freezes the window: the loop keeps the last good tree, an input step that throws leaves
 * the machine's state as it was, a frame that cannot be worked out or drawn shows the last good frame (or a plain
 * error surface), and each {@link Fault} is logged through {@link Report} (once, not on every frame) and told to
 * the program. A {@link Watchdog} times every event and frame and logs the UI thread's stack when one stalls.
 */
final class Host<S, M> implements Consumer<Event>, TextInputClient {

    private final Window window;
    private final SkiaText text;
    private final WindowOptions options;
    private final Loop<S, M> loop;
    private final Platform platform = Platform.current();
    private Interaction.State<M> input = Interaction.initial(Boolean.getBoolean("lotus.reduceMotion"));
    private final long origin = System.nanoTime();
    private long wakeGeneration;
    private float scale;
    private boolean shown;
    private volatile boolean closed;
    private final Probe probe;
    private final Probe watchdog;
    /** With the render log on, where a slow frame's time went; else null. */
    private final FrameTrace trace;
    private Interaction.Overlay lastOverlay;
    /** The window's layer when it draws on a render thread ({@link MetalLayer}), else null. */
    private final MetalLayer metal;
    private final io.github.humbleui.skija.PictureRecorder recorder = new io.github.humbleui.skija.PictureRecorder();
    /** Whether the next frame was asked for because the picture may have changed; else it shows the last again. */
    private boolean changed = true;
    /** Until when ({@link System#nanoTime}) frames keep coming after the user's last input; see {@link #KEEP_ALIVE}. */
    private long keepAliveUntil;

    /**
     * How long after the user's last input the window presents a frame on every refresh, the last picture again
     * when nothing changed: a display that lowers its rate when frames stop (ProMotion) is at its full rate when
     * the next change comes. Off with {@code -Dlotus.keepAlive=false}, and on layers drawn on the UI thread.
     */
    static final java.time.Duration KEEP_ALIVE = java.time.Duration.ofSeconds(1);
    /** With the render log on, a frame whose recording takes this long says where its time went. */
    private static final long SLOW_RECORD_NANOS = 16_000_000;
    private static final boolean KEEPS_ALIVE = !"false".equals(System.getProperty("lotus.keepAlive"));

    /** The open windows, for {@link Desktop#quit()}. */
    private static final java.util.List<Host<?, ?>> OPEN = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Whether a window is open: a command that asks for the window does nothing headless, where there is none. */
    static boolean anyOpen() {
        return !OPEN.isEmpty();
    }
    /** The window that had the focus last, for {@link Desktop#minimize()} and {@link Desktop#toggleMaximize()}. */
    private static volatile Host<?, ?> active;

    private final java.util.Optional<M> closeRequest;

    /** The screen reader bridge (macOS, with the AccessKit library), else null. */
    private AccessBridge access;
    /** What the last tree handed to {@link #access} was built from; the same again builds nothing. */
    private AccessSeen accessSeen;
    /** The window's drawn frame (Windows, a drawn title bar), else null. */
    private final WindowsFrame frame;
    /** Whether the window was last told it is maximized: what the caption's maximize does without a drawn frame. */
    private boolean maximized;

    private Host(Program<S, M> program, WindowOptions options, SkiaText text, Backend backend,
                 java.util.Optional<M> closeRequest) {
        this.closeRequest = closeRequest;
        OPEN.add(this);
        this.text = text;
        this.options = options;
        lotus.core.Startup.mark("toolkit up");
        this.window = App.makeWindow();
        this.scale = window.getScreen().getScale();
        lotus.core.Startup.mark("window made");
        this.loop = Loop.background(program, options.size(), text, this::wake);
        lotus.core.Startup.mark("program started");
        this.watchdog = Watchdog.start();
        this.trace = MetalLayer.LOG ? new FrameTrace(watchdog) : null;
        this.probe = trace != null ? trace : watchdog;
        loop.probe(probe);
        window.setEventListener(this);
        window.setTextInputClient(this);
        window.setTitle(options.title());
        WindowsFrame made = null;
        switch (WindowFrame.of(platform, options.titlebar())) {
            case FULL_SIZE_CONTENT -> {
                if (window instanceof io.github.humbleui.jwm.WindowMac mac) {
                    mac.setFullSizeContentView(true);
                    mac.setTitleVisible(false);
                    mac.setTrafficLightPosition(WindowOptions.Titlebar.TRAFFIC_LIGHTS[0],
                            WindowOptions.Titlebar.TRAFFIC_LIGHTS[1]);
                }
            }
            case CUSTOM_FRAME -> {
                // before the window is shown, while it is still the thread's one hidden JWM window
                made = Win32.windowOf(window).flatMap(WindowsFrame::of).orElse(null);
                if (made == null) { // a caption with no buttons would be left: the system's whole bar instead
                    Report.line("window frame: not drawn, the system's title bar stays");
                    window.setTitlebarVisible(true);
                }
            }
            case FULL_FRAME -> {
                if (window instanceof io.github.humbleui.jwm.WindowWin32) {
                    window.setTitlebarVisible(true);
                }
            }
            case AS_MADE -> { }
        }
        this.frame = made;
        if (OPEN.size() == 1) {
            keepMenus();
        }
        openAccess();
        this.metal = backend == Backend.METAL && MetalLayer.enabled() ? new MetalLayer(this::presentFailed) : null;
        window.setLayer(metal != null ? metal : layer(backend));
        int width = Math.round(options.size().width() * scale);
        int height = Math.round(options.size().height() * scale);
        if (frame != null) { // the client area is the whole window: a content size would add the frame around it
            window.setWindowSize(width, height);
        } else {
            window.setContentSize(width, height);
        }
        feed(new Interaction.Refresh());
        lotus.core.Startup.mark("first layout");
        window.setVisible(true);
    }

    /**
     * Makes the screen reader bridge for the window, before its layer is set and before it is shown: on macOS on the
     * content view (a view already observed would make the adapter abort the process, so that is checked first), on
     * Windows on the window's {@code HWND}, on Linux on the accessibility bus. A failure leaves the window as it is,
     * said once.
     */
    private void openAccess() {
        if ("off".equals(System.getProperty("lotus.access"))) {
            return;
        }
        try {
            var target = accessTarget();
            if (target.isEmpty()) {
                return;
            }
            access = AccessBridge.open(target.get(), this::accessTree, read -> {
                if (!closed) {
                    feed(read);
                }
            }, App::runOnUIThread, () -> scale, options.title()).orElse(null);
            placeAccess();
        } catch (RuntimeException | LinkageError e) {
            Report.line("accessibility: off, " + e);
            access = null;
        }
    }

    /** What the bridge is made on for this window; empty, said, when the window cannot take one. */
    private java.util.Optional<AccessBridge.Target> accessTarget() {
        return switch (window) {
            case io.github.humbleui.jwm.WindowMac mac -> {
                long nsWindow = mac.getNSWindow();
                var view = nsWindow == 0 ? java.lang.foreign.MemorySegment.NULL
                        : Objc.send(java.lang.foreign.MemorySegment.ofAddress(nsWindow), "contentView");
                if (view.equals(java.lang.foreign.MemorySegment.NULL) || !Objc.reportsItsOwnClass(view)) {
                    Report.line("accessibility: off, the window's content view is missing or already observed");
                    yield java.util.Optional.empty();
                }
                yield java.util.Optional.of(new AccessBridge.Target.Mac(nsWindow));
            }
            case io.github.humbleui.jwm.WindowWin32 _ -> {
                var hwnd = Win32.windowOf(window);
                if (hwnd.isEmpty()) {
                    Report.line("accessibility: off, the window's HWND was not found");
                }
                yield hwnd.map(AccessBridge.Target.Windows::new);
            }
            default -> java.util.Optional.of(new AccessBridge.Target.Unix());
        };
    }

    /** Tells the bridge where the window is on screen, for the adapter that cannot see it (AT-SPI on X11). */
    private void placeAccess() {
        if (access == null || !(window instanceof io.github.humbleui.jwm.WindowX11)) {
            return;
        }
        var outer = window.getWindowRect();
        var inner = window.getContentRectAbsolute();
        access.bounds(new double[] {outer.getLeft(), outer.getTop(), outer.getRight(), outer.getBottom()},
                new double[] {inner.getLeft(), inner.getTop(), inner.getRight(), inner.getBottom()});
    }

    /** What a screen reader is told now, keeping {@code previous}'s ids and equal nodes. */
    private lotus.core.AccessTree accessTree(lotus.core.AccessTree previous) {
        var seen = new AccessSeen(loop.measured(), input.scroll(), input.focus(), input.areas(), loop.announcement());
        if (seen.equals(accessSeen) && !scrolling() && previous != lotus.core.AccessTree.EMPTY) {
            return previous;
        }
        accessSeen = seen;
        return lotus.core.AccessTree.of(Interaction.placed(input, loop.measured()),
                input.focus().map(Interaction.Focus::id), loop.announcement(), Interaction.texts(input, text), previous);
    }

    /** Whether a scroll is still moving, so the places in the tree change with time. */
    private boolean scrolling() {
        double now = input.now();
        for (var scroll : input.scroll().values()) {
            if (!scroll.track().settled(now, 0.1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * What a tree is built from: the same frame instance, scrolls, focus with its field's editing, editors' states
     * (by identity) and announcement build the same tree.
     */
    private record AccessSeen(lotus.core.Measured<?> frame, java.util.Map<lotus.core.NodeId, Interaction.Scroll> scroll,
                              java.util.Optional<Interaction.Focus> focus,
                              java.util.Map<lotus.core.NodeId, Interaction.Area> areas, lotus.core.Announcement said) {
        @Override
        public boolean equals(Object o) {
            return o instanceof AccessSeen other && frame == other.frame && areas == other.areas
                    && scroll.equals(other.scroll) && focus.equals(other.focus) && said.equals(other.said);
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(frame);
        }
    }

    /** Puts the app's menus in the menu bar (macOS) and keeps them there; a failure leaves the window without them. */
    private void keepMenus() {
        try {
            MacApp.keepMenus(options.title(), options.menus(), this::press);
        } catch (RuntimeException e) { // a window without menus beats no window
            System.err.println("lotus: could not install the menu bar: " + e);
        }
    }

    /** The menu bar is ours again if something replaced it while another app was in front. */
    private void ensureMenus() {
        try {
            MacApp.ensureMenus();
        } catch (RuntimeException e) {
            System.err.println("lotus: could not install the menu bar: " + e);
        }
    }

    /** Opens the window; called on the UI thread from {@link App#start}. */
    static <S, M> Host<S, M> open(Program<S, M> program, WindowOptions options, SkiaText text, Backend backend,
                                  java.util.Optional<M> closeRequest) {
        return new Host<>(program, options, text, backend, closeRequest);
    }

    /** A menu command: as if {@code keystroke} were pressed in this window. UI thread only. */
    private void press(lotus.api.Keystroke keystroke) {
        if (closed) {
            return;
        }
        if (platform == Platform.MAC && keystroke.equals(QUIT)) {
            requestClose();
            return;
        }
        feed(new Interaction.KeyDown(keystroke));
        requestFrame();
    }

    /** Closes every open window. UI thread only. */
    static void closeAll() {
        for (var host : OPEN) {
            host.close();
        }
    }

    /** The user asked to close: ask the program if it wants asking, else close. */
    private void requestClose() {
        if (closeRequest.isPresent()) {
            loop.send(closeRequest.get());
            requestFrame();
        } else {
            close();
        }
    }

    @Override
    public void accept(Event event) {
        if (closed) {
            return;
        }
        probe.begin(event instanceof EventFrameSkija || event instanceof EventFrame ? "frame" : "event",
                Fault.nameOf(event));
        try {
            keepAlive(event);
            handle(event);
        } catch (RuntimeException | Error e) { // a host bug or a native call that failed: the next event comes as usual
            survive(Fault.of(Fault.Phase.INPUT, Fault.nameOf(event), e));
        } finally {
            probe.end();
        }
        takeFaults();
    }

    /** Logs {@code fault} and, the first time (or after a quiet while), tells the program and draws again. */
    private void survive(Fault fault) {
        if (Report.fault(fault)) {
            loop.tell(fault);
            if (!closed) {
                requestFrame();
            }
        }
    }

    /** Takes what the loop survived since last time. */
    private void takeFaults() {
        for (var fault : loop.faults()) {
            survive(fault);
        }
    }

    private void handle(Event event) {
        JwmInput.held(event).filter(modifiers -> !modifiers.equals(input.reach().held()))
                .ifPresent(modifiers -> feed(new Interaction.Held(modifiers)));
        switch (event) {
            case EventFrameSkija f -> paint(f.getSurface().getCanvas());
            case EventFrame _ when metal != null -> frame();
            case EventWindowResize r -> {
                resize(r.getContentWidth(), r.getContentHeight());
                placeAccess();
            }
            case io.github.humbleui.jwm.EventWindowMove _ -> placeAccess();
            case EventWindowScreenChange _ -> {
                scale = window.getScreen().getScale();
                var content = window.getContentRect();
                resize(content.getWidth(), content.getHeight());
            }
            case EventMouseMove m -> {
                pointerAt = logical(m.getX(), m.getY());
                pointer(new Pointer.Move(pointerAt));
            }
            case io.github.humbleui.jwm.EventTouchStart t ->
                    pinches.start(t._id, t._fracX, t._fracY, t._deviceWidth, t._deviceHeight);
            case io.github.humbleui.jwm.EventTouchMove t -> pinches.move(t._id, t._fracX, t._fracY)
                    .ifPresent(f -> feed(new Interaction.Pinch(pointerAt, f)));
            case io.github.humbleui.jwm.EventTouchEnd t -> pinches.end(t._id);
            case io.github.humbleui.jwm.EventTouchCancel t -> pinches.end(t._id);
            case EventMouseButton b when b.getButton() == MouseButton.SECONDARY -> {
                if (b.isPressed()) {
                    pointer(new Pointer.SecondaryDown(logical(b.getX(), b.getY())));
                }
            }
            case EventMouseButton b when b.getButton() == MouseButton.MIDDLE -> {
                if (b.isPressed()) {
                    pointer(new Pointer.MiddleDown(logical(b.getX(), b.getY())));
                }
            }
            case EventMouseButton b when b.getButton() == MouseButton.PRIMARY -> {
                var at = logical(b.getX(), b.getY());
                if (b.isPressed() && platform == Platform.MAC && b.isModifierDown(io.github.humbleui.jwm.KeyModifier.CONTROL)) {
                    controlClick = true; // Control-click is the Mac's right click
                    pointer(new Pointer.SecondaryDown(at));
                } else if (!b.isPressed() && controlClick) {
                    controlClick = false;
                } else {
                    pointer(b.isPressed() ? new Pointer.Down(at) : new Pointer.Up(at));
                }
            }
            case EventKey k when k.isPressed() && platform == Platform.MAC
                    && JwmInput.keystroke(k.getKey(), k._modifiers).equals(java.util.Optional.of(QUIT)) -> requestClose();
            case EventKey k when k.isPressed() -> JwmInput.keystroke(k.getKey(), k._modifiers)
                    .ifPresent(stroke -> feed(new Interaction.KeyDown(stroke)));
            case EventTextInput t -> feed(new Interaction.TextInput(t.getText(), t.getReplacementStart(),
                    t.getReplacementEnd()));
            case EventTextInputMarked t -> feed(new Interaction.Compose(t.getText(), t.getSelectionEnd(),
                    t.getReplacementStart(), t.getReplacementEnd()));
            case EventMouseScroll w -> feed(JwmInput.wheel(w, scale));
            case EventWindowFocusOut _ -> {
                pointer(new Pointer.Leave());
                if (access != null) {
                    access.focused(false);
                }
            }
            case io.github.humbleui.jwm.EventWindowMaximize _ -> maximized = true;
            case io.github.humbleui.jwm.EventWindowRestore _ -> maximized = false;
            case io.github.humbleui.jwm.EventWindowFocusIn _ -> {
                active = this;
                if (OPEN.getFirst() == this) {
                    ensureMenus();
                }
                if (access != null) {
                    access.focused(true);
                }
            }
            case EventWindowCloseRequest _ -> requestClose();
            default -> {
            }
        }
    }

    /** A frame on the render thread: recorded anew when something asked for it, else the last picture again. */
    private void frame() {
        if (changed) {
            changed = false;
            record();
        } else {
            metal.repeat();
        }
        if (System.nanoTime() - keepAliveUntil < 0) {
            window.requestFrame();
        }
    }

    /** The user acted: frames keep coming for {@link #KEEP_ALIVE}, whether or not the picture changes. */
    private void keepAlive(Event event) {
        if (metal == null || !KEEPS_ALIVE || !JwmInput.isInput(event)) {
            return;
        }
        boolean alive = System.nanoTime() - keepAliveUntil < 0;
        keepAliveUntil = System.nanoTime() + KEEP_ALIVE.toNanos();
        if (!alive) {
            window.requestFrame();
        }
    }

    /** Asks for a frame because the picture may have changed. */
    private void requestFrame() {
        changed = true;
        window.requestFrame();
    }

    /** Records the frame as a picture at the layer's size and hands it to the render thread. */
    private void record() {
        int width = metal.getWidth();
        int height = metal.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        long start = System.nanoTime();
        if (trace != null) {
            trace.take();
        }
        var canvas = recorder.beginRecording(io.github.humbleui.types.Rect.makeWH(width, height));
        try {
            paint(canvas);
        } finally {
            var picture = recorder.finishRecordingAsPicture();
            long nanos = System.nanoTime() - start;
            metal.submit(picture, nanos);
            if (trace != null && nanos >= SLOW_RECORD_NANOS) {
                Report.line(String.format(java.util.Locale.ROOT, "render: slow record %.1f ms: %s", nanos / 1e6,
                        trace.take()));
            }
        }
    }

    /** What the render thread could not draw: told like any fault, on the UI thread. */
    private void presentFailed(Throwable error) {
        App.runOnUIThread(() -> {
            if (!closed) {
                survive(Fault.of(Fault.Phase.DRAW, "present", error));
            }
        });
    }

    private void paint(io.github.humbleui.skija.Canvas canvas) {
        if (loop.frame()) {
            feed(new Interaction.Refresh());
        }
        canvas.clear(options.background().argb());
        int save = canvas.save();
        canvas.scale(scale, scale);
        feed(new Interaction.Tick(now()));
        var render = new RenderOptions(options.background(), options.text(), options.accent(), scale);
        Interaction.Overlay overlay = null;
        probe.begin("overlay", "");
        try {
            overlay = Interaction.overlay(input, loop.measured(), text, platform);
        } catch (RuntimeException | Error e) {
            survive(Fault.of(Fault.Phase.DRAW, "overlay", e));
        } finally {
            probe.end();
        }
        probe.begin("paint", "");
        try {
            paint(canvas, overlay != null ? overlay : lastOverlay, render);
            if (overlay != null) {
                lastOverlay = overlay;
            }
        } catch (RuntimeException | Error e) { // what the frame drew is half a picture: the last good one instead
            var fault = Fault.of(Fault.Phase.DRAW, "paint", e);
            survive(fault);
            canvas.restoreToCount(save);
            canvas.clear(options.background().argb());
            save = canvas.save();
            canvas.scale(scale, scale);
            try {
                paint(canvas, overlay != null && overlay != lastOverlay ? lastOverlay : null, render);
            } catch (RuntimeException | Error again) {
                canvas.restoreToCount(save);
                canvas.clear(options.background().argb());
                save = canvas.save();
                canvas.scale(scale, scale);
                Painter.paint(Loop.surface(fault, loop.viewport(), text), canvas, text, render);
            }
        } finally {
            probe.end();
        }
        loop.stale().ifPresent(fault -> stale(canvas, fault, render));
        canvas.restoreToCount(save);
        try {
            scheduleNextFrame();
        } catch (RuntimeException | Error e) {
            survive(Fault.of(Fault.Phase.DRAW, "nextFrameAt", e));
        }
        if (access != null) {
            try {
                access.update();
            } catch (RuntimeException | Error e) {
                survive(Fault.of(Fault.Phase.DRAW, "access", e));
            }
        }
        if (!shown) {
            lotus.core.Startup.mark("first frame");
            if (lotus.core.Startup.exitAfterFirstFrame()) {
                // the JVM's own exit, not AppKit's: an AOT training run writes what it recorded only then
                Thread.ofVirtual().start(() -> System.exit(0));
            }
            // the first swap can land before the window system has mapped the window (seen with Mesa on X11,
            // where it shows shifted); one more frame puts the right pixels up
            shown = true;
            requestFrame();
        }
    }

    /** Paints {@code overlay}, or the error surface when there is none. */
    private void paint(io.github.humbleui.skija.Canvas canvas, Interaction.Overlay overlay, RenderOptions render) {
        if (overlay != null) {
            Painter.paint(overlay, canvas, text, render);
        } else {
            Painter.paint(Loop.surface(loop.stale().orElse(null), loop.viewport(), text), canvas, text, render);
        }
    }

    /** A line along the bottom saying the window shows an older state, because the newest one could not be drawn. */
    private void stale(io.github.humbleui.skija.Canvas canvas, Fault fault, RenderOptions render) {
        lotus.api.Ui<M> ui = lotus.api.Ui.of();
        var line = ui.row(ui.text("Lotus could not draw the latest change (" + fault.summary()
                + "). The details are in the log.").color(options.background())).padding(6)
                .background(options.text());
        var size = loop.viewport();
        var measured = lotus.core.Layout.measure(line, Size.of(size.width(), 200), text);
        float height = measured.root().bounds().height();
        int at = canvas.save();
        try {
            canvas.translate(0, size.height() - height);
            Painter.paint(measured, canvas, text, render);
        } finally {
            canvas.restoreToCount(at);
        }
    }

    private void resize(int deviceWidth, int deviceHeight) {
        loop.resize(Size.of(Math.max(0, deviceWidth) / scale, Math.max(0, deviceHeight) / scale));
        feed(new Interaction.Refresh());
        requestFrame();
    }

    /** A Control-click is held: its release is not a click. */
    private boolean controlClick;

    /** Where the pointer last moved: a pinch zooms what is there. */
    private Point pointerAt = Point.of(0, 0);

    private final Pinches pinches = new Pinches();

    private void pointer(Pointer.Event event) {
        feed(new Interaction.PointerInput(event));
    }

    /** The clock, in seconds since the window opened. */
    private double now() {
        return (System.nanoTime() - origin) / 1e9;
    }

    /**
     * Draws again when the picture next changes by itself: at the next vsync while something moves, at the
     * next caret blink or scrollbar fade otherwise, never while idle.
     */
    private void scheduleNextFrame() {
        var next = Interaction.nextFrameAt(input, loop.measured(), platform);
        long generation = ++wakeGeneration;
        if (next.isEmpty()) {
            return;
        }
        double wait = next.getAsDouble() - now();
        if (wait <= 1.0 / 120) {
            requestFrame();
            return;
        }
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(java.time.Duration.ofNanos((long) (wait * 1e9)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            App.runOnUIThread(() -> {
                if (!closed && generation == wakeGeneration) {
                    requestFrame();
                }
            });
        });
    }

    private void feed(Interaction.Event event) {
        boolean sent = false;
        if (!(event instanceof Interaction.Tick)) {
            sent = perform(new Interaction.Tick(now())); // time passes before the event: what it says (a hover, the pointer's shape) is done too
        }
        var before = input;
        sent |= perform(event);
        boolean changed = sent || !input.equals(before);
        if (changed && !(event instanceof Interaction.Refresh) && !(event instanceof Interaction.Tick)) {
            requestFrame();
        }
    }

    /** Steps the interaction machine with {@code event} and does what it asks; whether it sent the program a message. */
    private boolean perform(Interaction.Event event) {
        Interaction.Step<M> step;
        try {
            step = Interaction.step(input, event, loop.measured(), text, platform);
        } catch (RuntimeException | Error e) { // the machine's state before the event stays
            survive(Fault.of(Fault.Phase.INPUT, Fault.nameOf(event), e));
            return false;
        }
        boolean sent = false;
        input = step.state();
        for (var effect : step.effects()) {
            switch (effect) {
                case Interaction.Send<M>(var message) -> {
                    loop.send(message);
                    sent = true;
                }
                case Interaction.SetCursor<M>(var cursor) -> window.setMouseCursor(JwmInput.mouseCursor(cursor));
                case Interaction.Copy<M>(var copied) -> Clipboard.set(ClipboardEntry.makePlainText(copied));
                case Interaction.RequestPaste<M>(var wantFiles) -> {
                    var entry = Clipboard.get(ClipboardFormat.TEXT);
                    var files = wantFiles ? Pasteboard.files() : java.util.List.<java.nio.file.Path>of();
                    if (entry != null || !files.isEmpty()) {
                        feed(new Interaction.Paste(entry == null ? "" : entry.getString(), files));
                    }
                }
                case Interaction.TextInputEnabled<M>(var on) -> window.setTextInputEnabled(on);
                case Interaction.HidePointer<M> _ -> window.hideMouseCursorUntilMoved(true);
                case Interaction.MoveWindow<M>(var clicks) -> {
                    if (frame != null) {
                        frame.press(clicks);
                    } else {
                        try {
                            MacApp.titlebarPress(clicks);
                        } catch (RuntimeException e) {
                            System.err.println("lotus: could not move the window: " + e);
                        }
                    }
                }
            }
        }
        if (loop.window(Interaction.windows(input))) {
            sent |= perform(new Interaction.Refresh());
        }
        return sent;
    }

    /** Minimizes the window that had the focus last, when it draws its own bar. UI thread only. */
    static void minimizeActive() {
        var host = focused();
        if (host == null) {
            return;
        }
        if (host.frame != null) {
            host.frame.minimize();
        } else {
            host.window.minimize();
        }
    }

    /** Maximizes or restores the window that had the focus last, when it draws its own bar. UI thread only. */
    static void toggleMaximizeActive() {
        var host = focused();
        if (host == null) {
            return;
        }
        if (host.frame != null) {
            host.frame.toggleMaximize();
        } else if (host.maximized) {
            host.window.restore();
        } else {
            host.window.maximize();
        }
    }

    /** The window that had the focus last, or the first one open when none has been told it has the focus yet. */
    private static Host<?, ?> focused() {
        var host = active;
        return host != null ? host : OPEN.isEmpty() ? null : OPEN.getFirst();
    }

    private Point logical(int x, int y) {
        return Point.of(x / scale, y / scale);
    }

    /** From a command's thread: a message is waiting, draw a frame. */
    private void wake() {
        App.runOnUIThread(() -> {
            if (!closed) {
                requestFrame();
            }
        });
    }

    /** ⌘Q: macOS apps quit with it from their menu; JWM windows have no menu, so the window takes it. */
    private static final lotus.api.Keystroke QUIT = lotus.api.Keystroke.parse("cmd-q", Platform.MAC);

    private void close() {
        if (closed) {
            return;
        }
        OPEN.remove(this);
        if (active == this) {
            active = null;
        }
        closed = true;
        if (watchdog instanceof Watchdog dog) {
            dog.close();
        }
        loop.close();
        if (access != null) {
            try {
                access.close();
            } catch (RuntimeException e) {
                Report.line("accessibility: could not free the adapter: " + e);
            }
            access = null;
        }
        window.close();
        recorder.close();
        App.terminate();
    }

    // ---- TextInputClient: what the system's input methods ask about the focused field --------

    @Override
    public IRect getRectForMarkedRange(int selectionStart, int selectionEnd) {
        var origin = window.getContentRectAbsolute();
        var frame = Interaction.overlay(input, loop.measured(), text, platform);
        return Interaction.caretOnScreen(input, frame)
                .map(c -> IRect.makeXYWH(origin.getLeft() + Math.round(c.x() * scale),
                        origin.getTop() + Math.round(c.y() * scale), Math.max(1, Math.round(c.width() * scale)),
                        Math.round(c.height() * scale)))
                .orElse(IRect.makeXYWH(origin.getLeft(), origin.getTop(), 0, 0));
    }

    /** The focused field's or editor's editing state, which input methods ask about. */
    private java.util.Optional<lotus.core.TextEdit> editing() {
        return input.focus().flatMap(Interaction.Focus::edit).or(() -> input.area().map(Interaction.Area::edit));
    }

    @Override
    public IRange getSelectedRange() {
        return editing().map(e -> new IRange(e.selectionStart(), e.selectionEnd())).orElse(new IRange(0, 0));
    }

    @Override
    public IRange getMarkedRange() {
        return editing().flatMap(lotus.core.TextEdit::composition)
                .map(c -> new IRange(c.start(), c.start() + c.text().length())).orElse(new IRange(-1, -1));
    }

    @Override
    public String getSubstring(int start, int end) {
        var shown = editing().map(lotus.core.TextEdit::shown).orElse(lotus.api.Rope.empty());
        int from = Math.clamp(start, 0, shown.length());
        return shown.slice(from, Math.clamp(end, from, shown.length())).toString();
    }

    private static Layer layer(Backend backend) {
        return switch (backend) {
            case METAL -> new LayerMetalSkija();
            case DIRECT3D -> new LayerD3D12Skija();
            case OPENGL -> new LayerGLSkija();
            case RASTER -> new LayerRasterSkija();
        };
    }
}
