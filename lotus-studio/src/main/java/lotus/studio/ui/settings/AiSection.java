package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;

/**
 * The AI section's own rows, under its settings: how the chosen provider stands on this machine. A
 * service reached by a key shows the key kept (masked), with Connect or Change key, which opens the
 * dialog that takes one ({@link KeyDialog}), and Forget; a command line shows whether it is
 * installed (with an Install button that runs its install line in a terminal) and the account it is
 * signed in with (with Sign in; OpenCode's in the browser, with a row to give it a provider's own
 * key). Pure view of {@link SettingsPage.AiPage}.
 */
public final class AiSection {

  private AiSection() {}

  /** The rows for the provider the settings name now. */
  static List<Node<Message>> section(Studio s, SettingsPage page, Kit<Message> k) {
    var p = Model.of(s.inUse()).provider();
    var ai = page.ai();
    var known = ai.of(p);
    boolean asking = ai.asking().contains(p);
    var rows = new ArrayList<Node<Message>>();
    if (Access.commandLine(p)) {
      rows.addAll(program(p, known.orElse(null), asking, k));
    } else {
      rows.addAll(keyed(p, known.orElse(null), asking, k));
    }
    if (!asking) {
      var current = Model.of(s.inUse()).model();
      var listed = known.map(Access::models).orElse(List.of());
      if (!listed.isEmpty()) {
        rows.add(models(p, listed, false, current, k));
      } else if (!Access.suggested(p).isEmpty()) {
        rows.add(models(p, Access.suggested(p), true, current, k));
      }
    }
    return List.of(Actions.heading(k, Access.name(p), false), Actions.card(k, rows));
  }

