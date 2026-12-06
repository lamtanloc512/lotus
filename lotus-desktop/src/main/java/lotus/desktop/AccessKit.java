package lotus.desktop;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.core.AccessAction;

/**
 * AccessKit's C library (0.23.2) through the FFM API: writes an {@link AccessUpdate} into the library's tree update,
 * reads an action request, and makes and drives the platform's adapter: on macOS the one that answers VoiceOver for a
 * window, on Windows the one that answers UI Automation (Narrator) for a window, on Linux the one that answers AT-SPI
 * (Orca) for the application.
 *
 * <p>Engine (OOP): holds the library's function handles for the life of the process; a value of this class is
 * shared by every window and keeps no other state. Where the library is looked for: the file the
 * {@code lotus.accesskit} property or the {@code LOTUS_ACCESSKIT} variable names, then each folder of
 * {@code java.library.path}, the running Java's {@code lib} (where the macOS app puts it), the folder above the
 * running Java (a jpackage app's {@code lib}), and {@code ~/.lotuspad/native}. Thread: any, as the library allows; the adapter's functions on the UI thread only.
 */
@SuppressWarnings("restricted") // native access is the point; hosts run with --enable-native-access
final class AccessKit {

    private static final Linker LINKER = Linker.nativeLinker();
    private static final ValueLayout.OfLong ID = ValueLayout.JAVA_LONG;
    private static final ValueLayout.OfByte BYTE = ValueLayout.JAVA_BYTE;
    private static final ValueLayout.OfDouble DOUBLE = ValueLayout.JAVA_DOUBLE;
    private static final ValueLayout.OfBoolean BOOL = ValueLayout.JAVA_BOOLEAN;
    private static final ValueLayout SIZE = ValueLayout.JAVA_LONG;
    private static final java.lang.foreign.AddressLayout PTR = ValueLayout.ADDRESS;
    private static final MemoryLayout RECT = MemoryLayout.structLayout(DOUBLE.withName("x0"), DOUBLE.withName("y0"),
            DOUBLE.withName("x1"), DOUBLE.withName("y1"));
    private static final MemoryLayout AFFINE = MemoryLayout.sequenceLayout(6, DOUBLE);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT;
    private static final MemoryLayout POSITION = MemoryLayout.structLayout(ID.withName("node"),
            SIZE.withName("character_index"));
    private static final MemoryLayout SELECTION = MemoryLayout.structLayout(POSITION.withName("anchor"),
            POSITION.withName("focus"));
    /**
     * {@code sizeof(accesskit_action_request)}: the action at 0, the target node at 24, then the optional action
     * data: whether it is there at 32, its tag at 40 and its union at 48 (a value's {@code char*}, or a selection's
     * anchor node and character and focus node and character, 8 bytes each).
     */
    static final long REQUEST_SIZE = 80;
    private static final long REQUEST_NODE = 24;
    private static final long REQUEST_HAS_DATA = 32;
    private static final long REQUEST_DATA_TAG = 40;
    private static final long REQUEST_DATA = 48;
    /** {@code ACCESSKIT_ACTION_DATA_VALUE} and {@code ACCESSKIT_ACTION_DATA_SET_TEXT_SELECTION}. */
    static final int DATA_VALUE = 1;
    static final int DATA_SET_TEXT_SELECTION = 7;

    /**
     * The callback types: a factory and an activation handler return an update, an action handler takes a request, a
     * deactivation handler takes nothing but its user data.
     */
    static final FunctionDescriptor FACTORY = FunctionDescriptor.of(PTR, PTR);
    static final FunctionDescriptor ACTION_HANDLER = FunctionDescriptor.ofVoid(PTR, PTR);
    static final FunctionDescriptor DEACTIVATION_HANDLER = FunctionDescriptor.ofVoid(PTR);

