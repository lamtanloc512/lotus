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

    /**
     * Installs the menu bar: the application menu (About, Hide, Hide Others, Show All, Quit), {@code menus},
     * and the Window menu. Each command presses its keystroke through {@code onCommand}.
     */
    static void installMenus(String appName, List<Menu> menus, Consumer<Keystroke> onCommand) {
        if (Platform.current() != Platform.MAC) {
            return;
        }
        press = onCommand;
        COMMANDS.clear();
        try {
            var handle = MethodHandles.lookup().findStatic(MacApp.class, "chosen", MethodType.methodType(void.class,
                    MemorySegment.class, MemorySegment.class, MemorySegment.class));
            Objc.defineClass("LotusMenuTarget", "lotusMenu:", Objc.callback(handle));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        var target = Objc.create("LotusMenuTarget"); // kept for the life of the app: items hold it weakly
        var app = Objc.send(Objc.cls("NSApplication"), "sharedApplication");
        var bar = menu("");

        var appMenu = menu(appName);
        add(appMenu, item("About " + appName, "orderFrontStandardAboutPanel:", "", 0, MemorySegment.NULL));
        add(appMenu, separator());
        add(appMenu, command("Settings…", Keystroke.parse("mod-comma", Platform.MAC), target)); // the app binds ⌘,
        add(appMenu, separator());
        add(appMenu, item("Hide " + appName, "hide:", "h", KeyEquivalent.COMMAND, MemorySegment.NULL));
        add(appMenu, item("Hide Others", "hideOtherApplications:", "h", KeyEquivalent.COMMAND | KeyEquivalent.OPTION,
                MemorySegment.NULL));
        add(appMenu, item("Show All", "unhideAllApplications:", "", 0, MemorySegment.NULL));
        add(appMenu, separator());
        add(appMenu, command("Quit " + appName, Keystroke.parse("mod-q", Platform.MAC), target));
        submenu(bar, appMenu);

        for (var m : menus) {
            var sub = menu(m.title());
            for (var it : m.items()) {
                switch (it) {
                    case Menu.Separator() -> add(sub, separator());
                    case Menu.Command(var label, var keystroke) ->
                            add(sub, command(label, Keystroke.parse(keystroke, Platform.MAC), target));
                }
            }
            submenu(bar, sub);
        }

        var window = menu("Window");
        add(window, item("Minimize", "performMiniaturize:", "m", KeyEquivalent.COMMAND, MemorySegment.NULL));
        add(window, item("Zoom", "performZoom:", "", 0, MemorySegment.NULL));
        add(window, separator());
        add(window, item("Bring All to Front", "arrangeInFront:", "", 0, MemorySegment.NULL));
        submenu(bar, window);

        Objc.send(app, "setMainMenu:", bar);
        Objc.send(app, "setWindowsMenu:", window);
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
        if (Platform.current() != Platform.MAC) {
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
