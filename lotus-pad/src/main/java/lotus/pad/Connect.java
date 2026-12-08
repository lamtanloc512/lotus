package lotus.pad;

import java.util.Objects;
import java.util.Optional;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * Asking for a model at the point of use (ADR 0106): an AI feature used with no model ready opens
 * the setup in a dialog that holds what the user was doing, and once a model is ready that action
 * runs. Nothing asks before then. Pure: the pending action is a message kept in the dialog.
 *
 * <p>Laws: a step that makes the agent ready while the dialog is open closes it, brings back the
 * dialog it covered and applies its pending action exactly once; closing it forgets the action and
 * brings back the covered dialog; a step that leaves the agent unready, or finds it ready already,
 * changes nothing here.
 */
final class Connect {

  private Connect() {}

  /**
   * The setup dialog: {@code then} applied once a model is ready, over {@code under}, the dialog it
   * covers, which comes back when it closes.
   */
  record Open(Optional<Pad.Msg> then, Optional<Harness.Dialog> under) implements Harness.Dialog {
    Open {
      Objects.requireNonNull(then, "then");
      Objects.requireNonNull(under, "under");
      if (under.filter(Open.class::isInstance).isPresent()) {
        throw new IllegalArgumentException("one setup dialog at a time");
      }
    }
  }

  /** Messages of the setup that live outside the harness. */
  sealed interface Msg extends Pad.Msg permits UseClaudeCode, ClaudeCodeChosen {}

  /** Run the agent on the Claude Code command line, which signs itself in. */
  record UseClaudeCode() implements Msg {}

  /** Claude Code was chosen and saved: its settings, or why not. */
  record ClaudeCodeChosen(Result<AgentSettings> settings) implements Msg {}

  /**
   * {@code m} asking for a model before {@code then}: the setup dialog over whatever dialog is
   * open, which it keeps. An open setup dialog takes the newer action.
   */
  static Next<Pad.Model, Pad.Msg> ask(Pad.Model m, Optional<Pad.Msg> then) {
    var h = m.harness();
    var under = h.dialog().flatMap(d -> d instanceof Open o ? o.under() : Optional.of(d));
    return Next.of(m.harness(h.dialog(Optional.of(new Open(then, under)))));
  }

  /** {@code m} asking for a model before {@code then}. */
  static Next<Pad.Model, Pad.Msg> ask(Pad.Model m, Pad.Msg then) {
    return ask(m, Optional.of(then));
  }

  /** Whether the setup dialog is open in {@code m}. */
  static boolean asking(Pad.Model m) {
    return m.harness().dialog().filter(Open.class::isInstance).isPresent();
  }

  /** {@code m} with the setup dialog closed and its action forgotten, the covered dialog back. */
  static Pad.Model closed(Pad.Model m) {
    var h = m.harness();
    return h.dialog()
        .filter(Open.class::isInstance)
        .map(d -> m.harness(h.dialog(((Open) d).under())))
        .orElse(m);
  }

  /**
   * {@code next}, the step from {@code before}: when it made the agent ready while the setup dialog
   * is open, the dialog closed, the one it covered back and its action applied.
   */
  static Next<Pad.Model, Pad.Msg> carried(
      Pad.Model before, Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var h = next.state().harness();
    if (before.harness().ready() || !h.ready() || !(h.dialog().orElse(null) instanceof Open open)) {
      return next;
    }
    var back = next.state().harness(h.dialog(open.under()));
    if (open.then().isEmpty()) {
      return Next.of(back, next.cmd());
    }
    var done = Pad.update(back, open.then().get(), env);
    return Next.of(done.state(), next.cmd().combine(done.cmd()));
  }

  /** What the user was doing, as the dialog says it. */
  static String purpose(Optional<Pad.Msg> then) {
    return then.map(msg ->
            switch (msg) {
              case Harness.Send _ -> "To send your message, connect a model.";
              case Harness.Compact _ -> "To compact the conversation, connect a model.";
              case InlineEdit.Ask _ -> "To edit this code with AI, connect a model.";
              case Review.Suggest _ -> "To write a commit message, connect a model.";
              case Review.Send _ -> "To send your comments to the agent, connect a model.";
              case Customize.Draft _ -> "For the agent to draft it, connect a model.";
              default -> "This needs a model. Connect one.";
            })
        .orElse("The agent needs a model. Connect one.");
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var port = env.agent();
    return switch (msg) {
      case UseClaudeCode() -> {
        if (!port.canUseClaudeCode()) {
          yield Toasts.show(
              m,
              Kit.Tone.WARNING,
              "Install Claude Code",
              "Lotuspad runs Anthropic's Claude Code command line, which signs in by itself, and"
                  + " looks for it where your terminal does. Install it with: "
                  + ClaudeCode.INSTALL
                  + ", then try again.",
              Optional.of(new Toasts.Action("Copy command", new Menus.Copy(ClaudeCode.INSTALL))));
        }
        var saved = port.settings();
        var draft = Settings.ModelDraft.of(saved);
        var settings =
            new Settings.ModelDraft(AgentSettings.Provider.CLAUDE_CODE, "", "", "", draft.auth())
                .apply(saved);
        var options = GitAiSettings.agent(m.prefs());
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  port.configure(settings, options);
                  return settings;
                },
                ClaudeCodeChosen::new));
      }
      case ClaudeCodeChosen(var chosen) ->
          chosen.fold(
              s -> {
                var h = m.harness().setUp(port.model());
                h = h.layout(h.layout().chat(h.layout().chat().running(ModelMenu.Backend.of(s))));
                return Toasts.show(
                    m.harness(h),
                    Kit.Tone.SUCCESS,
                    "Claude Code is ready",
                    "The agent runs on Claude Code, signed in as it is in your terminal.");
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not use Claude Code", e));
    };
  }

  /** The dialog: what needs a model, then the ways to connect one. */
  static Node<Pad.Msg> dialog(Pad.Model m, Open o, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var close = new Harness.CloseDialog();
    var panel =
        ui.column(
                ui.row(
                        k.text("Connect a model", Type.LG)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground())
                            .grow(1),
                        k.iconButton(Icons.X, close, Kit.Size.SM))
                    .gap(t.space(3))
                    .align(Align.START),
                k.text(purpose(o.then()), Type.SM).color(t.foreground()),
                k.text(
                        "Lotuspad carries on once the model is ready. Everything else works"
                            + " without one.",
                        Type.SM)
                    .color(t.mutedForeground()),
                HarnessView.choices(m.harness(), k, true),
                ui.row(ui.spacer(), k.button("Not now", close, Kit.Variant.GHOST))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .gap(t.space(4))
            .padding(Insets.all(t.space(6)))
            .width(520)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", close);
    var scrim =
        ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(close);
    return k.modal(scrim, panel);
  }
}
