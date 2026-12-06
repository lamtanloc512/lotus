package lotus.desktop;

import java.lang.foreign.Arena;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.UnaryOperator;
import lotus.core.AccessTree;
import lotus.core.Interaction;
import lotus.core.Report;

/**
 * One window's screen reader bridge: AccessKit's adapter for the platform, fed {@link AccessTree}s and turning what a
 * reader asks into {@link Interaction.Read} events. On macOS the adapter sits on the window's content view
 * (VoiceOver), on Windows on its {@code HWND} (UI Automation: Narrator, NVDA), on Linux on the accessibility bus for
 * the application (AT-SPI: Orca).
 *
 * <p>Nothing is built until a reader listens. When one starts, the adapter asks for the whole tree: on the UI thread it
 * is built and returned at once; where the adapter asks from a thread of its own (AT-SPI) the bridge answers nothing
 * then, and the UI thread sends the whole tree with its next {@link #update}. From then on {@link #update} sends what
 * changed after each frame that may have changed it; while no reader listens it costs one native call that returns at
 * once. When the reader stops (AT-SPI says so), the next one is sent the whole tree again. An action a reader asks for,
 * from any thread, is read and freed at once, read against the tree the reader was last sent (a selection it sets or
 * text it types too) and queued for the UI thread, so it does what the same press or key does. A callback that throws
 * is reported and answers as little as it can (the last focus), never into the library.
 *
 * <p>Resource (OOP): owns the adapter and the callbacks' native stubs; {@link #close} frees them and may be called
 * more than once. {@link #update}, {@link #focused}, {@link #bounds} and {@link #close} on the UI thread only; the
 * callbacks may come on any thread.
 */
@SuppressWarnings("restricted") // native access is the point; hosts run with --enable-native-access
final class AccessBridge implements AutoCloseable {

    private final AccessKit kit;
    private final Adapter platform;
    private final Arena arena = Arena.ofShared();
    private final UnaryOperator<AccessTree> build;
    private final Consumer<Interaction.Read> reader;
    private final Consumer<Runnable> later;
    private final DoubleSupplier scale;
    private final String title;
    private final MemorySegment factory;
    private MemorySegment adapter;
    private volatile AccessTree sent;

    /**
     * A platform's adapter as the bridge drives it: made with the three callbacks, asked to update with a factory,
     * told the window's keyboard focus and place, freed; and the freeing of a request it handed the action callback.
     */
    interface Adapter {
        /** Makes the adapter, which calls {@code activation}, {@code action} and {@code deactivation} back. */
        MemorySegment make(MemorySegment activation, MemorySegment action, MemorySegment deactivation);

        /** Whether the adapter asks for the first tree on the UI thread, so it can be built and answered at once. */
        boolean activatesOnUiThread();

        /** Asks {@code factory} for an update if a reader listens. */
        void update(MemorySegment adapter, MemorySegment factory);

        /** The window gained or lost the keyboard. */
        void focused(MemorySegment adapter, boolean on);

        /** The window's place on screen in physical pixels, frame and content, for an adapter that cannot see it. */
        default void bounds(MemorySegment adapter, double[] outer, double[] inner) {
        }

        /** Frees the adapter. */
        void free(MemorySegment adapter);

        /** Frees a request the adapter handed the action callback. */
        void freeRequest(MemorySegment request);
    }

    /** What a bridge is made on: a macOS window, a Windows window, or the application on Linux. */
    sealed interface Target {
        /** An {@code NSWindow}. */
        record Mac(long nsWindow) implements Target {
        }

        /** A window's {@code HWND}, not shown yet. */
        record Windows(long hwnd) implements Target {
        }

        /** The application on the AT-SPI bus. */
        record Unix() implements Target {
        }
    }

    AccessBridge(AccessKit kit, Adapter platform, UnaryOperator<AccessTree> build,
                 Consumer<Interaction.Read> reader, Consumer<Runnable> later, DoubleSupplier scale, String title) {
        this.kit = kit;
        this.platform = platform;
        this.build = build;
        this.reader = reader;
        this.later = later;
        this.scale = scale;
        this.title = title;
        try {
            var lookup = MethodHandles.lookup();
            var linker = Linker.nativeLinker();
            var activate = lookup.bind(this, "activate", MethodType.methodType(MemorySegment.class,
                    MemorySegment.class));
            var changes = lookup.bind(this, "changes", MethodType.methodType(MemorySegment.class,
                    MemorySegment.class));
            var act = lookup.bind(this, "act", MethodType.methodType(void.class, MemorySegment.class,
                    MemorySegment.class));
            var deactivate = lookup.bind(this, "deactivate", MethodType.methodType(void.class,
                    MemorySegment.class));
            this.factory = linker.upcallStub(changes, AccessKit.FACTORY, arena);
            this.adapter = platform.make(linker.upcallStub(activate, AccessKit.FACTORY, arena),
                    linker.upcallStub(act, AccessKit.ACTION_HANDLER, arena),
                    linker.upcallStub(deactivate, AccessKit.DEACTIVATION_HANDLER, arena));
        } catch (ReflectiveOperationException e) {
            arena.close();
            throw new IllegalStateException(e);
        }
    }