    private final SymbolLookup lib;
    private final Path file;
    private final MethodHandle nodeNew = fn("accesskit_node_new", FunctionDescriptor.of(PTR, BYTE));
    private final MethodHandle setLabel = fn("accesskit_node_set_label", FunctionDescriptor.ofVoid(PTR, PTR));
    private final MethodHandle setDescription = fn("accesskit_node_set_description",
            FunctionDescriptor.ofVoid(PTR, PTR));
    private final MethodHandle setValue = fn("accesskit_node_set_value", FunctionDescriptor.ofVoid(PTR, PTR));
    private final MethodHandle setBounds = fn("accesskit_node_set_bounds", FunctionDescriptor.ofVoid(PTR, RECT));
    private final MethodHandle setTransform = fn("accesskit_node_set_transform",
            FunctionDescriptor.ofVoid(PTR, MemoryLayout.structLayout(AFFINE)));
    private final MethodHandle setChildren = fn("accesskit_node_set_children",
            FunctionDescriptor.ofVoid(PTR, SIZE, PTR));
    private final MethodHandle addAction = fn("accesskit_node_add_action", FunctionDescriptor.ofVoid(PTR, BYTE));
    private final MethodHandle setToggled = fn("accesskit_node_set_toggled", FunctionDescriptor.ofVoid(PTR, BYTE));
    private final MethodHandle setExpanded = fn("accesskit_node_set_expanded", FunctionDescriptor.ofVoid(PTR, BOOL));
    private final MethodHandle setSelected = fn("accesskit_node_set_selected", FunctionDescriptor.ofVoid(PTR, BOOL));
    private final MethodHandle setDisabled = fn("accesskit_node_set_disabled", FunctionDescriptor.ofVoid(PTR));
    private final MethodHandle setLevel = fn("accesskit_node_set_level", FunctionDescriptor.ofVoid(PTR, SIZE));
    private final MethodHandle setPosition = fn("accesskit_node_set_position_in_set",
            FunctionDescriptor.ofVoid(PTR, SIZE));
    private final MethodHandle setSetSize = fn("accesskit_node_set_size_of_set", FunctionDescriptor.ofVoid(PTR, SIZE));
    private final MethodHandle setLive = fn("accesskit_node_set_live", FunctionDescriptor.ofVoid(PTR, BYTE));
    private final MethodHandle setScrollX = fn("accesskit_node_set_scroll_x", FunctionDescriptor.ofVoid(PTR, DOUBLE));
    private final MethodHandle setScrollY = fn("accesskit_node_set_scroll_y", FunctionDescriptor.ofVoid(PTR, DOUBLE));
    private final MethodHandle setCharacterLengths = fn("accesskit_node_set_character_lengths",
            FunctionDescriptor.ofVoid(PTR, SIZE, PTR));
    private final MethodHandle setCharacterPositions = fn("accesskit_node_set_character_positions",
            FunctionDescriptor.ofVoid(PTR, SIZE, PTR));
    private final MethodHandle setCharacterWidths = fn("accesskit_node_set_character_widths",
            FunctionDescriptor.ofVoid(PTR, SIZE, PTR));
    private final MethodHandle setWordStarts = fn("accesskit_node_set_word_starts",
            FunctionDescriptor.ofVoid(PTR, SIZE, PTR));
    private final MethodHandle setTextDirection = fn("accesskit_node_set_text_direction",
            FunctionDescriptor.ofVoid(PTR, BYTE));
    private final MethodHandle setTextSelection = fn("accesskit_node_set_text_selection",
            FunctionDescriptor.ofVoid(PTR, SELECTION));
    private final MethodHandle infoNew = fn("accesskit_tree_info_new", FunctionDescriptor.of(PTR, ID));
    private final MethodHandle infoToolkit = fn("accesskit_tree_info_set_toolkit_name",
            FunctionDescriptor.ofVoid(PTR, PTR));
    private final MethodHandle updateNew = fn("accesskit_tree_update_with_capacity_and_focus",
            FunctionDescriptor.of(PTR, SIZE, ID));
    private final MethodHandle pushNode = fn("accesskit_tree_update_push_node", FunctionDescriptor.ofVoid(PTR, ID, PTR));
    private final MethodHandle setInfo = fn("accesskit_tree_update_set_tree_info", FunctionDescriptor.ofVoid(PTR, PTR));
    private final MethodHandle updateFree = fn("accesskit_tree_update_free", FunctionDescriptor.ofVoid(PTR));
    private final MethodHandle updateDebug = fn("accesskit_tree_update_debug", FunctionDescriptor.of(PTR, PTR));
    private final MethodHandle stringFree = fn("accesskit_string_free", FunctionDescriptor.ofVoid(PTR));
    private final MethodHandle requestFree = fn("accesskit_action_request_free", FunctionDescriptor.ofVoid(PTR));

    private AccessKit(SymbolLookup lib, Path file) {
        this.lib = lib;
        this.file = file;
        super();
    }

