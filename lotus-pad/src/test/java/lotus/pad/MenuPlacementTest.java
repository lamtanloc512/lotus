package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Anchor;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Every menu Lotuspad opens, read as placed: a right-click menu has its corner at the pointer (flipped left or opened
 * upward when there is no room, scrolling when it is tall), and a button's menu hangs from the button; each grows from
 * the corner it opened at. The pointer's place is the anchor's, taken at the press.
 */
class MenuPlacementTest {

    private static final float TOUCH = 0.75f;

    /** How far a menu keeps from the window's edges: the kit's two units of space. */
    private static final float MARGIN = Theme.light().space(2);

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("menu-placement").toRealPath();
        var text = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            text.append("line ").append(i).append(" of the text in the editor\n");
        }
        Files.writeString(root.resolve("main.py"), text.toString());
        Files.writeString(root.resolve("lib.py"), "def greet():\n    pass\n");
        for (int i = 0; i < 40; i++) {
            Files.writeString(root.resolve(String.format("z%02d.txt", i)), "x\n");
        }
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Model, Msg> start(Size size, Harness.View view) {
        return Headless.start(Lotuspad.program(root, Theme.light()), size, TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(view)).settle();
    }

    private Headless<Model, Msg> editor(Size size) {
        return start(size, Harness.View.EDITOR).doubleClick("main.py").settle();
    }

    /** The view with main.py open when it is the editor. */
    private Headless<Model, Msg> opened(Size size, Harness.View view) {
        var app = start(size, view);
        return view == Harness.View.EDITOR ? app.doubleClick("main.py").settle() : app;
    }

    // ---- reading the placed tree ----------------------------------------------------------------------

    /** The open menu's panel: the first box inside the menu layer that enters by growing. */
    private static Rect panel(Headless<Model, Msg> app) {
        var layer = find(app.measured().root(), b -> b.node() instanceof Node.Keyed<Msg> k && k.key().value().equals("menu"));
        assertThat(layer).as("a menu layer").isNotNull();
        var box = find(layer, b -> b.content() instanceof Node.Box<Msg> x && x.style().enter().isPresent());
        assertThat(box).as("the panel").isNotNull();
        return box.bounds();
    }

    private static lotus.api.Offstage grows(Headless<Model, Msg> app) {
        var layer = find(app.measured().root(), b -> b.node() instanceof Node.Keyed<Msg> k && k.key().value().equals("menu"));
        var box = find(layer, b -> b.content() instanceof Node.Box<Msg> x && x.style().enter().isPresent());
        return ((Node.Box<Msg>) box.content()).style().enter().orElseThrow();
    }

    private static LayoutBox<Msg> find(LayoutBox<Msg> box, java.util.function.Predicate<LayoutBox<Msg>> test) {
        if (test.test(box)) {
            return box;
        }
        for (var c : box.children()) {
            var r = find(c, test);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static void collect(LayoutBox<Msg> box, java.util.function.Predicate<Handler<Msg>> test, List<Rect> out) {
        if (box.content() instanceof Node.Box<Msg> b && b.handlers().stream().anyMatch(test)) {
            out.add(box.bounds());
        }
        for (var c : box.children()) {
            collect(c, test, out);
        }
    }

    private static List<Rect> boxesWith(Headless<Model, Msg> app, java.util.function.Predicate<Handler<Msg>> test) {
        var out = new ArrayList<Rect>();
        collect(app.measured().root(), test, out);
        return out;
    }

    // ---- what a placed menu must look like ------------------------------------------------------------------

    /** Where the origin of the panel's growing is, 0 to 1 across and down it. */
    private static float[] origin(lotus.api.Offstage in, Rect panel) {
        float k = 1 - in.scale();
        return new float[] {k == 0 ? 0.5f : in.dx() / (k * panel.width()) + 0.5f, k == 0 ? 0.5f : in.dy() / (k * panel.height()) + 0.5f};
    }

    /** A menu opened at the point ({@code x}, {@code y}): its corner is there, as macOS places one. */
    private static void atThePointer(Headless<Model, Msg> app, float x, float y, Size window) {
        var menu = app.state().menu().orElseThrow();
        assertThat(menu.at().x()).as("the anchor is the pointer").isEqualTo(x);
        assertThat(menu.at().y()).isEqualTo(y);
        assertThat(menu.at().spanX() + menu.at().spanY()).isZero();
        var p = panel(app);
        float gap = Anchor.POINTER_GAP;
        float margin = MARGIN;
        // inside the window
        assertThat(p.x()).isGreaterThanOrEqualTo(margin - TOUCH);
        assertThat(p.x() + p.width()).isLessThanOrEqualTo(window.width() - margin + TOUCH);
        assertThat(p.y()).isGreaterThanOrEqualTo(margin - TOUCH);
        assertThat(p.y() + p.height()).isLessThanOrEqualTo(window.height() - margin + TOUCH);
        // its corner at the pointer: to the right of it, or to the left when there was no room to the right
        boolean right = Math.abs(p.x() - (x + gap)) < TOUCH;
        boolean left = Math.abs(p.x() + p.width() - (x - gap)) < TOUCH;
        assertThat(right || left).as("a side at the pointer: panel %s, pointer %s,%s", p, x, y).isTrue();
        if (left) {
            assertThat(x + gap + p.width() + margin).as("flipped only when it must").isGreaterThan(window.width());
        }
        boolean fillsWindow = p.height() >= window.height() - 2 * margin - TOUCH;
        boolean below = Math.abs(p.y() - (y + gap)) < TOUCH;
        boolean above = Math.abs(p.y() + p.height() - (y - gap)) < TOUCH;
        assertThat(below || above || fillsWindow).as("an edge at the pointer: panel %s, pointer %s,%s", p, x, y).isTrue();
        if (above && !below) {
            assertThat(window.height() - margin - (y + gap)).as("upward only when it must").isLessThan(p.height() + 0.5f);
        }
        // grows from the corner at the pointer
        var o = origin(grows(app), p);
        if (!fillsWindow) {
            assertThat(o[0]).as("origin across").isEqualTo(left ? 1f : 0f, within(0.05f));
            assertThat(o[1]).as("origin down").isEqualTo(above && !below ? 1f : 0f, within(0.05f));
        }
    }

    /** A menu opened by pressing the button {@code at}: it hangs from the button's edge. */
    private static void hangingFrom(Headless<Model, Msg> app, Rect button, Size window) {
        var menu = app.state().menu().orElseThrow();
        assertThat(menu.at().x()).isEqualTo(button.x());
        assertThat(menu.at().y()).isEqualTo(button.y());
        assertThat(menu.at().spanX()).isEqualTo(button.width());
        assertThat(menu.at().spanY()).isEqualTo(button.height());
        var p = panel(app);
        boolean leftAligned = Math.abs(p.x() - button.x()) < TOUCH;
        boolean rightAligned = Math.abs(p.x() + p.width() - (button.x() + button.width())) < TOUCH;
        boolean inWindow = p.x() >= MARGIN - TOUCH && p.x() + p.width() <= window.width() - MARGIN + TOUCH;
        assertThat(inWindow).as("inside: %s in %s", p, window).isTrue();
        assertThat(leftAligned || rightAligned || p.x() <= MARGIN + TOUCH || p.x() + p.width() >= window.width() - MARGIN - TOUCH)
                .as("an edge of the panel on an edge of the button %s: %s", button, p).isTrue();
        boolean below = Math.abs(p.y() - (button.y() + button.height() + Anchor.BUTTON_GAP)) < TOUCH;
        boolean above = Math.abs(p.y() + p.height() - (button.y() - Anchor.BUTTON_GAP)) < TOUCH;
        boolean fillsWindow = p.height() >= window.height() - 2 * MARGIN - TOUCH;
        assertThat(below || above || fillsWindow).as("hangs below or above the button %s: %s", button, p).isTrue();
        if (!fillsWindow && !(leftAligned && rightAligned)) {
            var o = origin(grows(app), p);
            assertThat(o[1]).as("grows from the button's edge").isEqualTo(above && !below ? 1f : 0f, within(0.05f));
        }
    }

    // ---- right-click menus ---------------------------------------------------------------------------------

    private static final Size[] WINDOWS = {Size.of(1200, 800), Size.of(640, 420)};

    @Example
    void theEditorsMenuOpensAtThePointerMiddleRightEdgeAndBottomInAnyWindow() {
        for (var size : WINDOWS) {
            float w = size.width();
            float h = size.height();
            // the editor fills the middle and right of the window; the status bar and the tab strip are its limits
            float[][] points = {{w * 0.6f, h * 0.5f}, {w - 12, h * 0.4f}, {w * 0.6f, h - 60}, {w - 12, h - 60},
                    {w * 0.6f, 110}};
            for (var at : points) {
                var app = editor(size);
                app.rightClick(at[0], at[1]).frame().settle();
                assertThat(app.state().menu()).as("a menu at %s,%s in %s", at[0], at[1], size).isPresent();
                assertThat(app.state().menu().get().target()).isInstanceOf(Menus.Text.class);
                atThePointer(app, at[0], at[1], size);
            }
        }
    }

    @Example
    void everyBoxWithAContextMenuOpensItAtThePointerInBothViews() {
        int checked = 0;
        for (var size : WINDOWS) {
            for (var view : Harness.View.values()) {
                var seen = boxesWith(opened(size, view), h -> h instanceof Handler.OnContextMenu<Msg>);
                assertThat(seen).isNotEmpty();
                for (var box : seen) {
                    var app = opened(size, view);
                    float x = box.x() + Math.min(box.width() - 1, Math.max(1, box.width() / 2));
                    float y = box.y() + Math.min(box.height() - 1, Math.max(1, box.height() / 2));
                    if (x < 0 || y < 0 || x >= size.width() || y >= size.height()) {
                        continue; // scrolled out of the window
                    }
                    app.rightClick(x, y).frame().settle();
                    if (app.state().menu().isEmpty()) {
                        continue; // another box lies over it
                    }
                    atThePointer(app, x, y, size);
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(8);
    }

    @Example
    void aTabsAndAFilesMenuOpenAtThePointerWhereverTheTreeAndTheTabsAre() {
        var size = Size.of(1200, 800);
        var app = editor(size);
        for (var label : List.of("main.py", "lib.py", "z00.txt", "z12.txt")) {
            var boxes = new ArrayList<Rect>();
            texts(app.measured().root(), label, boxes);
            assertThat(boxes).as(label).isNotEmpty();
            for (var b : boxes) {
                var fresh = editor(size);
                fresh.rightClick(b.x() + b.width() / 2, b.y() + b.height() / 2).frame().settle();
                if (fresh.state().menu().isPresent()) {
                    atThePointer(fresh, b.x() + b.width() / 2, b.y() + b.height() / 2, size);
                }
            }
        }
    }

    private static void texts(LayoutBox<Msg> box, String label, List<Rect> out) {
        if (box.content() instanceof Node.Text<Msg> t && t.content().equals(label)) {
            out.add(box.bounds());
        }
        for (var c : box.children()) {
            texts(c, label, out);
        }
    }

    @Example
    void theEmptyTreeAndTheBottomOfTheTreeOpenTheirMenuAtThePointer() throws IOException {
        var size = Size.of(900, 700);
        var app = start(size, Harness.View.EDITOR);
        var rows = new ArrayList<Rect>();
        texts(app.measured().root(), "z30.txt", rows);
        if (!rows.isEmpty() && rows.getFirst().y() < size.height()) {
            var b = rows.getFirst();
            app.rightClick(b.x() + 5, b.y() + b.height() / 2).frame().settle();
            atThePointer(app, b.x() + 5, b.y() + b.height() / 2, size);
        }
        var near = start(size, Harness.View.EDITOR);
        near.rightClick(60, size.height() - 40).frame().settle(); // under the last row, or on one: still the tree's
        if (near.state().menu().isPresent()) {
            atThePointer(near, 60, size.height() - 40, size);
        }
    }

    /** Every kind of menu, given an anchor near each edge of the window: the panel keeps the pointer's corner. */
    @Example
    void everyKindOfMenuPlacesItselfFromItsAnchorMiddleRightBottomAndCorner() {
        var size = Size.of(1000, 700);
        var targets = new ArrayList<Menus.Target>(List.of(new Menus.Text(false), new Menus.Tab(0),
                new Menus.File(root.resolve("lib.py")), new Menus.Folder(root), new Menus.Session(0),
                new Menus.Project(root, true), new Menus.GitFile("lib.py", false, false, false),
                new Menus.Branches(List.of()), new Menus.Plus(), new Menus.ModePick(), new Menus.History()));
        float[][] points = {{500, 300}, {990, 300}, {500, 690}, {990, 690}, {5, 5}};
        for (var target : targets) {
            for (var at : points) {
                var app = editor(size);
                app.send(new Menus.ShowMenu(target, new Anchor(at[0], at[1], size.width(), size.height()))).settle();
                var menu = app.state().menu();
                assertThat(menu).as("%s", target).isPresent();
                var p = panel(app);
                assertThat(p.x()).isGreaterThanOrEqualTo(MARGIN - TOUCH);
                assertThat(p.y()).isGreaterThanOrEqualTo(MARGIN - TOUCH);
                assertThat(p.x() + p.width()).isLessThanOrEqualTo(size.width() - MARGIN + TOUCH);
                assertThat(p.y() + p.height()).isLessThanOrEqualTo(size.height() - MARGIN + TOUCH);
                if (at[0] > 12 && at[1] > 12) {
                    atThePointer(app, at[0], at[1], size);
                }
            }
        }
    }

    @Example
    void aMenuTallerThanTheWindowScrollsInsideItAndOpensAtTheTop() {
        var size = Size.of(900, 300);
        var app = editor(size);
        app.send(new Menus.ShowMenu(new Menus.Text(false), new Anchor(450, 150, 900, 300))).settle();
        var p = panel(app);
        assertThat(p.y()).isEqualTo(MARGIN, within(TOUCH));
        assertThat(p.height()).isEqualTo(300 - 2 * MARGIN, within(TOUCH));
        assertThat(app.dump()).contains("scrollY");
    }

    // ---- menus a button opens -----------------------------------------------------------------------------------

    @Example
    void everyButtonThatOpensAMenuHangsItFromItsEdgeInBothViews() {
        int checked = 0;
        for (var size : WINDOWS) {
            for (var view : Harness.View.values()) {
                var seen = boxesWith(opened(size, view), h -> h instanceof Handler.OnPressAt<Msg>);
                for (var box : seen) {
                    var app = opened(size, view);
                    float x = box.x() + box.width() / 2;
                    float y = box.y() + box.height() / 2;
                    if (x < 0 || y < 0 || x >= size.width() || y >= size.height()) {
                        continue;
                    }
                    app.click(x, y).frame().settle();
                    if (app.state().menu().isEmpty()) {
                        continue; // the press opened something else, or a menu that needs a server
                    }
                    hangingFrom(app, box, size);
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(2);
    }

    @Example
    void aButtonNearTheRightEdgeHangsItsMenuFromItsRightEdgeAndOneNearTheBottomOpensUpward() {
        var size = Size.of(1000, 700);
        var app = editor(size);
        app.send(new Menus.ShowMenu(new Menus.ModePick(), new Anchor(960, 640, 1000, 700, 30, 24))).settle();
        var p = panel(app);
        assertThat(p.x() + p.width()).isEqualTo(990f, within(TOUCH)); // right edges line up
        assertThat(p.y() + p.height()).isEqualTo(636f, within(TOUCH)); // 4 px above the button
        var o = origin(grows(app), p);
        assertThat(o[0]).isEqualTo(1f, within(0.05f));
        assertThat(o[1]).isEqualTo(1f, within(0.05f));
    }

    // ---- from the keyboard -------------------------------------------------------------------------------------

    @Example
    void theKeyboardOpensTheEditorsMenuAtTheCaret() {
        var size = Size.of(1000, 700);
        var app = editor(size).click(size.width() * 0.6f, size.height() * 0.4f).settle().key("down").key("down").settle();
        var caret = app.state().code().caretAt();
        assertThat(caret).isPresent();
        app.key(TestKeys.of("edit.context-menu")).settle();
        assertThat(app.state().menu()).isPresent();
        assertThat(app.state().menu().get().at()).isEqualTo(caret.get());
        assertThat(app.state().menu().get().target()).isInstanceOf(Menus.Text.class);
    }
}
