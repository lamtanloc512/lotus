package lotus.desktop;

import io.github.humbleui.jwm.App;
import io.github.humbleui.jwm.Event;
import io.github.humbleui.jwm.Clipboard;
import io.github.humbleui.jwm.ClipboardEntry;
import io.github.humbleui.jwm.ClipboardFormat;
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
import io.github.humbleui.jwm.MouseCursor;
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
import lotus.core.Interaction;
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
 * every decision is the machine's. Every method runs on JWM's UI thread except the loop's wake callback,
 * which hops onto it. Coordinates from JWM are device pixels; the loop works in logical pixels,
 * device / scale.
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

    /** The open windows, for {@link Desktop#quit()}. */
    private static final java.util.List<Host<?, ?>> OPEN = new java.util.concurrent.CopyOnWriteArrayList<>();

    private final java.util.Optional<M> closeRequest;

    private Host(Program<S, M> program, WindowOptions options, SkiaText text, Backend backend,
                 java.util.Optional<M> closeRequest) {
        this.closeRequest = closeRequest;
        OPEN.add(this);
        this.text = text;
        this.options = options;
        this.window = App.makeWindow();
        this.scale = window.getScreen().getScale();
        this.loop = Loop.background(program, options.size(), text, this::wake);
        window.setEventListener(this);
        window.setTextInputClient(this);
        window.setTitle(options.title());
        if (window instanceof io.github.humbleui.jwm.WindowMac mac && options.titlebar() == WindowOptions.Titlebar.DRAWN) {
            mac.setFullSizeContentView(true);
            mac.setTitleVisible(false);
            mac.setTrafficLightPosition(WindowOptions.Titlebar.TRAFFIC_LIGHTS[0], WindowOptions.Titlebar.TRAFFIC_LIGHTS[1]);
        }
        if (OPEN.size() == 1) {
            installMenus();
            // JWM opens the first window before macOS finishes launching the app, and then replaces the menu bar
            // with its own (the app's name and Quit): install ours again once the app runs, and when the window
            // first comes to the front
            App.runOnUIThread(this::installMenus);
        }
        window.setLayer(layer(backend));
        window.setContentSize(Math.round(options.size().width() * scale), Math.round(options.size().height() * scale));
        feed(new Interaction.Refresh());
        window.setVisible(true);
    }

    /** Puts the app's menus in the menu bar (macOS); a failure leaves the window without them. */
    private void installMenus() {
        try {
            MacApp.installMenus(options.title(), options.menus(), this::press);
        } catch (RuntimeException e) { // a window without menus beats no window
            System.err.println("lotus: could not install the menu bar: " + e);
        }
    }

    /** The menus were installed after the app finished launching, when the window first came to the front. */
    private boolean menusSettled;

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
        window.requestFrame();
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
            window.requestFrame();
        } else {
            close();
        }
    }

    @Override
    public void accept(Event event) {
        if (closed) {
            return;
        }
        switch (event) {
            case EventFrameSkija f -> paint(f);
            case EventWindowResize r -> resize(r.getContentWidth(), r.getContentHeight());
            case EventWindowScreenChange _ -> {
                scale = window.getScreen().getScale();
                var content = window.getContentRect();
                resize(content.getWidth(), content.getHeight());
            }
            case EventMouseMove m -> pointer(new Pointer.Move(logical(m.getX(), m.getY())));
            case EventMouseButton b when b.getButton() == MouseButton.SECONDARY -> {
                if (b.isPressed()) {
                    pointer(new Pointer.SecondaryDown(logical(b.getX(), b.getY())));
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
            case EventWindowFocusOut _ -> pointer(new Pointer.Leave());
            case io.github.humbleui.jwm.EventWindowFocusIn _ when !menusSettled && OPEN.getFirst() == this -> {
                menusSettled = true;
                installMenus();
            }
            case EventWindowCloseRequest _ -> requestClose();
            default -> {
            }
        }
    }

    private void paint(EventFrameSkija frame) {
        if (loop.frame()) {
            feed(new Interaction.Refresh());
        }
        var canvas = frame.getSurface().getCanvas();
        canvas.clear(options.background().argb());
        int save = canvas.save();
        canvas.scale(scale, scale);
        feed(new Interaction.Tick(now()));
        Painter.paint(Interaction.overlay(input, loop.measured(), text, platform), canvas, text,
                new RenderOptions(options.background(), options.text(), options.accent(), scale));
        canvas.restoreToCount(save);
        scheduleNextFrame();
        if (!shown) {
            // the first swap can land before the window system has mapped the window (seen with Mesa on X11,
            // where it shows shifted); one more frame puts the right pixels up
            shown = true;
            window.requestFrame();
        }
    }

    private void resize(int deviceWidth, int deviceHeight) {
        loop.resize(Size.of(Math.max(0, deviceWidth) / scale, Math.max(0, deviceHeight) / scale));
        feed(new Interaction.Refresh());
        window.requestFrame();
    }

    /** A Control-click is held: its release is not a click. */
    private boolean controlClick;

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
            window.requestFrame();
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
                    window.requestFrame();
                }
            });
        });
    }

    private void feed(Interaction.Event event) {
        if (!(event instanceof Interaction.Tick)) {
            input = Interaction.step(input, new Interaction.Tick(now()), loop.measured(), text, platform).state();
        }
        var step = Interaction.step(input, event, loop.measured(), text, platform);
        boolean changed = !step.state().equals(input);
        input = step.state();
        for (var effect : step.effects()) {
            switch (effect) {
                case Interaction.Send<M>(var message) -> {
                    loop.send(message);
                    changed = true;
                }
                case Interaction.SetCursor<M>(var cursor) -> window.setMouseCursor(switch (cursor) {
                    case HAND -> MouseCursor.POINTING_HAND;
                    case TEXT -> MouseCursor.IBEAM;
                    case RESIZE_COLUMN -> MouseCursor.RESIZE_WE;
                    case RESIZE_ROW -> MouseCursor.RESIZE_NS;
                    case ARROW -> MouseCursor.ARROW;
                });
                case Interaction.Copy<M>(var copied) -> Clipboard.set(ClipboardEntry.makePlainText(copied));
                case Interaction.RequestPaste<M>() -> {
                    var entry = Clipboard.get(ClipboardFormat.TEXT);
                    if (entry != null) {
                        feed(new Interaction.Paste(entry.getString()));
                    }
                }
                case Interaction.TextInputEnabled<M>(var on) -> window.setTextInputEnabled(on);
                case Interaction.MoveWindow<M>(var clicks) -> {
                    try {
                        MacApp.titlebarPress(clicks);
                    } catch (RuntimeException e) {
                        System.err.println("lotus: could not move the window: " + e);
                    }
                }
            }
        }
        if (changed && !(event instanceof Interaction.Refresh) && !(event instanceof Interaction.Tick)) {
            window.requestFrame();
        }
    }

    private Point logical(int x, int y) {
        return Point.of(x / scale, y / scale);
    }

    /** From a command's thread: a message is waiting, draw a frame. */
    private void wake() {
        App.runOnUIThread(() -> {
            if (!closed) {
                window.requestFrame();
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
        closed = true;
        loop.close();
        window.close();
        App.terminate();
    }

    // ---- TextInputClient: what the system's input methods ask about the focused field --------

    @Override
    public IRect getRectForMarkedRange(int selectionStart, int selectionEnd) {
        var origin = window.getContentRectAbsolute();
        var frame = Interaction.overlay(input, loop.measured(), text, platform);
        var caret = frame.field().map(Interaction.Field::caret)
                .or(() -> frame.editors().values().stream().flatMap(v -> v.caret().stream()).findFirst());
        return caret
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
        var shown = editing().map(lotus.core.TextEdit::shown).orElse("");
        int from = Math.clamp(start, 0, shown.length());
        return shown.substring(from, Math.clamp(end, from, shown.length()));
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
