package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import net.jqwik.api.Example;

class KitTest {

  private final Kit<String> light = Kit.of(Theme.light());
  private final Kit<String> dark = Kit.of(Theme.dark());

  private List<Node<String>> samples(Kit<String> k) {
    return List.of(
        k.button("Save", "save"),
        k.button("Cancel", "cancel", Kit.Variant.OUTLINE),
        k.button("More", "more", Kit.Variant.SECONDARY, Kit.Size.SM),
        k.button("Skip", "skip", Kit.Variant.GHOST, Kit.Size.XS),
        k.button("Delete", "delete", Kit.Variant.DESTRUCTIVE, Kit.Size.LG),
        k.badge("New", Kit.Variant.PRIMARY),
        k.badge("Beta", Kit.Variant.OUTLINE),
        k.badge("2", Kit.Variant.SECONDARY),
        k.badge("Failed", Kit.Variant.DESTRUCTIVE),
        k.status("Running", k.theme().success()),
        k.kbd("K"),
        k.input("", "Search", v -> "search:" + v),
        k.input("hello", "Search", v -> "search:" + v),
        k.avatar("LT", 32),
        k.separator(),
        k.separatorVertical(),
        k.sidebarItem("Inbox", true, "inbox"),
        k.sidebarItem(k.dot(8, k.theme().warning()), "Drafts", "3", false, "d"),
        k.card(
            k.cardHeader("Team", "Invite people."),
            k.cardSection(k.body("Body")),
            k.cardFooter(k.button("Invite", "invite"))),
        k.heading("Hello", Type.XXL),
        k.code("var x = 1;"),
        k.muted("quiet"),
        k.radio("Small", true, "s"),
        k.radio("Large", false, "l"),
        k.checkbox("Terrace", true, "t"),
        k.checkbox("Quiet corner", false, "q"));
  }

  /**
   * A radio and a check box are one pressed row each, with the quiet hover, heard as their role,
   * named by their label and checked as they are drawn.
   */
  @Example
  void radiosAndCheckBoxesAreWholeRowsHeardAsTheirRole() {
    for (var k : List.of(light, dark)) {
      for (var on : new boolean[] {true, false}) {
        for (var row : List.of(k.radio("Pick", on, "p"), k.checkbox("Pick", on, "p"))) {
          var access = row.style().access().orElseThrow();
          assertThat(access.label()).contains("Pick");
          assertThat(access.checked()).contains(on ? Access.Checked.ON : Access.Checked.OFF);
          assertThat(row.handlers()).contains(new Handler.OnPress<>("p"));
          assertThat(row.style().hover()).isPresent();
        }
      }
      assertThat(k.radio("a", true, "p").style().access().flatMap(Access::role))
          .contains(Role.RADIO);
      assertThat(k.checkbox("a", true, "p").style().access().flatMap(Access::role))
          .contains(Role.CHECKBOX);
    }
  }

  /**
   * An icon button whose styles are worked out once per theme is the one styled from nothing, in
   * every theme and size.
   */
  @Example
  void iconButtonsStyledOnceAreStyledAsFromNothing() {
    for (var theme : List.of(Theme.light(), Theme.dark(), Theme.light())) {
      var k = Kit.<String>of(theme);
      for (var size : Kit.Size.values()) {
        var m = k.metrics(size);
        var fresh =
            k.ui()
                .row(k.ui().spacer(), k.icon(Icons.X, m.icon()), k.ui().spacer())
                .align(Align.CENTER)
                .width(m.height())
                .height(m.height())
                .radius(m.radius())
                .hover(Style.empty().background(k.hover()))
                .active(Style.empty().background(k.pressed()))
                .transition(Kit.COLORS)
                .onPress("x")
                .tooltip("Close");
        assertThat(k.iconButton(Icons.X, "x", size, "Close")).isEqualTo(fresh);
      }
    }
  }

  /**
   * Text whose style is worked out once per theme is the text styled from nothing, in every theme
   * and type.
   */
  @Example
  void textStyledOnceIsStyledAsFromNothing() {
    for (var theme : List.of(Theme.light(), Theme.dark(), Theme.light())) {
      var k = Kit.<String>of(theme);
      for (var type : Type.values()) {
        var fresh =
            k.ui()
                .text("word")
                .fontFamily(theme.fonts().sans())
                .fontSize(theme.size(type))
                .lineHeight(type.leading())
                .color(theme.foreground());
        assertThat(k.text("word", type)).isEqualTo(fresh);
      }
    }
  }

  /** A design system holds if components paint with the theme and nothing else. */
  @Example
  void componentsUseOnlyThemeColours() {
    for (var k : List.of(light, dark)) {
      var t = k.theme();
      var allowed = new HashSet<Integer>(List.of(Color.TRANSPARENT.argb()));
      for (var c :
          List.of(
              t.background(),
              t.foreground(),
              t.card(),
              t.cardForeground(),
              t.muted(),
              t.mutedForeground(),
              t.accent(),
              t.accentForeground(),
              t.primary(),
              t.primaryForeground(),
              t.secondary(),
              t.secondaryForeground(),
              t.border(),
              t.input(),
              t.ring(),
              t.success(),
              t.warning(),
              t.destructive(),
              t.info())) {
        allowed.add(c.argb());
        for (int a = 0; a <= 255; a++) {
          allowed.add((a << 24) | (c.argb() & 0xFFFFFF)); // tints of a token
        }
      }
      for (var node : samples(k)) {
        for (var colour : colours(node)) {
          assertThat(allowed).as("%s in %s", colour, node).contains(colour.argb());
        }
      }
    }
  }

