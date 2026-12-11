package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;

/**
 * The AI section's own rows, under its settings: how the chosen provider stands on this machine. A
 * service reached by a key shows the key kept (masked), a field to paste another and buttons to
 * save or forget it; a command line shows whether it is installed (with an Install button that runs
 * its install line in a terminal) and the account it is signed in with (with Sign in; OpenCode's in
 * the browser, with a row to give it a provider's own key). Pure view of {@link
 * SettingsPage.AiPage}.
 */
final class AiSection {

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
      rows.addAll(keyed(p, known.orElse(null), asking, ai.key(), k));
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

  /** The most models offered as buttons; the rest are typed in the Model field. */
  static final int MOST = 40;

  /**
   * The models the provider lists, or those the page suggests while it lists none, one button each,
   * the one in use marked; a press names it in the Model setting. A command line also offers its
   * own default, an empty Model.
   */
  private static Node<Message> models(
      AgentSettings.Provider p,
      List<String> models,
      boolean suggested,
      String current,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var buttons = new ArrayList<Node.Keyed<Message>>();
    if (Access.commandLine(p)) {
      buttons.add(choice("Default", "", current.isBlank(), k).key("default"));
    }
    for (var id : Access.offered(models, current, MOST)) {
      buttons.add(choice(id, id, id.equals(current), k).key("m:" + id));
    }
    var more = models.size() - Math.min(models.size(), MOST);
    var says =
        suggested
            ? "Suggested; "
                + (Access.commandLine(p)
                    ? Access.name(p) + " names its own once asked."
                    : "with a key saved, " + Access.name(p) + "'s own list.")
                + " A press names it above."
            : "What "
                + Access.name(p)
                + " offers now"
                + (p == AgentSettings.Provider.OPENCODE ? ", as provider/model" : "")
                + "; a press names it above."
                + (more > 0 ? " " + more + " more: type the name in the Model field." : "");
    return SettingsView.block(k, "Models", says, ui.row(buttons).wraps().gap(t.space(1)));
  }

  private static Node.Box<Message> choice(String label, String value, boolean on, Kit<Message> k) {
    return k.button(
        label,
        (Message) new SettingsMessage.Set(Model.MODEL, value),
        on ? Kit.Variant.SECONDARY : Kit.Variant.GHOST,
        Kit.Size.XS);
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
      AgentSettings.Provider p, Access a, boolean asking, String typed, Kit<Message> k) {
    var name = Access.name(p);
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node<Message>>();
    var state =
        asking
            ? "Checking…"
            : a == null
                ? "Not checked yet."
                : a.key().isEmpty() ? a.account() + "." : a.account() + ": " + a.key() + ".";
    out.add(SettingsView.row(k, "Status", state, check(p, k)));
    var field =
        k.input(
                typed,
                p == AgentSettings.Provider.OPENAI ? "sk-…" : "sk-ant-…",
                v -> (Message) new AiMessage.TypeKey(v),
                Kit.Size.DEFAULT,
                name + " API key")
            .onKey("enter", (Message) new AiMessage.SaveKey(p));
    var buttons = new ArrayList<Node.Keyed<Message>>();
    buttons.add(Actions.button(k, "Save", (Message) new AiMessage.SaveKey(p)).key("save"));
    if (a != null && !a.key().isEmpty()) {
      buttons.add(
          Actions.button(k, Icons.TRASH, "Forget", (Message) new AiMessage.ForgetKey(p))
              .key("forget"));
    }
    out.add(
        SettingsView.block(
            k,
            "API key",
            "Paste a key for "
                + name
                + " and press Save. Kept in ~/.lotus-studio/agent.properties, readable by you"
                + " only; "
                + (p == AgentSettings.Provider.OPENAI ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY")
                + " in the environment wins over it.",
            ui.row(field.grow(1), ui.row(buttons).gap(t.space(1)))
                .gap(t.space(2))
                .align(Align.CENTER)));
    return out;
  }

  private static Node<Message> check(AgentSettings.Provider p, Kit<Message> k) {
    return Actions.button(k, Icons.REFRESH, "Check again", (Message) new AiMessage.Check(p));
  }
}
