package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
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

/**
 * The Settings dialog drawn over the window while it is open, as macOS lays settings out: the
 * sections and a search on the left, the section's settings (or what the search finds) by group on
 * the right, each a row with its name, a line on what it does and its control: a switch, or
 * segments for a few choices. A setting applies as it is set. General opens the settings files and
 * resets every setting (asking first); Appearance shows the colour theme worn, with Select Color
 * Theme; a section with nothing Lotus Studio can set yet says so. Escape or a press beside it
 * closes it. Pure view.
 */
public final class SettingsView {

  private SettingsView() {}

  /** The dialog's largest size; a smaller window gives it all its room but the margins. */
  static final float WIDTH = 1240, HEIGHT = 880;

  /** The layer over the window, while the dialog is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.settingsPage().map(page -> page.resetting() ? asking(s, page, k) : dialog(s, page, k));
  }

  /**
   * What Escape does anywhere in the window while the dialog is open: answers "Reset all settings?"
   * with no, else closes the dialog.
   */
  public static Optional<Message> escape(Studio s) {
    return s.settingsPage()
        .map(page ->
            page.resetting() ? new SettingsMessage.Reset(false) : new SettingsMessage.Close());
  }

  private static Node<Message> asking(Studio s, SettingsPage page, Kit<Message> k) {
    var alert =
        k.alert(
            "Reset all settings?",
            RESET_ABOUT,
            "Reset",
            Kit.Variant.DESTRUCTIVE,
            (Message) new SettingsMessage.Reset(true),
            new SettingsMessage.Reset(false));
    return new Node.Box<>(
        Axis.STACK,
        List.of(dialog(s, page, k).key("dialog"), alert.key("alert")),
        Style.empty(),
        List.of());
  }

