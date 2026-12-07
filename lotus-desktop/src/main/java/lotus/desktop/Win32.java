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
 * The few Win32 calls JWM's Windows library does not offer, through the FFM API: the {@code HWND} of the window JWM
 * just made, which the screen reader bridge needs before the window is shown.
 *
 * <p>A JWM window is of the window class {@value #JWM_CLASS}, belongs to the thread that made it (the UI thread),
 * carries JWM's own object as its {@value #JWM_PROP} property, and stays hidden until it is shown. JWM also makes a
 * hidden helper window of the same class on that thread, which has no such property. Right after
 * {@code App.makeWindow()} on the UI thread, the window sought is the one hidden window of that class with that
 * property the thread owns; with none or several, there is no answer rather than a wrong one.
 *
 * <p>Pure lookups behind {@link #newWindow}: {@link #pick} is the choice, a function of what the thread's windows are.
 * UI thread only; on another system {@link #newWindow} is empty.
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
     * One of a thread's top-level windows: its handle, class name, whether it is shown and whether it carries JWM's
     * object ({@value #JWM_PROP}), which JWM's hidden helper window does not.
     */
    record Seen(long hwnd, String className, boolean visible, boolean owned) {
    }

    /** The one hidden JWM window of a program among {@code windows}; empty with none or more than one. */
    static Optional<Long> pick(List<Seen> windows) {
        long found = 0;
        int count = 0;
        for (var w : windows) {
            if (!w.visible() && w.owned() && JWM_CLASS.equals(w.className())) {
                found = w.hwnd();
                count++;
            }
        }
        return count == 1 ? Optional.of(found) : Optional.empty();
    }

    /** The {@code HWND} of the JWM window this thread made and has not shown yet; empty off Windows. */
    static Optional<Long> newWindow() {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            return Optional.empty();
        }
        try {
            var windows = Calls.INSTANCE.windows();
            var picked = pick(windows);
            if (picked.isEmpty()) {
                Report.line("win32: no new JWM window among the thread's windows " + windows);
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
                collecting.add(new Seen(hwnd.address(), new String(chars), shown, held.address() != 0));
            } catch (Throwable t) {
                return 0;
            }
            return 1;
        }
    }
}
