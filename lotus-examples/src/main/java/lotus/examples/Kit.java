package lotus.examples;

import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Shadow;
import lotus.api.Ui;

/**
 * Small building blocks the examples share: palettes and a few composed nodes. A sketch of what a component
 * kit on top of lotus.api looks like; every helper is a pure function returning nodes.
 */
public final class Kit {

    private Kit() {
    }

    /** A dark palette in the style of modern developer tools. */
    public static final class Dark {
        private Dark() {
        }

        public static final Color BG = Color.hex(0x0B0C0F);
        public static final Color SIDEBAR = Color.hex(0x0F1014);
        public static final Color SURFACE = Color.hex(0x15171C);
        public static final Color RAISED = Color.hex(0x1C1F26);
        /** Hairlines: white at 7% so they read on every surface. */
        public static final Color LINE = Color.rgba(255, 255, 255, 18);
        public static final Color LINE_STRONG = Color.rgba(255, 255, 255, 30);
        public static final Color TEXT = Color.hex(0xEDEEF2);
        public static final Color BODY = Color.hex(0xC4C8D2);
        public static final Color MUTED = Color.hex(0x8A8F9C);
        public static final Color FAINT = Color.hex(0x5C6170);
        public static final Color ACCENT = Color.hex(0x7C5CFF);
        public static final Color ACCENT_SOFT = Color.hex(0xA897FF);
        public static final Color GREEN = Color.hex(0x3DD68C);
        public static final Color GREEN_BG = Color.rgba(61, 214, 140, 26);
        public static final Color AMBER = Color.hex(0xF5B83D);
        public static final Color AMBER_BG = Color.rgba(245, 184, 61, 26);
        public static final Color RED = Color.hex(0xFF6B6B);
        public static final Color RED_BG = Color.rgba(255, 107, 107, 24);
    }

    /** A light palette. */
    public static final class Light {
        private Light() {
        }

        public static final Color WINDOW = Color.hex(0xF4F4F5);
        public static final Color CARD = Color.WHITE;
        public static final Color LINE = Color.hex(0xE4E4E7);
        public static final Color INK = Color.hex(0x18181B);
        public static final Color MUTED = Color.hex(0x71717A);
        public static final Color ACCENT = Color.hex(0x6D4AFF);
    }

    /** Vertical empty space of a fixed height. */
    public static <M> Node<M> vspace(Ui<M> ui, float height) {
        return ui.row().height(height);
    }

    /** A one-pixel vertical line, for separating side-by-side regions. */
    public static <M> Node<M> vline(Ui<M> ui, Color color) {
        return ui.row().width(1).background(color);
    }

    /** A one-pixel horizontal line, for separating stacked regions. */
    public static <M> Node<M> hline(Ui<M> ui, Color color) {
        return ui.row().height(1).background(color);
    }

    /** A filled circle. */
    public static <M> Node<M> dot(Ui<M> ui, float size, Color color) {
        return ui.row().size(size, size).radius(size / 2).background(color);
    }

    /** A single character centred in a rounded square. */
    public static <M> Node<M> badge(Ui<M> ui, String letter, float size, Color background, Color foreground) {
        return ui.row(ui.spacer(), ui.text(letter).fontSize(size * 0.46f).fontWeight(FontWeight.BOLD).color(foreground),
                        ui.spacer())
                .size(size, size).radius(size * 0.32f).background(background).align(Align.CENTER);
    }

    /** A pressable label with its text centred. */
    public static <M> Node.Box<M> button(Ui<M> ui, String label, M onPress, Color background, Color foreground) {
        return ui.row(ui.spacer(), ui.text(label).fontSize(13).fontWeight(FontWeight.SEMI_BOLD).color(foreground),
                        ui.spacer())
                .align(Align.CENTER).padding(Insets.symmetric(8, 14)).radius(8).background(background)
                .onPress(onPress);
    }

    /** A soft, low shadow for raised surfaces. */
    public static Shadow lift(int alpha) {
        return new Shadow(0, 8, 24, 0, Color.rgba(0, 0, 0, alpha));
    }
}
