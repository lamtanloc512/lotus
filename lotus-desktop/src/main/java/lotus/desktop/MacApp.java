package lotus.desktop;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lotus.api.Keystroke;
import lotus.api.Menu;
import lotus.api.Platform;

/**
 * What JWM leaves out on macOS, done through AppKit directly: the menu bar, and moving or zooming a window
 * from a title bar the app draws itself. Engine (OOP): main thread only; does nothing on other systems.
 */
@SuppressWarnings("restricted") // reads C strings AppKit returns
final class MacApp {

    private MacApp() {
    }

    /** Keystrokes the menu items press, by item tag. */
    private static final List<Keystroke> COMMANDS = new ArrayList<>();
    private static volatile Consumer<Keystroke> press = k -> { };

    /** Runs a menu item: the Objective-C method {@code lotusMenu:} of the menus' target. */
    @SuppressWarnings("unused") // called from AppKit through an upcall stub
    private static void chosen(MemorySegment self, MemorySegment cmd, MemorySegment sender) {
        try {
            int tag = (int) Objc.sendForLong(sender, "tag");
            if (tag >= 0 && tag < COMMANDS.size()) {
                press.accept(COMMANDS.get(tag));
            }
        } catch (Throwable t) { // an exception must not unwind into AppKit
            System.err.println("lotus: menu command failed: " + t);
        }
    }

    /** The run loop mode AppKit tracks a menu or a window drag in. */
    private static final String TRACKING = "NSEventTrackingRunLoopMode";

    private static boolean warned;

    /**
     * Why AppKit must not be touched now, or empty. {@code setMainMenu:} from a thread that is not the main one
     * raises an {@code NSInternalInconsistencyException} ("setting the main menu on a non-main thread"), which
     * aborts the JVM (the crash of 2026-12-02 20:22: Lotuspad started without {@code -XstartOnFirstThread}); while a
     * menu is being tracked the bar is the user's, and is put back when the window next takes focus.
     */
    static java.util.Optional<String> blocked(boolean mainThread, boolean tracking) {
        if (!mainThread) {
            return java.util.Optional.of("not on the main thread (start the JVM with -XstartOnFirstThread)");
        }
        return tracking ? java.util.Optional.of("a menu is being tracked") : java.util.Optional.empty();
    }

    /** Whether AppKit may be changed now; says why not, once, when it may not. */
    private static boolean mayChangeAppKit() {
        var why = blocked(Objc.onMainThread(),
                TRACKING.equals(Objc.text(Objc.send(Objc.send(Objc.cls("NSRunLoop"), "currentRunLoop"), "currentMode"))));
        if (why.isPresent() && !warned) {
            warned = true;
            lotus.core.Report.line("macOS menu bar left alone: " + why.get());
        }
        return why.isEmpty();
    }

    /** What the menu bar should hold, once {@link #keepMenus} has been told. */
    private record Spec(String appName, List<Menu> menus) {
    }

    private static Spec spec;
    private static MemorySegment target = MemorySegment.NULL;
    private static MemorySegment installed = MemorySegment.NULL;

    /** The notification AppKit posts when the app has finished launching. */
    private static final String LAUNCHED = "NSApplicationDidFinishLaunchingNotification";

    /** The app finished launching: JWM's own menu bar has just replaced ours, put ours back. */
    @SuppressWarnings("unused") // called from AppKit through an upcall stub
    private static void launched(MemorySegment self, MemorySegment cmd, MemorySegment notification) {
        try {
            ensureMenus();
        } catch (Throwable t) { // an exception must not unwind into AppKit
            System.err.println("lotus: could not install the menu bar: " + t);
        }
    }

