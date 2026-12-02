package lotus.examples;

import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Ui;

/**
 * Small building blocks the examples share: a palette and a few composed nodes. A sketch of what a
 * component kit on top of lotus.api looks like; every helper is a pure function returning nodes.
 */
public final class Kit {

    private Kit() {
    }

    /** A dark palette. */
    public static final class Dark {
        private Dark() {
        }

        public static final Color BG = Color.hex(0x0B0C10);
        public static final Color SIDEBAR = Color.hex(0x101217);
        public static final Color SURFACE = Color.hex(0x16181F);
        public static final Color RAISED = Color.hex(0x1D2029);
        public static final Color LINE = Color.hex(0x1F222B);
        public static final Color TEXT = Color.hex(0xE6E8EE);
        public static final Color BODY = Color.hex(0xC3C7D1);
        public static final Color MUTED = Color.hex(0x8B90A0);
        public static final Color FAINT = Color.hex(0x5B6070);
        public static final Color ACCENT = Color.hex(0x7C5CFF);
        public static final Color ACCENT_SOFT = Color.hex(0xA78BFA);
        public static final Color GREEN = Color.hex(0x34D399);
        public static final Color GREEN_BG = Color.hex(0x0F2A22);
        public static final Color AMBER = Color.hex(0xFBBF24);
        public static final Color RED = Color.hex(0xF87171);
        public static final Color RED_BG = Color.hex(0x2A1517);
    }

    /** Vertical empty space of a fixed height. */
    public static <M> Node<M> vspace(Ui<M> ui, float height) {
        return ui.row().height(height);
    }

    /** A filled circle. */
    public static <M> Node<M> dot(Ui<M> ui, float size, Color color) {
        return ui.row().size(size, size).radius(size / 2).background(color);
    }

    /** A single character centred in a rounded square. */
    public static <M> Node<M> badge(Ui<M> ui, String letter, float size, Color background, Color foreground) {
        return ui.row(ui.spacer(), ui.text(letter).fontSize(size * 0.5f).fontWeight(FontWeight.BOLD).color(foreground),
                        ui.spacer())
                .size(size, size).radius(size * 0.3f).background(background).align(Align.CENTER);
    }

    /** A pressable label with its text centred. */
    public static <M> Node.Box<M> button(Ui<M> ui, String label, M onPress, Color background, Color foreground) {
        return ui.row(ui.spacer(), ui.text(label).fontSize(13).fontWeight(FontWeight.SEMI_BOLD).color(foreground),
                        ui.spacer())
                .align(Align.CENTER).padding(Insets.symmetric(8, 14)).radius(8).background(background)
                .onPress(onPress);
    }
}
