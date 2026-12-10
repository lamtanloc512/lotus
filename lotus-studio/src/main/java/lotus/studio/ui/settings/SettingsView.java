package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.ui.common.Picking;

/**
 * The Settings page drawn over the window while it is open: the sections and a search on the left,
 * the section's settings (or what the search finds) by group on the right, each a row with its
 * name, a line on what it does and its control: a switch, or segments for a few choices. A setting
 * applies as it is set. General also shows the colour theme worn, with Select Color Theme. The
 * search takes focus when the page opens; Escape or a press beside it closes the page. Pure view.
 */
public final class SettingsView {

  private SettingsView() {}

  /** The page's largest size; a smaller window gives it all its room but the margins. */
  static final float WIDTH = 900, HEIGHT = 600;

  /** The layer over the window, while the page is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    if (s.settingsPage().isEmpty()) {
      return Optional.empty();
    }
    var page = s.settingsPage().get();
    var ui = k.ui();
    var t = k.theme();
    var nav = new ArrayList<Node.Keyed<Message>>();
    for (var section : Setting.Section.values()) {
      nav.add(
          k.sidebarItem(
                  k.icon(icon(section), 15),
                  section.title(),
                  "",
                  !page.searching() && section == page.section(),
                  (Message) new SettingsMessage.Pick(section))
              .key(section.name()));
    }
    var search =
        Picking.<Message>field(
            k,
            page.query(),
            "Search settings…",
            SettingsMessage.Search::new,
            Map.of("escape", new SettingsMessage.Close()),
            "settings-search");
    var side =
        ui.column(
                ui.row(
                        k.text("Settings", Type.SM)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground()))
                    .height(t.space(12))
                    .align(Align.CENTER)
                    .padding(Insets.symmetric(0, t.space(3))),
                ui.column(search).padding(Insets.of(0, t.space(2), t.space(2), t.space(2))),
                ui.column(nav).gap(t.space(0.5f)).padding(Insets.symmetric(0, t.space(2))).grow(1))
            .width(200)
            .background(t.muted().withAlpha(0.5));
    var content = page.searching() ? found(s, page, k) : section(s, page, k);
    var header =
        ui.row(
                k.text(page.searching() ? "Search" : page.section().title(), Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .grow(1),
                k.iconButton(Icons.X, (Message) new SettingsMessage.Close(), Kit.Size.SM)
                    .label("Close Settings"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.of(0, t.space(3), 0, t.space(6)));
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < content.size(); i++) {
      rows.add(content.get(i).key(i));
    }
    var body =
        ui.column(rows)
            .gap(t.space(1))
            .padding(Insets.of(0, t.space(6), t.space(6), t.space(6)))
            .grow(1)
            .scrollY()
            .key("settings-" + (page.searching() ? "search" : page.section().name()));
    var panel =
        ui.row(side, k.separatorVertical(), ui.column(header, body).grow(1))
            .height(HEIGHT)
            .shrinkTo(320)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .label("Settings")
            .onKey("escape", (Message) new SettingsMessage.Close());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress((Message) new SettingsMessage.Close());
    var middle =
        ui.column(ui.spacer().key("above"), panel.key("panel"), ui.spacer().key("below"))
            .maxWidth(WIDTH)
            .grow(1)
            .align(Align.STRETCH);
    return Optional.of(
        k.modal(
            scrim,
            ui.row(ui.spacer().key("left"), middle.key("middle"), ui.spacer().key("right")),
            Align.STRETCH));
  }

  private static List<Node<Message>> section(Studio s, SettingsPage page, Kit<Message> k) {
    var out = new ArrayList<Node<Message>>();
    if (page.section() == Setting.Section.GENERAL) {
      out.add(heading(k, "Appearance", true));
      out.add(
          row(
              k,
              "Color theme",
              "Wearing " + s.look().name() + ".",
              k.button(
                  "Select Color Theme…",
                  (Message) new ThemeMessage.Show(),
                  Kit.Variant.OUTLINE,
                  Kit.Size.SM)));
    }
    out.addAll(grouped(s, SettingsCatalog.on(page.section()), k, false, out.isEmpty()));
    return out;
  }

  private static List<Node<Message>> found(Studio s, SettingsPage page, Kit<Message> k) {
    var list = SettingsCatalog.search(page.query());
    if (list.isEmpty()) {
      return List.of(
          k.text("No setting matches “" + page.query().strip() + "”.", Type.SM)
              .color(k.theme().mutedForeground()));
    }
    return grouped(s, list, k, true, true);
  }

  /** {@code settings} under a heading for each group (with its section, when {@code sections}). */
  private static List<Node<Message>> grouped(
      Studio s, List<Setting> settings, Kit<Message> k, boolean sections, boolean first) {
    var out = new ArrayList<Node<Message>>();
    String last = null;
    for (var x : settings) {
      var heading = (sections ? x.section().title() + " › " : "") + x.group();
      if (!heading.equals(last)) {
        out.add(heading(k, heading, first && last == null));
        last = heading;
      }
      out.add(row(k, x.title(), x.about(), control(x, x.value(s.settings()), k)));
    }
    return out;
  }

  private static Node<Message> heading(Kit<Message> k, String text, boolean first) {
    var t = k.theme();
    return k.ui()
        .column(k.text(text, Type.XS).fontWeight(FontWeight.SEMI_BOLD).color(t.mutedForeground()))
        .padding(Insets.of(first ? t.space(1) : t.space(5), 0, t.space(1), 0));
  }

  /** The control for {@code x} showing {@code value}: a switch, or segments. */
  static Node<Message> control(Setting x, String value, Kit<Message> k) {
    return switch (x.control()) {
      case Setting.Toggle toggle ->
          k.toggle(
              Boolean.parseBoolean(value),
              (Message)
                  new SettingsMessage.Set(x.key(), String.valueOf(!Boolean.parseBoolean(value))),
              x.title());
      case Setting.Choice choice ->
          k.segmented(
                  choice.options().stream()
                      .map(o ->
                          k.segment(
                              o.label(),
                              o.value().equals(value),
                              (Message) new SettingsMessage.Set(x.key(), o.value()),
                              Kit.Size.SM))
                      .toList())
              .label(x.title());
    };
  }

  private static Node<Message> row(
      Kit<Message> k, String name, String about, Node<Message> control) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        ui.column(
                k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                k.text(about, Type.XS).color(t.mutedForeground()))
            .gap(t.space(0.5f))
            .grow(1)
            .shrinkTo(120);
    return ui.row(label, control)
        .gap(t.space(6))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(3), 0));
  }

  private static Icon icon(Setting.Section s) {
    return switch (s) {
      case GENERAL -> Icons.SETTINGS;
      case EDITOR -> Icons.PENCIL;
      case PANELS -> Icons.PANEL_LEFT;
    };
  }
}
