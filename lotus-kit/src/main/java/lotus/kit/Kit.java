package lotus.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.Cycle;
import lotus.api.Drawing;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Role;
import lotus.api.Shadow;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.motion.Spring;

/**
 * The Auvyx components, as pure functions from a {@link Theme} to lotus.api nodes. Sizes follow
 * Auvyx UI's base stylesheet in spacing units ({@link Theme#space}); colours come only from the
 * theme.
 *
 * <pre>{@code
 * var kit = Kit.<Msg>of(Theme.light());
 * kit.card(kit.cardHeader("Team", "Invite people to work with you."),
 *          kit.cardFooter(kit.button("Invite", new Invite())));
 * }</pre>
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param ui the node factory
 * @param theme the tokens every component reads
 * @param <M> the message type
 */
public record Kit<M>(Ui<M> ui, Theme theme, Function<? super M, Optional<String>> tips) {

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

  /**
   * Control sizes. Each is a row of the table behind {@link Metrics}: height, side padding and icon
   * gap in spacing units, the icon's side in pixels, and the text: a {@link Type} step times a
   * ratio. {@code SM} is the file tab's own size (24.9 px tall, 13 px text, 14 px icon).
   */
  public enum Size {
    XS(5, 1.5, 1, 12, Type.XS, 1),
    SM(7, 2.5, 1.5, 14, Type.SM, 13 / 14f),
    DEFAULT(8, 3, 2, 16, Type.SM, 1),
    LG(9, 3, 2, 18, Type.BASE, 1);

    final double height;
    final double padding;
    final double gap;
    final float icon;
    final Type type;
    final float ratio;

    Size(double height, double padding, double gap, float icon, Type type, float ratio) {
      this.height = height;
      this.padding = padding;
      this.gap = gap;
      this.icon = icon;
      this.type = type;
      this.ratio = ratio;
    }
  }

  public Kit {
    Objects.requireNonNull(ui, "ui");
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(tips, "tips");
  }

  /** A kit whose controls have no tooltips of their own. */
  public Kit(Ui<M> ui, Theme theme) {
    this(ui, theme, m -> Optional.empty());
  }

  /**
   * This kit with {@code tips} saying what a control sending a message does: an icon button gets it
   * as its tooltip ({@link Style#tooltip}), unless it is given one. A program names its commands
   * and their keys this way, once.
   */
  public Kit<M> tips(Function<? super M, Optional<String>> tips) {
    return new Kit<>(ui, theme, tips);
  }

  /**
   * {@code box}, which sends {@code message}, with what {@link #tips} says of it as its tooltip, if
   * anything.
   */
  private Node.Box<M> tipped(Node.Box<M> box, M message) {
    return tips.apply(message).map(box::tooltip).orElse(box);
  }

  /**
   * How the kit's colours change on hover and state: quick and smooth, like Tailwind's {@code
   * transition-colors} (150 ms ease), as a spring so a change of mind mid-way stays smooth.
   */
  public static final Spring COLORS = new Spring(0.2, 0);

  /** A kit for message type {@code M} with {@code theme}. */
  public static <M> Kit<M> of(Theme theme) {
    return new Kit<>(Ui.of(), theme);
  }

  /** The geometry shared by every control of {@code size}; see {@link Metrics}. */
  public Metrics metrics(Size size) {
    return Metrics.of(theme, size);
  }

  // ---- text ------------------------------------------------------------------------------------

