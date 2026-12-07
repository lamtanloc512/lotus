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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.core.Report;

/**
 * The few Win32 calls JWM's Windows library does not offer, through the FFM API: the {@code HWND} of a window JWM
 * made, which the screen reader bridge and the drawn frame need before the window is shown.
 *
 * <p>A JWM window is of the window class {@value #JWM_CLASS}, belongs to the thread that made it (the UI thread), and
 * carries JWM's own object as its {@value #JWM_PROP} property: the same pointer the Java {@code Window} holds
 * ({@code Native._ptr}). JWM also makes a hidden helper window of the same class on that thread, which has no such
 * property. The window sought is the one of that class whose property is the Java window's pointer; failing that (a
 * JWM that keeps its object elsewhere), the one hidden window of that class with the property set; with none or
 * several, there is no answer rather than a wrong one.
 *
 * <p>Pure lookups behind {@link #windowOf}: {@link #pick} is the choice, a function of what the thread's windows are.
 * UI thread only; on another system {@link #windowOf} is empty.
 */
@SuppressWarnings("restricted") // native access is the point; hosts run with --enable-native-access
final class Win32 {

    /** The window class JWM registers ({@code JWM_WIN32_WINDOW_CLASS_NAME}). */
    static final String JWM_CLASS = "JWM_WINDOW";
    /** The property JWM sets on each window it makes for a program ({@code SetPropW(hwnd, L"JWM", this)}). */
    static final String JWM_PROP = "JWM";

    private Win32() {
    }

    /**
     * One of a thread's top-level windows: its handle, class name, whether it is shown and JWM's object it carries
     * ({@value #JWM_PROP}; 0 for none, as JWM's hidden helper window).
     */
    record Seen(long hwnd, String className, boolean visible, long owner) {
    }

    /**
     * The window among {@code windows} whose JWM object is {@code jwm}, else the one hidden JWM window that carries
     * an object; empty with none or more than one.
     */
    static Optional<Long> pick(List<Seen> windows, long jwm) {
        var exact = only(windows, w -> jwm != 0 && w.owner() == jwm && JWM_CLASS.equals(w.className()));
        return exact.isPresent() ? exact
                : only(windows, w -> !w.visible() && w.owner() != 0 && JWM_CLASS.equals(w.className()));
    }

    private static Optional<Long> only(List<Seen> windows, java.util.function.Predicate<Seen> wanted) {
        long found = 0;
        int count = 0;
        for (var w : windows) {
            if (wanted.test(w)) {
                found = w.hwnd();
                count++;
            }
        }
        return count == 1 ? Optional.of(found) : Optional.empty();
    }

    /** The {@code HWND} of {@code window}, a JWM window this thread made; empty off Windows. */
    static Optional<Long> windowOf(io.github.humbleui.jwm.Window window) {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            return Optional.empty();
        }
        try {
            var windows = Calls.INSTANCE.windows();
            var picked = pick(windows, io.github.humbleui.jwm.impl.Native.getPtr(window));
            if (picked.isEmpty()) {
                Report.line("win32: the window's HWND is not among the thread's windows " + windows);
            }
            return picked;
        } catch (Throwable t) {
            Report.line("accessibility: could not list the thread's windows: " + t);
            return Optional.empty();
        }
    }

    /** The handles, loaded on first use on Windows. */
    private static final class Calls {
        private static final Linker LINKER = Linker.nativeLinker();
        private static final FunctionDescriptor ENUM_PROC = FunctionDescriptor.of(ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_LONG);
        /** Made last: its constructor reads the fields above, which statics in front of it leave still null. */
        private static final Calls INSTANCE = new Calls();

        private final MethodHandle currentThread;
        private final MethodHandle enumThreadWindows;
        private final MethodHandle className;
        private final MethodHandle visible;
        private final MethodHandle property;
        private List<Seen> collecting;

        private Calls() {
            var user32 = SymbolLookup.libraryLookup("user32", Arena.global());
            var kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            currentThread = LINKER.downcallHandle(kernel32.find("GetCurrentThreadId").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT));
            enumThreadWindows = LINKER.downcallHandle(user32.find("EnumThreadWindows").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_LONG));
            className = LINKER.downcallHandle(user32.find("GetClassNameW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT));
            visible = LINKER.downcallHandle(user32.find("IsWindowVisible").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            property = LINKER.downcallHandle(user32.find("GetPropW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        }

        synchronized List<Seen> windows() throws Throwable {
            collecting = new ArrayList<>();
            try (var arena = Arena.ofConfined()) {
                var each = MethodHandles.lookup().bind(this, "each", MethodType.methodType(int.class,
                        MemorySegment.class, long.class));
                var stub = LINKER.upcallStub(each, ENUM_PROC, arena);
                int thread = (int) currentThread.invokeExact();
                int ignored = (int) enumThreadWindows.invokeExact(thread, stub, 0L);
                return List.copyOf(collecting);
            } finally {
                collecting = null;
            }
        }

        private int each(MemorySegment hwnd, long ignored) {
            try (var arena = Arena.ofConfined()) {
                var name = arena.allocate(ValueLayout.JAVA_CHAR, 128);
                int length = (int) className.invokeExact(hwnd, name, 128);
                var chars = new char[Math.max(0, length)];
                for (int i = 0; i < chars.length; i++) {
                    chars[i] = name.getAtIndex(ValueLayout.JAVA_CHAR, i);
                }
                boolean shown = (int) visible.invokeExact(hwnd) != 0;
                var prop = arena.allocateFrom(JWM_PROP, java.nio.charset.StandardCharsets.UTF_16LE);
                var held = (MemorySegment) property.invokeExact(hwnd, prop);
                collecting.add(new Seen(hwnd.address(), new String(chars), shown, held.address()));
            } catch (Throwable t) {
                return 0;
            }
            return 1;
        }
    }
}
