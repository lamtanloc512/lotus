package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.settings.SettingsPage;

/**
 * The AI section's own rows, under its settings: how the chosen provider stands on this machine. A
 * service reached by a key shows the key kept (masked), a field to paste another and buttons to
 * save or forget it; a command line shows whether it is installed (with an Install button that runs
 * its install line in a terminal) and the account it is signed in with (with Sign in). Pure view of
 * {@link SettingsPage.AiPage}.
 */
final class AiSection {

  private AiSection() {}

  /** The rows for the provider the settings name now. */
  static List<Node<Message>> section(Studio s, SettingsPage page, Kit<Message> k) {
    var p = Model.of(s.inUse()).provider();
    var ai = page.ai();
    var known = ai.of(p);
    boolean asking = ai.asking().contains(p);
    var out = new ArrayList<Node<Message>>();
    out.add(heading(Access.name(p), k));
    if (Access.commandLine(p)) {
      out.addAll(program(p, known.orElse(null), asking, k));
    } else {
      out.addAll(keyed(p, known.orElse(null), asking, ai.key(), k));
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
                      k.button(
                          "Install",
                          (Message) new AiMessage.Install(p),
                          Kit.Variant.SECONDARY,
                          Kit.Size.SM),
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
    out.add(
        SettingsView.row(
            k,
            "Account",
            a.account().isBlank() ? name + " did not say." : a.account(),
            k.button(
                "Sign in", (Message) new AiMessage.SignIn(p), Kit.Variant.SECONDARY, Kit.Size.SM)));
    return out;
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
    buttons.add(
        k.button("Save", (Message) new AiMessage.SaveKey(p), Kit.Variant.SECONDARY, Kit.Size.SM)
            .key("save"));
    if (a != null && !a.key().isEmpty()) {
      buttons.add(
          k.button("Forget", (Message) new AiMessage.ForgetKey(p), Kit.Variant.GHOST, Kit.Size.SM)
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
    return k.button(
        "Check again", (Message) new AiMessage.Check(p), Kit.Variant.GHOST, Kit.Size.SM);
  }

  private static Node<Message> heading(String provider, Kit<Message> k) {
    var t = k.theme();
    return k.ui()
        .column(
            k.text(provider, Type.XS).fontWeight(FontWeight.SEMI_BOLD).color(t.mutedForeground()))
        .padding(Insets.of(t.space(5), 0, t.space(1), 0));
  }
}