    /**
     * The bridge for {@code target}, or empty with the reason reported once: off by {@code -Dlotus.access=off}, no
     * library, a library without the adapter the target needs.
     *
     * @param build    the tree now, given the last one built (for its ids and equal nodes)
     * @param reader   what a reader's action becomes, fed on the UI thread
     * @param later    runs a task on the UI thread after the current one; callable from any thread
     * @param scale    physical pixels per logical pixel
     * @param title    the window's name
     */
    static Optional<AccessBridge> open(Target target, UnaryOperator<AccessTree> build,
                                       Consumer<Interaction.Read> reader, Consumer<Runnable> later,
                                       DoubleSupplier scale, String title) {
        if ("off".equals(System.getProperty("lotus.access"))) {
            return Optional.empty();
        }
        var kit = AccessKit.load();
        if (kit.isEmpty()) {
            tellOnce("accessibility: off, " + AccessKit.why().orElse("no AccessKit library"));
            return Optional.empty();
        }
        var k = kit.get();
        Optional<Adapter> adapter = switch (target) {
            case Target.Mac(long nsWindow) -> k.mac().map(m -> mac(k, m, nsWindow));
            case Target.Windows(long hwnd) -> k.windows().map(w -> windows(k, w, hwnd));
            case Target.Unix() -> k.unix().map(u -> unix(k, u));
        };
        if (adapter.isEmpty()) {
            tellOnce("accessibility: off, " + k.file() + " has no adapter for " + target);
            return Optional.empty();
        }
        return Optional.of(new AccessBridge(k, adapter.get(), build, reader, later, scale,
                Objects.requireNonNull(title, "title")));
    }

    private static Adapter mac(AccessKit kit, AccessKit.Mac m, long nsWindow) {
        return new Adapter() {
            @Override
            public MemorySegment make(MemorySegment activation, MemorySegment action, MemorySegment deactivation) {
                return m.adapter(nsWindow, activation, action);
            }

            @Override
            public boolean activatesOnUiThread() {
                return true;
            }

            @Override
            public void update(MemorySegment adapter, MemorySegment factory) {
                m.update(adapter, factory);
            }

            @Override
            public void focused(MemorySegment adapter, boolean on) {
                m.focused(adapter, on);
            }

            @Override
            public void free(MemorySegment adapter) {
                m.free(adapter);
            }

            @Override
            public void freeRequest(MemorySegment request) {
                kit.freeRequest(request);
            }
        };
    }

    private static Adapter windows(AccessKit kit, AccessKit.Windows w, long hwnd) {
        return new Adapter() {
            @Override
            public MemorySegment make(MemorySegment activation, MemorySegment action, MemorySegment deactivation) {
                return w.adapter(hwnd, activation, action);
            }

            @Override
            public boolean activatesOnUiThread() {
                return true;
            }

            @Override
            public void update(MemorySegment adapter, MemorySegment factory) {
                w.update(adapter, factory);
            }

            @Override
            public void focused(MemorySegment adapter, boolean on) {
            }

            @Override
            public void free(MemorySegment adapter) {
                w.free(adapter);
            }

            @Override
            public void freeRequest(MemorySegment request) {
                kit.freeRequest(request);
            }
        };
    }

    private static Adapter unix(AccessKit kit, AccessKit.Unix u) {
        return new Adapter() {
            @Override
            public MemorySegment make(MemorySegment activation, MemorySegment action, MemorySegment deactivation) {
                return u.adapter(activation, action, deactivation);
            }

            @Override
            public boolean activatesOnUiThread() {
                return false;
            }

            @Override
            public void update(MemorySegment adapter, MemorySegment factory) {
                u.update(adapter, factory);
            }

            @Override
            public void focused(MemorySegment adapter, boolean on) {
                u.focused(adapter, on);
            }

            @Override
            public void bounds(MemorySegment adapter, double[] outer, double[] inner) {
                u.bounds(adapter, outer, inner);
            }

            @Override
            public void free(MemorySegment adapter) {
                u.free(adapter);
            }

            @Override
            public void freeRequest(MemorySegment request) {
                kit.freeRequest(request);
            }
        };
    }

    private static final java.util.concurrent.atomic.AtomicBoolean TOLD = new java.util.concurrent.atomic.AtomicBoolean();

    /** Why there is no bridge, said for the first window only. */
    private static void tellOnce(String why) {
        if (TOLD.compareAndSet(false, true)) {
            Report.line(why);
        }
    }