  @Example
  void buttonsTakeTheirGeometryFromTheirSizesMetrics() {
    var b = light.button("Save", "save");
    assertThat((float) b.style().height().orElseThrow())
        .isCloseTo(28.44f, within(0.01f)); // 8 units
    assertThat(b.style().radius().orElseThrow()).isEqualTo(6.0);
    assertThat(b.handlers()).containsExactly(new Handler.OnPress<>("save"));
    var heights = new float[] {17.78f, 24.89f, 28.44f, 32f}; // 5, 7, 8 and 9 units
    for (var size : Kit.Size.values()) {
      assertThat(
              (float)
                  light.button("x", "x", Kit.Variant.PRIMARY, size).style().height().orElseThrow())
          .isCloseTo(heights[size.ordinal()], within(0.01f));
    }
  }

  @Example
  void badgesArePillsFiveUnitsTall() {
    var b = light.badge("New", Kit.Variant.PRIMARY);
    assertThat((float) b.style().height().orElseThrow()).isCloseTo(17.78f, within(0.01f));
    assertThat(b.style().radius().orElseThrow()).isGreaterThan(1000);
  }

  @Example
  void cardsSitOnTheCardSurfaceWithABorderAndSixUnitsOfPadding() {
    var card = light.card(light.cardHeader("Title", "Description"));
    assertThat(card.style().background()).contains(Theme.light().card());
    assertThat(card.style().border().orElseThrow().color()).isEqualTo(Theme.light().border());
    assertThat(card.style().padding().orElseThrow().top()).isCloseTo(21.33f, within(0.02f));
  }

  @Example
  void theCurrentSidebarItemIsOnTheSelectedSurface() {
    assertThat(light.sidebarItem("Inbox", true, "inbox").style().background())
        .contains(Theme.light().selected());
    assertThat(light.sidebarItem("Inbox", false, "inbox").style().background()).isEmpty();
  }

  @Example
  void everyLookDrawsItsRaisedControlsAndFieldsFromItsOwnTokens() {
    for (var look : Look.bundled()) {
      var t = look.theme();
      var k = Kit.<String>of(t);
      assertThat(k.sidebarItem("Inbox", true, "inbox").style().background()).contains(t.selected());
      var field = k.input("", "name", s -> s, Kit.Size.DEFAULT);
      assertThat(field.style().background()).contains(t.fieldBackground());
      assertThat(field.style().border().orElseThrow().color()).isEqualTo(t.fieldBorder());
    }
  }

  @Example
  void textUsesTheBundledFacesAndTheTypeScale() {
    var fonts = Theme.light().fonts();
    assertThat(light.body("x").style().fontFamily()).contains(fonts.sans());
    assertThat(light.heading("x", Type.XXL).style().fontFamily()).contains(fonts.display());
    assertThat(light.code("x").style().fontFamily()).contains(fonts.mono());
    var windows = Kit.<String>of(Theme.light().withFonts(Fonts.platform("Windows 11")));
    assertThat(windows.body("x").style().fontFamily().orElseThrow()).contains("Segoe UI");
    assertThat(light.text("x", Type.BASE).style().lineHeight().orElseThrow()).isEqualTo(1.5);
  }

  private static Set<Color> colours(Node<String> node) {
    var out = new HashSet<Color>();
    collect(node, out);
    return out;
  }

  private static void collect(Node<String> node, Set<Color> out) {
    switch (node) {
      case Node.Box<String> b -> {
        add(b.style(), out);
        b.children().forEach(c -> collect(c, out));
      }
      case Node.Text<String> t -> add(t.style(), out);
      case Node.Input<String> in -> {
        add(in.style(), out);
        add(in.placeholderStyle(), out);
      }
      case Node.Editor<String> ed -> {
        add(ed.style(), out);
        add(ed.gutter(), out);
        add(ed.markStyle(), out);
        add(ed.matchStyle(), out);
      }
      case Node.Graphic<String> g -> add(g.style(), out);
      case Node.Picture<String> p -> add(p.style(), out);
      case Node.Drawing<String> d -> add(d.style(), out);
      case Node.Grid<String> g -> add(g.style(), out);
      case Node.Spacer<String> _ -> {}
      case Node.Keyed<String>(var _, var inner) -> collect(inner, out);
      case Node.Bind<String> b -> collect(b.render().apply(b.value()), out);
      case Node.Split<String> sp ->
          sp.items().forEach(i -> collect(sp.render().apply(i, sp.context()), out));
    }
  }

  private static void add(Style s, Set<Color> out) {
    s.background().ifPresent(out::add);
    s.color().ifPresent(out::add);
    s.border().ifPresent(b -> out.add(b.color()));
    // shadows are a fixed black at low alpha in shadcn: not theme colours, so not checked
  }
}
