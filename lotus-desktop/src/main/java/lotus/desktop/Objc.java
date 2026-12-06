package lotus.desktop;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * The Objective-C runtime through the Foreign Function API, macOS only: just enough to send messages to
 * AppKit objects ({@code objc_msgSend} with pointer and integer arguments) and to add a class whose method
 * calls back into Java. Engine (OOP): loaded once, on first use; every call must come from the AppKit main
 * thread, as JWM's event callbacks do.
 */
@SuppressWarnings("restricted") // native access is the point; hosts run with --enable-native-access
final class Objc {

    private Objc() {
    }

    private static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG;
    private static final java.lang.foreign.AddressLayout PTR = ValueLayout.ADDRESS;
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup OBJC = SymbolLookup.libraryLookup("/usr/lib/libobjc.A.dylib", Arena.global());
    private static final MemorySegment MSG_SEND = OBJC.find("objc_msgSend").orElseThrow();

    private static final MethodHandle GET_CLASS = function("objc_getClass", FunctionDescriptor.of(PTR, PTR));
    private static final MethodHandle SEL = function("sel_registerName", FunctionDescriptor.of(PTR, PTR));
    private static final MethodHandle ALLOCATE_CLASS = function("objc_allocateClassPair",
            FunctionDescriptor.of(PTR, PTR, PTR, LONG));
    private static final MethodHandle ADD_METHOD = function("class_addMethod",
            FunctionDescriptor.of(ValueLayout.JAVA_BYTE, PTR, PTR, PTR, PTR));
    private static final MethodHandle REGISTER_CLASS = function("objc_registerClassPair",
            FunctionDescriptor.ofVoid(PTR));
    private static final MethodHandle CLASS_OF = function("object_getClass", FunctionDescriptor.of(PTR, PTR));

    // objc_msgSend with the argument types each message takes (it must be called with the exact prototype)
    private static final MethodHandle SEND = send(FunctionDescriptor.of(PTR, PTR, PTR));
    private static final MethodHandle SEND_P = send(FunctionDescriptor.of(PTR, PTR, PTR, PTR));
    private static final MethodHandle SEND_PPPP = send(FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR, PTR));
    private static final MethodHandle SEND_PPP = send(FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR));
    private static final MethodHandle SEND_L = send(FunctionDescriptor.of(PTR, PTR, PTR, LONG));
    private static final MethodHandle SEND_RETURNS_LONG = send(FunctionDescriptor.of(LONG, PTR, PTR));

    private static MethodHandle function(String name, FunctionDescriptor type) {
        return LINKER.downcallHandle(OBJC.find(name).orElseThrow(), type);
    }

    private static MethodHandle send(FunctionDescriptor type) {
        return LINKER.downcallHandle(MSG_SEND, type);
    }

    private static RuntimeException wrap(Throwable t) {
        return t instanceof RuntimeException r ? r : new IllegalStateException("Objective-C call failed", t);
    }

    /** The class named {@code name}, or the null pointer. */
    static MemorySegment cls(String name) {
        try (var arena = Arena.ofConfined()) {
            return (MemorySegment) GET_CLASS.invokeExact(arena.allocateFrom(name));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** The selector named {@code name}. */
    static MemorySegment sel(String name) {
        try (var arena = Arena.ofConfined()) {
            return (MemorySegment) SEL.invokeExact(arena.allocateFrom(name));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector]}. */
    static MemorySegment send(MemorySegment target, String selector) {
        try {
            return (MemorySegment) SEND.invokeExact(target, sel(selector));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector:arg]}. */
    static MemorySegment send(MemorySegment target, String selector, MemorySegment arg) {
        try {
            return (MemorySegment) SEND_P.invokeExact(target, sel(selector), arg);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector:a b:b c:c d:d]}. */
    static MemorySegment send(MemorySegment target, String selector, MemorySegment a, MemorySegment b,
                              MemorySegment c, MemorySegment d) {
        try {
            return (MemorySegment) SEND_PPPP.invokeExact(target, sel(selector), a, b, c, d);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector:a b:b c:c]}. */
    static MemorySegment send(MemorySegment target, String selector, MemorySegment a, MemorySegment b,
                              MemorySegment c) {
        try {
            return (MemorySegment) SEND_PPP.invokeExact(target, sel(selector), a, b, c);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector:value]} with an integer argument. */
    static MemorySegment send(MemorySegment target, String selector, long value) {
        try {
            return (MemorySegment) SEND_L.invokeExact(target, sel(selector), value);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [target selector]} returning an integer. */
    static long sendForLong(MemorySegment target, String selector) {
        try {
            return (long) SEND_RETURNS_LONG.invokeExact(target, sel(selector));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /**
     * Whether the calling thread is AppKit's main thread, the only one that may change the menu bar or move a
     * window: from another thread AppKit throws, and an Objective-C exception that reaches the JVM aborts it.
     */
    static boolean onMainThread() {
        return (sendForLong(cls("NSThread"), "isMainThread") & 0xFF) != 0; // a BOOL is a byte: the rest of the register is not defined
    }

    /** The Java text of the NSString {@code string}; empty for nil. */
    static String text(MemorySegment string) {
        return string.equals(MemorySegment.NULL) ? "" : send(string, "UTF8String").reinterpret(4096).getString(0);
    }

    /** {@code [[NSString alloc] initWithUTF8String:s]}: retained, owned by the caller (menus keep theirs). */
    static MemorySegment string(String s) {
        try (var arena = Arena.ofConfined()) {
            var alloc = send(cls("NSString"), "alloc");
            return send(alloc, "initWithUTF8String:", arena.allocateFrom(s));
        }
    }

    /**
     * Whether {@code object}'s class is the one it reports: not so once key-value observing has swapped in a class of
     * its own, which a later subclass swapped in on top would break.
     */
    static boolean reportsItsOwnClass(MemorySegment object) {
        try {
            return ((MemorySegment) CLASS_OF.invokeExact(object)).equals(send(object, "class"));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** {@code [[cls alloc] init]}. */
    static MemorySegment create(String cls) {
        return send(send(cls(cls), "alloc"), "init");
    }

    /**
     * A subclass of NSObject named {@code name} whose methods {@code methods} (selector to implementation, each
     * taking one object and returning nothing) run their implementations; made once per process.
     */
    static MemorySegment defineClass(String name, java.util.Map<String, MemorySegment> methods) {
        var existing = cls(name);
        if (!existing.equals(MemorySegment.NULL)) {
            return existing;
        }
        try (var arena = Arena.ofConfined()) {
            var made = (MemorySegment) ALLOCATE_CLASS.invokeExact(cls("NSObject"), arena.allocateFrom(name), 0L);
            for (var method : methods.entrySet()) {
                byte added = (byte) ADD_METHOD.invokeExact(made, sel(method.getKey()), method.getValue(),
                        arena.allocateFrom("v@:@"));
                if (added == 0) {
                    throw new IllegalStateException("could not add " + method.getKey() + " to " + name);
                }
            }
            REGISTER_CLASS.invokeExact(made);
            return made;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** A C function pointer {@code void (id self, SEL cmd, id sender)} that calls {@code target}. */
    static MemorySegment callback(MethodHandle target) {
        return LINKER.upcallStub(target, FunctionDescriptor.ofVoid(PTR, PTR, PTR), Arena.global());
    }
}
