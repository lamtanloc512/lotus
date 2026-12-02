package lotus.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Shadow;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.motion.Spring;

/**
 * The Auvyx components, as pure functions from a {@link Theme} to lotus.api nodes. Sizes follow Auvyx UI's
 * base stylesheet in spacing units ({@link Theme#space}); colours come only from the theme.
 *
 * <pre>{@code
 * var kit = Kit.<Msg>of(Theme.light());
 * kit.card(kit.cardHeader("Team", "Invite people to work with you."),
 *          kit.cardFooter(kit.button("Invite", new Invite())));
 * }</pre>
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param ui    the node factory
 * @param theme the tokens every component reads
 * @param <M>   the message type
 */
public record Kit<M>(Ui<M> ui, Theme theme) {

    /** How strongly a control asks for attention. */
    public enum Variant {
        /** The one main action: filled with the primary colour. */
        PRIMARY,
        /** A quieter filled action. */
        SECONDARY,
        /** A bordered action on the page colour. */
        OUTLINE,
        /** Text only, until hovered. */
        GHOST,
        /** A dangerous action: tinted with the destructive colour. */
        DESTRUCTIVE
    }

    /** Control sizes, in spacing units of height and side padding. */
    public enum Size {
        XS(6, 2, Type.XS), SM(8, 2.5, Type.SM), DEFAULT(9, 2.5, Type.SM), LG(10, 2.5, Type.SM);

        final double height;
        final double padding;
        final Type type;

        Size(double height, double padding, Type type) {
            this.height = height;
            this.padding = padding;
            this.type = type;
        }
    }

    public Kit {
        Objects.requireNonNull(ui, "ui");
        Objects.requireNonNull(theme, "theme");
    }

    /**
     * How the kit's colours change on hover and state: quick and smooth, like Tailwind's
     * {@code transition-colors} (150 ms ease), as a spring so a change of mind mid-way stays smooth.
     */
    public static final Spring COLORS = new Spring(0.2, 0);

    /** A kit for message type {@code M} with {@code theme}. */
    public static <M> Kit<M> of(Theme theme) {
        return new Kit<>(Ui.of(), theme);
    }

    // ---- text ------------------------------------------------------------------------------------

    /** Text in the text face at {@code type}, in the foreground colour. */
    public Node.Text<M> text(String content, Type type) {
        return ui.text(content).fontFamily(theme.fonts().sans()).fontSize(theme.size(type)).lineHeight(type.leading())
                .color(theme.foreground());
    }

    /** Body text: {@link Type#SM}. */
    public Node.Text<M> body(String content) {
        return text(content, Type.SM);
    }

    /** Secondary text: {@link Type#SM} in the muted colour. */
    public Node.Text<M> muted(String content) {
        return body(content).color(theme.mutedForeground());
    }

    /** A headline in the display face, semibold, tracked tight. */
    public Node.Text<M> heading(String content, Type type) {
        return text(content, type).fontFamily(theme.fonts().display()).fontWeight(FontWeight.SEMI_BOLD)
                .letterSpacing(-0.025f * theme.size(type));
    }

    /** Code in the mono face at {@link Type#SM}. */
    public Node.Text<M> code(String content) {
        return text(content, Type.SM).fontFamily(theme.fonts().mono());
    }

    // ---- controls --------------------------------------------------------------------------------

    /** A primary button. */
    public Node.Box<M> button(String label, M onPress) {
        return button(label, onPress, Variant.PRIMARY, Size.DEFAULT);
    }

    /** A button of {@code variant} at the default size. */
    public Node.Box<M> button(String label, M onPress, Variant variant) {
        return button(label, onPress, variant, Size.DEFAULT);
    }

