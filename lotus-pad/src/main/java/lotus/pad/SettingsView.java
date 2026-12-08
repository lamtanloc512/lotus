package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.IntFunction;
import lotus.agent.CompactAt;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.Services;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Style;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.look.ThemeChoice;
import lotus.pad.lsp.ServerConfig;

/**
 * The settings dialog, as macOS lays settings out: sections on the left, labelled rows on the
 * right.
 */
final class SettingsView {

  private SettingsView() {}

  static Node<Pad.Msg> dialog(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k, Theme system) {
    var ui = k.ui();
    var t = k.theme();
    boolean searching = !o.query().isBlank();
    var nav = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var s : Settings.Section.values()) {
      nav.add(
          k.sidebarItem(
                  k.icon(icon(s), 15),
                  s.title,
                  "",
                  !searching && s == o.section(),
                  new Settings.Pick(s))
              .key(s.name()));
    }
    var search =
        k.input(o.query(), "Search settings…", Settings.Search::new, Kit.Size.SM)
            .onKey("escape", new Settings.Search(""));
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
    var content = searching ? found(m, o, k) : page(m, o, k, system);
    var title = searching ? "Search" : o.section().title;
    var header =
        ui.row(
                k.text(title, Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .grow(1),
                k.button(
                    "Edit in settings.json",
                    new SettingsFile.EditUser(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.of(0, t.space(3), 0, t.space(6)));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < content.size(); i++) {
      rows.add(content.get(i).key(i));
    }
    var page =
        ui.column(rows)
            .gap(t.space(1))
            .padding(Insets.of(0, t.space(6), t.space(6), t.space(6)))
            .grow(1)
            .scrollY()
            .key("settings-" + (searching ? "search" : o.section()));
    // the model's fields are saved together: their bar stays under the page, in view however far it
    // scrolls
    var right =
        (!searching && o.section() == Settings.Section.MODEL
                ? ui.column(header, page, k.separator(), saveBar(o, k))
                : ui.column(header, page))
            .grow(1);
    var panel =
        ui.row(side, k.separatorVertical(), right)
            .height(HEIGHT)
            .shrinkTo(360)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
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

  /** The dialog's largest size; a smaller window gives it all its room but the margins. */
  static final float WIDTH = 1240, HEIGHT = 880;

  /**
   * A page: what is set some other way (the theme, the providers, the servers) first, then its
   * settings by group.
   */
  private static List<Node<Pad.Msg>> page(
      Pad.Model m, Settings.Open o, Kit<Pad.Msg> k, Theme system) {
    var out =
        new ArrayList<Node<Pad.Msg>>(
            switch (o.section()) {
              case MODEL -> model(o, k);
              case AGENT -> agentSection(m, o, k);
              case APPEARANCE -> appearance(m, o, k, system);
              case KEYMAP -> keymap(m, k);
              case SERVERS -> servers(m, k);
              case SETUP -> SetupView.page(m, o, k);
              case GENERAL -> general(m, k);
              case EDITOR, SEARCH, WINDOW, PANELS, TERMINAL, GIT -> List.<Node<Pad.Msg>>of();
            });
    out.addAll(grouped(m, o, SettingsCatalog.on(o.section()), k, false));
    if (out.isEmpty()) {
      out.add(k.text("Nothing to set here yet.", Type.SM).color(k.theme().mutedForeground()));
    }
    return out;
  }

  /** What the search finds, under its page's name, or a line saying it found nothing. */
  private static List<Node<Pad.Msg>> found(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k) {
    var list = SettingsCatalog.search(o.query());
    if (list.isEmpty()) {
      return List.of(
          k.text("No setting matches \u201c" + o.query().strip() + "\u201d.", Type.SM)
              .color(k.theme().mutedForeground()));
    }
    return grouped(m, o, list, k, true);
  }

  /**
   * {@code settings} under a heading for each group (with its page, when {@code pages}), in their
   * order.
   */
  private static List<Node<Pad.Msg>> grouped(
      Pad.Model m, Settings.Open o, List<Setting> settings, Kit<Pad.Msg> k, boolean pages) {
    var t = k.theme();
    var out = new ArrayList<Node<Pad.Msg>>();
    String last = null;
    for (var s : settings) {
      var heading = (pages ? s.page().title + " \u203a " : "") + s.group();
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
      out.add(setting(m, s, o.drafts().get(s.key()), o.fonts(), k));
    }
    return out;
  }

  /**
   * One setting as a row: its name and line, a note when the project sets it, and its control
   * ({@code typed}: a draft; {@code fonts}: the installed families a font field offers).
   */
  static Node<Pad.Msg> setting(
      Pad.Model m, Setting s, String typed, List<String> fonts, Kit<Pad.Msg> k) {
    var value = s.value(m.prefs());
    boolean project = !s.typed() && m.prefs().options().fromProject(s.key());
    var about = project ? s.about() + " This project's settings set it." : s.about();
    if (s.control() instanceof Setting.Font f) {
      return block(k, s.title(), about, font(s, value, typed, f.hint(), fonts, k));
    }
    var control = control(s, value, typed, k);
    if (s.control() instanceof Setting.Text) {
      return block(k, s.title(), about, control);
    }
    return row(k, s.title(), about, control);
  }

  /**
   * The control for {@code s} showing {@code value}: a switch, segments, arrows through many
   * choices, a number with steppers, a field. A field shows {@code typed} while there is one, and
   * Return sets it.
   */
  static Node<Pad.Msg> control(Setting s, String value, String typed, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (s.control()) {
      case Setting.Toggle x ->
          k.toggle(
              Boolean.parseBoolean(value),
              new Settings.Set(s.key(), String.valueOf(!Boolean.parseBoolean(value))),
              s.title());
      case Setting.Choice c when c.options().size() <= 4 ->
          k.segmented(
                  c.options().stream()
                      .map(o ->
                          k.segment(
                              o.label(),
                              o.value().equals(value),
                              new Settings.Set(s.key(), o.value()),
                              Kit.Size.SM))
                      .toList())
              .label(s.title());
      case Setting.Choice c -> {
        int i =
            Math.max(0, c.options().stream().map(Setting.Option::value).toList().indexOf(value));
        var prev = c.options().get((i + c.options().size() - 1) % c.options().size());
        var next = c.options().get((i + 1) % c.options().size());
        yield ui.row(
                k.iconButton(Icons.ARROW_LEFT, new Settings.Set(s.key(), prev.value()), Kit.Size.SM)
                    .label(s.title() + ": " + prev.label()),
                ui.row(k.text(c.options().get(i).label(), Type.SM).color(t.foreground()).noWrap())
                    .width(150)
                    .align(Align.CENTER),
                k.iconButton(
                        Icons.ARROW_RIGHT, new Settings.Set(s.key(), next.value()), Kit.Size.SM)
                    .label(s.title() + ": " + next.label()))
            .gap(t.space(1))
            .align(Align.CENTER);
      }
      case Setting.Number n ->
          stepper(
              s,
              value,
              typed,
              String.valueOf(Integer.parseInt(value) - n.step()),
              String.valueOf(Integer.parseInt(value) + n.step()),
              k);
      case Setting.Decimal d ->
          stepper(
              s,
              value,
              typed,
              String.valueOf(Double.parseDouble(value) - d.step()),
              String.valueOf(Double.parseDouble(value) + d.step()),
              k);
      case Setting.Text x -> field(s, value, typed, x.hint(), Kit.Size.DEFAULT, k);
      case Setting.Font f -> field(s, value, typed, f.hint(), Kit.Size.DEFAULT, k);
    };
  }

  /** The most installed fonts a font field lists under it while it is being typed in. */
  static final int FONTS_SHOWN = 8;

  /**
   * A font field: what is set or typed, and while it is typed in, the installed families holding
   * the typed text, each in its own face. The field keeps its place when the suggestions appear or
   * disappear.
   */
  private static Node<Pad.Msg> font(
      Setting s, String value, String typed, String hint, List<String> fonts, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var field = field(s, value, typed, hint, Kit.Size.DEFAULT, k);
    if (typed == null || fonts.isEmpty()) {
      return ui.column(field);
    }
    var shown = matching(fonts, typed);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var family : shown.subList(0, Math.min(FONTS_SHOWN, shown.size()))) {
      rows.add(
          k.item(
                  Kit.Size.SM,
                  family.equals(value),
                  List.of(
                      k.text(family, Type.SM).fontFamily(family).color(t.foreground()).noWrap()))
              .onPress(new Settings.Set(s.key(), family))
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

  private static Node.Box<Pad.Msg> field(
      Setting s, String value, String typed, String hint, Kit.Size size, Kit<Pad.Msg> k) {
    return k.input(
            typed == null ? value : typed,
            hint,
            v -> new Settings.Typed(s.key(), v),
            size,
            s.title())
        .onKey("enter", new Settings.Commit(s.key()));
  }

  private static Node<Pad.Msg> stepper(
      Setting s, String value, String typed, String less, String more, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            k.iconButton(Icons.MINUS, new Settings.Set(s.key(), less), Kit.Size.SM)
                .label("Decrease " + s.title()),
            field(s, value, typed, s.fallback(), Kit.Size.SM, k).width(76),
            k.iconButton(Icons.PLUS, new Settings.Set(s.key(), more), Kit.Size.SM)
                .label("Increase " + s.title()))
        .gap(t.space(1))
        .align(Align.CENTER);
  }

  /** The General page's own rows: the settings files and resetting everything. */
  private static List<Node<Pad.Msg>> general(Pad.Model m, Kit<Pad.Msg> k) {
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
                        "Open", new SettingsFile.EditUser(), Kit.Variant.SECONDARY, Kit.Size.SM),
                    k.button(
                        "Project", new SettingsFile.EditProject(), Kit.Variant.GHOST, Kit.Size.SM),
                    k.button(
                        "Defaults",
                        new SettingsFile.ShowDefaults(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM))
                .gap(t.space(1))),
        row(
            k,
            "Reset all settings",
            "Every setting here goes back to its default. Your models, keys and"
                + " project list stay.",
            k.button(
                "Reset",
                new Alerts.Ask(
                    new Alerts.Alert(
                        "Reset all settings?",
                        "Every setting here goes back to its default. Your models, keys and"
                            + " project list stay.",
                        "Reset",
                        new Settings.ResetAll())),
                Kit.Variant.OUTLINE,
                Kit.Size.SM)));
  }