    /** After a frame: sends what changed if a reader listens. */
    void update() {
        if (adapter != null) {
            platform.update(adapter, factory);
        }
    }

    /** The window gained or lost the keyboard. */
    void focused(boolean on) {
        if (adapter != null) {
            platform.focused(adapter, on);
        }
    }

    /** The window moved or changed size: its frame and content on screen, in physical pixels, as x0, y0, x1, y1. */
    void bounds(double[] outer, double[] inner) {
        if (adapter != null) {
            platform.bounds(adapter, outer, inner);
        }
    }

    @Override
    public void close() {
        if (adapter == null) {
            return;
        }
        var gone = adapter;
        adapter = null;
        try {
            platform.free(gone);
        } finally {
            arena.close();
        }
    }

    /**
     * The activation callback: the whole tree, with its info, when it comes on the UI thread; else nothing, and the
     * UI thread sends the whole tree next.
     */
    private MemorySegment activate(MemorySegment ignored) {
        if (!platform.activatesOnUiThread()) {
            try {
                later.accept(this::begin);
            } catch (Throwable t) {
                Report.line("accessibility: could not start: " + t);
            }
            return MemorySegment.NULL;
        }
        try {
            var tree = build.apply(sent != null ? sent : AccessTree.EMPTY);
            var update = kit.write(AccessUpdate.full(tree, (float) scale.getAsDouble(), title));
            sent = tree;
            return update;
        } catch (Throwable t) {
            Report.line("accessibility: could not build the tree: " + t);
            return MemorySegment.NULL;
        }
    }

    /** A reader started off the UI thread: the whole tree goes with this update. */
    private void begin() {
        sent = null;
        update();
    }

    /** The deactivation callback: the next reader gets the whole tree. */
    private void deactivate(MemorySegment ignored) {
        try {
            later.accept(() -> sent = null);
        } catch (Throwable t) {
            Report.line("accessibility: could not stop: " + t);
        }
    }

    /** The update factory: what changed since the last tree sent, or the whole tree when none was. */
    private MemorySegment changes(MemorySegment ignored) {
        try {
            var before = sent != null ? sent : AccessTree.EMPTY;
            var tree = build.apply(before);
            var update = kit.write(sent == null ? AccessUpdate.full(tree, (float) scale.getAsDouble(), title)
                    : AccessUpdate.changes(before, tree, (float) scale.getAsDouble(), title));
            sent = tree;
            return update;
        } catch (Throwable t) {
            Report.line("accessibility: could not build an update: " + t);
            try {
                return kit.write(AccessUpdate.focusOnly(sent != null ? sent.focus() : AccessTree.ROOT));
            } catch (Throwable again) {
                return MemorySegment.NULL;
            }
        }
    }

    /**
     * The action handler: owns {@code request}, so reads and frees it, then queues the read it asks of the tree the
     * reader was last sent.
     */
    private void act(MemorySegment request, MemorySegment ignored) {
        try {
            var asked = AccessKit.read(request);
            platform.freeRequest(request);
            var tree = sent;
            if (tree != null) {
                read(tree, asked).ifPresent(read -> later.accept(() -> reader.accept(read)));
            }
        } catch (Throwable t) {
            Report.line("accessibility: could not take an action: " + t);
        }
    }

    /**
     * What {@code asked} becomes in {@code tree}: the action on the node it names, a selection's run places turned
     * into offsets of the text that holds both ends, a replacement's text. Empty for an action no node offers, a node
     * the tree lacks, a selection whose ends are in no run or in two texts, and a replacement with no text.
     */
    static Optional<Interaction.Read> read(AccessTree tree, AccessKit.Request asked) {
        if (asked.action().isEmpty()) {
            return Optional.empty();
        }
        var action = asked.action().get();
        return switch (action) {
            case SET_TEXT_SELECTION -> asked.selection().flatMap(s -> {
                var anchor = tree.textPlace(s.anchorRun(), (int) s.anchorCharacter());
                var focus = tree.textPlace(s.focusRun(), (int) s.focusCharacter());
                if (anchor.isEmpty() || focus.isEmpty() || anchor.get().node() != focus.get().node()) {
                    return Optional.empty();
                }
                return tree.node(anchor.get().node()).map(n -> new Interaction.Read(action, n.path(),
                        new Interaction.Read.Select(anchor.get().offset(), focus.get().offset())));
            });
            case REPLACE_SELECTED_TEXT -> asked.value().flatMap(text -> tree.node(asked.node())
                    .map(n -> new Interaction.Read(action, n.path(), new Interaction.Read.Replace(text))));
            default -> tree.node(asked.node()).map(n -> new Interaction.Read(action, n.path()));
        };
    }
}
