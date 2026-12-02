package lotus.desktop;

import io.github.humbleui.jwm.App;
import io.github.humbleui.jwm.Event;
import io.github.humbleui.jwm.EventMouseButton;
import io.github.humbleui.jwm.EventMouseMove;
import io.github.humbleui.jwm.EventWindowCloseRequest;
import io.github.humbleui.jwm.EventWindowFocusOut;
import io.github.humbleui.jwm.EventWindowResize;
import io.github.humbleui.jwm.EventWindowScreenChange;
import io.github.humbleui.jwm.Layer;
import io.github.humbleui.jwm.MouseButton;
import io.github.humbleui.jwm.MouseCursor;
import io.github.humbleui.jwm.Window;
import io.github.humbleui.jwm.skija.EventFrameSkija;
import io.github.humbleui.jwm.skija.LayerD3D12Skija;
import io.github.humbleui.jwm.skija.LayerGLSkija;
import io.github.humbleui.jwm.skija.LayerMetalSkija;
import io.github.humbleui.jwm.skija.LayerRasterSkija;
import java.util.function.Consumer;
import lotus.api.Program;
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
 * <p>Imperative shell (OOP): owns the native window. Every method runs on JWM's UI thread except the
 * loop's wake callback, which hops onto it. Coordinates from JWM are device pixels; the loop works in
 * logical pixels, device / scale.
 */
final class Host<S, M> implements Consumer<Event> {

    private final Window window;
    private final SkiaText text;
    private final WindowOptions options;
    private final Loop<S, M> loop;
    private Pointer.State<M> pointer = Pointer.initial();
    private float scale;
    private boolean shown;
    private volatile boolean closed;

    private Host(Program<S, M> program, WindowOptions options, SkiaText text, Backend backend) {
        this.text = text;
        this.options = options;
        this.window = App.makeWindow();
        this.scale = window.getScreen().getScale();
        this.loop = Loop.background(program, options.size(), text, this::wake);
        window.setEventListener(this);
        window.setTitle(options.title());
        window.setLayer(layer(backend));
        window.setContentSize(Math.round(options.size().width() * scale), Math.round(options.size().height() * scale));
        window.setVisible(true);
    }

    /** Opens the window; called on the UI thread from {@link App#start}. */
    static <S, M> Host<S, M> open(Program<S, M> program, WindowOptions options, SkiaText text, Backend backend) {
        return new Host<>(program, options, text, backend);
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
            case EventMouseMove m -> feed(new Pointer.Move(logical(m.getX(), m.getY())));
            case EventMouseButton b when b.getButton() == MouseButton.PRIMARY -> {
                var at = logical(b.getX(), b.getY());
                feed(b.isPressed() ? new Pointer.Down(at) : new Pointer.Up(at));
            }
            case EventWindowFocusOut _ -> feed(new Pointer.Leave());
            case EventWindowCloseRequest _ -> close();
            default -> {
            }
        }
    }

    private void paint(EventFrameSkija frame) {
        loop.frame();
        var canvas = frame.getSurface().getCanvas();
        canvas.clear(options.background().argb());
        int save = canvas.save();
        canvas.scale(scale, scale);
        Painter.paint(loop.measured(), canvas, text, new RenderOptions(options.background(), options.text(), scale));
        canvas.restoreToCount(save);
        if (!shown) {
            // the first swap can land before the window system has mapped the window (seen with Mesa on X11,
            // where it shows shifted); one more frame puts the right pixels up
            shown = true;
            window.requestFrame();
        }
    }

    private void resize(int deviceWidth, int deviceHeight) {
        loop.resize(Size.of(Math.max(0, deviceWidth) / scale, Math.max(0, deviceHeight) / scale));
        window.requestFrame();
    }

    private void feed(Pointer.Event event) {
        var step = Pointer.step(pointer, event, loop.measured());
        pointer = step.state();
        for (var effect : step.effects()) {
            switch (effect) {
                case Pointer.Send<M>(var message) -> {
                    loop.send(message);
                    window.requestFrame();
                }
                case Pointer.SetCursor<M>(var cursor) -> window.setMouseCursor(
                        cursor == Pointer.Cursor.HAND ? MouseCursor.POINTING_HAND : MouseCursor.ARROW);
            }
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

    private void close() {
        closed = true;
        loop.close();
        window.close();
        App.terminate();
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
