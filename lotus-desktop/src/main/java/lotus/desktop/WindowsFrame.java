package lotus.desktop;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lotus.core.Report;

/**
 * A Windows window whose title bar the program draws: the content up to the window's top edge, the sizing border
 * still there to resize and snap. Engine (OOP): one per window, the UI thread only, on Windows only.
 *
 * <p>The style is the system's whole frame ({@code WS_CAPTION}, {@code WS_THICKFRAME}, {@code WS_SYSMENU},
 * {@code WS_MINIMIZEBOX}, {@code WS_MAXIMIZEBOX}), so the window keeps its shadow, its rounded corners on Windows 11
 * and the system's minimize, maximize and restore animations; a window procedure installed over JWM's answers
 * {@code WM_NCCALCSIZE} with a client area that fills the window (the monitor's work area when maximized), so no part
 * of that frame is drawn, and {@code WM_NCHITTEST} with the sizing edges, so JWM still receives every other press
 * inside the window. The frame is extended one pixel into the client area, which is what makes the system draw the
 * shadow of a window without a visible frame. The procedure is installed before the frame is recomputed, so the first
 * frame is already the drawn one. The program's bar is moved with {@code WM_NCLBUTTONDOWN}/{@code HTCAPTION}, which
 * keeps Aero Snap, and a double click maximizes or restores. JWM's Windows library is untouched. {@link #hit} and
 * {@link #drawnStyle} are pure; a failure in a native call is said once and leaves the window with the frame it had.
 */
@SuppressWarnings("restricted") // native access is the point; hosts run with --enable-native-access
final class WindowsFrame {

    /** {@code GWL_STYLE}. */
    private static final int GWL_STYLE = -16;
    /** {@code GWLP_WNDPROC}. */
    private static final int GWLP_WNDPROC = -4;

    private static final long WS_CAPTION = 0x00C00000L;
    private static final long WS_SYSMENU = 0x00080000L;
    private static final long WS_THICKFRAME = 0x00040000L;
    private static final long WS_MINIMIZEBOX = 0x00020000L;
    private static final long WS_MAXIMIZEBOX = 0x00010000L;

    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOZORDER = 0x0004;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_FRAMECHANGED = 0x0020;

    private static final int WM_NCCALCSIZE = 0x0083;
    private static final int WM_NCHITTEST = 0x0084;
    private static final int WM_NCLBUTTONDOWN = 0x00A1;
    private static final int WM_NCDESTROY = 0x0082;
    /** {@code DWMWA_WINDOW_CORNER_PREFERENCE}, and its {@code DWMWCP_ROUND}: Windows 11 only, ignored before. */
    private static final int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    private static final int DWMWCP_ROUND = 2;

    static final int HTCLIENT = 1;
    static final int HTCAPTION = 2;
    static final int HTLEFT = 10;
    static final int HTRIGHT = 11;
    static final int HTTOP = 12;
    static final int HTTOPLEFT = 13;
    static final int HTTOPRIGHT = 14;
    static final int HTBOTTOM = 15;
    static final int HTBOTTOMLEFT = 16;
    static final int HTBOTTOMRIGHT = 17;

    private static final int SW_MINIMIZE = 6;
    private static final int SW_MAXIMIZE = 3;
    private static final int SW_RESTORE = 9;
    private static final int MONITOR_DEFAULTTONEAREST = 2;

    /** How wide the sizing edge is, in logical pixels. */
    private static final float EDGE = 6;
    /** How far from a corner both edges of a corner reach, in logical pixels. */
    private static final float CORNER = 12;

    /** The drawn windows by handle, for the procedure Windows calls. */
    private static final ConcurrentHashMap<Long, WindowsFrame> FRAMES = new ConcurrentHashMap<>();
    private static volatile MemorySegment procedure;

    private final long hwnd;
    private final MemorySegment handle;
    /** JWM's procedure, which every message this frame does not answer goes on to. */
    private volatile MemorySegment previous = MemorySegment.NULL;

    private WindowsFrame(long hwnd) {
        this.hwnd = hwnd;
        this.handle = MemorySegment.ofAddress(hwnd);
    }

