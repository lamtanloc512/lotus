package lotus.studio.ui.settings;

import java.util.Optional;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;

/**
 * The dialog that takes a service's API key, over the Settings page: where it is (Connect › the
 * provider's key), what the key is for and where it is kept, the field, and Continue, which saves
 * it and shuts the dialog; Escape, the cross or a press beside it shuts it without saving. Pure
 * view.
 */
public final class KeyDialog {

  private KeyDialog() {}

  /** The dialog while a key is asked for, and nothing else. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.settingsPage()
        .flatMap(page -> page.ai().connecting().map(p -> dialog(p, page.ai().key(), k)));
  }

  /** What Escape does while the dialog is open: shut it; empty when it is not. */
  public static Optional<Message> escape(Studio s) {
    return s.settingsPage()
        .flatMap(page -> page.ai().connecting())
        .map(p -> (Message) new AiMessage.CloseConnect());
  }

  /** The variable whose key wins over the one kept, for {@code p}. */
  static String variable(AgentSettings.Provider p) {
    return p == AgentSettings.Provider.OPENAI ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY";
  }

  private static Node<Message> dialog(AgentSettings.Provider p, String typed, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var name = Access.name(p);
    var close =
        k.quiet(ui.row(k.icon(Icons.X, 16)).padding(t.space(1)).radius(t.radius()))
            .onPress((Message) new AiMessage.CloseConnect())
            .label("Close");
    var crumbs =
        ui.row(
                k.text("Connect", Type.SM).color(t.mutedForeground()),
                k.icon(Icons.CHEVRON_RIGHT, 14).color(t.mutedForeground()),
                k.icon(Icons.SPARKLES, 15).color(t.foreground()),
                k.text(name + " API key", Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground()),
                ui.row().grow(1),
                close)
            .gap(t.space(2))
            .align(Align.CENTER);
    var about =
        k.text(
                "Enter your "
                    + name
                    + " API key to use "
                    + name
                    + "'s models in Lotus Studio. It is kept in"
                    + " ~/.lotus-studio/agent.properties, readable by you only; "
                    + variable(p)
                    + " in the environment wins over it.",
                Type.SM)
            .color(t.mutedForeground());
    var field =
        k.input(
                typed,
                p == AgentSettings.Provider.OPENAI ? "sk-…" : "sk-ant-…",
                v -> (Message) new AiMessage.TypeKey(v),
                true,
                Kit.Size.DEFAULT,
                name + " API key")
            .onKey("enter", (Message) new AiMessage.SaveKey(p));
    var label =
        k.text(name + " API key", Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground());
    var go =
        k.button("Continue", (Message) new AiMessage.SaveKey(p), Kit.Variant.PRIMARY, Kit.Size.SM);
    var panel =
        ui.column(
                crumbs,
                about,
                ui.column(label, field).gap(t.space(2)),
                ui.row(ui.row().grow(1), go).padding(Insets.of(t.space(1), 0, 0, 0)))
            .gap(t.space(4))
            .padding(t.space(5))
            .width(t.space(124))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("escape", (Message) new AiMessage.CloseConnect());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress((Message) new AiMessage.CloseConnect());
    return k.modal(scrim, panel);
  }
}
