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
 * One window's screen reader bridge on macOS: AccessKit's subclassing adapter on the window's content view, fed
 * {@link AccessTree}s and turning what VoiceOver asks into {@link Interaction.Read} events.
 *
 * <p>Nothing is built until a reader listens: the adapter asks for the whole tree once (its activation callback),
 * and from then on {@link #update} sends what changed after each frame that may have changed it; while no reader
 * listens {@link #update} costs one native call that returns at once. An action a reader asks for is read, freed and
 * queued for the UI thread as the {@code Interaction.Read} of the node it names, so it does what the same press or
 * key does; a selection it sets or text it types is read against the tree it was last sent. A callback that throws is reported and answers as little as it can (the last focus), never into the
 * library.
 *
 * <p>Resource (OOP): owns the adapter and the callbacks' native stubs; {@link #close} frees them and may be called
 * more than once. UI thread only, which is where AppKit calls the callbacks too.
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
    private AccessTree sent;

    /**
     * A platform's adapter as the bridge drives it: made with the two callbacks, asked to update with a factory,
     * told the window's keyboard focus, freed; and the freeing of a request it handed the action callback.
     */
    interface Adapter {
        /** Makes the adapter, which calls {@code activation} and {@code action} back. */
        MemorySegment make(MemorySegment activation, MemorySegment action);

        /** Asks {@code factory} for an update if a reader listens. */
        void update(MemorySegment adapter, MemorySegment factory);

        /** The window gained or lost the keyboard. */
        void focused(MemorySegment adapter, boolean on);

        /** Frees the adapter. */
        void free(MemorySegment adapter);

        /** Frees a request the adapter handed the action callback. */
        void freeRequest(MemorySegment request);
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
            this.factory = linker.upcallStub(changes, AccessKit.FACTORY, arena);
            this.adapter = platform.make(linker.upcallStub(activate, AccessKit.FACTORY, arena),
                    linker.upcallStub(act, AccessKit.ACTION_HANDLER, arena));
        } catch (ReflectiveOperationException e) {
            arena.close();
            throw new IllegalStateException(e);
        }
    }

    /**
     * The bridge for the window {@code nsWindow}, or empty with the reason reported once: off by
     * {@code -Dlotus.access=off}, no library, a library without the macOS adapter.
     *
     * @param build    the tree now, given the last one built (for its ids and equal nodes)
     * @param reader   what a reader's action becomes, fed on the UI thread
     * @param later    runs a task on the UI thread after the current one
     * @param scale    physical pixels per logical pixel
     * @param title    the window's name
     */
    static Optional<AccessBridge> open(long nsWindow, UnaryOperator<AccessTree> build,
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
        var mac = kit.get().mac();
        if (mac.isEmpty()) {
            tellOnce("accessibility: off, " + kit.get().file() + " has no macOS adapter");
            return Optional.empty();
        }
        var k = kit.get();
        var m = mac.get();
        Adapter adapter = new Adapter() {
            @Override
            public MemorySegment make(MemorySegment activation, MemorySegment action) {
                return m.adapter(nsWindow, activation, action);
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
                k.freeRequest(request);
            }
        };
        return Optional.of(new AccessBridge(k, adapter, build, reader, later, scale,
                Objects.requireNonNull(title, "title")));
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

    /** The activation callback: the whole tree, with its info. */
    private MemorySegment activate(MemorySegment ignored) {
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

    /** The update factory: what changed since the last tree sent. */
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
            if (sent != null) {
                read(sent, asked).ifPresent(read -> later.accept(() -> reader.accept(read)));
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
