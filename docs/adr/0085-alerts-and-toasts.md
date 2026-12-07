# 85. Alerts ask, toasts tell

> Vietnamese reader copy: [0085-alerts-and-toasts.vi.md](0085-alerts-and-toasts.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-07
- **Status:** Accepted
- **Context:** Lotuspad asked before deleting a file or discarding git changes with a toast that had a button. The toast sat in a corner, hid itself after 8 s, and could be pushed out by newer notices. A hunk's discard took two presses of a button that changed its label. Several actions that cannot be undone asked nothing at all: deleting a session, force push, reverting a hunk of the agent's change in a review, deleting a bot, removing an extension or a language server, and resetting every setting.

## Decision

- **Two kinds of notice.**
  - An **alert** asks before an action that is hard to undo. The user answers it before going on.
  - A **toast** only tells: something finished or failed, with at most an optional follow-up such as Open, Show, Copy or Try again.
- **The alert** is `Kit.alert(title, message, confirm, variant, go, cancel)`, a `Kit.modal`:
  - a scrim;
  - a panel with a warning icon, the question as its title, what goes and what stays, Cancel, and the confirming button in the destructive variant.

  The scrim, Cancel and Escape send `cancel`. Only the button sends `go`. Enter does nothing, so a key pressed out of habit never runs what the alert guards.
- **In Lotuspad**, `Alerts` (pure):
  - `Alert(title, message, confirm, action)` is a value.
  - `Alerts.Ask` shows one, taking the place of any alert already open. `Confirm` closes it and sends its action through the whole update. `Cancel` closes it.
  - The open alert is kept in `Toasts.State.alert`, the state of what Lotuspad tells the user.
  - The alert is a layer over the dialogs and the notifications. It can ask from inside a dialog: a hunk in the diff dialog, or one in a review.
  - While an alert is open, the window's own shortcuts wait. The root hears only Escape, which cancels.
  - A button or menu item that needs asking sends `Alerts.Ask` wrapping the message it sent before, so the action itself is unchanged.
- **What asks:**
  - deleting a file (`Menus.DeleteAsk`);
  - discarding changes of files (`GitPanel.DiscardAsk`) and of one hunk; the two-press `ArmDiscard` and `Diff.armed` are gone;
  - deleting a session;
  - force push;
  - reverting a hunk in a review;
  - deleting a bot;
  - removing an extension or a language server;
  - resetting all settings.
- **What does not ask:**
  - Undo Last Commit, which leaves the changes staged;
  - Move to Trash, which can be restored.
- **Left as they are:** the dialogs that already ask with more to say (unsaved changes, reverting to a request, removing a plugin or server in Customize with its progress and error, trusting a project).

## Consequences

- No action that destroys work runs from one press. Each one names what goes, in the alert's title.
- A toast is never a question, so its timing and the four-toast limit no longer matter for safety.
- One alert at a time. A second ask replaces the first, which can only happen when the program asks twice without the user answering.

## Tests

- `AlertsLawsTest`:
  - laws over any sequence of asks, confirms and cancels: a confirm sends the open alert's action once and closes it; a cancel sends nothing; with none open neither changes the model; the toasts are untouched;
  - headless: deleting a file asks first; Escape keeps the file; Enter keeps it; the Delete button deletes it;
  - an alert opened over the Settings dialog is drawn above it, and Cancel leaves the dialog open;
  - `drawsAnAlertWhenAskedTo` renders it light and dark.
