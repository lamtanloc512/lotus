package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.KeySearch;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.ui.setup.SetupPage;

/**
 * The Settings dialog drawn over the window while it is open, as macOS lays settings out: the
 * sections and a search on the left, the section's settings (or what the search finds) by group on
 * the right, each a row with its name, a line on what it does and its control: a switch, segments
 * for a few choices, arrows through many, a number with steppers, a field (a font field offering
 * the families installed). A setting applies as it is set. General opens the settings files and
 * resets every setting (asking first); Appearance lists the colour themes and the extensions, with
 * their installs and the registry's search; Keymap lists every command and its keys. Escape or a
 * press beside it closes it. Pure view.
 */
public final class SettingsView {

  private SettingsView() {}

  /** The dialog's largest size; a smaller window gives it all its room but the margins. */
  static final float WIDTH = 1240, HEIGHT = 880;

  /** The most installed fonts a font field lists under it while it is being typed in. */
  static final int FONTS_SHOWN = 8;

  /** The layer over the window, while the dialog is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.settingsPage()
        .map(page ->
            page.resetting()
                ? asking(s, page, k, resetAlert(k))
                : page.removing().isPresent()
                    ? asking(s, page, k, removeAlert(k))
                    : dialog(s, page, k));
  }

  /**
   * What Escape does anywhere in the window while the dialog is open: answers the question it asks
   * with no, else closes the dialog.
   */
  public static Optional<Message> escape(Studio s) {
    var dialog = KeyDialog.escape(s);
    if (dialog.isPresent()) {
      return dialog;
    }
    return s.settingsPage()
        .map(page ->
            page.resetting()
                ? new SettingsMessage.Reset(false)
                : page.removing().isPresent()
                    ? new SettingsMessage.Remove(false)
                    : new SettingsMessage.Close());
  }

  private static Node<Message> resetAlert(Kit<Message> k) {
    return k.alert(
        "Reset all settings?",
        RESET_ABOUT,
        "Reset",
        Kit.Variant.DESTRUCTIVE,
        (Message) new SettingsMessage.Reset(true),
        new SettingsMessage.Reset(false));
  }

  private static Node<Message> removeAlert(Kit<Message> k) {
    return k.alert(
        "Remove this extension?",
        "Its files are deleted; you can install it again.",
        "Remove",
        Kit.Variant.DESTRUCTIVE,
        (Message) new SettingsMessage.Remove(true),
        new SettingsMessage.Remove(false));
  }

  private static Node<Message> asking(
      Studio s, SettingsPage page, Kit<Message> k, Node<Message> alert) {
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
      if (opensGroup(section)) {
        nav.add(ui.row().height(t.space(3)).key("gap-" + section.name()));
      }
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
            .width(210);
    var content = page.searching() ? found(s, page, k) : section(s, page, k);
    var header =
        ui.row(
                ui.column(
                        k.text(page.searching() ? "Search" : page.section().title(), Type.BASE)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground()),
                        k.text(
                                page.searching()
                                    ? "Every setting whose name or words hold what you typed"
                                    : about(page.section()),
                                Type.XS)
                            .color(t.mutedForeground()))
                    .gap(t.space(0.5f))
                    .grow(1),
                Actions.button(
                    k,
                    Icons.FILE_BRACES,
                    "Edit in settings.json",
                    (Message) new SettingsMessage.EditUser()),
                k.iconButton(Icons.X, (Message) new SettingsMessage.Close(), Kit.Size.SM)
                    .label("Close Settings"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(16))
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
        ui.row(side, ui.column(header, body).grow(1))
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
   * A section: what is set some other way (the settings files, the themes, the key map, the
   * servers) first, then its settings by group, or a line saying there is nothing to set.
   */
  private static List<Node<Message>> section(Studio s, SettingsPage page, Kit<Message> k) {
    var out =
        new ArrayList<Node<Message>>(
            switch (page.section()) {
              case GENERAL -> general(k);
              case APPEARANCE -> appearance(s, page, k);
              case KEYMAP -> keymap(s, k);
              case SERVERS -> ServersPage.section(s, k);
              case SETUP -> SetupPage.section(s, k);
              default -> List.<Node<Message>>of();
            });
    out.addAll(grouped(s, page, SettingsCatalog.on(page.section()), k, false, out.isEmpty()));
    if (page.section() == Setting.Section.MODEL) {
      out.addAll(AiSection.section(s, page, k));
    }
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
        Actions.card(
            k,
            List.of(
                row(
                    k,
                    "Settings files",
                    "Your settings.json holds what differs from the defaults; a project's"
                        + " .lotuspad/settings.json sets its own over yours. Saving either in an editor"
                        + " applies it.",
                    ui.row(
                            Actions.button(
                                k,
                                Icons.FILE_BRACES,
                                "Open",
                                (Message) new SettingsMessage.EditUser()),
                            Actions.button(
                                k,
                                Icons.FOLDER,
                                "Project",
                                (Message) new SettingsMessage.EditProject()),
                            Actions.button(
                                k,
                                Icons.FILE_TEXT,
                                "Defaults",
                                (Message) new SettingsMessage.ShowDefaults()))
                        .gap(t.space(1))),
                row(
                    k,
                    "Reset all settings",
                    RESET_ABOUT,
                    Actions.button(
                        k, Icons.UNDO, "Reset", (Message) new SettingsMessage.AskReset())))));
  }