    /** The frame of the window {@code hwnd}, its style changed and its procedure installed; empty off Windows. */
    static Optional<WindowsFrame> of(long hwnd) {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            return Optional.empty();
        }
        try {
            var frame = new WindowsFrame(hwnd);
            if (Calls.INSTANCE.styleAndProc(frame, procedure().address()) == 0) {
                FRAMES.remove(hwnd);
                Report.line("window frame: the window procedure could not be replaced");
                return Optional.empty();
            }
            Report.line("window frame: drawn by the program");
            return Optional.of(frame);
        } catch (RuntimeException | LinkageError e) {
            FRAMES.remove(hwnd);
            Report.line("window frame: the system's title bar stays, " + e);
            return Optional.empty();
        }
    }

    /**
     * The style a drawn window has: the system's whole frame, so it resizes, snaps, animates and has a shadow; the
     * frame's caption is never drawn, since the client area covers it ({@code WM_NCCALCSIZE}).
     */
    static long drawnStyle(long style) {
        return style | WS_CAPTION | WS_THICKFRAME | WS_SYSMENU | WS_MINIMIZEBOX | WS_MAXIMIZEBOX;
    }

    /**
     * What a press at {@code x},{@code y} (screen pixels) on a window whose rect is {@code left, top, right, bottom}
     * means: one of the sizing edges or corners, or {@link #HTCLIENT}. Pure.
     */
    static int hit(int left, int top, int right, int bottom, int x, int y, float scale) {
        float edge = EDGE * scale;
        float corner = CORNER * scale;
        boolean nearLeft = x < left + corner;
        boolean nearRight = x >= right - corner;
        boolean nearTop = y < top + corner;
        boolean nearBottom = y >= bottom - corner;
        if ((nearLeft || nearRight) && (nearTop || nearBottom)) {
            if (nearLeft) {
                return nearTop ? HTTOPLEFT : HTBOTTOMLEFT;
            }
            return nearTop ? HTTOPRIGHT : HTBOTTOMRIGHT;
        }
        if (x < left + edge) {
            return HTLEFT;
        }
        if (x >= right - edge) {
            return HTRIGHT;
        }
        if (y < top + edge) {
            return HTTOP;
        }
        if (y >= bottom - edge) {
            return HTBOTTOM;
        }
        return HTCLIENT;
    }

    /**
     * The pointer went down on the empty part of a drawn bar: one press moves the window with the pointer, two
     * maximize or restore it.
     */
    void press(int clicks) {
        if (clicks == 2) {
            toggleMaximize();
            return;
        }
        if (clicks != 1) {
            return;
        }
        try (var arena = Arena.ofConfined()) {
            var point = arena.allocate(8);
            Calls.INSTANCE.cursorPos(point);
            Calls.INSTANCE.releaseCapture();
            Calls.INSTANCE.moveWindow(handle, WM_NCLBUTTONDOWN, HTCAPTION, point.get(ValueLayout.JAVA_INT, 0),
                    point.get(ValueLayout.JAVA_INT, 4));
        } catch (RuntimeException | LinkageError e) {
            said("move the window", e);
        }
    }

    /** Hides the window in the taskbar. */
    void minimize() {
        try {
            Calls.INSTANCE.show(handle, SW_MINIMIZE);
        } catch (RuntimeException | LinkageError e) {
            said("minimize the window", e);
        }
    }

    /** Maximizes the window if it is not, restores it if it is. */
    void toggleMaximize() {
        try {
            Calls.INSTANCE.show(handle, Calls.INSTANCE.zoomed(handle) ? SW_RESTORE : SW_MAXIMIZE);
        } catch (RuntimeException | LinkageError e) {
            said("maximize the window", e);
        }
    }

    private static void said(String what, Throwable e) {
        Report.line("window frame: could not " + what + ": " + e);
    }

    /** The procedure installed over JWM's: finds this window's frame and lets it decide. */
    private static long windowProc(MemorySegment window, int message, long wParam, long lParam) {
        var frame = FRAMES.get(window.address());
        if (frame != null) {
            return frame.handle(window, message, wParam, lParam);
        }
        try {
            return Calls.INSTANCE.byDefault(window, message, wParam, lParam);
        } catch (Throwable t) { // an exception must not unwind into Windows
            return 0;
        }
    }

    /** One message: the client area, the sizing edges, or JWM's own answer. */
    private long handle(MemorySegment window, int message, long wParam, long lParam) {
        try {
            if (message == WM_NCCALCSIZE) {
                if (wParam != 0 && Calls.INSTANCE.zoomed(window)) {
                    fitWorkArea(window, lParam);
                }
                return 0;
            }
            if (message == WM_NCDESTROY) {
                FRAMES.remove(hwnd);
            }
            if (message == WM_NCHITTEST && !Calls.INSTANCE.zoomed(window)) {
                try (var arena = Arena.ofConfined()) {
                    var rect = arena.allocate(16);
                    if (Calls.INSTANCE.rect(window, rect) != 0) {
                        int x = (short) (lParam & 0xFFFF);
                        int y = (short) ((lParam >>> 16) & 0xFFFF);
                        int hit = hit(rect.get(ValueLayout.JAVA_INT, 0), rect.get(ValueLayout.JAVA_INT, 4),
                                rect.get(ValueLayout.JAVA_INT, 8), rect.get(ValueLayout.JAVA_INT, 12), x, y,
                                Calls.INSTANCE.dpi(window) / 96f);
                        if (hit != HTCLIENT) {
                            return hit;
                        }
                    }
                }
            }
            if (previous.equals(MemorySegment.NULL)) {
                return Calls.INSTANCE.byDefault(window, message, wParam, lParam);
            }
            return Calls.INSTANCE.call(previous, window, message, wParam, lParam);
        } catch (Throwable t) { // an exception must not unwind into Windows
            return 0;
        }
    }

    /** Writes a maximized client area into {@code lParam}'s first rectangle: the monitor's work area. */
    private static void fitWorkArea(MemorySegment window, long lParam) {
        try (var arena = Arena.ofConfined()) {
            var info = arena.allocate(40);
            info.set(ValueLayout.JAVA_INT, 0, 40);
            if (Calls.INSTANCE.monitorInfo(window, info) == 0) {
                return;
            }
            var rect = MemorySegment.ofAddress(lParam).reinterpret(16);
            for (int i = 0; i < 4; i++) {
                rect.set(ValueLayout.JAVA_INT, i * 4, info.get(ValueLayout.JAVA_INT, 20 + i * 4));
            }
        }
    }

    /** The procedure every drawn window installs, made once. */
    private static MemorySegment procedure() {
        var made = procedure;
        if (made == null) {
            try {
                var each = MethodHandles.lookup().findStatic(WindowsFrame.class, "windowProc",
                        MethodType.methodType(long.class, MemorySegment.class, int.class, long.class, long.class));
                made = Linker.nativeLinker().upcallStub(each, Calls.WNDPROC, Arena.global());
                procedure = made;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return made;
    }

    /** One native call: a failure comes back as one exception, whatever the linker threw. */
    @FunctionalInterface
    private interface Native<T> {
        T call() throws Throwable;
    }

    private static <T> T attempt(Native<T> call) {
        try {
            return call.call();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** The Win32 calls, loaded on first use on Windows. */
    private static final class Calls {

        private static final Linker LINKER = Linker.nativeLinker();
        private static final FunctionDescriptor WNDPROC = FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
        private static final Calls INSTANCE = new Calls();

        private final MethodHandle getStyle;
        private final MethodHandle setStyle;
        private final MethodHandle callProc;
        private final MethodHandle getRect;
        private final MethodHandle isZoomed;
        private final MethodHandle getCursor;
        private final MethodHandle release;
        private final MethodHandle sendMessage;
        private final MethodHandle showWindow;
        private final MethodHandle monitor;
        private final MethodHandle monitorInfo;
        private final MethodHandle setWindowPos;
        private final MethodHandle dpiForWindow;
        private final MethodHandle defProc;
        private final MethodHandle extendFrame;
        private final MethodHandle setAttribute;

        private Calls() {
            var user32 = SymbolLookup.libraryLookup("user32", Arena.global());
            getStyle = down(user32, "GetWindowLongPtrW",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            setStyle = down(user32, "SetWindowLongPtrW",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG));
            callProc = down(user32, "CallWindowProcW",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            getRect = down(user32, "GetWindowRect",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            isZoomed = down(user32, "IsZoomed", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            getCursor = down(user32, "GetCursorPos", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            release = down(user32, "ReleaseCapture", FunctionDescriptor.of(ValueLayout.JAVA_INT));
            sendMessage = down(user32, "SendMessageW",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            showWindow = down(user32, "ShowWindow",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            monitor = down(user32, "MonitorFromWindow",
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            monitorInfo = down(user32, "GetMonitorInfoW",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            setWindowPos = down(user32, "SetWindowPos",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT));
            dpiForWindow = user32.find("GetDpiForWindow")
                    .map(s -> down(user32, "GetDpiForWindow", FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS))).orElse(null);
            defProc = down(user32, "DefWindowProcW",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            var dwm = SymbolLookup.libraryLookup("dwmapi", Arena.global());
            extendFrame = down(dwm, "DwmExtendFrameIntoClientArea",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            setAttribute = down(dwm, "DwmSetWindowAttribute",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        }

        private static MethodHandle down(SymbolLookup lookup, String name, FunctionDescriptor descriptor) {
            return LINKER.downcallHandle(lookup.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)),
                    descriptor);
        }

        /**
         * Installs {@code stub} as the window procedure, then changes the style and has the frame computed again,
         * so the first {@code WM_NCCALCSIZE} after it is already answered by {@code frame}; then the shadow and the
         * corners. Returns the procedure it replaced, or 0 with the window left as it was.
         */
        long styleAndProc(WindowsFrame frame, long stub) {
            return attempt(() -> {
                var window = frame.handle;
                FRAMES.put(frame.hwnd, frame);
                long old = (long) setStyle.invokeExact(window, GWLP_WNDPROC, stub);
                if (old == 0) {
                    return 0L;
                }
                frame.previous = MemorySegment.ofAddress(old);
                long style = (long) getStyle.invokeExact(window, GWL_STYLE);
                long restyled = (long) setStyle.invokeExact(window, GWL_STYLE, drawnStyle(style));
                int reframed = (int) setWindowPos.invokeExact(window, MemorySegment.NULL, 0, 0, 0, 0,
                        SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED);
                if (restyled == 0 || reframed == 0) {
                    long _ = (long) setStyle.invokeExact(window, GWLP_WNDPROC, old);
                    throw new IllegalStateException("the window's style could not be changed");
                }
                shadow(window);
                return old;
            });
        }

        /** The shadow (the frame one pixel into the client area) and, on Windows 11, rounded corners; best effort. */
        private void shadow(MemorySegment window) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var margins = arena.allocate(16);
                for (int i = 0; i < 4; i++) {
                    margins.set(ValueLayout.JAVA_INT, i * 4L, 1);
                }
                int _ = (int) extendFrame.invokeExact(window, margins);
                var round = arena.allocate(ValueLayout.JAVA_INT);
                round.set(ValueLayout.JAVA_INT, 0, DWMWCP_ROUND);
                int _ = (int) setAttribute.invokeExact(window, DWMWA_WINDOW_CORNER_PREFERENCE, round, 4);
            }
        }

        long byDefault(MemorySegment window, int message, long wParam, long lParam) {
            return attempt(() -> (long) defProc.invokeExact(window, message, wParam, lParam));
        }

        int rect(MemorySegment window, MemorySegment into) {
            return attempt(() -> (int) getRect.invokeExact(window, into));
        }

        boolean zoomed(MemorySegment window) {
            return attempt(() -> (int) isZoomed.invokeExact(window)) != 0;
        }

        int dpi(MemorySegment window) {
            return dpiForWindow == null ? 96 : attempt(() -> (int) dpiForWindow.invokeExact(window));
        }

        void cursorPos(MemorySegment into) {
            attempt(() -> (int) getCursor.invokeExact(into));
        }

        void releaseCapture() {
            attempt(() -> (int) release.invokeExact());
        }

        void moveWindow(MemorySegment window, int message, int hit, int x, int y) {
            long at = ((long) (y & 0xFFFF) << 16) | (x & 0xFFFFL);
            attempt(() -> (long) sendMessage.invokeExact(window, message, (long) hit, at));
        }

        void show(MemorySegment window, int how) {
            attempt(() -> (int) showWindow.invokeExact(window, how));
        }

        int monitorInfo(MemorySegment window, MemorySegment into) {
            return attempt(() -> {
                var screen = (MemorySegment) monitor.invokeExact(window, MONITOR_DEFAULTTONEAREST);
                return (int) monitorInfo.invokeExact(screen, into);
            });
        }

        long call(MemorySegment previous, MemorySegment window, int message, long wParam, long lParam) {
            return attempt(() -> (long) callProc.invokeExact(previous, window, message, wParam, lParam));
        }
    }
}