    /**
     * Makes the menu bar the application menu (About, Settings, Hide, Hide Others, Show All, Quit), {@code menus}
     * and the Window menu, and keeps it so. Each command presses its keystroke through {@code onCommand}.
     *
     * <p>JWM opens its first window before it runs the application, and when the application finishes launching
     * (an event this method subscribes to) AppKit's launch gives the app a bar of its own with only Quit. The
     * bar is installed now, again on that event, and by {@link #ensureMenus()} whenever another bar is found.
     */
    static void keepMenus(String appName, List<Menu> menus, Consumer<Keystroke> onCommand) {
        if (Platform.current() != Platform.MAC) {
            return;
        }
        press = onCommand;
        spec = new Spec(appName, List.copyOf(menus));
        if (!Objc.onMainThread()) { // nothing of AppKit's may be touched from here, not even the class or the observer
            mayChangeAppKit();
            return;
        }
        if (target.equals(MemorySegment.NULL)) {
            try {
                var chosen = MethodHandles.lookup().findStatic(MacApp.class, "chosen", MethodType.methodType(void.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class));
                var launched = MethodHandles.lookup().findStatic(MacApp.class, "launched", MethodType.methodType(
                        void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class));
                Objc.defineClass("LotusMenuTarget", java.util.Map.of("lotusMenu:", Objc.callback(chosen),
                        "lotusLaunched:", Objc.callback(launched)));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            target = Objc.create("LotusMenuTarget"); // kept for the life of the app: items hold it weakly
            Objc.send(Objc.send(Objc.cls("NSNotificationCenter"), "defaultCenter"),
                    "addObserver:selector:name:object:", target, Objc.sel("lotusLaunched:"), Objc.string(LAUNCHED),
                    MemorySegment.NULL);
        }
        ensureMenus();
    }

    /** Installs the menu bar unless it is ours already. Main thread only; needs {@link #keepMenus} first. */
    static void ensureMenus() {
        if (spec == null || !mayChangeAppKit() || menusInstalled()) {
            return;
        }
        var app = Objc.send(Objc.cls("NSApplication"), "sharedApplication");
        COMMANDS.clear();
        var bar = menu("");
        var window = MemorySegment.NULL; // the bar's last menu
        for (var m : MenuBar.of(spec.appName(), spec.menus())) {
            var sub = menu(m.title());
            window = sub;
            for (var entry : m.entries()) {
                switch (entry) {
                    case MenuBar.Separator() -> add(sub, separator());
                    case MenuBar.System(var title, var action, var key, var mask) ->
                            add(sub, item(title, action, key, mask, MemorySegment.NULL));
                    case MenuBar.Press(var title, var keystroke) -> add(sub, command(title, keystroke, target));
                }
            }
            submenu(bar, sub);
        }
        Objc.send(app, "setMainMenu:", bar);
        Objc.send(app, "setWindowsMenu:", window);
        installed = bar;
    }

    /** Whether the app's menu bar is the one {@link #ensureMenus()} built. */
    private static boolean menusInstalled() {
        var app = Objc.send(Objc.cls("NSApplication"), "sharedApplication");
        return !installed.equals(MemorySegment.NULL) && Objc.send(app, "mainMenu").equals(installed);
    }

    private static MemorySegment menu(String title) {
        return Objc.send(Objc.send(Objc.cls("NSMenu"), "alloc"), "initWithTitle:", Objc.string(title));
    }

    private static MemorySegment separator() {
        return Objc.send(Objc.cls("NSMenuItem"), "separatorItem");
    }

    private static void add(MemorySegment menu, MemorySegment item) {
        Objc.send(menu, "addItem:", item);
    }

    private static void submenu(MemorySegment bar, MemorySegment sub) {
        var holder = Objc.create("NSMenuItem");
        Objc.send(holder, "setSubmenu:", sub);
        add(bar, holder);
    }

    /** An item sending {@code action} to {@code target} (the null pointer: the responder chain). */
    private static MemorySegment item(String title, String action, String key, long mask, MemorySegment target) {
        var item = Objc.send(Objc.send(Objc.cls("NSMenuItem"), "alloc"), "initWithTitle:action:keyEquivalent:",
                Objc.string(title), Objc.sel(action), Objc.string(key));
        Objc.send(item, "setKeyEquivalentModifierMask:", mask);
        if (!target.equals(MemorySegment.NULL)) {
            Objc.send(item, "setTarget:", target);
        }
        return item;
    }

    /** An item pressing {@code keystroke}, with it as the shortcut when it has one. */
    private static MemorySegment command(String title, Keystroke keystroke, MemorySegment target) {
        var shortcut = KeyEquivalent.of(keystroke);
        var item = item(title, "lotusMenu:", shortcut.map(KeyEquivalent::key).orElse(""),
                shortcut.map(KeyEquivalent::mask).orElse(0L), target);
        Objc.send(item, "setTag:", COMMANDS.size());
        COMMANDS.add(keystroke);
        return item;
    }

    /**
     * The pointer went down on a drawn title bar: one click lets the window follow the mouse, two zoom or
     * minimize it as the user's "double-click a window's title bar" setting says.
     */
    static void titlebarPress(int clicks) {
        if (Platform.current() != Platform.MAC || !Objc.onMainThread()) {
            return;
        }
        var app = Objc.send(Objc.cls("NSApplication"), "sharedApplication");
        var event = Objc.send(app, "currentEvent");
        if (event.equals(MemorySegment.NULL)) {
            return;
        }
        var window = Objc.send(event, "window");
        if (window.equals(MemorySegment.NULL)) {
            return;
        }
        if (clicks == 2) {
            var defaults = Objc.send(Objc.cls("NSUserDefaults"), "standardUserDefaults");
            var action = Objc.send(defaults, "stringForKey:", Objc.string("AppleActionOnDoubleClick"));
            var name = action.equals(MemorySegment.NULL) ? "Maximize"
                    : Objc.send(action, "UTF8String").reinterpret(64).getString(0);
            switch (name) {
                case "Minimize" -> Objc.send(window, "performMiniaturize:", MemorySegment.NULL);
                case "None", "Do Nothing" -> {
                }
                default -> Objc.send(window, "performZoom:", MemorySegment.NULL);
            }
            return;
        }
        Objc.send(window, "performWindowDragWithEvent:", event);
    }
}