  private static Node<Message> dialog(Studio s, SettingsPage page, Kit<Message> k) {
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
        k.input(page.query(), "Search settings…", SettingsMessage.Search::new, Kit.Size.SM)
            .onKey("escape", (Message) new SettingsMessage.Close());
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
                ui.column(nav)
                    .gap(t.space(0.5f))
                    .padding(Insets.symmetric(0, t.space(2)))
                    .grow(1)
                    .height(0)
                    .scrollY())
            .width(210)
            .background(t.muted().withAlpha(0.5));
    var content = page.searching() ? found(s, page, k) : section(s, page, k);
    var header =
        ui.row(
                k.text(page.searching() ? "Search" : page.section().title(), Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .grow(1),
                k.button(
                    "Edit in settings.json",
                    (Message) new SettingsMessage.EditUser(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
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
            .shrinkTo(360)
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
    return k.modal(
        scrim,
        ui.row(ui.spacer().key("left"), middle.key("middle"), ui.spacer().key("right")),
        Align.STRETCH);
  }

  /** What resetting does, as the row and the question say it. */
  private static final String RESET_ABOUT =
      "Every setting here goes back to its default. Your models, keys and project list stay.";

  /**
   * A section: what is set some other way (the settings files, the theme) first, then its settings
   * by group, or a line saying there is nothing to set.
   */
  private static List<Node<Message>> section(Studio s, SettingsPage page, Kit<Message> k) {
    var out =
        new ArrayList<Node<Message>>(
            switch (page.section()) {
              case GENERAL -> general(k);
              case APPEARANCE -> appearance(s, k);
              case SERVERS -> ServersPage.section(s, k);
              default -> List.<Node<Message>>of();
            });
    out.addAll(grouped(s, SettingsCatalog.on(page.section()), k, false));
    if (out.isEmpty()) {
      out.add(k.text("Nothing to set here yet.", Type.SM).color(k.theme().mutedForeground()));
    }
    return out;
  }

  /** The General section's own rows: the settings files and resetting everything. */
  private static List<Node<Message>> general(Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return List.of(
        row(
            k,
            "Settings files",
            "Your settings.json holds what differs from the defaults; a project's"
                + " .lotuspad/settings.json sets its own over yours. Saving either in an editor"
                + " applies it.",
            ui.row(
                    k.button(
                        "Open",
                        (Message) new SettingsMessage.EditUser(),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM),
                    k.button(
                        "Project",
                        (Message) new SettingsMessage.EditProject(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM),
                    k.button(
                        "Defaults",
                        (Message) new SettingsMessage.ShowDefaults(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM))
                .gap(t.space(1))),
        row(
            k,
            "Reset all settings",
            RESET_ABOUT,
            k.button(
                "Reset",
                (Message) new SettingsMessage.AskReset(),
                Kit.Variant.OUTLINE,
                Kit.Size.SM)));
  }

  /** The Appearance section's own row: the colour theme worn, and Select Color Theme. */
  private static List<Node<Message>> appearance(Studio s, Kit<Message> k) {
    return List.of(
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

  private static List<Node<Message>> found(Studio s, SettingsPage page, Kit<Message> k) {
    var list = SettingsCatalog.search(page.query());
    if (list.isEmpty()) {
      return List.of(
          k.text("No setting matches “" + page.query().strip() + "”.", Type.SM)
              .color(k.theme().mutedForeground()));
    }
    return grouped(s, list, k, true);
  }

  /**
   * {@code settings} under a heading for each group (with its section, when {@code sections}), in
   * their order.
   */
  private static List<Node<Message>> grouped(
      Studio s, List<Setting> settings, Kit<Message> k, boolean sections) {
    var t = k.theme();
    var out = new ArrayList<Node<Message>>();
    String last = null;
    for (var x : settings) {
      var heading = (sections ? x.section().title() + " › " : "") + x.group();
      if (!heading.equals(last)) {
        out.add(
            k.ui()
                .column(
                    k.text(heading, Type.XS)
                        .fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground()))
                .padding(Insets.of(last == null ? t.space(1) : t.space(5), 0, t.space(1), 0)));
        last = heading;
      }
      var about =
          s.project().sets(x.key()) ? x.about() + " This project's settings set it." : x.about();
      out.add(row(k, x.title(), about, control(x, x.value(s.inUse()), k)));
    }
    return out;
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
      case Setting.Number n ->
          k.ui()
              .row(
                  k.iconButton(
                          Icons.MINUS,
                          (Message)
                              new SettingsMessage.Set(
                                  x.key(), String.valueOf(Integer.parseInt(value) - n.step())),
                          Kit.Size.SM)
                      .label("Decrease " + x.title()),
                  k.ui()
                      .row(k.text(value, Type.SM).color(k.theme().foreground()))
                      .width(76)
                      .align(Align.CENTER),
                  k.iconButton(
                          Icons.PLUS,
                          (Message)
                              new SettingsMessage.Set(
                                  x.key(), String.valueOf(Integer.parseInt(value) + n.step())),
                          Kit.Size.SM)
                      .label("Increase " + x.title()))
              .gap(k.theme().space(1))
              .align(Align.CENTER);
    };
  }

  /**
   * A labelled setting: the name and a line of explanation on the left, its control on the right;
   * the words give way when the row is short, the control keeping its width.
   */
  static Node<Message> row(Kit<Message> k, String name, String about, Node<Message> control) {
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
      case APPEARANCE -> Icons.SUN;
      case KEYMAP -> Icons.TYPE;
      case EDITOR -> Icons.FILE_CODE;
      case SERVERS -> Icons.SERVER;
      case SEARCH -> Icons.SEARCH;
      case WINDOW -> Icons.COLUMNS_2;
      case PANELS -> Icons.PANEL_LEFT;
      case TERMINAL -> Icons.TERMINAL;
      case GIT -> Icons.GIT_BRANCH;
      case MODEL -> Icons.SPARKLES;
      case AGENT -> Icons.BOT;
      case SETUP -> Icons.PACKAGE;
    };
  }
}
