# 106. A model is asked for where it is used

> Vietnamese reader copy: [0106-ai-on-demand.vi.md](0106-ai-on-demand.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** A folder opened in the Agent view, and with no model set up that view starts with the "Connect a model" card. A user who only wants an editor met a setup that looked mandatory. Lotuspad must work as an editor with no model connected, and ask for one only when a feature that needs it is used. AI features stay where they are, and nothing changes once a model is set up.

## Decision

- **A folder lands in the Editor when no model is ready.** `Harness.landed` gives the Editor view when `ready` is false and leaves a ready harness as it is. It runs at launch (`Lotuspad.start`), when a folder opens, from the command line or the welcome screen (`Lotuspad.opened`), and when a workspace is restored (`Workspace.apply`), so a window left in the Agent view comes back in the Editor while no model is ready. The Agent view is one click or key away, as before, and shows the setup card there.
- **An AI action with no model opens the setup in a dialog that holds the action.** `Connect.Open(then, under)` is a `Harness.Dialog`. `then` is the message that was refused, kept as a value. `under` is the dialog it covers, such as a review or the add form, which comes back when it closes. The dialog shows what needs the model, then the setup's choices (`HarnessView.choices`): an Anthropic API key, Sign in with Anthropic, Codex with ChatGPT, Claude Code (`Connect.UseClaudeCode`, which saves the provider through `AgentPort.configure`), and OpenCode. "Not now", Escape or the scrim closes it and forgets the action.
- **Once a model is ready the action runs, once.** `Connect.carried` runs after every step in `Pad.update`. When the step made the harness ready (a key saved, a sign-in finished, Codex, Claude Code or OpenCode chosen) while the dialog is open, it puts back the covered dialog and applies `then` in the same step. The dialog is gone after that, so the action cannot run twice.
- **The entry points that ask:** Send from the composer (`Harness.Send` with the session's id; the draft stays in the composer, and slash commands that only change the window, such as `/new`, `/clear`, `/mode`, `/model` and `/help`, do not ask), Compact Conversation, ⌘K inline edit (`InlineEdit.Ask`, the instruction kept), Suggest a commit message and Send Queue to Agent in a review (`Review.Suggest`, `Review.Send`, over the review), and Draft with the agent in the add form (`Customize.Draft`, over the form). Showing the Agent view or a session needs no model and shows the inline card. `Harness.unready`, used where no action is kept, opens the dialog with no action in place of the old "Set up a model first" notification.
- **Nothing runs or asks by itself.** Edit prediction does nothing while no model is ready (`Predict.typed`, `Predict.Due`): no prompt, no notification, no request. At launch the configured backend's limits are read only when a model is ready (`Harness.startLimits`). The model lists were already fetched only when ready. What remains at launch is reading local files (kept models, limits, forms, bots, sessions, the imported setup) and looking for the `claude` and `codex` programs.

## Escape and the Agent view (2026-12-08)

Escape closes the setup dialog wherever the focus is (the window's root captures it while the dialog is open,
`PadView`), and while the dialog covers the inline assist, Escape closes the dialog and keeps the assist
(`InlineEdit.Discard`). The Agent view no longer draws its inline setup card while the dialog is open
(`Connect.asking`), so the setup shows once. Tests in `AiOnDemandTest`.


## Consequences

- A new user opens a folder and edits. The first AI feature they use asks for a model and then does what they asked.
- The laws are tested (`AiOnDemandTest`, `WelcomeTest`, `WorkspaceTest`, `ReviewTest`, `CustomizeTest`). With no model, every launch path lands in the Editor. Driving the editor headless (typing, saving, Go to File, find, the Git panel, a terminal, the palette's other commands) never shows the setup and never calls a working method of a spy `AgentPort`. Each entry point asks, and after a simulated sign-in its action happens exactly once. Prediction never asks and never calls out.
- Settings › Agent, reached some other way, still sets up a model without carrying an action on.