  /**
   * The Keymap section: the key map file, its problems, and every command with the keys that run
   * it.
   */
  private static List<Node<Message>> keymap(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var c = s.commands();
    var user = c.user();
    int rules = user.keys().rules().size();
    var about =
        user.file().isEmpty()
            ? "This Lotus Studio was started without a key map file."
            : (rules == 0
                    ? "Your keys over the defaults"
                    : rules == 1 ? "1 rule over the defaults" : rules + " rules over the defaults")
                + ", in "
                + shown(user.file().get().toString())
                + (c.platform() == Platform.MAC
                    ? ". Saving it applies them; the menu bar shows them after a restart."
                    : ". Saving it applies them.");
    var out = new ArrayList<Node<Message>>();
    var file =
        row(
            k,
            "Key map",
            about,
            ui.row(
                    Actions.button(
                        k,
                        Icons.FILE_BRACES,
                        "Open Keymap File",
                        (Message) new CommandsMessage.EditKeys()),
                    Actions.button(
                        k,
                        Icons.FILE_TEXT,
                        "Default Key Bindings",
                        (Message) new CommandsMessage.ShowDefaultKeys()))
                .gap(t.space(1)));
    var top = new ArrayList<Node<Message>>(List.of(file));
    for (var problem : user.problems()) {
      top.add(
          k.ui()
              .column(k.text(problem, Type.XS).color(t.destructive()))
              .padding(Insets.symmetric(t.space(2), 0)));
    }
    out.add(Actions.card(k, top));
    var query = s.settingsPage().map(p -> p.drafts().getOrDefault(KeySearch.FIELD, "")).orElse("");
    var all = StudioCommands.REGISTRY.palette("");
    var kept = KeySearch.filter(all, c.keymap(), c.platform(), query);
    out.add(Actions.heading(k, "Key bindings", false));
    out.add(
        ui.row(
                k.input(
                        query,
                        "Search by command, id or keys ("
                            + (c.platform() == Platform.MAC ? "⌘S" : "Ctrl+S")
                            + ")",
                        q -> (Message) new SettingsMessage.Typed(KeySearch.FIELD, q),
                        Kit.Size.SM)
                    .grow(1),
                k.text(
                        query.isBlank()
                            ? all.size() + " commands"
                            : kept.size() + " of " + all.size(),
                        Type.XS)
                    .color(t.mutedForeground())
                    .noWrap())
            .gap(t.space(2))
            .align(Align.CENTER));
    out.add(bindings(s, kept, query, k));
    return out;
  }