  /**
   * The Keymap page: the key map file, its problems, and every command with the keys that run it,
   * narrowed by the search above.
   */
  private static List<Node<Pad.Msg>> keymap(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var keys = m.keys();
    int rules = keys.keys().rules().size();
    var about =
        keys.file().isEmpty()
            ? "This Lotuspad was started without a key map file."
            : (rules == 0
                    ? "Your keys over the defaults"
                    : rules == 1 ? "1 rule over the defaults" : rules + " rules over the defaults")
                + ", in "
                + UserKeys.shown(keys.file().get())
                + ". Saving it applies them; the menu bar shows them after a restart.";
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(
        row(
            k,
            "Key map",
            about,
            ui.row(
                    k.button(
                        "Open Keymap File",
                        new UserKeys.Edit(),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM),
                    k.button(
                        "Default Key Bindings",
                        new UserKeys.ShowDefaults(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM))
                .gap(t.space(1))));
    for (var problem : keys.problems()) {
      out.add(k.text(problem, Type.XS).color(t.destructive()));
    }
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var c : PadCommands.REGISTRY.palette("")) {
      var label = PadCommands.keyLabel(c.id().value(), m.keymap(), Platform.current()).orElse("");
      rows.add(
          ui.row(
                  k.text(c.category() + ": " + c.title(), Type.SM)
                      .color(t.foreground())
                      .maxLines(1)
                      .grow(1),
                  k.text(c.id().value(), Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(t.mutedForeground())
                      .noWrap(),
                  ui.row(
                          label.isEmpty()
                              ? k.text("\u2014", Type.XS).color(t.mutedForeground())
                              : k.kbd(label))
                      .width(110)
                      .align(Align.CENTER))
              .gap(t.space(3))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
              .key(c.id().value()));
    }
    out.add(
        block(
            k,
            "Key bindings",
            "Every command and the keys that run it. Change them in the key map file.",
            ui.column(rows).radius(t.radiusLg()).border(1, t.border())));
    return out;
  }

  private static Icon icon(Settings.Section s) {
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

  /**
   * A labelled setting: the name and a line of explanation on the left, its control on the right.
   */
  private static Node<Pad.Msg> row(
      Kit<Pad.Msg> k, String name, String about, Node<Pad.Msg> control) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        ui.column(
                k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                k.text(about, Type.XS).color(t.mutedForeground()))
            .gap(t.space(0.5f))
            .grow(1)
            .shrinkTo(120);
    // the words give way when the row is short: a control keeps its own width, its choices on one
    // line
    return ui.row(label, control)
        .gap(t.space(6))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(3), 0));
  }

  /** A setting whose control is wide: it goes under its label. */
  private static Node<Pad.Msg> block(
      Kit<Pad.Msg> k, String name, String about, Node<Pad.Msg> control) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.column(
                    k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                    k.text(about, Type.XS).color(t.mutedForeground()))
                .gap(t.space(0.5f)),
            control)
        .gap(t.space(2.5f))
        .padding(Insets.symmetric(t.space(3), 0));
  }

  // ---- sections
  // ------------------------------------------------------------------------------------

  /**
   * The model page: every provider in one list, the chosen one open under its row with what it
   * needs (an account, a key, a model, an address), so setting one up never leaves its row.
   */
  private static List<Node<Pad.Msg>> model(Settings.Open o, Kit<Pad.Msg> k) {
    return List.of(
        block(
            k,
            "Provider",
            "Who serves the model. Choose one to set it up; the model itself is"
                + " picked in the composer, from every provider set up here.",
            providers(o, k, details(o, k))));
  }

  /** What the draft's provider needs, as rows: its account, key, model and address. */
  private static List<Node<Pad.Msg>> details(Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = o.draft();
    boolean codex = d.provider() == AgentSettings.Provider.CODEX;
    boolean claudeCode = d.provider() == AgentSettings.Provider.CLAUDE_CODE;
    boolean anthropic =
        d.provider() == AgentSettings.Provider.ANTHROPIC
            && d.host().equals(AgentSettings.host(AgentSettings.Provider.ANTHROPIC, ""));
    boolean other =
        !codex && !claudeCode && !anthropic && d.provider() != AgentSettings.Provider.OPENCODE;
    var out = new ArrayList<Node<Pad.Msg>>();
    if (claudeCode) {
      return claudeCode(o, k, out);
    }
    if (d.provider() == AgentSettings.Provider.OPENCODE) {
      boolean in = o.account().startsWith("Signed in");
      var status = o.account().isEmpty() ? "Asking OpenCode…" : o.account();
      out.add(
          row(
              k,
              "Account",
              status
                  + ". OpenCode's own server runs the agent with its own tools and signs in by"
                  + " itself, with your OpenCode Console account: the page opens in your browser,"
                  + " and Lotuspad never sees the account's keys. OpenCode reads its own MCP"
                  + " servers and skills.",
              k.button(
                  in ? "Sign in again" : "Sign in to OpenCode",
                  new Harness.SignInOpenCode(),
                  Kit.Variant.SECONDARY,
                  Kit.Size.SM)));
      out.add(
          block(
              k,
              "Model",
              "Empty for OpenCode's own default, or provider/model as OpenCode names it,"
                  + " such as opencode/gpt-5.",
              models(o, k)));
      return out;
    }
    if (codex) {
      boolean in = o.account().startsWith("Signed in");
      var status = o.account().isEmpty() ? "Asking Codex…" : o.account();
      out.add(
          row(
              k,
              "Account",
              status
                  + ". OpenAI's Codex command line runs the agent and signs in by itself, with your"
                  + " ChatGPT plan (codex login). Codex does not stop to ask: Ask and Plan only"
                  + " read, Edits may change the folder, Auto may also use the network.",
              ui.row(
                      k.button(
                          in ? "Sign in again" : "Sign in to Codex",
                          new Harness.SignInCodex(),
                          Kit.Variant.SECONDARY,
                          Kit.Size.SM),
                      in
                          ? k.button(
                              "Sign out", new Settings.SignOut(), Kit.Variant.GHOST, Kit.Size.SM)
                          : ui.row())
                  .gap(t.space(2))));
      out.add(
          block(k, "Model", "Empty for Codex's own default, or one of its models.", models(o, k)));
      return out;
    }
    var service = Services.of(d.provider(), d.baseUrl());
    if (anthropic) {
      boolean in = d.auth() == AgentSettings.Auth.CONSOLE;
      var account =
          in
              ? ui.row(
                      k.button(
                          "Sign in again",
                          new Harness.SignIn(),
                          Kit.Variant.SECONDARY,
                          Kit.Size.SM),
                      k.button("Sign out", new Harness.SignOut(), Kit.Variant.GHOST, Kit.Size.SM))
                  .gap(t.space(2))
              : ui.row(
                  k.button("Sign in", new Harness.SignIn(), Kit.Variant.SECONDARY, Kit.Size.SM));
      out.add(
          row(
              k,
              "Account",
              in
                  ? "Signed in with your Anthropic Console account: the agent bills to its API"
                      + " usage, and the key below is not used."
                  : "Instead of a key, sign in with an Anthropic Console account (API usage, not a"
                      + " Claude subscription), through Anthropic's ant command line.",
              account));
    }
    var name = service.map(Services.Service::name).orElse(anthropic ? "Anthropic" : d.host());
    var keyNote =
        o.savedKey().isBlank()
            ? (service.map(Services.Service::local).orElse(false)
                ? "A local service usually needs none."
                : "No key saved for " + name + " yet.")
            : "Saved for " + name + ": " + o.savedKey() + ". Paste a new key to replace it.";
    var hint =
        service
            .map(Services.Service::keyHint)
            .filter(h -> !h.isEmpty())
            .orElse(anthropic ? "sk-ant-…" : "sk-…");
    out.add(
        block(
            k,
            "API key",
            keyNote + " Kept in ~/.lotuspad/agent.properties, readable by you only.",
            k.input(d.key(), hint, Settings.KeyDraft::new, Kit.Size.DEFAULT)));
    out.add(
        block(
            k,
            "Model",
            "Type to search the service's models, or the model's name as the service spells it.",
            models(o, k)));
    out.add(
        block(
            k,
            "Address",
            other
                ? "Where the service's API is: set by the service above, or any OpenAI-compatible"
                    + " address, such as a proxy."
                : "Leave empty for Anthropic's own; set it for a proxy.",
            k.input(d.baseUrl(), "default", Settings.BaseUrl::new, Kit.Size.DEFAULT)));
    return out;
  }

  /**
   * One provider of the list: what it is called, what the saved settings have for it, and what a
   * press sends.
   */
  record Choice(
      String name,
      String about,
      Icon icon,
      String status,
      boolean chosen,
      boolean inUse,
      Pad.Msg pick) {}

  /**
   * Every provider Lotuspad knows, in one list: the command lines that sign themselves in,
   * Anthropic, then the services keyed by host, then those on this computer. Each says whether it
   * is set up (a key kept, signed in, or local), the one requests go to now says In use, and the
   * one being set up is chosen. Pure.
   */
  static List<Choice> choices(Settings.Open o) {
    var d = o.draft();
    var saved = o.saved();
    var out = new ArrayList<Choice>();
    boolean savedAnthropic =
        saved.provider() == AgentSettings.Provider.ANTHROPIC
            && saved.host().equals(AgentSettings.host(AgentSettings.Provider.ANTHROPIC, ""));
    out.add(
        new Choice(
            "Claude Code",
            "Your Claude plan, through Anthropic's own command line",
            Icons.SPARKLES,
            "Command line",
            d.provider() == AgentSettings.Provider.CLAUDE_CODE,
            saved.provider() == AgentSettings.Provider.CLAUDE_CODE,
            new Settings.SetProvider(AgentSettings.Provider.CLAUDE_CODE)));
    out.add(
        new Choice(
            "Codex",
            "Your ChatGPT plan, through OpenAI's own command line",
            Icons.TERMINAL,
            "Command line",
            d.provider() == AgentSettings.Provider.CODEX,
            saved.provider() == AgentSettings.Provider.CODEX,
            new Settings.SetProvider(AgentSettings.Provider.CODEX)));
    out.add(
        new Choice(
            "OpenCode",
            "Your OpenCode account, through OpenCode's own server",
            Icons.TERMINAL,
            "Server",
            d.provider() == AgentSettings.Provider.OPENCODE,
            saved.provider() == AgentSettings.Provider.OPENCODE,
            new Settings.SetProvider(AgentSettings.Provider.OPENCODE)));
    var anthropicHost = AgentSettings.host(AgentSettings.Provider.ANTHROPIC, "");
    boolean console = saved.auth() == AgentSettings.Auth.CONSOLE;
    out.add(
        new Choice(
            "Anthropic",
            "Claude through Anthropic's API: a key, or a Console account",
            Icons.LOCK,
            console
                ? "Console account"
                : saved.keyFor(anthropicHost).isBlank() ? "No key" : "Key saved",
            d.provider() == AgentSettings.Provider.ANTHROPIC && d.host().equals(anthropicHost),
            savedAnthropic,
            new Settings.SetProvider(AgentSettings.Provider.ANTHROPIC)));
    var draftService = Services.of(d.provider(), d.baseUrl());
    var savedService = Services.of(saved);
    for (var local : new boolean[] {false, true}) {
      for (var s : Services.COMPATIBLE) {
        if (s.local() != local) {
          continue;
        }
        var status =
            s.local()
                ? "On this computer"
                : saved.keyFor(s.host()).isBlank() ? "No key" : "Key saved";
        out.add(
            new Choice(
                s.name(),
                about(s),
                s.local() ? Icons.SERVER : Icons.LOCK,
                status,
                draftService.equals(Optional.of(s)),
                savedService.equals(Optional.of(s)),
                new Settings.SetService(s)));
      }
    }
    return out;
  }

  private static String about(Services.Service s) {
    return switch (s.name()) {
      case "OpenAI" -> "OpenAI's own API";
      case "OpenRouter" -> "Hundreds of models behind one key";
      case "OpenCode Zen" -> "Models picked for coding agents, pay as you go";
      case "OpenCode Go" -> "OpenCode's subscription";
      default -> s.local() ? "A model running on this computer" : s.name() + "'s API";
    };
  }

  /**
   * The list of {@link #choices}: a row each, a press opens that one, with {@code details} under
   * it.
   */
  private static Node<Pad.Msg> providers(
      Settings.Open o, Kit<Pad.Msg> k, List<Node<Pad.Msg>> details) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var c : choices(o)) {
      var tail = new ArrayList<Node<Pad.Msg>>();
      if (c.inUse()) {
        tail.add(k.badge("In use", Kit.Variant.PRIMARY));
      }
      boolean ready = !c.status().equals("No key");
      tail.add(
          k.text(c.status(), Type.XS).color(ready ? t.foreground() : t.mutedForeground()).noWrap());
      var line =
          ui.row(
                  k.icon(c.icon(), 15).color(c.chosen() ? t.foreground() : t.mutedForeground()),
                  ui.column(
                          k.text(c.name(), Type.SM)
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.foreground())
                              .maxLines(1),
                          k.text(c.about(), Type.XS).color(t.mutedForeground()).maxLines(1))
                      .gap(t.space(0.25f))
                      .grow(1)
                      .shrinkTo(80),
                  ui.row(keyedAll(tail)).gap(t.space(2)).align(Align.CENTER))
              .gap(t.space(3))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(2), t.space(3)))
              .radius(t.radiusMd())
              .onPress(c.pick())
              .cursor(Cursor.HAND)
              .hover(Style.empty().background(k.hover()));
      rows.add((c.chosen() ? line.background(t.selected()) : line).key(c.name()));
      if (c.chosen()) {
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < details.size(); i++) {
          parts.add(details.get(i).key(i));
        }
        rows.add(
            ui.column(parts)
                .padding(Insets.of(0, t.space(3), t.space(2), t.space(10)))
                .key(c.name() + "-details"));
      }
    }
    return ui.column(rows)
        .gap(t.space(0.5f))
        .padding(Insets.all(t.space(1)))
        .radius(t.radiusLg())
        .border(1, t.border());
  }

  private static List<Node.Keyed<Pad.Msg>> keyedAll(List<Node<Pad.Msg>> nodes) {
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < nodes.size(); i++) {
      out.add(nodes.get(i).key(i));
    }
    return out;
  }

  /**
   * The Claude Code provider's rows after {@code out}: its sign-in with what to do about it
   * (install, sign in in a terminal tab, ask again), the model and the effort.
   */
  private static List<Node<Pad.Msg>> claudeCode(
      Settings.Open o, Kit<Pad.Msg> k, List<Node<Pad.Msg>> out) {
    var ui = k.ui();
    var t = k.theme();
    var status = o.account();
    var again =
        k.button("Check again", new Settings.CheckAccount(), Kit.Variant.GHOST, Kit.Size.SM);
    var actions =
        status.startsWith("Not installed")
            ? ui.row(
                k.button(
                    "Install in a terminal",
                    new Settings.InTerminal("Install Claude Code", ClaudeCode.INSTALL),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM),
                again)
            : status.startsWith("Signed in")
                ? ui.row(
                    k.button("Sign out", new Settings.SignOut(), Kit.Variant.GHOST, Kit.Size.SM),
                    again)
                : status.isEmpty()
                    ? ui.row(again)
                    : ui.row(
                        k.button(
                            "Sign in",
                            new Settings.InTerminal("Sign in to Claude Code", "claude auth login"),
                            Kit.Variant.SECONDARY,
                            Kit.Size.SM),
                        again);
    out.add(
        row(
            k,
            "Account",
            (status.isEmpty() ? "Asking Claude Code…" : status)
                + ". Anthropic's Claude Code command line runs the agent and signs in by itself,"
                + " with your Claude plan (Pro, Max) or an API key, the ones it keeps on this Mac;"
                + " Lotuspad never sees them. Sign in runs claude auth login in a terminal; Sign"
                + " out runs claude auth logout here and reads the account again.",
            actions.gap(t.space(2))));
    out.add(
        block(
            k,
            "Runs as in a terminal",
            "Your ~/.claude settings, CLAUDE.md files, hooks, plugins and MCP servers apply, and"
                + " Claude Code uses its own tools: Lotuspad's tools, language-server checks and"
                + " after-edit hooks do not, and a hook switched off for it in Skills & MCP is left"
                + " out. Its questions come here as approval cards, and your allowed commands"
                + " answer first.",
            ui.column()));
    out.add(
        block(
            k,
            "Model",
            "Empty for Claude Code's default, an alias (opus, sonnet, haiku, fable) or a model's"
                + " full name. Load models asks Claude Code for its list without calling a model.",
            models(o, k)));
    var effort = o.saved().effort();
    out.add(
        row(
            k,
            "Effort",
            "How hard the model thinks (Claude Code's --effort). Applies at once.",
            k.segmented(
                effort(k, effort, AgentSettings.Effort.LOW),
                effort(k, effort, AgentSettings.Effort.MEDIUM),
                effort(k, effort, AgentSettings.Effort.HIGH),
                effort(k, effort, AgentSettings.Effort.EXTRA))));
    return out;
  }

  private static Node<Pad.Msg> effort(
      Kit<Pad.Msg> k, AgentSettings.Effort shown, AgentSettings.Effort e) {
    return k.segment(e.label(), e == shown, new Settings.SetEffort(e));
  }

  /**
   * Under the model fields: what is not saved yet, and Discard and Save beside it, only while the
   * fields differ from the saved settings; otherwise a quiet line saying they are saved. Save is
   * the page's one primary button.
   */
  private static Node<Pad.Msg> saveBar(Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var bar =
        o.changed()
            ? ui.row(
                k.text("Unsaved changes", Type.XS).color(t.mutedForeground()),
                ui.spacer(),
                k.button("Discard", new Settings.DiscardModel(), Kit.Variant.GHOST, Kit.Size.SM),
                k.button("Save", new Settings.SaveModel(), Kit.Variant.PRIMARY, Kit.Size.SM))
            : ui.row(k.text("Saved", Type.XS).color(t.mutedForeground()));
    return bar.gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(12))
        .padding(Insets.symmetric(0, t.space(6)));
  }

  /** The model's field and the service's list of models under it, narrowed by what is typed. */
  private static Node<Pad.Msg> models(Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = o.draft();
    var list = o.models();
    var field =
        ui.row(
                k.input(
                        d.model(),
                        d.provider() == AgentSettings.Provider.CODEX
                            ? "Codex's default"
                            : d.provider() == AgentSettings.Provider.CLAUDE_CODE
                                ? "Claude Code's default"
                                : d.provider() == AgentSettings.Provider.OPENCODE
                                    ? "OpenCode's default"
                                    : "model name",
                        Settings.ModelName::new,
                        Kit.Size.DEFAULT)
                    .grow(1),
                k.button(
                    list.loading()
                        ? "Loading…"
                        : list.entries().isEmpty() ? "Load models" : "Reload",
                    new Settings.LoadModels(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.DEFAULT))
            .gap(t.space(2))
            .align(Align.CENTER);
    if (list.entries().isEmpty()) {
      var chips = new ArrayList<Node.Keyed<Pad.Msg>>();
      if (Services.of(d.provider(), d.baseUrl()).isEmpty()) {
        for (var name : Settings.suggestions(d.provider())) {
          chips.add(
              k.segment(name, name.equals(d.model()), new Settings.ModelName(name)).key(name));
        }
      }
      var note =
          list.loading()
              ? "Asking " + d.host() + " for its models…"
              : !list.error().isEmpty() ? "Could not list the models: " + list.error() : "";
      var parts = new ArrayList<Node.Keyed<Pad.Msg>>(List.of(field.key("field")));
      if (!chips.isEmpty()) {
        parts.add(ui.row(chips).gap(t.space(1.5f)).key("chips"));
      }
      if (!note.isEmpty()) {
        parts.add(
            k.text(note, Type.XS)
                .color(list.error().isEmpty() ? t.mutedForeground() : t.destructive())
                .key("note"));
      }
      return ui.column(parts).gap(t.space(2));
    }
    int usable = (int) list.entries().stream().filter(Catalog.Entry::usable).count();
    var shown = list.matching(d.model());
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var e : shown) {
      rows.add(modelRow(e, e.id().equals(d.model().strip()), k).key(e.id()));
    }
    var count =
        list.entries().size()
            + " models"
            + (usable < list.entries().size() ? ", " + usable + " Lotuspad can run" : "")
            + (shown.size() < list.entries().size()
                ? ". Showing " + shown.size() + ": type to narrow."
                : ".");
    return ui.column(
            field,
            k.text(count, Type.XS).color(t.mutedForeground()),
            ui.column(rows).gap(t.space(0.5f)))
        .gap(t.space(2));
  }

  /**
   * A model of the list: its id, its name and how much it reads; greyed when Lotuspad cannot run
   * it.
   */
  private static Node.Box<Pad.Msg> modelRow(Catalog.Entry e, boolean chosen, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var ink = e.usable() ? t.foreground() : t.mutedForeground();
    var detail = e.usable() ? context(e.context()) : "Needs an API Lotuspad does not speak yet";
    var row =
        k.item(
            Kit.Size.SM,
            chosen,
            List.of(
                k.text(e.id(), Type.XS).fontFamily(t.fonts().mono()).color(ink).noWrap(),
                ui.row(
                        k.text(e.name().equals(e.id()) ? "" : e.name(), Type.XS)
                            .color(t.mutedForeground()))
                    .grow(1)
                    .giveUp(2),
                ui.row(k.text(detail, Type.XS).color(t.mutedForeground()).noWrap()).giveUp(1)));
    return e.usable() ? row.onPress(new Settings.UseModel(e)) : row;
  }

  /** {@code 1048576} as {@code 1M}, {@code 200000} as {@code 200K}; {@code ""} for unknown. */
  static String context(int tokens) {
    if (tokens <= 0) {
      return "";
    }
    if (tokens >= 1_000_000) {
      var m = tokens / 1_000_000.0;
      return (m == Math.floor(m) || tokens % 1_048_576 == 0
              ? String.valueOf((int) Math.round(m))
              : String.format(Locale.ROOT, "%.1f", m))
          + "M";
    }
    return Math.round(tokens / 1000.0) + "K";
  }

  private static List<Node<Pad.Msg>> agentSection(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var p = m.prefs();
    var a = p.agent();
    var patterns = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var pattern : a.allowedCommands()) {
      patterns.add(
          k.framed(
                  ui.row(
                          k.icon(Icons.TERMINAL, 14),
                          k.text(pattern, Type.SM)
                              .fontFamily(t.fonts().mono())
                              .color(t.foreground())
                              .grow(1),
                          k.iconButton(Icons.X, new Settings.RemovePattern(pattern), Kit.Size.XS))
                      .gap(t.space(2))
                      .align(Align.CENTER),
                  Kit.Size.DEFAULT)
              .key(pattern));
    }
    var add =
        ui.row(
                k.input(
                        o.pattern(),
                        "mvn test  ·  git *  ·  edit:src/**  ·  fetch:*.python.org",
                        Settings.PatternDraft::new,
                        Kit.Size.DEFAULT)
                    .grow(1)
                    .onKey("enter", new Settings.AddPattern()),
                k.button("Add", new Settings.AddPattern(), Kit.Variant.SECONDARY, Kit.Size.DEFAULT))
            .gap(t.space(2))
            .align(Align.CENTER);
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(
        block(
            k,
            "Allowed without asking",
            "Commands: exact, or a beginning followed by *; chained commands (&&, ;, |) run only if"
                + " every part is listed. Files: edit:src/** or edit:README.md. Sites:"
                + " fetch:docs.python.org or fetch:*.mozilla.org. \"Always allow\" on a request"
                + " adds these.",
            ui.column(ui.column(patterns).gap(t.space(1.5f)), add).gap(t.space(2))));
    out.addAll(webSearch(o, k));
    var at = a.compactAt();
    var model = m.harness().model();
    out.add(
        row(
            k,
            "Sum up strong models at",
            "Opus, GPT-5, a Pro model and the like read a long context well, but"
                + " each step of it costs most. "
                + (CompactAt.strong(model)
                    ? model + " counts as strong."
                    : "The model you use now does not count as strong."),
            shares(k, STRONG_SHARES, at.strong(), s -> new CompactAt(s, at.other()))));
    out.add(
        row(
            k,
            "Sum up other models at",
            "When the conversation fills this much of the model's window, a summary is made in the"
                + " background and offered in the chat; you choose whether the model reads it.",
            shares(k, OTHER_SHARES, at.other(), s -> new CompactAt(at.strong(), s))));
    return out;
  }

  /**
   * Which engine Lotuspad's own agent searches the web with and, for one that takes a key, where to
   * paste it: the key goes to the system's keyring, never to a settings file.
   */
  static List<Node<Pad.Msg>> webSearch(Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var search = o.saved().search();
    var engines = new ArrayList<Node<Pad.Msg>>();
    for (var e : AgentSettings.Search.values()) {
      engines.add(k.segment(e.label(), e == search, new Settings.SetSearch(e)));
    }
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(
        row(
            k,
            "Web search",
            "What web_search asks, for Lotuspad's own agent. DuckDuckGo needs no key; Brave Search"
                + " and Tavily answer more reliably with your key. Only the query is sent.",
            k.segmented(engines.get(0), engines.get(1), engines.get(2))));
    if (search.keyed()) {
      var typed = o.drafts().getOrDefault(Settings.SEARCH_KEY, "");
      out.add(
          block(
              k,
              search.label() + " key",
              "Kept in your system's keyring (or a file only you can read), not in"
                  + " agent.properties. Paste a key and press Keep; a new one replaces the old.",
              ui.row(
                      k.input(
                              typed,
                              search == AgentSettings.Search.TAVILY ? "tvly-…" : "BSA…",
                              s -> new Settings.Typed(Settings.SEARCH_KEY, s),
                              Kit.Size.DEFAULT)
                          .grow(1)
                          .onKey("enter", new Settings.SaveSearchKey()),
                      k.button(
                          "Keep",
                          new Settings.SaveSearchKey(),
                          Kit.Variant.SECONDARY,
                          Kit.Size.DEFAULT))
                  .gap(t.space(2))
                  .align(Align.CENTER)));
    }
    return out;
  }

  /** The shares offered for strong models. */
  static final List<Integer> STRONG_SHARES = List.of(25, 30, 40, 50, 60);

  /** The shares offered for the other models. */
  static final List<Integer> OTHER_SHARES = List.of(50, 60, 70, 80, 90);

  /**
   * A choice among {@code offered} percentages, with {@code chosen} among them even when it is not
   * offered.
   */
  private static Node<Pad.Msg> shares(
      Kit<Pad.Msg> k, List<Integer> offered, int chosen, IntFunction<CompactAt> pick) {
    var all = new TreeSet<>(offered);
    all.add(chosen);
    return k.segmented(
        all.stream()
            .map(s -> k.segment(s + "%", s == chosen, new Settings.SetCompactAt(pick.apply(s))))
            .toList());
  }

  private static List<Node<Pad.Msg>> appearance(
      Pad.Model m, Settings.Open o, Kit<Pad.Msg> k, Theme system) {
    var syntax = m.syntax().map(s -> s.name()).orElse("The theme's own");
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(block(k, "Theme", "Window and editor colours.", themes(m, o.shelf(), k, system)));
    out.add(
        block(
            k,
            "Extensions",
            "Themes from VS Code packages (.vsix), Lotuspad packages (.lotusext) or a folder,"
                + " kept in ~/.lotuspad/extensions.",
            extensions(o.shelf(), o.browse(), k)));
    out.add(
        row(
            k,
            "Syntax colours",
            "The theme's own, or open a TextMate .tmTheme or VS Code theme .json and run"
                + " Use Tab's Theme for Syntax Colours"
                + PadCommands.keyLabel("view.syntax-from-theme", m.keymap(), Platform.current())
                    .map(key -> " (" + key + ")")
                    .orElse("")
                + ".",
            k.text(syntax, Type.SM).color(k.theme().mutedForeground())));
    return out;
  }

  /**
   * The themes to choose from: one row each, with a preview of its page, text and primary colour,
   * and the import.
   */
  private static Node<Pad.Msg> themes(
      Pad.Model m, Settings.Shelf shelf, Kit<Pad.Msg> k, Theme system) {
    var ui = k.ui();
    var t = k.theme();
    var choice = m.prefs().selectedTheme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    var auto = Look.modern(system.darkMode());
    rows.add(
        themeRow(
                k,
                auto,
                "Follow system",
                "Light Modern or Dark Modern",
                choice instanceof ThemeChoice.Auto,
                new Settings.SetTheme(ThemeChoice.AUTO))
            .key("auto"));
    for (var look : Look.bundled()) {
      rows.add(
          themeRow(
                  k,
                  look,
                  look.name(),
                  "",
                  choice instanceof ThemeChoice.Bundled(var id) && id.equals(look.id()),
                  new Settings.SetTheme(new ThemeChoice.Bundled(look.id())))
              .key(look.id()));
    }
    for (var offer : shelf.themes()) {
      var c = offer.choice();
      rows.add(
          themeRow(
                  k,
                  offer.look(),
                  c.label(),
                  offer.extension().equals(c.label()) ? "" : offer.extension(),
                  choice.equals(c),
                  new Settings.SetTheme(c))
              .key("ext:" + c.extension() + ":" + c.label()));
    }
    if (choice instanceof ThemeChoice.Installed c && shelf.offer(c).isEmpty()) {
      var look = m.imported();
      rows.add(
          themeRow(
                  k,
                  look.orElseGet(() -> Look.modern(t.darkMode())),
                  c.label(),
                  look.isPresent() ? "" : "Reading…",
                  true,
                  new Settings.SetTheme(choice))
              .key("installed"));
    }
    if (choice instanceof ThemeChoice.Imported(var file)) {
      var look = m.imported();
      rows.add(
          themeRow(
                  k,
                  look.orElseGet(() -> Look.modern(t.darkMode())),
                  look.map(Look::name).orElse(file.getFileName().toString()),
                  look.isPresent() ? "Imported from " + file : "Reading " + file + "…",
                  true,
                  new Settings.SetTheme(choice))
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
                k.button(
                    "Import VS Code theme…",
                    new Settings.ImportTheme(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM),
                ui.spacer()))
        .gap(t.space(2.5f));
  }

  /**
   * The installed extensions: one row each, its name, version and what it gives, with Remove; then
   * the install buttons and any extension that could not be read.
   */
  private static Node<Pad.Msg> extensions(
      Settings.Shelf shelf, Settings.Browse browse, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var i : shelf.listed().installed()) {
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
                  k.button(
                      "Remove",
                      new Alerts.Ask(
                          new Alerts.Alert(
                              "Remove this extension?",
                              "Its files are deleted; you can install it again.",
                              "Remove",
                              new Settings.UninstallExtension(i.entry().id()))),
                      Kit.Variant.GHOST,
                      Kit.Size.SM))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
              .key(i.entry().id()));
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
    var problems = shelf.listed().problems();
    for (int n = 0; n < problems.size(); n++) {
      parts.add(k.text(problems.get(n), Type.XS).color(t.destructive()).key("problem-" + n));
    }
    parts.add(
        ui.row(
                k.button(
                    "Install Extension…",
                    new Settings.InstallExtension(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM),
                k.button(
                    "Install from Folder…",
                    new Settings.InstallExtensionFolder(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                browse.shown()
                    ? ui.spacer()
                    : k.button(
                        "Find Themes on Open VSX…",
                        new Settings.BrowseGallery(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM),
                ui.spacer())
            .gap(t.space(2))
            .key("install"));
    if (browse.shown()) {
      parts.add(gallery(shelf, browse, k).key("gallery"));
    }
    return ui.column(parts).gap(t.space(2.5f));
  }

  /**
   * The registry search: its field, then what it found, each with Install, Update or Installed; a
   * line while it runs, when it failed and when nothing matched.
   */
  private static Node<Pad.Msg> gallery(
      Settings.Shelf shelf, Settings.Browse browse, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    if (browse.detail().isPresent()) {
      return detail(shelf, browse, browse.detail().get(), k);
    }
    var field =
        k.input(
            browse.query(), "Search themes on Open VSX", Settings.BrowseTyped::new, Kit.Size.SM);
    var body =
        browse
            .found()
            .map(r ->
                r.fold(
                    found ->
                        found.isEmpty()
                            ? (Node<Pad.Msg>)
                                k.text(
                                        "No colour themes match \""
                                            + browse.query().strip()
                                            + "\".",
                                        Type.SM)
                                    .color(t.mutedForeground())
                            : listings(shelf, browse, found, k),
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

  private static Node<Pad.Msg> listings(
      Settings.Shelf shelf, Settings.Browse browse, List<Gallery.Listing> found, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows =
        ui.each(
            found,
            Gallery.Listing::id,
            l -> {
              var action = installAction(shelf, browse, l, k);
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
                      .radius(t.radiusSm())
                      .onPress(new Settings.ShowListing(l)));
            });
    return ui.column(rows)
        .padding(Insets.all(t.space(1)))
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.card())
        .clip();
  }

  /** Install, Update, Installed or Installing… for {@code l}, as what is installed says. */
  private static Node<Pad.Msg> installAction(
      Settings.Shelf shelf, Settings.Browse browse, Gallery.Listing l, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var have = shelf.listed().get(l.id()).map(i -> i.entry().version());
    if (browse.installing().contains(l.id())) {
      return ui.row(
              k.spinner(14, t.mutedForeground()),
              k.text("Installing…", Type.XS).color(t.mutedForeground()).noWrap())
          .gap(t.space(1.5f))
          .align(Align.CENTER);
    }
    if (have.filter(v -> v.compareTo(l.version()) >= 0).isPresent()) {
      return k.text("Installed", Type.XS).color(t.mutedForeground()).noWrap();
    }
    return k.button(
        have.isPresent() ? "Update" : "Install",
        new Settings.InstallListing(l),
        Kit.Variant.OUTLINE,
        Kit.Size.SM);
  }

  /**
   * One listing closely: its name, publisher, version, downloads and install button; its tags,
   * licence and source; each of its themes drawn as a small editor in its colours (a press installs
   * it and puts that theme on); then its README.
   */
  private static Node<Pad.Msg> detail(
      Settings.Shelf shelf, Settings.Browse browse, Settings.Detail d, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var l = d.listing();
    var info =
        d.details()
            .flatMap(r ->
                r instanceof Result.Ok<Gallery.Details>(var v)
                    ? Optional.of(v)
                    : Optional.<Gallery.Details>empty());
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(
                k.button(
                    "All Results", new Settings.CloseListing(), Kit.Variant.GHOST, Kit.Size.SM),
                ui.spacer())
            .key("back"));
    var facts = new ArrayList<String>();
    facts.add(l.namespace());
    facts.add(l.version().toString());
    facts.add(downloads(l.downloads()));
    info.filter(Gallery.Details::verified).ifPresent(i -> facts.add("verified publisher"));
    info.map(Gallery.Details::published)
        .filter(p -> p.length() >= 10)
        .ifPresent(p -> facts.add(p.substring(0, 10)));
    info.map(Gallery.Details::size).filter(n -> n > 0).ifPresent(n -> facts.add(bytes(n)));
    parts.add(
        ui.row(
                ui.column(
                        k.text(l.title(), Type.LG)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground()),
                        k.text(String.join(" · ", facts), Type.XS).color(t.mutedForeground()))
                    .gap(t.space(1))
                    .grow(1)
                    .clip(),
                installAction(shelf, browse, l, k))
            .gap(t.space(3))
            .align(Align.CENTER)
            .key("head"));
    if (!l.description().isEmpty()) {
      parts.add(k.text(l.description(), Type.SM).color(t.foreground()).key("about"));
    }
    info.ifPresent(i -> {
      var chips = new ArrayList<Node<Pad.Msg>>();
      for (var tag : i.tags()) {
        chips.add(
            ui.row(k.text(tag, Type.XS).color(t.mutedForeground()).noWrap())
                .padding(Insets.symmetric(t.space(0.5f), t.space(2)))
                .radius(t.radiusSm())
                .background(t.muted()));
      }
      if (!chips.isEmpty()) {
        parts.add(ui.row(nodes(chips)).gap(t.space(1.5f)).wraps().key("tags"));
      }
      var links = new ArrayList<Node<Pad.Msg>>();
      if (!i.repository().isEmpty()) {
        links.add(
            k.button("Source", new Code.OpenLink(i.repository()), Kit.Variant.GHOST, Kit.Size.SM));
      }
      if (!i.license().isEmpty()) {
        links.add(k.text("Licence: " + i.license(), Type.XS).color(t.mutedForeground()));
      }
      if (!links.isEmpty()) {
        links.add(ui.spacer());
        parts.add(ui.row(nodes(links)).gap(t.space(3)).align(Align.CENTER).key("links"));
      }
    });
    d.details()
        .filter(r -> r instanceof Result.Err)
        .ifPresent(r ->
            parts.add(
                k.text(
                        "Open VSX could not say more: "
                            + ((Result.Err<Gallery.Details>) r).message(),
                        Type.XS)
                    .color(t.destructive())
                    .key("details-failed")));
    parts.add(
        k.text("Themes", Type.SM)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.foreground())
            .key("themes-title"));
    parts.add(
        d.previews()
            .map(r ->
                r.fold(
                    previews ->
                        previews.isEmpty()
                            ? (Node<Pad.Msg>)
                                k.text("It gives no colour theme.", Type.SM)
                                    .color(t.mutedForeground())
                            : ui.row(
                                    nodes(
                                        previews.stream()
                                            .map(p -> (Node<Pad.Msg>) themeCard(k, l, p))
                                            .toList()))
                                .gap(t.space(3))
                                .wraps(),
                    e ->
                        k.text("Its themes could not be read: " + e, Type.SM)
                            .color(t.destructive())))
            .orElseGet(() ->
                ui.row(
                        k.spinner(14, t.mutedForeground()),
                        k.text("Reading its themes…", Type.SM).color(t.mutedForeground()))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .key("themes"));
    info.filter(i -> !i.readme().isEmpty())
        .ifPresent(i -> {
          var look =
              new MarkdownView.Look(
                  Type.SM,
                  (f, n) ->
                      ui.column(
                              k.text(f.text(), Type.XS)
                                  .fontFamily(t.fonts().mono())
                                  .color(t.foreground()))
                          .padding(Insets.all(t.space(2)))
                          .radius(t.radiusSm())
                          .background(t.muted()),
                  Code.OpenLink::new);
          parts.add(
              k.text("Details", Type.SM)
                  .fontWeight(FontWeight.SEMI_BOLD)
                  .color(t.foreground())
                  .key("readme-title"));
          parts.add(
              MarkdownView.blocks(i.readme(), look, k)
                  .gap(t.space(2))
                  .padding(Insets.all(t.space(4)))
                  .radius(t.radiusLg())
                  .border(1, t.border())
                  .background(t.card())
                  .clip()
                  .key("readme"));
        });
    if (d.details().isEmpty()) {
      parts.add(
          ui.row(
                  k.spinner(14, t.mutedForeground()),
                  k.text("Asking Open VSX…", Type.XS).color(t.mutedForeground()))
              .gap(t.space(2))
              .align(Align.CENTER)
              .key("asking"));
    }
    return ui.column(parts).gap(t.space(3));
  }

  private static final String[][] SAMPLE = {
    {"keyword", "function "},
    {"entity.name.function", "greet"},
    {"", "("},
    {"variable.parameter", "name"},
    {"", ") {"},
    {"\n", ""},
    {"comment", "  // say hello"},
    {"\n", ""},
    {"keyword", "  return "},
    {"string", "`Hello, ${name}`"},
    {"", ";"},
    {"\n", ""},
    {"", "}"},
    {"\n", ""},
    {"keyword", "const "},
    {"variable", "answer"},
    {"", " = "},
    {"constant.numeric", "42"},
    {"", ";"},
  };

  /**
   * A theme as a small editor in its own colours, its name and kind under it; a press installs and
   * uses it.
   */
  private static Node.Box<Pad.Msg> themeCard(Kit<Pad.Msg> k, Gallery.Listing l, Gallery.Preview p) {
    var ui = k.ui();
    var t = k.theme();
    var look = p.look();
    var th = look.theme();
    var lines = new ArrayList<Node<Pad.Msg>>();
    var line = new ArrayList<Node<Pad.Msg>>();
    for (var part : SAMPLE) {
      if (part[0].equals("\n")) {
        lines.add(ui.row(nodes(line)));
        line = new ArrayList<>();
        continue;
      }
      var color =
          part[0].isEmpty()
              ? th.foreground()
              : look.syntax().style(part[0]).color().orElse(th.foreground());
      line.add(k.text(part[1], Type.XS).fontFamily(t.fonts().mono()).color(color).noWrap());
    }
    lines.add(ui.row(nodes(line)));
    var bar =
        ui.row(
                ui.row()
                    .size(t.space(1.5f), t.space(1.5f))
                    .radius(t.space(1))
                    .background(th.primary()),
                ui.row()
                    .size(t.space(10), t.space(1))
                    .radius(t.space(0.5f))
                    .background(th.mutedForeground()),
                ui.spacer())
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), t.space(2.5f)))
            .background(th.muted());
    var code = ui.column(nodes(lines)).gap(t.space(0.5f)).padding(Insets.all(t.space(2.5f)));
    var picture =
        ui.column(bar, code)
            .width(t.space(66))
            .radius(t.radiusSm())
            .background(th.background())
            .border(1, Colors.mix(th.background(), th.foreground(), 0.2))
            .clip();
    var kind =
        switch (p.theme().ui()) {
          case LIGHT -> "Light";
          case DARK -> "Dark";
          case HIGH_CONTRAST_DARK -> "High contrast dark";
          case HIGH_CONTRAST_LIGHT -> "High contrast light";
        };
    var caption =
        ui.row(
                k.text(p.theme().label(), Type.SM).color(t.foreground()).keepEnd().grow(1),
                k.text(kind, Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(2))
            .align(Align.CENTER);
    return k.quiet(
        ui.column(picture, caption)
            .gap(t.space(1.5f))
            .padding(Insets.all(t.space(1.5f)))
            .radius(t.radiusLg())
            .onPress(new Settings.InstallListing(l, p.theme().label())));
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  private static Node<Pad.Msg>[] nodes(List<Node<Pad.Msg>> list) {
    return list.toArray(new Node[0]);
  }

  private static String bytes(long n) {
    return n >= 1 << 20
        ? String.format(Locale.ROOT, "%.1f MB", n / (double) (1 << 20))
        : String.format(Locale.ROOT, "%d KB", Math.max(1, n >> 10));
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
  static Node.Box<Pad.Msg> themeRow(
      Kit<Pad.Msg> k, Look look, String name, String about, boolean chosen, Pad.Msg onPress) {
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
    var parts = new ArrayList<Node<Pad.Msg>>();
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

  // ---- language servers
  // ------------------------------------------------------------------------------

  /**
   * Every language Lotuspad has a server for: what serves it now, and what can be done: install,
   * update or remove the server Lotuspad keeps itself (Java, Scala and Kotlin are built in), choose
   * it or the one on the {@code PATH}, or copy the command that installs one by hand.
   */
  private static List<Node<Pad.Msg>> servers(Pad.Model m, Kit<Pad.Msg> k) {
    var servers = m.code().servers();
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(
        row(
            k,
            "Install built-in servers automatically",
            "Java, Scala and Kotlin work with nothing installed: when one of their files opens and"
                + " no server is found, Lotuspad downloads one into ~/.lotuspad/servers and starts"
                + " it with its own Java.",
            k.toggle(
                servers.inventory().autoInstall(),
                new Servers.SetAuto(!servers.inventory().autoInstall()),
                "Install built-in servers automatically")));
    var rows = Servers.rows(servers, Platform.current());
    if (rows.isEmpty()) {
      out.add(k.text("Looking at what is installed…", Type.SM).color(k.theme().mutedForeground()));
    }
    for (var r : rows) {
      out.add(serverRow(r, k));
    }
    return out;
  }

  private static Node<Pad.Msg> serverRow(Servers.Row r, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var buttons = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var a : r.actions()) {
      switch (a) {
        case INSTALL ->
            buttons.add(
                k.button("Install", new Servers.Install(r.id()), Kit.Variant.SECONDARY, Kit.Size.SM)
                    .key("install"));
        case UPDATE ->
            buttons.add(
                k.button("Update", new Servers.Install(r.id()), Kit.Variant.SECONDARY, Kit.Size.SM)
                    .key("update"));
        case REMOVE ->
            buttons.add(
                k.button(
                        "Remove",
                        new Alerts.Ask(
                            new Alerts.Alert(
                                "Remove this language server?",
                                "Its files are deleted; Lotuspad fetches it again when you ask.",
                                "Remove",
                                new Servers.Remove(r.id()))),
                        Kit.Variant.GHOST,
                        Kit.Size.SM)
                    .key("remove"));
        case COPY ->
            buttons.add(
                k.button(
                        "Copy command",
                        new Menus.Copy(r.command().orElse("")),
                        Kit.Variant.GHOST,
                        Kit.Size.SM)
                    .key("copy"));
      }
    }
    var tone = r.busy() ? t.foreground() : r.ok() ? t.foreground() : t.mutedForeground();
    var head =
        ui.row(
                k.text(r.title(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .noWrap(),
                k.text(r.server(), Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(2))
            .align(Align.CENTER);
    var mark =
        r.busy()
            ? k.spinner(14, t.info())
            : r.ok() ? k.icon(Icons.CHECK, 14) : ui.row().size(14, 14);
    var status =
        ui.row(
                mark,
                k.text(r.status(), Type.XS)
                    .color(r.status().startsWith("Could not") ? t.destructive() : tone))
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    var body = new ArrayList<Node.Keyed<Pad.Msg>>();
    body.add(head.key("head"));
    body.add(status.key("status"));
    if (!r.detail().isEmpty()) {
      body.add(k.text(r.detail(), Type.XS).color(t.mutedForeground()).key("detail"));
    }
    r.command()
        .ifPresent(c ->
            body.add(
                k.text(c, Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(t.mutedForeground())
                    .key("command")));
    if (r.choice()) {
      body.add(
          k.segmented(
                  k.segment(
                      "Automatic",
                      r.source() == ServerConfig.Source.AUTO,
                      new Servers.Choose(r.id(), ServerConfig.Source.AUTO),
                      Kit.Size.XS),
                  k.segment(
                      "Use the one on PATH",
                      r.source() == ServerConfig.Source.PATH,
                      new Servers.Choose(r.id(), ServerConfig.Source.PATH),
                      Kit.Size.XS),
                  k.segment(
                      "Use managed",
                      r.source() == ServerConfig.Source.MANAGED,
                      new Servers.Choose(r.id(), ServerConfig.Source.MANAGED),
                      Kit.Size.XS))
              .key("choice"));
    }
    return ui.column(
            ui.row(ui.column(body).gap(t.space(1.5f)).grow(1), ui.row(buttons).gap(t.space(1)))
                .gap(t.space(4))
                .padding(Insets.symmetric(t.space(3), 0)),
            k.separator())
        .key("server-" + r.id());
  }

  private static Node<Pad.Msg> segments(Kit<Pad.Msg> k, List<Node<Pad.Msg>> parts) {
    return switch (parts.size()) {
      case 5 -> k.segmented(parts.get(0), parts.get(1), parts.get(2), parts.get(3), parts.get(4));
      case 4 -> k.segmented(parts.get(0), parts.get(1), parts.get(2), parts.get(3));
      default -> k.segmented(parts.getFirst());
    };
  }
}