  /**
   * The models the provider lists, or those the page suggests while it lists none, as a select: the
   * one in use and a chevron, a press opening the menu of every model ({@link #modelChoices}). A
   * command line also offers its own default, an empty Model.
   */
  private static Node<Message> models(
      AgentSettings.Provider p,
      List<String> models,
      boolean suggested,
      String current,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var shown =
        current.isBlank() ? (Access.commandLine(p) ? "Default" : "Choose a model") : current;
    var m = k.metrics(Kit.Size.SM);
    var select =
        k.quiet(
            ui.row(
                    k.text(shown, Type.XS)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.foreground())
                        .maxLines(1)
                        .noWrap()
                        .giveUp(1),
                    k.icon(Icons.CHEVRON_DOWN, 13))
                .gap(t.space(1.5f))
                .align(Align.CENTER)
                .height(m.height())
                .padding(Insets.symmetric(0, t.space(2)))
                .radius(m.radius())
                .border(1, t.border())
                .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.ModelChoice(), at))
                .label("Model: " + shown));
    var says =
        suggested
            ? "Suggested; "
                + (Access.commandLine(p)
                    ? Access.name(p) + " names its own once asked."
                    : "with a key saved, " + Access.name(p) + "'s own list.")
            : models.size()
                + " offered by "
                + Access.name(p)
                + (p == AgentSettings.Provider.OPENCODE ? ", as provider/model" : "")
                + "; another can be typed in the Model field.";
    return SettingsView.row(k, "Models", says, select);
  }

  /**
   * The rows of the model select: the provider's listed models, else its suggested ones, a command
   * line's own default first, the one in use checked (kept even when the list lacks it); picking
   * one names it in the Model setting.
   */
  public static List<MenuEntry<Message>> modelChoices(Studio s) {
    var p = Model.of(s.inUse()).provider();
    return modelChoices(
        s, s.settingsPage().flatMap(page -> page.ai().of(p)).map(Access::models).orElse(List.of()));
  }

  /**
   * The rows of the composer's model menu: as {@link #modelChoices(Studio)} with the models {@code
   * menu} holds, a line saying the provider is asked while it holds none.
   */
  public static List<MenuEntry<Message>> modelChoices(Studio s, ContextMenu.ComposerModel menu) {
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header(Access.name(menu.provider())));
    if (menu.listed().isEmpty()) {
      out.add(
          MenuEntry.<Message>item("Asking for its models…", new MenuMessage.Close())
              .enabled(false));
    }
    out.addAll(modelChoices(s, menu.listed().orElse(List.of())));
    return out;
  }

  private static List<MenuEntry<Message>> modelChoices(Studio s, List<String> listed) {
    var inUse = Model.of(s.inUse());
    var p = inUse.provider();
    var current = inUse.model();
    var models = new LinkedHashSet<String>();
    if (Access.commandLine(p)) {
      models.add("");
    }
    models.addAll(listed.isEmpty() ? Access.suggested(p) : listed);
    if (!current.isBlank()) {
      models.add(current);
    }
    var out = new ArrayList<MenuEntry<Message>>();
    for (var id : models) {
      out.add(
          MenuEntry.item(
                  id.isEmpty() ? "Default" : id, (Message) new SettingsMessage.Set(Model.MODEL, id))
              .checked(id.equals(current)));
    }
    return out;
  }

  private static List<Node<Message>> program(
      AgentSettings.Provider p, Access a, boolean asking, Kit<Message> k) {
    var name = Access.name(p);
    var out = new ArrayList<Node<Message>>();
    if (a == null || asking) {
      out.add(
          SettingsView.row(
              k,
              "Program",
              asking ? "Looking for " + name + "…" : name + " has not been looked for yet.",
              check(p, k)));
      return out;
    }
    if (!a.installed()) {
      out.add(
          SettingsView.row(
              k,
              "Program",
              name + " is not installed. Install it with: " + Access.install(p),
              k.ui()
                  .row(
                      Actions.button(
                          k, Icons.ARROW_DOWN, "Install", (Message) new AiMessage.Install(p)),
                      check(p, k))
                  .gap(k.theme().space(1))));
      return out;
    }
    out.add(
        SettingsView.row(
            k,
            "Program",
            name
                + " is installed; requests run on it, with the model above or, left empty, its"
                + " own default.",
            check(p, k)));
    if (p == AgentSettings.Provider.OPENCODE) {
      out.addAll(openCode(a, k));
      return out;
    }
    out.add(
        SettingsView.row(
            k,
            "Account",
            a.account().isBlank() ? name + " did not say." : a.account(),
            Actions.button(k, Icons.ARROW_RIGHT, "Sign in", (Message) new AiMessage.SignIn(p))));
    return out;
  }

  /**
   * OpenCode's account, signed in through its own server with the page in the browser, and the
   * providers' own keys it can keep, given in a terminal.
   */
  private static List<Node<Message>> openCode(Access a, Kit<Message> k) {
    var p = AgentSettings.Provider.OPENCODE;
    boolean in = a.account().startsWith("Signed in");
    var said = a.account().isBlank() ? "OpenCode did not say" : a.account();
    return List.of(
        SettingsView.row(
            k,
            "Account",
            said
                + ". OpenCode's own server runs the agent with its own tools and signs in by"
                + " itself, with your OpenCode Console account: the page opens in your browser,"
                + " and Lotus Studio never sees the account's keys. OpenCode reads its own MCP"
                + " servers and skills.",
            Actions.button(
                k,
                Icons.ARROW_RIGHT,
                in ? "Sign in again" : "Sign in to OpenCode",
                (Message) new AiMessage.SignIn(p))),
        SettingsView.row(
            k,
            "Providers",
            "OpenCode can also run on your own key for Anthropic, OpenAI and others, kept by"
                + " OpenCode: "
                + Access.signIn(p)
                + ", in a terminal.",
            Actions.button(
                k, Icons.PLUS, "Add a provider", (Message) new AiMessage.OpenCodeProviders())));
  }

  private static List<Node<Message>> keyed(
      AgentSettings.Provider p, Access a, boolean asking, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node<Message>>();
    var state = asking ? "Checking…" : a == null ? "Not checked yet." : a.account() + ".";
    out.add(SettingsView.row(k, "Status", state, check(p, k)));
    var kept = a != null && !a.key().isEmpty();
    var buttons = new ArrayList<Node.Keyed<Message>>();
    if (kept) {
      buttons.add(
          Actions.button(k, Icons.TRASH, "Forget", (Message) new AiMessage.ForgetKey(p))
              .key("forget"));
    }
    buttons.add(
        Actions.button(
                k,
                kept ? Icons.PENCIL : Icons.PLUS,
                kept ? "Change key" : "Connect",
                (Message) new AiMessage.Connect(p))
            .key("connect"));
    out.add(
        SettingsView.row(
            k,
            "API key",
            (kept ? "Kept: " + a.key() + ", in" : "None kept yet. A key is kept in")
                + " ~/.lotus-studio/agent.properties, readable by you only; "
                + KeyDialog.variable(p)
                + " in the environment wins over it.",
            ui.row(buttons).gap(t.space(1.5f)).align(Align.CENTER)));
    return out;
  }

  private static Node<Message> check(AgentSettings.Provider p, Kit<Message> k) {
    return Actions.button(k, Icons.REFRESH, "Check again", (Message) new AiMessage.Check(p));
  }
}