  /** The rows of {@code commands} in a card, or a line saying none matches {@code query}. */
  private static Node<Message> bindings(
      Studio s, List<Command<Studio, Message>> commands, String query, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (commands.isEmpty()) {
      return k.text("No command matches “" + query.strip() + "”.", Type.SM)
          .color(t.mutedForeground());
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var command : commands) {
      rows.add(commandRow(s, command, k).key(command.id().value()));
    }
    return ui.column(rows)
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.muted().withAlpha(t.darkMode() ? 0.35 : 0.45))
        .padding(Insets.symmetric(t.space(1), 0));
  }

  private static Node<Message> commandRow(Studio s, Command<Studio, Message> c, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        StudioCommands.label(s.commands().keymap(), c.id(), s.commands().platform()).orElse("");
    return ui.row(
            k.text(c.category() + ": " + c.title(), Type.SM)
                .color(t.foreground())
                .maxLines(1)
                .grow(1),
            k.text(c.id().value(), Type.XS)
                .fontFamily(t.fonts().mono())
                .color(t.mutedForeground())
                .noWrap(),
            ui.row(label.isEmpty() ? k.text("—", Type.XS).color(t.mutedForeground()) : k.kbd(label))
                .align(Align.CENTER))
        .gap(t.space(3))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
  }

  /** {@code path} with the home folder written {@code ~}. */
  static String shown(String path) {
    var home = System.getProperty("user.home");
    return path.startsWith(home + "/") ? "~" + path.substring(home.length()) : path;
  }

  /**
   * The Appearance section's own rows: the colour themes to choose from with the import, the
   * extensions with their installs, and where the syntax colours come from.
   */
  private static List<Node<Message>> appearance(Studio s, SettingsPage page, Kit<Message> k) {
    var syntax = s.tabSyntax().map(SyntaxTheme::name).orElse("The theme's own");
    var key =
        StudioCommands.label(
                s.commands().keymap(),
                Command.Id.of("view.syntax-from-theme"),
                s.commands().platform())
            .map(x -> " (" + x + ")")
            .orElse("");
    var out = new ArrayList<Node<Message>>();
    out.add(block(k, "Theme", "Window and editor colours.", themes(s, page, k)));
    out.add(
        block(
            k,
            "Extensions",
            "Themes from VS Code packages (.vsix), Lotuspad packages (.lotusext) or a folder,"
                + " kept in ~/.lotuspad/extensions.",
            extensions(page, k)));
    out.add(
        row(
            k,
            "Syntax colours",
            "The theme's own, or open a TextMate .tmTheme or VS Code theme .json and run"
                + " Use Tab's Theme for Syntax Colours"
                + key
                + ".",
            k.text(syntax, Type.SM).color(k.theme().mutedForeground())));
    return List.of(Actions.card(k, out));
  }

  /**
   * The themes to choose from: one row each, with a preview of its page, text and primary colour,
   * and the import.
   */
  private static Node<Message> themes(Studio s, SettingsPage page, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var choice = s.settings().theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    rows.add(
        themeRow(
                k,
                Look.modern(s.systemDark()),
                "Follow system",
                "Light Modern or Dark Modern",
                choice instanceof ThemeChoice.Auto,
                new SettingsMessage.SetTheme(ThemeChoice.AUTO))
            .key("auto"));
    for (var look : Look.bundled()) {
      rows.add(
          themeRow(
                  k,
                  look,
                  look.name(),
                  "",
                  choice instanceof ThemeChoice.Bundled(var id) && id.equals(look.id()),
                  new SettingsMessage.SetTheme(new ThemeChoice.Bundled(look.id())))
              .key(look.id()));
    }
    boolean listed = false;
    for (var offer : page.themes().themes()) {
      var c = offer.choice();
      var name = offer.look().name();
      listed |= choice.equals(c);
      rows.add(
          themeRow(
                  k,
                  offer.look(),
                  name,
                  offer.about().equals(name) ? "" : offer.about(),
                  choice.equals(c),
                  new SettingsMessage.SetTheme(c))
              .key("file:" + c.file()));
    }
    if (choice instanceof ThemeChoice.Imported(var file) && !listed) {
      var look = s.imported();
      rows.add(
          themeRow(
                  k,
                  look.orElseGet(() -> Look.modern(t.darkMode())),
                  look.map(Look::name).orElse(String.valueOf(file.getFileName())),
                  look.isPresent() ? "Imported from " + file : "Reading " + file + "…",
                  true,
                  new SettingsMessage.SetTheme(choice))
              .key("imported"));
    }
    var list =
        ui.column(rows)
            .padding(Insets.all(t.space(1)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .clip();
    return ui.column(
            list,
            ui.row(
                Actions.button(
                    k,
                    Icons.FOLDER_OPEN,
                    "Import VS Code theme…",
                    (Message) new SettingsMessage.ImportTheme()),
                ui.spacer()))
        .gap(t.space(2.5f));
  }

  /**
   * The installed extensions: one row each, its name, version and what it gives, with Remove; then
   * the install buttons and the registry's search when open.
   */
  private static Node<Message> extensions(SettingsPage page, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var browse = page.browse();
    var parts = new ArrayList<Node.Keyed<Message>>();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var i : page.installed()) {
      var m = i.manifest();
      var gives =
          m.themes().isEmpty()
              ? "Nothing Lotuspad uses yet"
              : m.themes().size() == 1 ? "1 theme" : m.themes().size() + " themes";
      var about = (m.description().isEmpty() ? "" : m.description() + " · ") + gives;
      rows.add(
          ui.row(
                  ui.column(
                          ui.row(
                                  k.text(m.name(), Type.SM).color(t.foreground()).noWrap(),
                                  k.text(i.entry().version().toString(), Type.XS)
                                      .color(t.mutedForeground())
                                      .noWrap())
                              .gap(t.space(1.5f))
                              .align(Align.CENTER),
                          k.text(about, Type.XS).color(t.mutedForeground()).keepEnd())
                      .gap(t.space(0.5f))
                      .grow(1)
                      .clip(),
                  Actions.button(
                      k, Icons.TRASH, "Remove", (Message) new SettingsMessage.AskRemove(i.id())))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
              .key(i.id()));
    }
    if (!rows.isEmpty()) {
      parts.add(
          ui.column(rows)
              .padding(Insets.all(t.space(1)))
              .radius(t.radiusLg())
              .border(1, t.border())
              .background(t.card())
              .clip()
              .key("installed"));
    }
    parts.add(
        ui.row(
                Actions.button(
                    k,
                    Icons.PACKAGE,
                    "Install Extension…",
                    (Message) new SettingsMessage.InstallExtension(false)),
                Actions.button(
                    k,
                    Icons.FOLDER_OPEN,
                    "Install from Folder…",
                    (Message) new SettingsMessage.InstallExtension(true)),
                browse.shown()
                    ? ui.spacer()
                    : Actions.button(
                        k,
                        Icons.SEARCH,
                        "Find Themes on Open VSX…",
                        (Message) new SettingsMessage.BrowseGallery()),
                ui.spacer())
            .gap(t.space(2))
            .key("install"));
    if (browse.shown()) {
      parts.add(gallery(page, k).key("gallery"));
    }
    return ui.column(parts).gap(t.space(2.5f));
  }

  /**
   * The registry search: its field, then what it found, each with Install, Update or Installed; a
   * line while it runs, when it failed and when nothing matched.
   */
  private static Node<Message> gallery(SettingsPage page, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var browse = page.browse();
    var field =
        k.input(
            browse.query(),
            "Search themes on Open VSX",
            SettingsMessage.BrowseTyped::new,
            Kit.Size.SM);
    var body =
        browse
            .found()
            .map(r ->
                r.fold(
                    found ->
                        found.isEmpty()
                            ? (Node<Message>)
                                k.text(
                                        "No colour themes match \""
                                            + browse.query().strip()
                                            + "\".",
                                        Type.SM)
                                    .color(t.mutedForeground())
                            : listings(page, found, k),
                    e ->
                        k.text("Open VSX could not be reached: " + e, Type.SM)
                            .color(t.destructive())))
            .orElseGet(() ->
                ui.row(
                        k.spinner(14, t.mutedForeground()),
                        k.text("Searching Open VSX…", Type.SM).color(t.mutedForeground()))
                    .gap(t.space(2))
                    .align(Align.CENTER));
    return ui.column(field, body).gap(t.space(2));
  }

  private static Node<Message> listings(SettingsPage page, List<Listing> found, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows =
        ui.each(
            found,
            Listing::id,
            l -> {
              var action = installAction(page, l, k);
              var by = l.namespace() + " · " + l.version() + " · " + downloads(l.downloads());
              return k.quiet(
                  ui.row(
                          ui.column(
                                  ui.row(
                                          k.text(l.title(), Type.SM).color(t.foreground()).noWrap(),
                                          k.text(by, Type.XS).color(t.mutedForeground()).keepEnd())
                                      .gap(t.space(2))
                                      .align(Align.END),
                                  k.text(l.description(), Type.XS)
                                      .color(t.mutedForeground())
                                      .keepEnd())
                              .gap(t.space(0.5f))
                              .grow(1)
                              .clip(),
                          action)
                      .gap(t.space(2))
                      .align(Align.CENTER)
                      .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
                      .radius(t.radiusSm()));
            });
    return ui.column(rows)
        .padding(Insets.all(t.space(1)))
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.card())
        .clip();
  }

  /** Install, Update, Installed or Installing… for {@code l}, as what is installed says. */
  private static Node<Message> installAction(SettingsPage page, Listing l, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var have = page.extension(l.id()).map(i -> i.entry().version());
    if (page.browse().installing().contains(l.id())) {
      return ui.row(
              k.spinner(14, t.mutedForeground()),
              k.text("Installing…", Type.XS).color(t.mutedForeground()).noWrap())
          .gap(t.space(1.5f))
          .align(Align.CENTER);
    }
    if (have.filter(v -> v.compareTo(l.version()) >= 0).isPresent()) {
      return k.text("Installed", Type.XS).color(t.mutedForeground()).noWrap();
    }
    return Actions.button(
        k,
        have.isPresent() ? "Update" : "Install",
        (Message) new SettingsMessage.InstallListing(l));
  }

  private static String downloads(long n) {
    return n >= 1_000_000
        ? String.format(Locale.ROOT, "%.1fM downloads", n / 1e6)
        : n >= 1_000
            ? String.format(Locale.ROOT, "%.0fK downloads", n / 1e3)
            : n + (n == 1 ? " download" : " downloads");
  }

  /**
   * One theme: its preview (page, text, primary), name, a line about it, and a check when it is the
   * one in use.
   */
  static Node.Box<Message> themeRow(
      Kit<Message> k, Look look, String name, String about, boolean chosen, Message onPress) {
    var ui = k.ui();
    var t = k.theme();
    var p = look.theme();
    var preview =
        ui.row(
                ui.row().size(t.space(2), t.space(2)).radius(t.space(1)).background(p.primary()),
                ui.column(
                        ui.row()
                            .size(t.space(4), t.space(0.75f))
                            .radius(t.space(0.5f))
                            .background(p.foreground()),
                        ui.row()
                            .size(t.space(3), t.space(0.75f))
                            .radius(t.space(0.5f))
                            .background(p.mutedForeground()))
                    .gap(t.space(0.75f)))
            .gap(t.space(1))
            .align(Align.CENTER)
            .size(t.space(10), t.space(6.5f))
            .padding(Insets.symmetric(0, t.space(1.5f)))
            .radius(t.radiusSm())
            .background(p.background())
            .border(1, Colors.mix(p.background(), p.foreground(), 0.25));
    var parts = new ArrayList<Node<Message>>();
    parts.add(preview);
    parts.add(
        k.text(name, Type.SM)
            .fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(t.foreground())
            .noWrap());
    if (!about.isEmpty()) {
      parts.add(k.text(about, Type.XS).color(t.mutedForeground()).keepEnd().grow(1));
    } else {
      parts.add(ui.spacer());
    }
    if (chosen) {
      parts.add(
          ui.icon(Icons.CHECK).size(k.metrics(Kit.Size.DEFAULT).icon()).color(t.foreground()));
    }
    return k.item(Kit.Size.LG, chosen, parts).onPress(onPress);
  }

  private static List<Node<Message>> found(Studio s, SettingsPage page, Kit<Message> k) {
    var list = SettingsCatalog.search(page.query());
    var c = s.commands();
    var keys =
        KeySearch.filter(
            StudioCommands.REGISTRY.palette(""), c.keymap(), c.platform(), page.query());
    if (list.isEmpty() && keys.isEmpty()) {
      return List.of(
          k.text("No setting or command matches “" + page.query().strip() + "”.", Type.SM)
              .color(k.theme().mutedForeground()));
    }
    var out =
        new ArrayList<Node<Message>>(
            list.isEmpty() ? List.of() : grouped(s, page, list, k, true, true));
    if (!keys.isEmpty()) {
      out.add(Actions.heading(k, "Key bindings", out.isEmpty()));
      out.add(bindings(s, keys.subList(0, Math.min(keys.size(), 30)), page.query(), k));
    }
    return out;
  }

  /**
   * {@code settings} under a heading for each group (with its section, when {@code sections}), in
   * their order.
   */
  private static List<Node<Message>> grouped(
      Studio s,
      SettingsPage page,
      List<Setting> settings,
      Kit<Message> k,
      boolean sections,
      boolean leading) {
    var out = new ArrayList<Node<Message>>();
    var rows = new ArrayList<Node<Message>>();
    String last = null;
    for (var x : settings) {
      var heading = (sections ? x.section().title() + " › " : "") + x.group();
      if (!heading.equals(last)) {
        if (!rows.isEmpty()) {
          out.add(Actions.card(k, List.copyOf(rows)));
          rows.clear();
        }
        out.add(Actions.heading(k, heading, last == null && leading));
        last = heading;
      }
      rows.add(setting(s, x, page.drafts().get(x.key()), page.fonts(), k));
    }
    if (!rows.isEmpty()) {
      out.add(Actions.card(k, rows));
    }
    return out;
  }

  /**
   * One setting as a row: its name and line, a note when the project sets it, and its control
   * ({@code typed}: a draft; {@code fonts}: the installed families a font field offers).
   */
  static Node<Message> setting(
      Studio s, Setting x, String typed, List<String> fonts, Kit<Message> k) {
    var value = x.value(s.inUse());
    var about =
        s.project().sets(x.key()) ? x.about() + " This project's settings set it." : x.about();
    if (x.control() instanceof Setting.Font f) {
      return block(k, x.title(), about, font(x, value, typed, f.hint(), fonts, k));
    }
    var control = control(x, value, typed, k);
    if (x.control() instanceof Setting.Text) {
      return block(k, x.title(), about, control);
    }
    return row(k, x.title(), about, control);
  }

  /**
   * The control for {@code x} showing {@code value}: a switch, segments, arrows through many
   * choices, a number with steppers, a field. A field shows {@code typed} while there is one, and
   * Return sets it.
   */
  static Node<Message> control(Setting x, String value, String typed, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (x.control()) {
      case Setting.Toggle toggle ->
          k.toggle(
              Boolean.parseBoolean(value),
              (Message)
                  new SettingsMessage.Set(x.key(), String.valueOf(!Boolean.parseBoolean(value))),
              x.title());
      case Setting.Choice c when c.options().size() <= 4 ->
          k.segmented(
                  c.options().stream()
                      .map(o ->
                          k.segment(
                              o.label(),
                              o.value().equals(value),
                              (Message) new SettingsMessage.Set(x.key(), o.value()),
                              Kit.Size.XS))
                      .toList())
              .label(x.title());
      case Setting.Choice c -> {
        var shown =
            c.options().stream()
                .filter(o -> o.value().equals(value))
                .findFirst()
                .orElse(c.options().getFirst());
        var m = k.metrics(Kit.Size.SM);
        yield k.quiet(
            ui.row(
                    k.text(shown.label(), Type.XS)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.foreground())
                        .noWrap(),
                    k.icon(Icons.CHEVRON_DOWN, 13))
                .gap(t.space(1.5f))
                .align(Align.CENTER)
                .height(m.height())
                .padding(Insets.symmetric(0, t.space(2)))
                .radius(m.radius())
                .onPressAt(at ->
                    (Message) new MenuMessage.Show(new ContextMenu.SettingChoice(x.key()), at))
                .label(x.title() + ": " + shown.label()));
      }
      case Setting.Number n ->
          stepper(
              x,
              value,
              typed,
              String.valueOf(Integer.parseInt(value) - n.step()),
              String.valueOf(Integer.parseInt(value) + n.step()),
              k);
      case Setting.Decimal d ->
          stepper(
              x,
              value,
              typed,
              String.valueOf(Double.parseDouble(value) - d.step()),
              String.valueOf(Double.parseDouble(value) + d.step()),
              k);
      case Setting.Text text -> field(x, value, typed, text.hint(), Kit.Size.DEFAULT, k);
      case Setting.Font f -> field(x, value, typed, f.hint(), Kit.Size.DEFAULT, k);
    };
  }

  /**
   * A font field: what is set or typed, and while it is typed in, the installed families holding
   * the typed text, each in its own face.
   */
  private static Node<Message> font(
      Setting x, String value, String typed, String hint, List<String> fonts, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var field = field(x, value, typed, hint, Kit.Size.DEFAULT, k);
    if (typed == null || fonts.isEmpty()) {
      return ui.column(field);
    }
    var shown = matching(fonts, typed);
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var family : shown.subList(0, Math.min(FONTS_SHOWN, shown.size()))) {
      rows.add(
          k.item(
                  Kit.Size.SM,
                  family.equals(value),
                  List.<Node<Message>>of(
                      k.text(family, Type.SM).fontFamily(family).color(t.foreground()).noWrap()))
              .onPress(new SettingsMessage.Set(x.key(), family))
              .key(family));
    }
    var count =
        shown.size()
            + (shown.size() == 1 ? " font" : " fonts")
            + " on this machine"
            + (shown.size() > FONTS_SHOWN ? ": type to narrow." : ".");
    return ui.column(
            field,
            k.text(count, Type.XS).color(t.mutedForeground()),
            ui.column(rows).gap(t.space(0.5f)))
        .gap(t.space(2));
  }

  /**
   * The families of {@code fonts} holding {@code typed}, ignoring case; those starting with it
   * first.
   */
  static List<String> matching(List<String> fonts, String typed) {
    var q = typed.strip().toLowerCase(Locale.ROOT);
    var starts = new ArrayList<String>();
    var holds = new ArrayList<String>();
    for (var f : fonts) {
      var name = f.toLowerCase(Locale.ROOT);
      if (name.startsWith(q)) {
        starts.add(f);
      } else if (name.contains(q)) {
        holds.add(f);
      }
    }
    starts.addAll(holds);
    return starts;
  }

  private static Node.Box<Message> field(
      Setting x, String value, String typed, String hint, Kit.Size size, Kit<Message> k) {
    return k.input(
            typed == null ? value : typed,
            hint,
            v -> (Message) new SettingsMessage.Typed(x.key(), v),
            size,
            x.title())
        .onKey("enter", (Message) new SettingsMessage.Commit(x.key()));
  }

  private static Node<Message> stepper(
      Setting x, String value, String typed, String less, String more, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            k.iconButton(Icons.MINUS, (Message) new SettingsMessage.Set(x.key(), less), Kit.Size.SM)
                .label("Decrease " + x.title()),
            field(x, value, typed, x.fallback(), Kit.Size.SM, k).width(76),
            k.iconButton(Icons.PLUS, (Message) new SettingsMessage.Set(x.key(), more), Kit.Size.SM)
                .label("Increase " + x.title()))
        .gap(t.space(1))
        .align(Align.CENTER);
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
        .padding(Insets.symmetric(t.space(3.5f), 0));
  }

  /** A setting whose control is wide: it goes under its label. */
  static Node<Message> block(Kit<Message> k, String name, String about, Node<Message> control) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.column(
                    k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                    k.text(about, Type.XS).color(t.mutedForeground()))
                .gap(t.space(0.5f)),
            control)
        .gap(t.space(2.5f))
        .padding(Insets.symmetric(t.space(3.5f), 0));
  }

  /** Whether {@code s} starts a group of the side's sections, set apart by a little room. */
  private static boolean opensGroup(Setting.Section s) {
    return switch (s) {
      case EDITOR, WINDOW, MODEL -> true;
      case GENERAL, APPEARANCE, KEYMAP, SERVERS, SEARCH, PANELS, TERMINAL, GIT, AGENT, SETUP ->
          false;
    };
  }

  /** What section {@code s} sets, under its title. */
  static String about(Setting.Section s) {
    return switch (s) {
      case GENERAL -> "Your settings files, and starting again from the defaults";
      case APPEARANCE -> "Colour themes, their extensions and the syntax colours";
      case KEYMAP -> "The keys that run each command";
      case EDITOR -> "How code is shown, typed and saved";
      case SERVERS -> "The language servers behind completion, problems and navigation";
      case SEARCH -> "Find, Go to File and the folder panel's files";
      case WINDOW -> "The window, its title bar, tabs and fonts";
      case PANELS -> "The sidebar, the right panel and the status bar";
      case TERMINAL -> "The terminal panel's shell, font and cursor";
      case GIT -> "Blame, tints, fetching and committing";
      case MODEL -> "Who serves the agent's model, its key or sign-in, and the model";
      case AGENT -> "How the agent works: its mode, steps, commands and sandbox";
      case SETUP -> "MCP servers, plugins, skills, commands and subagents, per provider";
    };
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