    /** A button: label centred, {@code size} tall, rounded {@code md}, medium weight. */
    public Node.Box<M> button(String label, M onPress, Variant variant, Size size) {
        Objects.requireNonNull(variant, "variant");
        Objects.requireNonNull(size, "size");
        var fill = switch (variant) {
            case PRIMARY -> theme.primary();
            case SECONDARY -> theme.secondary();
            case OUTLINE -> theme.background();
            case GHOST -> Color.TRANSPARENT;
            case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.2 : 0.1);
        };
        var ink = switch (variant) {
            case PRIMARY -> theme.primaryForeground();
            case SECONDARY -> theme.secondaryForeground();
            case OUTLINE, GHOST -> theme.foreground();
            case DESTRUCTIVE -> theme.destructive();
        };
        // shadcn's hover:bg-primary/90, hover:bg-secondary/80, hover:bg-accent, hover:bg-destructive/90
        var hover = switch (variant) {
            case PRIMARY -> theme.primary().withAlpha(0.9);
            case SECONDARY -> theme.secondary().withAlpha(0.8);
            case OUTLINE, GHOST -> theme.accent();
            case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.3 : 0.18);
        };
        var pressed = switch (variant) { // a step past hover: the button answers the press
            case PRIMARY -> theme.primary().withAlpha(0.8);
            case SECONDARY -> theme.secondary().withAlpha(0.65);
            case OUTLINE, GHOST -> pressed();
            case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.4 : 0.26);
        };
        float radius = size == Size.XS ? Math.min(theme.radiusMd(), 8) : theme.radiusMd();
        var box = ui.row(ui.spacer(), text(label, size.type).fontWeight(FontWeight.MEDIUM).color(ink).noWrap(), ui.spacer())
                .align(Align.CENTER).height(theme.space(size.height))
                .padding(Insets.symmetric(0, theme.space(size.padding))).radius(radius).background(fill)
                .hover(Style.empty().background(hover)).active(Style.empty().background(pressed)).transition(COLORS)
                .onPress(onPress);
        return variant == Variant.OUTLINE ? box.border(1, theme.border()).shadow(shadowXs()) : box;
    }

    /** {@code icon} at {@code size} pixels in the muted text colour, as shadcn sets icons beside labels. */
    public Node.Graphic<M> icon(lotus.api.Icon icon, float size) {
        return ui.icon(icon).size(size).color(theme.mutedForeground());
    }

    /**
     * A square ghost button holding {@code icon}: {@code size}'s height on each side, the icon at half of it
     * (but never under 12 pixels), muted until hovered.
     */
    public Node.Box<M> iconButton(lotus.api.Icon icon, M onPress, Size size) {
        return iconBox(icon, size).onPress(onPress);
    }

    /** An icon button that opens a menu or popover beside itself: {@code open} gets the button's place. */
    public Node.Box<M> iconMenuButton(lotus.api.Icon icon, java.util.function.Function<lotus.api.Anchor, ? extends M> open,
                                      Size size) {
        return iconBox(icon, size).onPressAt(open);
    }

    private Node.Box<M> iconBox(lotus.api.Icon icon, Size size) {
        Objects.requireNonNull(size, "size");
        float side = theme.space(size.height);
        float radius = size == Size.XS ? Math.min(theme.radiusMd(), 8) : theme.radiusMd();
        return ui.row(ui.spacer(), icon(icon, Math.max(12, Math.round(side / 2))), ui.spacer())
                .align(Align.CENTER).width(side).height(side).radius(radius)
                .hover(Style.empty().background(theme.accent())).active(Style.empty().background(pressed()))
                .transition(COLORS);
    }

    /** The background of a quiet control (ghost button, icon button, list row) while it is pressed. */
    public Color pressed() {
        return theme.darkMode() ? Color.rgba(255, 255, 255, 36) : Color.rgba(0, 0, 0, 22);
    }

    /**
     * One choice of a segmented control: the chosen one is raised on the background, the others muted
     * until hovered. Put them in {@link #segmented}.
     */
    public Node.Box<M> segment(String label, boolean chosen, M onPress) {
        var b = ui.row(text(label, Type.XS).fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
                        .color(chosen ? theme.foreground() : theme.mutedForeground()))
                .align(Align.CENTER).height(theme.space(6)).padding(Insets.symmetric(0, theme.space(2.5)))
                .radius(Math.max(0, theme.radiusMd() - 2))
                .hover(Style.empty().background(chosen ? theme.background() : theme.accent()))
                .active(Style.empty().background(chosen ? theme.background() : pressed())).transition(COLORS)
                .onPress(onPress);
        return chosen ? b.background(theme.background()).shadow(shadowXs()) : b;
    }

    /** A segmented control: {@code segments} side by side in a muted track. */
    @SafeVarargs
    public final Node.Box<M> segmented(Node<M>... segments) {
        var list = new ArrayList<Node<M>>(segments.length);
        for (var segment : segments) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(segment, "segment"));
        }
        return box(Axis.ROW, list).gap(theme.space(0.5)).padding(Insets.all(theme.space(0.5))).radius(theme.radiusMd())
                .background(theme.muted()).border(1, theme.border());
    }

    /** A switch: on, a primary track with the knob right; off, the input colour with the knob left. */
    public Node.Box<M> toggle(boolean on, M onPress) {
        float h = theme.space(5);
        float knob = h - 4;
        var dot = ui.row().width(knob).height(knob).radius(knob).background(theme.background()).shadow(shadowXs());
        var track = on ? ui.row(ui.spacer(), dot) : ui.row(dot, ui.spacer());
        return track.align(Align.CENTER).width(theme.space(9)).height(h).padding(Insets.all(2)).radius(h)
                .background(on ? theme.primary() : theme.input()).transition(COLORS).onPress(onPress);
    }

    /** A pill-shaped label of {@code variant}. */
    public Node.Box<M> badge(String label, Variant variant) {
        Objects.requireNonNull(variant, "variant");
        var fill = switch (variant) {
            case PRIMARY -> theme.primary();
            case SECONDARY -> theme.secondary();
            case OUTLINE, GHOST -> Color.TRANSPARENT;
            case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.2 : 0.1);
        };
        var ink = switch (variant) {
            case PRIMARY -> theme.primaryForeground();
            case SECONDARY -> theme.secondaryForeground();
            case OUTLINE, GHOST -> theme.foreground();
            case DESTRUCTIVE -> theme.destructive();
        };
        var box = pill(text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(ink)).background(fill);
        return variant == Variant.OUTLINE ? box.border(1, theme.border()) : box;
    }

    /** A pill-shaped status: a dot and a label in {@code tone} (success, warning, info, destructive). */
    public Node.Box<M> status(String label, Color tone) {
        Objects.requireNonNull(tone, "tone");
        return ui.row(dot(theme.space(1.75), tone), text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(tone))
                .gap(theme.space(1.5)).align(Align.CENTER).height(theme.space(6))
                .padding(Insets.symmetric(0, theme.space(2.5))).radius(theme.radiusPill())
                .background(tone.withAlpha(theme.darkMode() ? 0.16 : 0.1));
    }

    /** A keyboard key. */
    public Node.Box<M> kbd(String key) {
        return ui.row(ui.spacer(), text(key, Type.XS).fontWeight(FontWeight.MEDIUM).color(theme.mutedForeground()),
                        ui.spacer())
                .align(Align.CENTER).height(theme.space(5)).padding(Insets.symmetric(0, theme.space(1)))
                .radius(theme.radiusSm()).background(theme.muted());
    }

    /**
     * The text of a field with no frame of its own, for composers and other custom frames: small text in
     * the foreground colour, the placeholder muted. The frame around it (the nearest bordered box) gets the
     * focus ring.
     */
    public Node.Input<M> field(String value, String placeholder, Function<? super String, ? extends M> onChange) {
        return ui.input(value, placeholder, onChange)
                .style(Style.empty().fontSize(theme.size(Type.SM)).lineHeight(Type.SM.leading()).color(theme.foreground())
                        .fontFamily(theme.fonts().sans()))
                .placeholderStyle(Style.empty().color(theme.mutedForeground()));
    }

    /**
     * An Auvyx text input: a 36 px framed field showing {@code value}, or {@code placeholder} in the muted
     * colour while it is empty; each edit sends {@code onChange.apply(newValue)}.
     */
    public Node.Box<M> input(String value, String placeholder, Function<? super String, ? extends M> onChange) {
        return input(value, placeholder, onChange, false);
    }

    /**
     * An Auvyx text input as {@link #input(String, String, Function)}; with {@code autofocus} it takes focus
     * when it appears (a find bar opening).
     */
    public Node.Box<M> input(String value, String placeholder, Function<? super String, ? extends M> onChange,
                             boolean autofocus) {
        return ui.row(field(value, placeholder, onChange).autofocus(autofocus).grow(1)).align(Align.CENTER).height(theme.space(9))
                .padding(Insets.symmetric(0, theme.space(2.5)))
                .radius(theme.radiusMd()).border(1, theme.input())
                .background(theme.darkMode() ? theme.input().withAlpha(0.3) : Color.TRANSPARENT).shadow(shadowXs());
    }

    /** Initials in a circle. */
    public Node.Box<M> avatar(String initials, float size) {
        return ui.row(ui.spacer(), text(initials, size < 32 ? Type.XS : Type.SM).fontWeight(FontWeight.MEDIUM)
                        .color(theme.mutedForeground()), ui.spacer())
                .align(Align.CENTER).size(size, size).radius(size / 2).background(theme.muted());
    }

    /** A filled circle. */
    public Node.Box<M> dot(float size, Color color) {
        return ui.row().size(size, size).radius(size / 2).background(color);
    }

    /** A horizontal hairline in the border colour. */
    public Node.Box<M> separator() {
        return ui.row().height(1).background(theme.border());
    }

    /** A vertical hairline in the border colour, for side-by-side regions. */
    public Node.Box<M> separatorVertical() {
        return ui.row().width(1).background(theme.border());
    }

    /** Empty space {@code units} spacing units tall. */
    public Node.Box<M> space(double units) {
        return ui.row().height(theme.space(units));
    }

    /** A navigation row: the label alone. The current page has the accent surface and a medium label. */
    public Node.Box<M> sidebarItem(String label, boolean current, M onPress) {
        return sidebarItem(List.of(), label, "", current, onPress);
    }

    /**
     * A navigation row: {@code lead} (a dot, an icon), the label, and {@code meta} on the right ({@code ""} for
     * none). The current page has the accent surface and a medium label.
     */
    public Node.Box<M> sidebarItem(Node<M> lead, String label, String meta, boolean current, M onPress) {
        return sidebarItem(List.of(Objects.requireNonNull(lead, "lead")), label, meta, current, onPress);
    }

    private Node.Box<M> sidebarItem(List<Node<M>> lead, String label, String meta, boolean current, M onPress) {
        Objects.requireNonNull(meta, "meta");
        var parts = new ArrayList<Node<M>>(lead);
        parts.add(text(label, Type.SM).fontWeight(current ? FontWeight.MEDIUM : FontWeight.REGULAR)
                .color(current ? theme.accentForeground() : theme.foreground()).maxLines(1).grow(1));
        if (!meta.isEmpty()) {
            parts.add(text(meta, Type.XS).color(theme.mutedForeground()));
        }
        var row = box(Axis.ROW, parts).gap(theme.space(2)).align(Align.CENTER).height(theme.space(8))
                .padding(Insets.symmetric(0, theme.space(2))).radius(theme.radiusMd())
                .hover(Style.empty().background(theme.accent())).active(Style.empty().background(pressed()))
                .transition(COLORS).onPress(onPress);
        return current ? row.background(theme.accent()) : row;
    }

    // ---- menus -----------------------------------------------------------------------------------

    /** How wide menus are. */
    public static final float MENU_WIDTH = 232;

    /** A menu's panel: its entries on the card surface, rounded, bordered and raised. */
    public Node.Box<M> menu(List<MenuEntry<M>> entries) {
        return menu(entries, MENU_WIDTH);
    }

    /** {@link #menu} {@code width} wide. */
    public Node.Box<M> menu(List<MenuEntry<M>> entries, float width) {
        var rows = new ArrayList<Node.Keyed<M>>();
        int i = 0;
        for (var e : entries) {
            rows.add(menuRow(e).key(i++));
        }
        return ui.column(rows).width(width).padding(Insets.all(MENU_PADDING)).radius(theme.radiusLg())
                .border(1, theme.border()).background(theme.card()).shadow(shadowLg()).clip();
    }

    /** How tall {@link #menu} of {@code entries} is. */
    public float menuHeight(List<MenuEntry<M>> entries) {
        float h = 2 * MENU_PADDING + 2;
        for (var e : entries) {
            h += switch (e) {
                case MenuEntry.Item<M> i -> i.detail().isEmpty() ? theme.space(8) : theme.space(13);
                case MenuEntry.Header<M> _ -> theme.space(7);
                case MenuEntry.Separator<M> _ -> 1 + 2 * MENU_PADDING;
            };
        }
        return h;
    }

    /**
     * A menu opened at {@code at} (a right click), as a layer for {@link Ui#stack}: it opens right of and below
     * the point, or the other way near the window's edges. A click anywhere outside it sends {@code close}.
     */
    public Node.Box<M> contextMenu(lotus.api.Anchor at, M close, List<MenuEntry<M>> entries) {
        return contextMenu(at, close, entries, MENU_WIDTH);
    }

    /** {@link #contextMenu} {@code width} wide. */
    public Node.Box<M> contextMenu(lotus.api.Anchor at, M close, List<MenuEntry<M>> entries, float width) {
        return popover(at, width, menuHeight(entries), menu(entries, width), close);
    }

    /**
     * {@code panel}, {@code width} by {@code height}, floating at {@code at} as a layer for {@link Ui#stack}; a
     * click or a right click outside it sends {@code close}.
     */
    public Node.Box<M> popover(lotus.api.Anchor at, float width, float height, Node<M> panel, M close) {
        var place = at.place(width, height, theme.space(2));
        return ui.column(ui.row(panel)).padding(Insets.of(place[1], 0, 0, place[0])).onPress(close)
                .onContextMenu(a -> close);
    }

    private static final float MENU_PADDING = 4;

    private Node.Box<M> menuRow(MenuEntry<M> entry) {
        return switch (entry) {
            case MenuEntry.Separator<M> _ -> ui.column(separator()).padding(Insets.symmetric(MENU_PADDING, 0));
            case MenuEntry.Header<M>(var label) -> ui.row(text(label, Type.XS).fontWeight(FontWeight.MEDIUM)
                    .color(theme.mutedForeground())).align(Align.CENTER).height(theme.space(7))
                    .padding(Insets.symmetric(0, theme.space(2)));
            case MenuEntry.Item<M> item -> {
                var tone = !item.enabled() ? theme.mutedForeground()
                        : item.danger() ? theme.destructive() : theme.foreground();
                var parts = new ArrayList<Node<M>>();
                item.icon().ifPresent(i -> parts.add(icon(i, 15).color(item.danger() && item.enabled() ? tone
                        : theme.mutedForeground())));
                var label = text(item.label(), Type.SM).color(tone).maxLines(1);
                parts.add(item.detail().isEmpty() ? label.grow(1) : ui.column(label, text(item.detail(), Type.XS)
                        .color(theme.mutedForeground()).maxLines(1)).gap(theme.space(0.5f)).grow(1));
                if (!item.shortcut().isEmpty()) {
                    parts.add(text(item.shortcut(), Type.XS).color(theme.mutedForeground()));
                }
                if (item.checked()) {
                    parts.add(icon(Icons.CHECK, 15).color(theme.foreground()));
                }
                var row = box(Axis.ROW, parts).gap(theme.space(2)).align(Align.CENTER)
                        .height(item.detail().isEmpty() ? theme.space(8) : theme.space(13))
                        .padding(Insets.symmetric(0, theme.space(2))).radius(theme.radiusMd());
                if (!item.enabled()) {
                    yield row;
                }
                row = row.hover(Style.empty().background(item.danger() ? theme.destructive().withAlpha(0.1)
                        : theme.accent())).active(Style.empty().background(item.danger() ? theme.destructive().withAlpha(0.2)
                        : pressed())).onPress(item.message());
                yield item.keys().isPresent() ? row.pressKeys(item.keys().get()) : row;
            }
        };
    }

    // ---- notifications ----------------------------------------------------------------------------

    /** What a notification is about: its icon and accent. */
    public enum Tone {
        INFO, SUCCESS, WARNING, ERROR
    }

    /** How wide notifications are. */
    public static final float TOAST_WIDTH = 360;

    /**
     * A notification card, as Sonner and shadcn/ui draw toasts: an icon in the tone's colour, a title, a
     * message, an optional action button, and a close button sending {@code close}.
     *
     * @param action the action's label and message, if it has one
     */
    public Node.Box<M> toast(Tone tone, String title, String message, java.util.Optional<java.util.Map.Entry<String, M>> action,
                             M close) {
        var color = switch (tone) {
            case INFO -> theme.info();
            case SUCCESS -> theme.success();
            case WARNING -> theme.warning();
            case ERROR -> theme.destructive();
        };
        var glyph = switch (tone) {
            case INFO -> Icons.INFO;
            case SUCCESS -> Icons.CHECK;
            case WARNING -> Icons.WARNING;
            case ERROR -> Icons.X;
        };
        var text = new ArrayList<Node<M>>();
        text.add(text(title, Type.SM).fontWeight(FontWeight.MEDIUM).color(theme.foreground()));
        if (!message.isEmpty()) {
            text.add(text(message, Type.XS).color(theme.mutedForeground()));
        }
        action.ifPresent(a -> text.add(ui.row(button(a.getKey(), a.getValue(), Variant.OUTLINE, Size.SM))
                .padding(Insets.of(theme.space(1), 0, 0, 0))));
        return ui.row(ui.column(icon(glyph, 16).color(color)).padding(Insets.of(2, 0, 0, 0)),
                        box(Axis.COLUMN, text).gap(theme.space(1)).grow(1),
                        iconButton(Icons.X, close, Size.XS))
                .gap(theme.space(3)).width(TOAST_WIDTH).padding(Insets.of(theme.space(3), theme.space(2), theme.space(3),
                        theme.space(3.5f))).radius(theme.radiusLg()).border(1, theme.border()).background(theme.card())
                .shadow(shadowLg()).passThrough(false); // the card itself takes the pointer
    }

    /**
     * Notifications as a layer for {@link Ui#stack}: stacked in the bottom-right corner, newest at the bottom.
     * Only the cards take the pointer; the page under the layer gets it everywhere else.
     */
    public Node.Box<M> toasts(List<Node.Keyed<M>> cards) {
        return ui.column(ui.spacer(), ui.row(ui.spacer(), ui.column(cards).gap(theme.space(2))))
                .padding(Insets.of(0, theme.space(4), theme.space(4), 0)).passThrough(true);
    }

    // ---- surfaces --------------------------------------------------------------------------------

    /** A card: header, sections and footer stacked {@code 6} units apart, on the card surface. */
    @SafeVarargs
    public final Node.Box<M> card(Node<M>... parts) {
        var list = new ArrayList<Node<M>>(parts.length);
        for (var part : parts) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(part, "part"));
        }
        return box(Axis.COLUMN, list).gap(theme.space(6)).padding(Insets.symmetric(theme.space(6), 0))
                .radius(theme.radiusXl()).background(theme.card()).border(1, theme.border()).shadow(shadowXs());
    }

    /** A card's title and description. */
    public Node.Box<M> cardHeader(String title, String description) {
        var parts = new ArrayList<Node<M>>();
        parts.add(text(title, Type.BASE).fontWeight(FontWeight.MEDIUM).lineHeight(1.5f).color(theme.cardForeground()));
        if (description != null && !description.isEmpty()) {
            parts.add(muted(description).lineHeight(1.5f));
        }
        return box(Axis.COLUMN, parts).gap(theme.space(1)).padding(Insets.symmetric(0, theme.space(6)));
    }

    /** A card's content, inset from its edges. */
    @SafeVarargs
    public final Node.Box<M> cardSection(Node<M>... content) {
        var list = new ArrayList<Node<M>>(content.length);
        for (var node : content) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(node, "content"));
        }
        return box(Axis.COLUMN, list).gap(theme.space(4)).padding(Insets.symmetric(0, theme.space(6)));
    }

    /** A card's actions, in a row. */
    @SafeVarargs
    public final Node.Box<M> cardFooter(Node<M>... actions) {
        var list = new ArrayList<Node<M>>(actions.length);
        for (var node : actions) { // element by element: the varargs array never escapes (Item 32)
            list.add(Objects.requireNonNull(node, "action"));
        }
        return box(Axis.ROW, list).gap(theme.space(2)).align(Align.CENTER)
                .padding(Insets.symmetric(0, theme.space(6)));
    }

    /** Shadcn's {@code shadow-xs}: one pixel down, black at 5%. */
    public Shadow shadowXs() {
        return new Shadow(0, 1, 2, 0, Color.rgba(0, 0, 0, 13));
    }

    /** Shadcn's {@code shadow-lg}, for floating surfaces. */
    public Shadow shadowLg() {
        return new Shadow(0, 10, 15, -3, Color.rgba(0, 0, 0, theme.darkMode() ? 90 : 26));
    }

    private Node.Box<M> pill(Node.Text<M> label) {
        return ui.row(label).align(Align.CENTER).height(theme.space(5))
                .padding(Insets.symmetric(theme.space(0.5), theme.space(2))).radius(theme.radiusPill());
    }

    private Node.Box<M> box(Axis axis, List<Node<M>> children) {
        return new Node.Box<>(axis, children, Style.empty(), List.of());
    }
}