  /** Text in the text face at {@code type}, in the foreground colour. */
  public Node.Text<M> text(String content, Type type) {
    return ui.text(content).style(Looks.of(theme).text(type));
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
    return text(content, type)
        .fontFamily(theme.fonts().display())
        .fontWeight(FontWeight.SEMI_BOLD)
        .letterSpacing(-0.025f * theme.size(type))
        .style(Style.empty().role(Role.HEADING));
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

  /**
   * What a variant looks like: its fill, its ink, and the fills under the pointer and under a
   * press.
   */
  private record Look(Color fill, Color ink, Color hover, Color pressed) {}

  private Look look(Variant variant) {
    var fill =
        switch (variant) {
          case PRIMARY -> theme.primary();
          case SECONDARY -> tonal();
          case OUTLINE, GHOST -> Color.TRANSPARENT;
          case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.2 : 0.1);
        };
    var ink =
        switch (variant) {
          case PRIMARY -> theme.primaryForeground();
          case SECONDARY, OUTLINE, GHOST -> theme.foreground();
          case DESTRUCTIVE -> theme.destructive();
        };
    var hover =
        switch (variant) {
          case PRIMARY -> theme.primary().withAlpha(0.88);
          case SECONDARY -> tonalHover();
          case OUTLINE, GHOST -> hover();
          case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.3 : 0.18);
        };
    var pressed = switch (variant) { // a step past hover: the button answers the press
          case PRIMARY -> theme.primary().withAlpha(0.78);
          case SECONDARY -> tonalPressed();
          case OUTLINE, GHOST -> pressed();
          case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.4 : 0.26);
        };
    return new Look(fill, ink, hover, pressed);
  }

  /**
   * A button: label centred, {@code size}'s height, radius and padding (see {@link Metrics}),
   * medium weight.
   */
  public Node.Box<M> button(String label, M onPress, Variant variant, Size size) {
    Objects.requireNonNull(variant, "variant");
    Objects.requireNonNull(size, "size");
    var look = look(variant);
    var m = metrics(size);
    var box =
        ui.row(
                ui.spacer(),
                label(label, m).fontWeight(FontWeight.MEDIUM).color(look.ink).noWrap(),
                ui.spacer())
            .align(Align.CENTER)
            .height(m.height())
            .padding(Insets.symmetric(0, m.padding()))
            .radius(m.radius())
            .background(look.fill)
            .hover(Style.empty().background(look.hover))
            .active(Style.empty().background(look.pressed))
            .transition(COLORS)
            .onPress(onPress);
    return raised(box, variant);
  }

  /**
   * The edge of a variant: every button lies flat on the page, as in Claude's and macOS's settings,
   * told apart by its fill alone; only an outline one has an edge, a hairline in the border colour,
   * and no shadow.
   */
  private Node.Box<M> raised(Node.Box<M> box, Variant variant) {
    return variant == Variant.OUTLINE ? box.border(1, theme.border()) : box;
  }

  /**
   * The fill of a secondary (tonal) button: a veil of the text colour, a step deeper than a quiet
   * control's hover, so it reads as a button at rest on the page, on a card and on the window's
   * grey alike.
   */
  public Color tonal() {
    return theme.darkMode() ? Color.rgba(255, 255, 255, 26) : Color.rgba(0, 0, 0, 15);
  }

  /** A tonal button's fill under the pointer: a step past {@link #tonal}. */
  public Color tonalHover() {
    return theme.darkMode() ? Color.rgba(255, 255, 255, 38) : Color.rgba(0, 0, 0, 24);
  }

  /** A tonal button's fill while pressed: a step past {@link #tonalHover}. */
  public Color tonalPressed() {
    return theme.darkMode() ? Color.rgba(255, 255, 255, 50) : Color.rgba(0, 0, 0, 34);
  }

  /**
   * {@code icon} at {@code size} pixels in the muted text colour, as shadcn sets icons beside
   * labels.
   */
  public Node.Graphic<M> icon(Icon icon, float size) {
    return ui.icon(icon).size(size).color(theme.mutedForeground());
  }

  /**
   * A square ghost button holding {@code icon}: {@code size}'s height on each side, its icon size,
   * muted until hovered.
   */
  public Node.Box<M> iconButton(Icon icon, M onPress, Size size) {
    return tipped(iconBox(icon, size).onPress(onPress), onPress);
  }

  /** {@link #iconButton(lotus.api.Icon, Object, Size)} with {@code tooltip} saying what it does. */
  public Node.Box<M> iconButton(Icon icon, M onPress, Size size, String tooltip) {
    return iconBox(icon, size).onPress(onPress).tooltip(tooltip);
  }

  /**
   * A square icon button of {@code variant}: a {@link Variant#PRIMARY} one is filled with the
   * primary colour and its icon in the colour on it (send), the others as {@code iconButton(icon,
   * onPress, size)}.
   */
  public Node.Box<M> iconButton(Icon icon, M onPress, Size size, Variant variant) {
    Objects.requireNonNull(variant, "variant");
    if (variant == Variant.GHOST) {
      return iconButton(icon, onPress, size);
    }
    var look = look(variant);
    var m = metrics(size);
    return raised(
        ui.row(ui.spacer(), ui.icon(icon).size(m.icon()).color(look.ink), ui.spacer())
            .align(Align.CENTER)
            .width(m.height())
            .height(m.height())
            .radius(m.radius())
            .background(look.fill)
            .hover(Style.empty().background(look.hover))
            .active(Style.empty().background(look.pressed))
            .transition(COLORS)
            .onPress(onPress)
            .style(tips.apply(onPress).map(Style.empty()::tooltip).orElse(Style.empty())),
        variant);
  }

  /**
   * An icon button that opens a menu or popover beside itself: {@code open} gets the button's
   * place.
   */
  public Node.Box<M> iconMenuButton(Icon icon, Function<Anchor, ? extends M> open, Size size) {
    return iconBox(icon, size).onPressAt(open);
  }

  /**
   * {@link #iconMenuButton(lotus.api.Icon, java.util.function.Function, Size)} with {@code tooltip}
   * saying what it opens.
   */
  public Node.Box<M> iconMenuButton(
      Icon icon, Function<Anchor, ? extends M> open, Size size, String tooltip) {
    return iconBox(icon, size).onPressAt(open).tooltip(tooltip);
  }

  private Node.Box<M> iconBox(Icon icon, Size size) {
    Objects.requireNonNull(size, "size");
    var look = Looks.of(theme).icon(this, size);
    return ui.row(ui.spacer(), new Node.Graphic<>(icon, look.icon()), ui.spacer())
        .style(look.box());
  }

  /** An icon button's box and icon styles for one size. */
  private record IconLook(Style box, Style icon) {}

  /**
   * The styles the kit gives most often, worked out once per theme as they are asked for: a frame
   * draws dozens of icon buttons and hundreds of texts, and styling each from nothing made two
   * styles per property. Views see the same styles they would have built.
   */
  private record Looks(Theme theme, IconLook[] icons, Style[] texts) {

    /** The last theme's looks; a theme lasts many frames, so one is enough. */
    private static volatile Looks last = new Looks(null, new IconLook[0], new Style[0]);

    static Looks of(Theme theme) {
      var held = last;
      if (held.theme() != theme) {
        held =
            new Looks(theme, new IconLook[Size.values().length], new Style[Type.values().length]);
        last = held;
      }
      return held;
    }

    Style text(Type type) {
      var style = texts[type.ordinal()];
      if (style == null) {
        style =
            Style.empty()
                .fontFamily(theme.fonts().sans())
                .fontSize(theme.size(type))
                .lineHeight(type.leading())
                .color(theme.foreground());
        texts[type.ordinal()] = style;
      }
      return style;
    }

    IconLook icon(Kit<?> kit, Size size) {
      var look = icons[size.ordinal()];
      if (look == null) {
        var m = kit.metrics(size);
        look =
            new IconLook(
                Style.empty()
                    .align(Align.CENTER)
                    .width(m.height())
                    .height(m.height())
                    .radius(m.radius())
                    .hover(Style.empty().background(kit.hover()))
                    .active(Style.empty().background(kit.pressed()))
                    .transition(COLORS),
                Style.empty().width(m.icon()).height(m.icon()).color(theme.mutedForeground()));
        icons[size.ordinal()] = look;
      }
      return look;
    }
  }

  /**
   * A quiet pressable row of {@code size}: its height, radius, side padding and gap, nothing on it
   * until the pointer comes (the accent) and a step more when pressed. {@code shown} raises it on
   * the selected colour as a tab is. A list row, a panel's tab or a chip of a toolbar is this; add
   * {@code onPress} and the rest.
   */
  public Node.Box<M> item(Size size, boolean shown, List<Node<M>> content) {
    var m = metrics(size);
    var row =
        box(Axis.ROW, content)
            .gap(m.gap())
            .align(Align.CENTER)
            .height(m.height())
            .padding(Insets.symmetric(0, m.padding()))
            .radius(m.radius())
            .hover(Style.empty().background(shown ? hoverShown() : hover()))
            .active(Style.empty().background(shown ? pressedShown() : pressed()))
            .transition(COLORS);
    return shown ? row.background(theme.selected()) : row;
  }

  /**
   * The background of a quiet control (ghost button, icon button, list row, tab) under the pointer:
   * a veil of the text's colour, not a flat grey, so it shows on the page, on a card and on the
   * window's own grey alike (the theme's accent is the same grey as the window, which hid it
   * there).
   */
  public Color hover() {
    return theme.darkMode() ? Color.rgba(255, 255, 255, 18) : Color.rgba(0, 0, 0, 14);
  }

  /**
   * {@code box} made quiet to press: the veil of {@link #hover} under the pointer and a step more
   * when pressed, eased by {@link #COLORS}. For what is clickable but not a button (a fact in the
   * status bar, a link): give it a radius and a height first, so the veil has a shape.
   */
  public Node.Box<M> quiet(Node.Box<M> box) {
    return box.hover(Style.empty().background(hover()))
        .active(Style.empty().background(pressed()))
        .transition(COLORS);
  }

  /** The background of a quiet control while it is pressed: a step past {@link #hover}. */
  public Color pressed() {
    return theme.darkMode() ? Color.rgba(255, 255, 255, 36) : Color.rgba(0, 0, 0, 26);
  }

  /**
   * The background of a raised (shown, current) quiet control under the pointer: its
   * selected-colour rest with the {@link #hover} veil over it, so it is a step past its rest
   * whatever colour the theme's selected is.
   */
  public Color hoverShown() {
    return Colors.over(hover(), theme.selected());
  }

  /**
   * The background of a raised quiet control while it is pressed: its rest under the {@link
   * #pressed} veil.
   */
  public Color pressedShown() {
    return Colors.over(pressed(), theme.selected());
  }

  /**
   * One choice of a segmented control at {@link Size#SM}: the chosen one is raised on the
   * background, the others muted until hovered. Put them in {@link #segmented}.
   */
  public Node.Box<M> segment(String label, boolean chosen, M onPress) {
    return segment(label, chosen, onPress, Size.SM);
  }

  /**
   * One choice of a segmented control, as tall as a button of {@code size}: a press area that fills
   * the track's height around the raised or quiet pill, which is inset by {@link #segmentInset}.
   */
  public Node.Box<M> segment(String label, boolean chosen, M onPress, Size size) {
    return choice(label, chosen, onPress, size, false);
  }

  /**
   * One chip of a wrapping row of choices, looking as a {@link #segment} of {@code size} does:
   * while its label fits on a line it is exactly as tall as that segment, and when the row is
   * narrower than the label the chip is no wider than the row and the label wraps onto more lines
   * inside it, the chip growing in height.
   */
  public Node.Box<M> chip(String label, boolean chosen, M onPress, Size size) {
    return choice(label, chosen, onPress, size, true);
  }

  private Node.Box<M> choice(String label, boolean chosen, M onPress, Size size, boolean wraps) {
    var m = metrics(size);
    float inset = segmentInset(m);
    var text =
        label(label, m)
            .fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(chosen ? theme.foreground() : theme.mutedForeground());
    float across = wraps ? Math.max(0, (m.height() - m.text() * m.leading()) / 2 - inset) : 0;
    var pill =
        ui.row(wraps ? text : text.noWrap()) // a segment is one line, a chip's label may wrap
            .align(Align.CENTER)
            .padding(Insets.symmetric(across, m.padding() - inset))
            .radius(Math.max(0, m.radius() - inset));
    // the press area is the whole segment, so the hover is on it; the chosen one is the answer
    // already, and
    // keeps its raised look under the pointer
    var area =
        ui.row(chosen ? pill.background(theme.background()).shadow(shadowXs()) : pill)
            .padding(Insets.all(inset))
            .radius(m.radius())
            .onPress(onPress);
    area = wraps ? area : area.height(m.height());
    area = area.access(Access.of(Role.RADIO).checked(chosen));
    return chosen
        ? area.hover(Style.empty())
        : area.hover(Style.empty().background(hover()))
            .active(Style.empty().background(pressed()))
            .transition(COLORS);
  }

  /** The space between a segmented control's track and its raised pill. */
  private float segmentInset(Metrics m) {
    return m.height() / 14;
  }

  /** A segmented control: {@code segments} side by side in a muted track, as tall as they are. */
  @SafeVarargs
  public final Node.Box<M> segmented(Node<M>... segments) {
    var list = new ArrayList<Node<M>>(segments.length);
    for (var segment : segments) { // element by element: the varargs array never escapes (Item 32)
      list.add(segment);
    }
    return segmented(list);
  }

  /**
   * A segmented control of as many {@code segments} as there are, side by side in a muted track.
   */
  public final Node.Box<M> segmented(List<? extends Node<M>> segments) {
    var list = new ArrayList<Node<M>>(segments.size());
    for (var segment : segments) {
      list.add(Objects.requireNonNull(segment, "segment"));
    }
    return box(Axis.ROW, list)
        .radius(metrics(Size.DEFAULT).radius()) // every size has the one radius
        .background(theme.muted())
        .border(1, theme.border())
        .role(Role.RADIO_GROUP);
  }

  /**
   * A switch: on, a primary track with the knob right; off, the input colour with the knob left. A
   * reader hears it as a {@link Role#SWITCH}; name it with {@link #toggle(boolean, Object, String)}
   * unless a label beside it is its name.
   */
  public Node.Box<M> toggle(boolean on, M onPress) {
    float h = metrics(Size.XS).height();
    float inset = h / 9;
    float knob = h - 2 * inset;
    var dot =
        ui.row()
            .width(knob)
            .height(knob)
            .radius(knob)
            .background(theme.background())
            .shadow(shadowXs());
    var track = on ? ui.row(ui.spacer(), dot) : ui.row(dot, ui.spacer());
    var rest = on ? theme.primary() : theme.input();
    return track
        .align(Align.CENTER)
        .width(h * 9 / 5)
        .height(h)
        .padding(Insets.all(inset))
        .radius(h)
        .background(rest)
        .hover(Style.empty().background(Colors.over(pressed(), rest)))
        .transition(COLORS)
        .onPress(onPress)
        .access(Access.of(Role.SWITCH).checked(on));
  }

  /**
   * {@link #toggle(boolean, Object)} named {@code label} for screen readers: what it turns on and
   * off.
   */
  public Node.Box<M> toggle(boolean on, M onPress, String label) {
    return toggle(on, onPress).label(label);
  }

  /**
   * One choice among several, as a row: a circle, filled with the primary colour around a dot when
   * {@code chosen}, then {@code label} in body text, wrapping when long. The whole row is pressed,
   * with the quiet hover; a reader hears a {@link Role#RADIO} named {@code label}.
   */
  public Node.Box<M> radio(String label, boolean chosen, M onPress) {
    float d = markSide();
    var dot = ui.row().width(d * 3 / 8).height(d * 3 / 8).radius(d);
    var mark =
        chosen
            ? ui.row(ui.spacer(), dot.background(theme.primaryForeground()), ui.spacer())
                .background(theme.primary())
            : ui.row().background(theme.fieldBackground()).border(1, theme.mutedForeground());
    mark = mark.align(Align.CENTER).width(d).height(d).radius(d);
    return option(mark.transition(COLORS), label, onPress, Access.of(Role.RADIO).checked(chosen));
  }

  /**
   * An option that is on or off by itself, as a row: a rounded square, primary with a check when
   * {@code checked}, then {@code label} in body text, wrapping when long. The whole row is pressed,
   * with the quiet hover; a reader hears a {@link Role#CHECKBOX} named {@code label}.
   */
  public Node.Box<M> checkbox(String label, boolean checked, M onPress) {
    float d = markSide();
    var check = ui.icon(Icons.CHECK).size(d * 3 / 4).color(theme.primaryForeground());
    var mark =
        checked
            ? ui.row(ui.spacer(), check, ui.spacer()).background(theme.primary())
            : ui.row().background(theme.fieldBackground()).border(1, theme.mutedForeground());
    mark = mark.align(Align.CENTER).width(d).height(d).radius(theme.radiusSm());
    return option(
        mark.transition(COLORS), label, onPress, Access.of(Role.CHECKBOX).checked(checked));
  }

  private float markSide() {
    return Size.DEFAULT.icon * theme.textScale();
  }

  private Node.Box<M> option(Node.Box<M> mark, String label, M onPress, Access access) {
    var m = metrics(Size.DEFAULT);
    var line = theme.size(Type.SM) * Type.SM.leading();
    return quiet(
            ui.row(
                    ui.row(mark).height(line).align(Align.CENTER),
                    body(label).color(theme.foreground()).grow(1))
                .gap(m.gap())
                .align(Align.START)
                .padding(Insets.symmetric(theme.space(1.5), theme.space(2)))
                .radius(m.radius()))
        .onPress(onPress)
        .access(access)
        .label(label);
  }

  /** A control's label: the text of {@code m}, in the foreground colour. */
  private Node.Text<M> label(String content, Metrics m) {
    return ui.text(content)
        .fontFamily(theme.fonts().sans())
        .fontSize(m.text())
        .lineHeight(m.leading())
        .color(theme.foreground());
  }

  // ---- tabs ------------------------------------------------------------------------------------

  /**
   * The colour of a tab's text and icon: the foreground for the shown tab, muted for the others.
   */
  public Color tabInk(boolean shown) {
    return shown ? theme.selectedForeground() : theme.mutedForeground();
  }

  /** A tab's label: a control's text at {@link Size#SM} in the tab's ink, on one line. */
  public Node.Text<M> tabLabel(String text, boolean shown) {
    return label(text, metrics(Size.SM)).color(tabInk(shown)).maxLines(1);
  }

  /** {@code icon} at a tab's icon size in the tab's ink. */
  public Node.Graphic<M> tabIcon(Icon icon, boolean shown) {
    return ui.icon(icon).size(metrics(Size.SM).icon()).color(tabInk(shown));
  }

  /** A dot of {@code color}, half a tab icon wide: a tab's busy, asking or unsaved mark. */
  public Node.Box<M> tabDot(Color color) {
    return dot(metrics(Size.SM).icon() / 2, color);
  }

  /** A {@link #spinner} of a tab icon's size in the info colour: a tab whose work goes on. */
  public Node.Box<M> tabSpinner() {
    return spinner(metrics(Size.SM).icon(), theme.info());
  }

  /**
   * Six colours that tell categories apart, in this order: blue, magenta, cyan, green, yellow, red,
   * as the terminal's ANSI colours are for the theme's mode ({@link TermColors#defaultAnsi}). For
   * marks and tints, never for text.
   */
  public List<Color> hues() {
    var ansi = TermColors.defaultAnsi(theme.darkMode());
    return List.of(ansi.get(4), ansi.get(5), ansi.get(6), ansi.get(2), ansi.get(3), ansi.get(1));
  }

  /**
   * A colour the user may give a group of tabs, by name. Each has a shade for light looks and one
   * for dark looks ({@link #hue(Hue)}), so a chip filled with it keeps its ink ({@link #groupInk})
   * readable in either.
   */
  public enum Hue {
    GREY("Grey", 0x5F6368, 0xDADCE0),
    BLUE("Blue", 0x1A73E8, 0x8AB4F8),
    PURPLE("Purple", 0xA142F4, 0xD7AEFB),
    PINK("Pink", 0xD01884, 0xFF8BCB),
    RED("Red", 0xD93025, 0xF28B82),
    ORANGE("Orange", 0xFA903E, 0xFCAD70),
    YELLOW("Yellow", 0xF9AB00, 0xFDD663),
    GREEN("Green", 0x188038, 0x81C995),
    CYAN("Cyan", 0x007B83, 0x78D9EC);

    private final String label;
    private final int light;
    private final int dark;

    Hue(String label, int light, int dark) {
      this.label = label;
      this.light = light;
      this.dark = dark;
    }

    /** Its name as a reader says it: "Blue". */
    public String label() {
      return label;
    }
  }

  /** {@code hue} in the shade for this theme's mode. */
  public Color hue(Hue hue) {
    return Color.hex(theme.darkMode() ? hue.dark : hue.light);
  }

  /**
   * A round swatch of {@code color} to choose it by: ringed in it when {@code chosen}, the quiet
   * hover, a reader hears a {@link Role#RADIO} named {@code name}.
   */
  public Node.Box<M> swatch(Color color, String name, boolean chosen, M onPress) {
    float d = markSide() * 1.25f;
    float ring = GROUP_STROKE;
    var dot = ui.row().width(d).height(d).radius(d).background(color);
    return quiet(
            ui.row(dot)
                .padding(Insets.all(ring + 1))
                .radius(d + 2 * ring + 2)
                .border(ring, chosen ? color : Color.TRANSPARENT))
        .onPress(onPress)
        .access(Access.of(Role.RADIO).checked(chosen))
        .label(name);
  }

  /**
   * The chip that heads a group of tabs: a pill standing where a {@link #tab} stands, centred on it
   * and {@link #GROUP_CHIP_INSET} short of it above and below, since a filled pill reads larger
   * than an unfilled tab of its size; as round as a {@link #segmented} control, filled with {@code
   * hue}, holding {@code content} (a label, a count) drawn in {@link #groupInk}, a step darker or
   * lighter on hover and press. {@code name} is what a screen reader says.
   */
  public Node.Box<M> groupChip(Color hue, String name, List<Node<M>> content, M onPress) {
    var m = metrics(Size.SM);
    var ink = groupInk(hue);
    var pill =
        box(Axis.ROW, content)
            .gap(m.gap())
            .align(Align.CENTER)
            .height(m.height() - 2 * GROUP_CHIP_INSET)
            .padding(Insets.symmetric(0, m.padding() * 0.75f))
            .radius(metrics(Size.DEFAULT).radius())
            .background(hue)
            .hover(Style.empty().background(Colors.mix(hue, ink, 0.14)))
            .active(Style.empty().background(Colors.mix(hue, ink, 0.26)))
            .transition(COLORS)
            .onPress(onPress)
            .access(Access.of(Role.BUTTON).label(name));
    return ui.row(pill).align(Align.CENTER).height(m.height());
  }

  /** What reads on {@code hue}: the page colour or the text colour, whichever stands out more. */
  public Color groupInk(Color hue) {
    return Colors.contrast(theme.background(), hue) >= Colors.contrast(theme.foreground(), hue)
        ? theme.background()
        : theme.foreground();
  }

  /** How far a group's chip stays inside a tab's height, above and below. */
  public static final float GROUP_CHIP_INSET = 2;

  /**
   * How far a group's shown tab, outline and all, rises above its neighbours, so it reads as the
   * one in front.
   */
  public static final float GROUP_LIFT = 3;

  /** How wide the line of a tab group is, and the outline of its shown tab. */
  public static final float GROUP_STROKE = 2;

  /** The line {@code hue} coloured that runs under the tabs of one group and joins them. */
  public Node.Box<M> groupLine(Color hue) {
    return ui.row().height(GROUP_STROKE).background(hue);
  }

  /**
   * {@code members} side by side over one line {@code hue} coloured that joins them: a tab group.
   * Each member is a {@link #groupMember} or a {@link #groupCurrent}.
   */
  public Node.Box<M> group(Color hue, List<Node.Keyed<M>> members) {
    return ui.stack(
            ui.column(ui.spacer(), groupLine(hue)).align(Align.STRETCH),
            ui.row(members).align(Align.END))
        .align(Align.STRETCH)
        .padding(Insets.of(Math.max(0, GROUP_STROKE + groupGap() - GROUP_LIFT), 0, 0, 0));
  }

  /**
   * Which of its sides a group's member shares with the group's shown tab, whose side curves into
   * the line there.
   */
  public enum Beside {
    NONE,
    BEFORE,
    AFTER
  }

  /**
   * {@code item} (a group's chip or one of its tabs) over the group's line, a gap between, taking
   * the room the shown tab's outline takes ({@link #groupCurrent}), so showing another tab moves
   * none. Standing {@code beside} the shown tab, it carries that tab's curve at its corner: drawn
   * round the item's corner, so the gap from the item to the outline is the same below it, round
   * its corner and beside it.
   */
  public Node.Box<M> groupMember(Color hue, Node<M> item, Beside beside) {
    var body =
        ui.column(
            ui.row(item)
                .padding(
                    Insets.of(
                        GROUP_LIFT,
                        groupGap() / 2 + GROUP_STROKE,
                        0,
                        groupGap() / 2 + GROUP_STROKE)),
            ui.row().height(groupGap() + GROUP_STROKE));
    if (beside == Beside.NONE) {
      return body;
    }
    var curve = ui.drawing(groupCurve(hue, beside == Beside.BEFORE));
    var corner = beside == Beside.BEFORE ? ui.row(ui.spacer(), curve) : ui.row(curve, ui.spacer());
    return ui.stack(body, ui.column(ui.spacer(), corner).passThrough(true)).align(Align.STRETCH);
  }

  /**
   * The room after a group's last tab that the shown tab's right side curves into: the curve when
   * {@code curved} (the shown tab is the last), else the same room empty, so the tabs after the
   * group keep their place.
   */
  public Node.Box<M> groupEnd(Color hue, boolean curved) {
    var curve = groupCurve(hue, false);
    return curved
        ? ui.column(ui.spacer(), ui.drawing(curve)).width(curve.width())
        : ui.column().width(curve.width());
  }

  /**
   * The curve of a shown tab's side into the group's line, in the corner of the member {@code
   * before} it (else after it): the side runs straight down, then turns into the line through a
   * quarter circle as round as the outline's top corners, the room inside filled with the tab's
   * colour.
   */
  private Drawing groupCurve(Color hue, boolean before) {
    var m = metrics(Size.SM);
    float w = GROUP_STROKE;
    float g = groupGap();
    float rc = m.radius();
    float wide = g / 2 + rc;
    float high = rc + g + w;
    float line = high - w / 2;
    float turn = rc - w / 2;
    float reach = g / 2 + 1.5f * w;
    var under = theme.selected();
    if (before) {
      float side = wide + g / 2 + w / 2;
      String curve =
          "M 0 "
              + line
              + " L "
              + (side - turn)
              + " "
              + line
              + " A "
              + turn
              + " "
              + turn
              + " 0 0 0 "
              + side
              + " "
              + (line - turn)
              + " L "
              + side
              + " 0";
      return new Drawing(
          wide,
          high,
          List.of(
              Drawing.Path.filled(
                  curve
                      + " L "
                      + (wide + reach)
                      + " 0 L "
                      + (wide + reach)
                      + " "
                      + high
                      + " L 0 "
                      + high
                      + " Z",
                  under),
              Drawing.Path.line(curve, hue, w)));
    }
    float side = -(g / 2 + w / 2);
    String curve =
        "M "
            + side
            + " 0 L "
            + side
            + " "
            + (line - turn)
            + " A "
            + turn
            + " "
            + turn
            + " 0 0 0 "
            + (side + turn)
            + " "
            + line
            + " L "
            + wide
            + " "
            + line;
    return new Drawing(
        wide,
        high,
        List.of(
            Drawing.Path.filled(
                "M "
                    + (-reach)
                    + " 0 L"
                    + curve.substring(1)
                    + " L "
                    + wide
                    + " "
                    + high
                    + " L "
                    + (-reach)
                    + " "
                    + high
                    + " Z",
                under),
            Drawing.Path.line(curve, hue, w)));
  }

  /**
   * {@code tab}, a group's shown tab of {@link Size#SM}, framed as a browser draws it: outlined in
   * {@code hue} on its top and sides, open at the bottom over the group's line, rising {@link
   * #GROUP_LIFT} above its neighbours; its sides curve out into the line through the members beside
   * it ({@link #groupMember}, {@link #groupEnd}).
   */
  public Node.Box<M> groupCurrent(Color hue, Node<M> tab) {
    var m = metrics(Size.SM);
    float w = GROUP_STROKE;
    float g = groupGap();
    float r = m.radius();
    float lift = GROUP_LIFT;
    float tall = m.height() + g + w + lift;
    var under = theme.selected();
    float sides = tall - (g + w + r);
    var inner = ui.column().radius(Math.max(0, r - w)).background(under).height(sides + r - w);
    var outline =
        ui.column(
                ui.column(inner)
                    .padding(Insets.of(w, w, 0, w))
                    .radius(r)
                    .background(hue)
                    .height(sides + r)
                    .align(Align.STRETCH)
                    .clip())
            .height(sides)
            .align(Align.STRETCH)
            .clip();
    var shape =
        ui.column(
                outline,
                ui.row(ui.row().grow(1).background(under))
                    .height(tall - sides)
                    .padding(Insets.symmetric(0, w)))
            .align(Align.STRETCH);
    return ui.row(
            ui.stack(shape, ui.column(tab).padding(Insets.of(lift, w, 0, w)))
                .align(Align.STRETCH)
                .height(tall))
        .padding(Insets.symmetric(0, g / 2));
  }

  /**
   * The gap between a group's members, and between each and the line under them: the same on both
   * hands.
   */
  private float groupGap() {
    return theme.space(1);
  }

  // ---- signs of work ----------------------------------------------------------------------------

  /**
   * A spinner {@code size} pixels square: a three-quarter ring in {@code color} turning once per
   * {@link Motion#SPIN}, as shadcn's spinner. The runtime turns it while it is on screen; with
   * reduced motion it stands still.
   */
  public Node.Box<M> spinner(float size, Color color) {
    return ui.row(ui.icon(Icons.LOADER_CIRCLE).size(size).color(color))
        .align(Align.CENTER)
        .size(size, size)
        .cycle(new Cycle.Spin(Motion.SPIN))
        .access(Access.of(Role.PROGRESS).label("Loading"));
  }

  /**
   * A waiting icon {@code size} pixels square: {@code kind}'s flipbook in {@code color}, turned by
   * the runtime while it is on screen; with reduced motion it shows its first drawing.
   */
  public Node.Box<M> spinner(Spinners.Kind kind, float size, Color color) {
    return ui.row()
        .size(size, size)
        .cycle(Spinners.frames(kind, color))
        .access(Access.of(Role.PROGRESS).label("Loading"));
  }

  /**
   * {@code content} with a soft band of the foreground colour sweeping across what it draws, once
   * per {@link Motion#SHIMMER}: a muted label that says work goes on ("Working…"). Not drawn with
   * reduced motion.
   */
  public Node.Box<M> shimmer(Node<M> content) {
    return ui.row(content)
        .align(Align.CENTER)
        .cycle(new Cycle.Shimmer(theme.foreground(), Motion.SHIMMER_BAND, Motion.SHIMMER))
        .role(Role.PROGRESS);
  }

  /**
   * {@code content} breathing between {@link Motion#PULSE_LOW} and full strength once per {@link
   * Motion#PULSE}: a mark that waits for the user. It holds the middle with reduced motion.
   */
  public Node.Box<M> pulse(Node<M> content) {
    return ui.row(content)
        .align(Align.CENTER)
        .cycle(new Cycle.Pulse(Motion.PULSE_LOW, 1, Motion.PULSE));
  }

  /**
   * A square of an {@link Size#XS} control's side with {@code content} in the middle: a tab's pin
   * or edit mark.
   */
  public Node.Box<M> slot(Node<M> content) {
    float side = metrics(Size.XS).height();
    return ui.row(ui.spacer(), content, ui.spacer()).align(Align.CENTER).size(side, side);
  }

  /**
   * A tab, the shape every control follows: a quiet pill of {@link Size#SM} holding {@code lead}
   * (an icon, a dot), the label ({@code italic} for a preview) and {@code trail} (a close button, a
   * {@link #slot}). The shown tab is raised on the selected colour; the others show the accent on
   * hover and a step more when pressed.
   */
  public Node.Box<M> tab(
      Node<M> lead, String text, boolean shown, boolean italic, Node<M> trail, M onPress) {
    var title = tabLabel(text, shown);
    return tab(
        lead, italic ? title.style(Style.empty().italic(true)) : title, shown, trail, onPress);
  }

  /**
   * {@link #tab(Node, String, boolean, boolean, Node, Object)} with its label made by the caller
   * from {@link #tabLabel}: a tab in a row that scrolls sideways keeps its whole title with {@code
   * noWrap()}.
   */
  public Node.Box<M> tab(
      Node<M> lead, Node.Text<M> title, boolean shown, Node<M> trail, M onPress) {
    var m = metrics(Size.SM);
    var pill =
        ui.row(lead, title, trail)
            .gap(m.gap())
            .align(Align.CENTER)
            .height(m.height())
            .padding(Insets.of(0, (m.height() - metrics(Size.XS).height()) / 2, 0, m.padding()))
            .radius(m.radius())
            .hover(Style.empty().background(shown ? hoverShown() : hover()))
            .active(Style.empty().background(shown ? pressedShown() : pressed()))
            .transition(COLORS)
            .onPress(onPress)
            .access(Access.of(Role.TAB).selected(shown));
    return shown ? pill.background(theme.selected()) : pill;
  }

  /** A pill-shaped label of {@code variant}. */
  public Node.Box<M> badge(String label, Variant variant) {
    Objects.requireNonNull(variant, "variant");
    var fill =
        switch (variant) {
          case PRIMARY -> theme.primary();
          case SECONDARY -> theme.secondary();
          case OUTLINE, GHOST -> Color.TRANSPARENT;
          case DESTRUCTIVE -> theme.destructive().withAlpha(theme.darkMode() ? 0.2 : 0.1);
        };
    var ink =
        switch (variant) {
          case PRIMARY -> theme.primaryForeground();
          case SECONDARY -> theme.secondaryForeground();
          case OUTLINE, GHOST -> theme.foreground();
          case DESTRUCTIVE -> theme.destructive();
        };
    var box = pill(text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(ink)).background(fill);
    return variant == Variant.OUTLINE ? box.border(1, theme.border()) : box;
  }

  /**
   * A pill-shaped status: a dot and a label in {@code tone} (success, warning, info, destructive).
   */
  public Node.Box<M> status(String label, Color tone) {
    Objects.requireNonNull(tone, "tone");
    return ui.row(
            dot(theme.space(1.75), tone),
            text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(tone))
        .gap(theme.space(1.5))
        .align(Align.CENTER)
        .height(theme.space(6))
        .padding(Insets.symmetric(0, theme.space(2.5)))
        .radius(theme.radiusPill())
        .background(tone.withAlpha(theme.darkMode() ? 0.16 : 0.1));
  }

  /** A keyboard key. */
  public Node.Box<M> kbd(String key) {
    return ui.row(
            ui.spacer(),
            text(key, Type.XS).fontWeight(FontWeight.MEDIUM).color(theme.mutedForeground()),
            ui.spacer())
        .align(Align.CENTER)
        .height(theme.space(5))
        .padding(Insets.symmetric(0, theme.space(1)))
        .radius(theme.radiusSm())
        .background(theme.muted());
  }

  /**
   * The text of a field with no frame of its own, for composers and other custom frames: small text
   * in the foreground colour, the placeholder muted. The frame around it (the nearest bordered box)
   * gets the focus ring.
   */
  public Node.Input<M> field(
      String value, String placeholder, Function<? super String, ? extends M> onChange) {
    return field(value, placeholder, onChange, Size.DEFAULT);
  }

  /**
   * {@link #field} with the text of a control of {@code size}, so it sits on a button's baseline.
   */
  public Node.Input<M> field(
      String value, String placeholder, Function<? super String, ? extends M> onChange, Size size) {
    var m = metrics(size);
    return ui.input(value, placeholder, onChange)
        .style(
            Style.empty()
                .fontSize(m.text())
                .lineHeight(m.leading())
                .color(theme.foreground())
                .fontFamily(theme.fonts().sans()))
        .placeholderStyle(Style.empty().color(theme.mutedForeground()));
  }

  /**
   * An Auvyx text input at {@link Size#DEFAULT}: a framed field showing {@code value}, or {@code
   * placeholder} in the muted colour while it is empty; each edit sends {@code
   * onChange.apply(newValue)}.
   */
  public Node.Box<M> input(
      String value, String placeholder, Function<? super String, ? extends M> onChange) {
    return input(value, placeholder, onChange, false, Size.DEFAULT);
  }

  /**
   * An Auvyx text input as {@link #input(String, String, Function)}; with {@code autofocus} it
   * takes focus when it appears (a find bar opening).
   */
  public Node.Box<M> input(
      String value,
      String placeholder,
      Function<? super String, ? extends M> onChange,
      boolean autofocus) {
    return input(value, placeholder, onChange, autofocus, Size.DEFAULT);
  }

  /** An input of {@code size}. */
  public Node.Box<M> input(
      String value, String placeholder, Function<? super String, ? extends M> onChange, Size size) {
    return input(value, placeholder, onChange, false, size);
  }

  /**
   * An input of {@code size}: the height, corner radius and padding of a button of that size, and
   * its text on the same baseline as that button's label (law: see {@link Metrics}).
   */
  public Node.Box<M> input(
      String value,
      String placeholder,
      Function<? super String, ? extends M> onChange,
      boolean autofocus,
      Size size) {
    return frame(field(value, placeholder, onChange, size).autofocus(autofocus).grow(1), size);
  }

  /**
   * An input of {@code size} named {@code label} for screen readers: the setting or question it
   * answers.
   */
  public Node.Box<M> input(
      String value,
      String placeholder,
      Function<? super String, ? extends M> onChange,
      Size size,
      String label) {
    return frame(
        field(value, placeholder, onChange, size).style(Style.empty().label(label)).grow(1), size);
  }

  /**
   * {@code editor} set in the text of a control of {@code size}, one line tall and growing: what a
   * bar needs of an editor that takes a selection request and key captures, where an input cannot.
   * Put it in {@link #framed}.
   */
  public Node.Editor<M> lineEditor(Node.Editor<M> editor, Size size) {
    var m = metrics(size);
    return editor
        .style(
            Style.empty()
                .fontFamily(theme.fonts().sans())
                .fontSize(m.text())
                .lineHeight(m.leading())
                .color(theme.foreground())
                .background(Color.TRANSPARENT)
                .height(m.text() * m.leading()))
        .grow(1);
  }

  /**
   * A placeholder for a {@link #lineEditor}: {@code hint} in the muted colour at the text size of
   * {@code size}.
   */
  public Node.Text<M> fieldHint(String hint, Size size) {
    return label(hint, metrics(size)).color(theme.mutedForeground()).maxLines(1);
  }

  /**
   * {@code content} (a {@link #lineEditor}, or a stack of one over its {@link #fieldHint}) in the
   * frame of an {@link #input} of {@code size}: its height, corner radius and padding, so it lines
   * up with buttons.
   */
  public Node.Box<M> framed(Node<M> content, Size size) {
    return frame(content, size);
  }

  private Node.Box<M> frame(Node<M> content, Size size) {
    var m = metrics(size);
    return ui.row(content)
        .align(Align.CENTER)
        .height(m.height())
        .padding(Insets.symmetric(0, m.padding()))
        .radius(m.radius())
        .border(1, theme.fieldBorder())
        .background(theme.fieldBackground());
  }

  /** Initials in a circle. */
  public Node.Box<M> avatar(String initials, float size) {
    return ui.row(
            ui.spacer(),
            text(initials, size < 32 ? Type.XS : Type.SM)
                .fontWeight(FontWeight.MEDIUM)
                .color(theme.mutedForeground()),
            ui.spacer())
        .align(Align.CENTER)
        .size(size, size)
        .radius(size / 2)
        .background(theme.muted());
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

  /**
   * A navigation row: the label alone. The current page has the accent surface and a medium label.
   */
  public Node.Box<M> sidebarItem(String label, boolean current, M onPress) {
    return sidebarItem(List.of(), label, "", current, onPress);
  }

  /**
   * A navigation row: {@code lead} (a dot, an icon), the label, and {@code meta} on the right
   * ({@code ""} for none). The current page has the accent surface and a medium label.
   */
  public Node.Box<M> sidebarItem(
      Node<M> lead, String label, String meta, boolean current, M onPress) {
    return sidebarItem(
        List.of(Objects.requireNonNull(lead, "lead")), label, meta, current, onPress);
  }

  private Node.Box<M> sidebarItem(
      List<Node<M>> lead, String label, String meta, boolean current, M onPress) {
    Objects.requireNonNull(meta, "meta");
    var parts = new ArrayList<Node<M>>(lead);
    parts.add(
        label(label, metrics(Size.DEFAULT))
            .fontWeight(current ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(current ? theme.selectedForeground() : theme.foreground())
            .maxLines(1)
            .grow(1));
    if (!meta.isEmpty()) {
      parts.add(text(meta, Type.XS).color(theme.mutedForeground()));
    }
    var m = metrics(Size.DEFAULT);
    var row =
        box(Axis.ROW, parts)
            .gap(m.gap())
            .align(Align.CENTER)
            .height(m.height())
            .padding(Insets.symmetric(0, m.padding()))
            .radius(m.radius())
            .hover(Style.empty().background(current ? hoverShown() : hover()))
            .active(Style.empty().background(current ? pressedShown() : pressed()))
            .transition(COLORS)
            .onPress(onPress)
            .access(Access.empty().selected(current));
    return current ? row.background(theme.selected()) : row;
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
    return ui.column(rows)
        .width(width)
        .padding(Insets.all(MENU_PADDING))
        .radius(theme.radiusLg())
        .border(1, theme.border())
        .background(theme.card())
        .shadow(shadowLg())
        .clip()
        .role(Role.MENU);
  }

  /** How tall {@link #menu} of {@code entries} is. */
  public float menuHeight(List<MenuEntry<M>> entries) {
    float h = 2 * MENU_PADDING;
    for (var e : entries) {
      h +=
          switch (e) {
            case MenuEntry.Item<M> i -> itemHeight(!i.detail().isEmpty());
            case MenuEntry.Header<M> _ -> metrics(Size.SM).height();
            case MenuEntry.Separator<M> _ -> 1 + 2 * MENU_PADDING;
          };
    }
    return h;
  }

  /**
   * A menu opened at {@code at} (a right click, or a pressed button), as a layer for {@link
   * Ui#stack}: its top-left corner is at the pointer, or it flips to the left of it, or opens
   * upward from it, when there is no room (see {@link lotus.api.Anchor#placement}); one that fits
   * neither above nor below scrolls inside the larger room. A click anywhere outside it sends
   * {@code close}.
   */
  public Node.Box<M> contextMenu(Anchor at, M close, List<MenuEntry<M>> entries) {
    return contextMenu(at, close, entries, MENU_WIDTH);
  }

  /** {@link #contextMenu} {@code width} wide. */
  public Node.Box<M> contextMenu(Anchor at, M close, List<MenuEntry<M>> entries, float width) {
    float height = menuHeight(entries);
    var place = at.placement(width, height, theme.space(2));
    if (place.height() < height) {
      return popover(
          at,
          width,
          height,
          ui.column(menu(entries, width)).scrollY().height(place.height()),
          close);
    }
    return popover(at, width, height, menu(entries, width), close);
  }

  /**
   * {@code panel}, {@code width} by {@code height}, floating at {@code at} as a layer for {@link
   * Ui#stack}; a click or a right click outside it sends {@code close}. It comes in and goes out
   * growing from the anchor ({@link Motion#popFrom}); key the layer by what it is, so a popover
   * that takes another's place is not taken for it. Where the window has less room than {@code
   * height} the panel is as tall as the room: give it something that scrolls.
   */
  public Node.Box<M> popover(Anchor at, float width, float height, Node<M> panel, M close) {
    var place = at.placement(width, height, theme.space(2));
    var grow = Motion.popFrom(place.originX(), place.originY(), place.width(), place.height());
    var card = ui.row(panel).width(place.width());
    if (place.height() < height) {
      card = card.height(place.height()); // the panel scrolls inside the room there is
    }
    return ui.column(card.enter(grow).exit(Motion.leave(grow)))
        .padding(Insets.of(place.top(), 0, 0, place.left()))
        .onPress(close)
        .onContextMenu(a -> close)
        .role(Role.NONE);
  }

  /**
   * A dialog as a layer for {@link Ui#stack}: {@code scrim} (the dimmed page, which may close it)
   * fading in and out, and {@code panel} in the middle, coming in as {@link Motion#dialog} and
   * leaving the same way, quicker. A reader hears one {@link Role#DIALOG}, named by the panel's
   * label or else its first {@link #heading}; the scrim is no control of its own.
   */
  public Node.Box<M> modal(Node.Box<M> scrim, Node.Box<M> panel) {
    return modal(scrim, panel, Align.CENTER);
  }

  /**
   * A modal with a panel aligned inside the window margins. Use {@link Align#STRETCH} to fill the
   * available space.
   */
  public Node.Box<M> modal(Node.Box<M> scrim, Node.Box<M> panel, Align align) {
    return ui.stack(
            scrim.enter(Offstage.fade(Motion.ENTER)).exit(Motion.fadeOut()).role(Role.NONE),
            ui.stack(panel.enter(Motion.dialog()).exit(Motion.leave(Motion.dialog())))
                .align(align)
                .padding(Insets.all(theme.space(6)))
                .role(Role.NONE))
        .role(Role.DIALOG);
  }

  /**
   * An alert as a layer for {@link Ui#stack}: a {@link #modal} that asks before an action that
   * cannot easily be undone, with {@code title}, {@code message} (what goes and what stays) and two
   * buttons, Cancel and {@code confirm} in {@code variant}. Escape and a press on the scrim send
   * {@code cancel}; only the button sends {@code go}, so Enter never runs what the alert guards. A
   * reader hears one dialog named by its title.
   */
  public Node.Box<M> alert(
      String title, String message, String confirm, Variant variant, M go, M cancel) {
    var parts = new ArrayList<Node.Keyed<M>>();
    parts.add(
        ui.row(
                icon(variant == Variant.DESTRUCTIVE ? Icons.WARNING : Icons.INFO, 18)
                    .color(
                        variant == Variant.DESTRUCTIVE ? theme.destructive() : theme.foreground()),
                heading(title, Type.LG).grow(1).width(0))
            .gap(theme.space(2))
            .align(Align.CENTER)
            .key("title"));
    if (!message.isBlank()) {
      parts.add(text(message, Type.SM).color(theme.mutedForeground()).key("message"));
    }
    parts.add(
        ui.row(
                ui.spacer(),
                button("Cancel", cancel, Variant.GHOST, Size.SM),
                button(confirm, go, variant, Size.SM))
            .gap(theme.space(2))
            .align(Align.CENTER)
            .key("buttons"));
    var panel =
        ui.column(parts)
            .gap(theme.space(4))
            .padding(theme.space(6))
            .width(theme.space(110))
            .shrinkTo(0)
            .radius(theme.radiusLg())
            .border(1, theme.border())
            .background(theme.background())
            .shadow(shadowLg())
            .onKey("escape", cancel)
            .label(title);
    var scrim =
        ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(cancel);
    return modal(scrim, panel);
  }

  private static final float MENU_PADDING = 4;

  /**
   * The size of a menu's rows: the tab's ({@link Size#SM}), so a menu's text is as large as the tab
   * strip's and the folder tree's, as in a native menu, not a step larger.
   */
  public static final Size MENU_SIZE = Size.SM;

  /**
   * A menu item's height: a control of {@link #MENU_SIZE}, or a half as tall again with a second
   * line.
   */
  private float itemHeight(boolean detailed) {
    float h = metrics(MENU_SIZE).height();
    return detailed ? h * 13 / 8 : h;
  }

  private Node.Box<M> menuRow(MenuEntry<M> entry) {
    return switch (entry) {
      case MenuEntry.Separator<M> _ ->
          ui.column(separator()).padding(Insets.symmetric(MENU_PADDING, 0));
      case MenuEntry.Header<M>(var label) ->
          ui.row(text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(theme.mutedForeground()))
              .align(Align.CENTER)
              .height(metrics(Size.SM).height())
              .padding(Insets.symmetric(0, metrics(Size.SM).padding()))
              .role(Role.HEADING);
      case MenuEntry.Item<M> item -> {
        var m = metrics(MENU_SIZE);
        var tone =
            !item.enabled()
                ? theme.mutedForeground()
                : item.danger() ? theme.destructive() : theme.foreground();
        var parts = new ArrayList<Node<M>>();
        item.icon()
            .ifPresent(i ->
                parts.add(
                    icon(i, m.icon())
                        .color(item.danger() && item.enabled() ? tone : theme.mutedForeground())));
        var label = label(item.label(), m).color(tone).maxLines(1);
        parts.add(
            item.detail().isEmpty()
                ? label.grow(1)
                : ui.column(
                        label,
                        text(item.detail(), Type.XS).color(theme.mutedForeground()).maxLines(1))
                    .gap(theme.space(0.5f))
                    .grow(1));
        if (!item.shortcut().isEmpty()) {
          parts.add(text(item.shortcut(), Type.XS).color(theme.mutedForeground()));
        }
        if (item.checked()) {
          parts.add(icon(Icons.CHECK, m.icon()).color(theme.foreground()));
        }
        var said =
            Access.of(Role.MENU_ITEM)
                .label(item.label())
                .description(item.detail())
                .disabled(!item.enabled());
        var row =
            box(Axis.ROW, parts)
                .gap(m.gap())
                .align(Align.CENTER)
                .height(itemHeight(!item.detail().isEmpty()))
                .padding(Insets.symmetric(0, m.padding()))
                .radius(m.radius())
                .access(item.checked() ? said.checked(true) : said);
        if (!item.enabled()) {
          yield row;
        }
        row =
            row.hover(
                    Style.empty()
                        .background(item.danger() ? theme.destructive().withAlpha(0.1) : hover()))
                .active(
                    Style.empty()
                        .background(item.danger() ? theme.destructive().withAlpha(0.2) : pressed()))
                .onPress(item.message());
        yield item.keys().isPresent() ? row.pressKeys(item.keys().get()) : row;
      }
    };
  }

  // ---- notifications ----------------------------------------------------------------------------

  /** What a notification is about: its icon and accent. */
  public enum Tone {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
  }

  /** How wide notifications are. */
  public static final float TOAST_WIDTH = 360;

  /** The most lines a notification's message shows; the rest is behind an ellipsis. */
  public static final int TOAST_LINES = 4;

  /**
   * A notification card, as Sonner and shadcn/ui draw toasts: an icon in the tone's colour, a
   * title, a message, an optional action button, and a close button sending {@code close}. It
   * slides in from the right ({@link Motion#slide}) and goes out the same way, quicker; key each
   * card by its notification.
   *
   * @param action the action's label and message, if it has one
   */
  public Node.Box<M> toast(
      Tone tone, String title, String message, Optional<Map.Entry<String, M>> action, M close) {
    var color =
        switch (tone) {
          case INFO -> theme.info();
          case SUCCESS -> theme.success();
          case WARNING -> theme.warning();
          case ERROR -> theme.destructive();
        };
    var glyph =
        switch (tone) {
          case INFO -> Icons.INFO;
          case SUCCESS -> Icons.CHECK;
          case WARNING -> Icons.WARNING;
          case ERROR -> Icons.X;
        };
    var text = new ArrayList<Node<M>>();
    text.add(text(title, Type.SM).fontWeight(FontWeight.MEDIUM).color(theme.foreground()));
    if (!message
        .isEmpty()) { // a long path or error is cut after a few lines, never wider than the card
      text.add(text(message, Type.XS).color(theme.mutedForeground()).maxLines(TOAST_LINES));
    }
    action.ifPresent(a ->
        text.add(
            ui.row(button(a.getKey(), a.getValue(), Variant.OUTLINE, Size.SM))
                .padding(Insets.of(theme.space(1), 0, 0, 0))));
    return ui.row(
            ui.column(icon(glyph, 16).color(color)).padding(Insets.of(2, 0, 0, 0)),
            // from no width: a word longer than the card (a path) breaks inside it instead of
            // pushing the
            // close button out of the card
            box(Axis.COLUMN, text).gap(theme.space(1)).width(0).grow(1),
            iconButton(Icons.X, close, Size.XS).label("Dismiss"))
        .gap(theme.space(3))
        .width(TOAST_WIDTH)
        .padding(Insets.of(theme.space(3), theme.space(2), theme.space(3), theme.space(3.5f)))
        .radius(theme.radiusLg())
        .border(1, theme.border())
        .background(theme.card())
        .shadow(shadowLg())
        .passThrough(false) // the card itself takes the pointer
        .enter(Motion.slide())
        .exit(Motion.leave(Motion.slide()))
        .access(
            Access.of(tone == Tone.ERROR ? Role.ALERT : Role.STATUS)
                .label(title)
                .description(message));
  }

  /**
   * Notifications as a layer for {@link Ui#stack}: stacked in the bottom-right corner, newest at
   * the bottom. Only the cards take the pointer; the page under the layer gets it everywhere else.
   */
  public Node.Box<M> toasts(List<Node.Keyed<M>> cards) {
    return ui.column(ui.spacer(), ui.row(ui.spacer(), ui.column(cards).gap(theme.space(2))))
        .padding(Insets.of(0, theme.space(4), theme.space(4), 0))
        .passThrough(true);
  }

  // ---- surfaces --------------------------------------------------------------------------------

  /** A card: header, sections and footer stacked {@code 6} units apart, on the card surface. */
  @SafeVarargs
  public final Node.Box<M> card(Node<M>... parts) {
    var list = new ArrayList<Node<M>>(parts.length);
    for (var part : parts) { // element by element: the varargs array never escapes (Item 32)
      list.add(Objects.requireNonNull(part, "part"));
    }
    return box(Axis.COLUMN, list)
        .gap(theme.space(6))
        .padding(Insets.symmetric(theme.space(6), 0))
        .radius(theme.radiusXl())
        .background(theme.card())
        .border(1, theme.border())
        .shadow(shadowXs());
  }

  /** A card's title and description. */
  public Node.Box<M> cardHeader(String title, String description) {
    var parts = new ArrayList<Node<M>>();
    parts.add(
        text(title, Type.BASE)
            .fontWeight(FontWeight.MEDIUM)
            .lineHeight(1.5f)
            .color(theme.cardForeground()));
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
    return box(Axis.ROW, list)
        .gap(theme.space(2))
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, theme.space(6)));
  }

  /** Shadcn's {@code shadow-xs}: one pixel down, black at 5%. */
  public Shadow shadowXs() {
    return new Shadow(0, 1, 2, 0, Color.rgba(0, 0, 0, 13));
  }

  /**
   * The shadow under a raised control (an outline or primary button, an input): one pixel down, a
   * little wider.
   */
  public Shadow shadowSm() {
    return new Shadow(0, 1, 2.5f, 0, Color.rgba(0, 0, 0, theme.darkMode() ? 60 : 28));
  }

  /** Shadcn's {@code shadow-lg}, for floating surfaces. */
  public Shadow shadowLg() {
    return new Shadow(0, 10, 15, -3, Color.rgba(0, 0, 0, theme.darkMode() ? 90 : 26));
  }

  private Node.Box<M> pill(Node.Text<M> label) {
    return ui.row(label)
        .align(Align.CENTER)
        .height(theme.space(5))
        .padding(Insets.symmetric(theme.space(0.5), theme.space(2)))
        .radius(theme.radiusPill());
  }

  private Node.Box<M> box(Axis axis, List<Node<M>> children) {
    return new Node.Box<>(axis, children, Style.empty(), List.of());
  }
}