    private MethodHandle fn(String name, FunctionDescriptor type) {
        return LINKER.downcallHandle(lib.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)), type);
    }

    private Optional<MethodHandle> maybe(String name, FunctionDescriptor type) {
        return lib.find(name).map(symbol -> LINKER.downcallHandle(symbol, type));
    }

    /** The library, loaded once; empty when it is not found or cannot be loaded, which {@link #why} then says. */
    static Optional<AccessKit> load() {
        return Loaded.KIT;
    }

    /** Why {@link #load} is empty; empty when it is not. */
    static Optional<String> why() {
        return Loaded.WHY;
    }

    /** The file the library was loaded from. */
    Path file() {
        return file;
    }

    private static final class Loaded {
        private static final Optional<AccessKit> KIT;
        private static final Optional<String> WHY;

        static {
            AccessKit kit = null;
            String why = null;
            var tried = new ArrayList<String>();
            for (var place : places()) {
                tried.add(place.toString());
                if (!Files.isRegularFile(place)) {
                    continue;
                }
                try {
                    kit = new AccessKit(SymbolLookup.libraryLookup(place, Arena.global()), place);
                    break;
                } catch (RuntimeException | UnsatisfiedLinkError e) {
                    why = "could not load " + place + ": " + e.getMessage();
                }
            }
            KIT = Optional.ofNullable(kit);
            WHY = kit != null ? Optional.empty()
                    : Optional.of(why != null ? why : "no AccessKit library in " + String.join(", ", tried));
        }
    }

    /** Where the library is looked for, in order. */
    static List<Path> places() {
        var name = System.mapLibraryName("accesskit");
        var out = new ArrayList<Path>();
        var named = Optional.ofNullable(System.getProperty("lotus.accesskit"))
                .or(() -> Optional.ofNullable(System.getenv("LOTUS_ACCESSKIT")));
        named.filter(s -> !s.isBlank()).ifPresent(s -> out.add(Path.of(s)));
        for (var folder : System.getProperty("java.library.path", "").split(java.io.File.pathSeparator)) {
            if (!folder.isBlank()) {
                out.add(Path.of(folder, name));
            }
        }
        var home = Path.of(System.getProperty("java.home"));
        out.add(home.resolve("lib").resolve(name));
        if (home.getParent() != null) {
            out.add(home.getParent().resolve(name));
        }
        out.add(Path.of(System.getProperty("user.home"), ".lotuspad", "native", name));
        return out;
    }

    /**
     * {@code update} written into a new {@code accesskit_tree_update}, owned by the caller until it is handed to the
     * library (which frees it) or to {@link #free}.
     */
    MemorySegment write(AccessUpdate update) {
        try (var arena = Arena.ofConfined()) {
            var out = (MemorySegment) updateNew.invokeExact((long) update.nodes().size(), update.focus());
            if (update.full()) {
                var info = (MemorySegment) infoNew.invokeExact(lotus.core.AccessTree.ROOT);
                infoToolkit.invokeExact(info, arena.allocateFrom(AccessUpdate.TOOLKIT));
                setInfo.invokeExact(out, info);
            }
            for (var e : update.nodes()) {
                var node = (MemorySegment) nodeNew.invokeExact(e.role());
                if (!e.label().isEmpty()) {
                    setLabel.invokeExact(node, arena.allocateFrom(e.label()));
                }
                if (!e.description().isEmpty()) {
                    setDescription.invokeExact(node, arena.allocateFrom(e.description()));
                }
                if (e.value().isPresent()) {
                    setValue.invokeExact(node, arena.allocateFrom(e.value().get()));
                }
                var b = e.bounds();
                var rect = arena.allocate(RECT);
                for (int i = 0; i < 4; i++) {
                    rect.setAtIndex(DOUBLE, i, b[i]);
                }
                setBounds.invokeExact(node, rect);
                if (e.transform().isPresent()) {
                    setTransform.invokeExact(node, arena.allocateFrom(DOUBLE, e.transform().get()));
                }
                var children = e.children();
                if (children.length > 0) {
                    setChildren.invokeExact(node, (long) children.length, arena.allocateFrom(ID, children));
                }
                for (byte action : e.actions()) {
                    addAction.invokeExact(node, action);
                }
                if (e.toggled().isPresent()) {
                    setToggled.invokeExact(node, (byte) e.toggled().get());
                }
                if (e.expanded().isPresent()) {
                    setExpanded.invokeExact(node, (boolean) e.expanded().get());
                }
                if (e.selected().isPresent()) {
                    setSelected.invokeExact(node, (boolean) e.selected().get());
                }
                if (e.disabled()) {
                    setDisabled.invokeExact(node);
                }
                if (e.level() > 0) {
                    setLevel.invokeExact(node, (long) e.level());
                }
                if (e.position() > 0) {
                    setPosition.invokeExact(node, (long) e.position());
                    setSetSize.invokeExact(node, (long) e.setSize());
                }
                if (e.live().isPresent()) {
                    setLive.invokeExact(node, (byte) e.live().get());
                }
                if (e.scrollX() != 0) {
                    setScrollX.invokeExact(node, (double) e.scrollX());
                }
                if (e.scrollY() != 0) {
                    setScrollY.invokeExact(node, (double) e.scrollY());
                }
                if (e.run().isPresent()) {
                    var run = e.run().get();
                    long n = run.lengths().length;
                    if (n > 0) {
                        setCharacterLengths.invokeExact(node, n, arena.allocateFrom(BYTE, run.lengths()));
                        setCharacterPositions.invokeExact(node, n, arena.allocateFrom(FLOAT, run.positions()));
                        setCharacterWidths.invokeExact(node, n, arena.allocateFrom(FLOAT, run.widths()));
                    } else {
                        setCharacterLengths.invokeExact(node, 0L, arena.allocate(1));
                    }
                    var words = run.words();
                    if (words.length > 0) {
                        setWordStarts.invokeExact(node, (long) words.length, arena.allocateFrom(BYTE, words));
                    }
                    setTextDirection.invokeExact(node, run.direction());
                }
                if (e.selection().isPresent()) {
                    var sel = e.selection().get();
                    var at = arena.allocate(SELECTION);
                    at.set(ID, 0, sel.anchorRun());
                    at.set(ID, 8, sel.anchorCharacter());
                    at.set(ID, 16, sel.focusRun());
                    at.set(ID, 24, sel.focusCharacter());
                    setTextSelection.invokeExact(node, at);
                }
                pushNode.invokeExact(out, e.id(), node);
            }
            return out;
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /** The library's own text of {@code update}, for tests. */
    String debug(MemorySegment update) {
        try {
            var text = (MemorySegment) updateDebug.invokeExact(update);
            try {
                return text.reinterpret(Long.MAX_VALUE).getString(0);
            } finally {
                stringFree.invokeExact(text);
            }
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /** Frees an update the library was not handed. */
    void free(MemorySegment update) {
        try {
            updateFree.invokeExact(update);
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /**
     * What an action request asks: the action, if one a node offers, the target node's id, and its data: the text a
     * value carries (copied, so it outlives the request) or the selection it names.
     */
    record Request(Optional<AccessAction> action, long node, Optional<String> value,
                   Optional<AccessUpdate.Selection> selection) {

        Request(Optional<AccessAction> action, long node) {
            this(action, node, Optional.empty(), Optional.empty());
        }
    }

    /** Reads {@code request} (an {@code accesskit_action_request*}) without freeing it. */
    static Request read(MemorySegment request) {
        var at = request.reinterpret(REQUEST_SIZE);
        var action = AccessUpdate.action(at.get(BYTE, 0));
        long node = at.get(ID, REQUEST_NODE);
        if (!at.get(BOOL, REQUEST_HAS_DATA)) {
            return new Request(action, node);
        }
        return switch (at.get(ValueLayout.JAVA_INT, REQUEST_DATA_TAG)) {
            case DATA_VALUE -> {
                var text = at.get(PTR, REQUEST_DATA);
                yield new Request(action, node, text.equals(MemorySegment.NULL) ? Optional.empty()
                        : Optional.of(text.reinterpret(Long.MAX_VALUE).getString(0)), Optional.empty());
            }
            case DATA_SET_TEXT_SELECTION -> new Request(action, node, Optional.empty(),
                    Optional.of(new AccessUpdate.Selection(at.get(ID, REQUEST_DATA), at.get(ID, REQUEST_DATA + 8),
                            at.get(ID, REQUEST_DATA + 16), at.get(ID, REQUEST_DATA + 24))));
            default -> new Request(action, node);
        };
    }

    /** Frees a request the library handed an action handler. */
    void freeRequest(MemorySegment request) {
        try {
            requestFree.invokeExact(request);
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /** The macOS adapter's functions, when this library was built for macOS. */
    Optional<Mac> mac() {
        return Mac.of(this);
    }

    /** The Linux (AT-SPI) adapter's functions, when this library was built for Linux or a BSD. */
    Optional<Unix> unix() {
        return Unix.of(this);
    }

    /** The Windows (UI Automation) subclassing adapter's functions, when this library was built for Windows. */
    Optional<Windows> windows() {
        return Windows.of(this);
    }

    /**
     * AccessKit's adapter for AT-SPI: it needs no window, registers the application on the accessibility bus, and calls
     * every handler on a thread of its own. Its functions may be called from any thread.
     */
    static final class Unix {
        private final MethodHandle make;
        private final MethodHandle free;
        private final MethodHandle update;
        private final MethodHandle focus;
        private final MethodHandle bounds;

        private Unix(MethodHandle make, MethodHandle free, MethodHandle update, MethodHandle focus,
                     MethodHandle bounds) {
            this.make = make;
            this.free = free;
            this.update = update;
            this.focus = focus;
            this.bounds = bounds;
        }

        private static Optional<Unix> of(AccessKit kit) {
            var make = kit.maybe("accesskit_unix_adapter_new", FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR, PTR));
            var free = kit.maybe("accesskit_unix_adapter_free", FunctionDescriptor.ofVoid(PTR));
            var update = kit.maybe("accesskit_unix_adapter_update_if_active", FunctionDescriptor.ofVoid(PTR, PTR, PTR));
            var focus = kit.maybe("accesskit_unix_adapter_update_window_focus_state",
                    FunctionDescriptor.ofVoid(PTR, BOOL));
            var bounds = kit.maybe("accesskit_unix_adapter_set_root_window_bounds",
                    FunctionDescriptor.ofVoid(PTR, RECT, RECT));
            if (make.isEmpty() || free.isEmpty() || update.isEmpty() || focus.isEmpty() || bounds.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new Unix(make.get(), free.get(), update.get(), focus.get(), bounds.get()));
        }

        /** An adapter calling {@code activation}, {@code action} and {@code deactivation} back. */
        MemorySegment adapter(MemorySegment activation, MemorySegment action, MemorySegment deactivation) {
            try {
                return (MemorySegment) make.invokeExact(activation, MemorySegment.NULL, action, MemorySegment.NULL,
                        deactivation, MemorySegment.NULL);
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Asks {@code factory} for an update if a reader listens, or for the first tree after an activation. */
        void update(MemorySegment adapter, MemorySegment factory) {
            try {
                update.invokeExact(adapter, factory, MemorySegment.NULL);
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Tells the adapter whether the window has the keyboard. */
        void focused(MemorySegment adapter, boolean on) {
            try {
                focus.invokeExact(adapter, on);
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /**
         * The window's place on screen in physical pixels, as x0, y0, x1, y1: {@code outer} with its frame,
         * {@code inner} its content, where the nodes' coordinates begin.
         */
        void bounds(MemorySegment adapter, double[] outer, double[] inner) {
            try (var arena = Arena.ofConfined()) {
                bounds.invokeExact(adapter, arena.allocateFrom(DOUBLE, outer), arena.allocateFrom(DOUBLE, inner));
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Frees {@code adapter}, which leaves the accessibility bus. */
        void free(MemorySegment adapter) {
            try {
                free.invokeExact(adapter);
            } catch (Throwable t) {
                throw failed(t);
            }
        }
    }

    /**
     * AccessKit's subclassing adapter for a window's {@code HWND}: made on the window's thread before the window is
     * shown, it answers {@code WM_GETOBJECT} itself and calls the activation handler on that thread, the action handler
     * on any. UI thread only.
     */
    static final class Windows {
        private final MethodHandle make;
        private final MethodHandle free;
        private final MethodHandle update;
        private final MethodHandle raise;

        private Windows(MethodHandle make, MethodHandle free, MethodHandle update, MethodHandle raise) {
            this.make = make;
            this.free = free;
            this.update = update;
            this.raise = raise;
        }

        private static Optional<Windows> of(AccessKit kit) {
            var make = kit.maybe("accesskit_windows_subclassing_adapter_new",
                    FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR));
            var free = kit.maybe("accesskit_windows_subclassing_adapter_free", FunctionDescriptor.ofVoid(PTR));
            var update = kit.maybe("accesskit_windows_subclassing_adapter_update_if_active",
                    FunctionDescriptor.of(PTR, PTR, PTR, PTR));
            var raise = kit.maybe("accesskit_windows_queued_events_raise", FunctionDescriptor.ofVoid(PTR));
            if (make.isEmpty() || free.isEmpty() || update.isEmpty() || raise.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new Windows(make.get(), free.get(), update.get(), raise.get()));
        }

        /** An adapter on {@code hwnd}, calling {@code activation} and {@code action} back. */
        MemorySegment adapter(long hwnd, MemorySegment activation, MemorySegment action) {
            try {
                return (MemorySegment) make.invokeExact(MemorySegment.ofAddress(hwnd), activation, MemorySegment.NULL,
                        action, MemorySegment.NULL);
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Asks {@code factory} for an update if a reader listens, and raises the events that come of it. */
        void update(MemorySegment adapter, MemorySegment factory) {
            try {
                var events = (MemorySegment) update.invokeExact(adapter, factory, MemorySegment.NULL);
                if (!events.equals(MemorySegment.NULL)) {
                    raise.invokeExact(events);
                }
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Frees {@code adapter}, which puts the window's procedure back. */
        void free(MemorySegment adapter) {
            try {
                free.invokeExact(adapter);
            } catch (Throwable t) {
                throw failed(t);
            }
        }
    }

    /** AccessKit's subclassing adapter for an {@code NSWindow}'s content view. UI thread only. */
    static final class Mac {
        private final MethodHandle forWindow;
        private final MethodHandle free;
        private final MethodHandle update;
        private final MethodHandle focus;
        private final MethodHandle raise;

        private Mac(MethodHandle forWindow, MethodHandle free, MethodHandle update, MethodHandle focus,
                    MethodHandle raise) {
            this.forWindow = forWindow;
            this.free = free;
            this.update = update;
            this.focus = focus;
            this.raise = raise;
        }

        private static Optional<Mac> of(AccessKit kit) {
            var forWindow = kit.maybe("accesskit_macos_subclassing_adapter_for_window",
                    FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR));
            var free = kit.maybe("accesskit_macos_subclassing_adapter_free", FunctionDescriptor.ofVoid(PTR));
            var update = kit.maybe("accesskit_macos_subclassing_adapter_update_if_active",
                    FunctionDescriptor.of(PTR, PTR, PTR, PTR));
            var focus = kit.maybe("accesskit_macos_subclassing_adapter_update_view_focus_state",
                    FunctionDescriptor.of(PTR, PTR, BOOL));
            var raise = kit.maybe("accesskit_macos_queued_events_raise", FunctionDescriptor.ofVoid(PTR));
            if (forWindow.isEmpty() || free.isEmpty() || update.isEmpty() || focus.isEmpty() || raise.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new Mac(forWindow.get(), free.get(), update.get(), focus.get(), raise.get()));
        }

        /** An adapter on {@code nsWindow}'s content view, calling {@code activation} and {@code action} back. */
        MemorySegment adapter(long nsWindow, MemorySegment activation, MemorySegment action) {
            try {
                return (MemorySegment) forWindow.invokeExact(MemorySegment.ofAddress(nsWindow), activation,
                        MemorySegment.NULL, action, MemorySegment.NULL);
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Asks {@code factory} for an update if a reader listens, and raises the events that come of it. */
        void update(MemorySegment adapter, MemorySegment factory) {
            try {
                raise((MemorySegment) update.invokeExact(adapter, factory, MemorySegment.NULL));
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        /** Tells the adapter whether the window has the keyboard, and raises the events that come of it. */
        void focused(MemorySegment adapter, boolean on) {
            try {
                raise((MemorySegment) focus.invokeExact(adapter, on));
            } catch (Throwable t) {
                throw failed(t);
            }
        }

        private void raise(MemorySegment events) throws Throwable {
            if (!events.equals(MemorySegment.NULL)) {
                raise.invokeExact(events);
            }
        }

        /** Frees {@code adapter}, which puts the content view's class back. */
        void free(MemorySegment adapter) {
            try {
                free.invokeExact(adapter);
            } catch (Throwable t) {
                throw failed(t);
            }
        }
    }

    private static RuntimeException failed(Throwable t) {
        return t instanceof RuntimeException r ? r : new IllegalStateException("AccessKit: " + t, t);
    }
}
