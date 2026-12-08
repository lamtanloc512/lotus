# 87. Session tab groups, and sessions whose worktree is gone

> Vietnamese reader copy: [0087-session-tab-groups.vi.md](0087-session-tab-groups.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-07
- **Status:** Accepted
- **Context:** An agent that hands work to bots ([ADR 0076](0076-bots-and-spawned-sessions.md)) opens a tab per
  session it starts, at the end of the strip. With a few sessions each starting three or four, the strip loses who
  works for whom, and a waiting bot hides among the others. A bot that worked in a worktree keeps its session after the
  worktree is removed; showing it moved the window into a folder that is no longer there, remembered it as the last
  folder and added it as a project.

## Decision

- **Groups come from who started whom**, never by hand (the user may name and colour one, below). `TabGroups` (pure, laws in `TabGroupsLawsTest`) reads
  `Bots.State.spawned`: a session started by another joins the group of its root ancestor (the top of its line of
  starters); a root with one grouped tab or more heads a group; a session nobody started and that started none is a
  plain tab, as before. `TabGroups.segments(tabs, spawned, state)` cuts the strip into `Plain` tabs and `Group`s; a
  group stands where its first tab is and holds all its tabs in tab order, so its tabs are side by side.
- **Placement.** `Layout.tabs` is kept ordered (`TabGroups.ordered`) whenever the lineage or the group state changes
  (`Layout.bots`, `Layout.groups`): a spawned tab, opened at the end, lands right after the last tab of its group.
- **The look**, close to a browser's tab groups: a chip before the group's tabs (`Kit.groupChip`, generic: a pill
  centred on the tabs and 2 px short of a tab above and below (`Kit.GROUP_CHIP_INSET`, as a filled pill reads larger than an unfilled tab), as round as the Agent/Editor segmented control, filled with the hue, its text in `Kit.groupInk`, the page or text colour that stands out more on it) with the root
  session's title cut to 16 characters, a chevron that says whether it is folded, one 2 px line in the same hue under the chip and the tabs
  (`Kit.group`, `Kit.groupLine`) with a gap between it and each tab (`Kit.groupMember`), and the shown tab framed as
  a browser frames it (`Kit.groupCurrent`): outlined in the hue on its top and sides, rising 3 px above its neighbours (`Kit.GROUP_LIFT`) while its text stays level with theirs, open at the bottom, its sides
  curving out into the line. Each curve is a small `Drawing` (a box has one radius and one border for all its
  sides) carried by the member beside the shown tab (`Kit.Beside`, `Kit.groupEnd` when it is last): the side runs
  straight down and turns into the line through a quarter circle as round as the outline's top corners, a gap of
  `space(1)` from a chip or tab to the outline. Every member takes the room the outline and the end curve take, shown or not, so showing
  another tab moves no tab. The hue is one of `Kit.hues()` (blue,
  magenta, cyan, green, yellow, red: the theme mode's ANSI colours), picked by the hash of the root session's file name
  (`Library.files`), so it is the same after a relaunch; session ids are given anew at each launch and are not used.
  The chip's label and hue are these only until the user names or colours the group (Editing, below):
  `TabGroups.title` and `TabGroups.hue(state, …)` give the user's name and colour first.
- **Folding.** Pressing the chip folds the group (`Harness.ToggleGroup`): the root's tab stays, the other tabs hide,
  and the chip shows `+n` for the hidden tabs, a spinner with the count of those working, and a dot in the chip's ink while one
  waits for the user, the chip then pulsing (`Kit.pulse`). Folding the group of the shown session shows its root.
  Folding never hides the shown session's tab (`TabGroups.Group.shown(current)`): when the root has no open tab, the
  shown session stays shown, its tab beside the chip.
  Showing a hidden session (its tab's place in History, a toast's Show, `PickSession` from anywhere) opens its group
  (`Harness.showSession`).
- **Dragging.** The chip drags the whole group (`Harness.DragGroup`, `TabGroups.movedGroup`): dropped on a tab, it
  lands beside that tab's segment, after it when coming from the left. A tab dragged out of its group lands at the
  group's edge (`TabGroups.movedTab`, used by `Layout.moved`); a plain tab dropped inside a group lands after it.
- **Editing.** The chip's menu opens with Edit Group…, which opens a popover under the chip
  (`Harness.GroupEdit`, a `Dialog`): a field labelled "Group name" holding the group's name, focused with its text
  selected, the root session's title as its placeholder, and below it a row of round swatches, one per `Hue`
  (grey, blue, purple, pink, red, orange, yellow, green, cyan; `Kit.swatch`, radio buttons named by their colour in
  a radio group, the chosen one ringed). Each hue has a shade for light looks and one for dark ones (`Kit.hue`), and
  the chip's ink (`Kit.groupInk`) stands out on every one at 4.5:1 in every bundled look (`GroupHueTest`). Typing
  (`GroupName`) and a swatch (`GroupHue`) apply at once, so the chip, the line and the shown tab's outline show the
  edit while it is made; Enter or a click outside keeps it (`KeepGroup`), Escape gives it up (`CancelGroup`,
  `TabGroups.State.looked`, back to the state the popover opened on). A name is kept on one line and stripped; an
  empty one goes back to the root's title. Nothing chosen keeps the hashed hue, so a group never edited looks as
  before. The popover hangs under the chip because the chip asks for its menu at its place
  (`Node.Box.onContextMenuAt`, `Handler.OnContextMenu.whole`: the anchor is the box's corner and size, as
  `onPressAt` gives it), so its menu also hangs under it. A field that appears with `autofocus` now takes focus with
  its text selected, as Tab gives it (`Interaction`), so typing replaces the name.
- **Menus.** The chip's right-click menu (`Menus.Group`): Edit Group…, Collapse or Expand Group, Ungroup (every tab of the group
  taken out of it, the tabs kept), Close Group (asks first through `Alerts`, [ADR 0085](0085-alerts-and-toasts.md);
  closes the tabs, keeps the sessions). A grouped tab that is not the root adds Remove from Group.
- **Kept per folder** in the workspace ([ADR 0046](0046-workspace-restore.md)): `session-group <place> collapsed`
  for a folded group's root and `session-group <place> apart` for a session taken out of its group
  (`Workspace.SessionTab.collapsed`, `apart`); `session-group <place> name <escaped text>` and
  `session-group <place> hue <colour>` (`grey` … `cyan`) for the name and colour the user gave the group a root heads
  (`Workspace.SessionTab.name`, `hue`). A file without these lines reads as before: nothing folded, nobody
  apart, no group named or coloured; a colour this version does not know is skipped. Restore puts the tabs in their saved order with `Layout.arranged`, which keeps groups whole. Deleting a
  session forgets its fold, its place apart and the name and colour of the group it headed (`TabGroups.State.kept`,
  in `Harness.State.without`).
- **A session shows with its starter.** `Harness.shownTabs` shows a tab whose root ancestor belongs to the working
  project, wherever the session itself works, so a group is never split across projects. Opening the project or
  restoring its workspace keeps such a shown session shown (`Harness.ofWorkingProject`).
- **A session whose folder is gone is read-only.** Showing a session that works outside the window's folder no
  longer moves the window at once: `showSession` selects it and asks with a command whether its folder is there
  (`Harness.FolderChecked`). There, the window follows it as before; gone, the window stays, `Layout.gone` keeps the
  answer, and it is asked again each time the session is shown, however it comes to be shown: `Pad.update` passes
  every step through `Harness.checked`, which asks without following when the shown session's id changed (deleting
  the shown session shows its neighbour, opening a project, restoring the workspace). A gone session's transcript is shown, its composer is
  one muted line naming the removed worktree (`Harness.goneLine`), and its tab is muted with a lock. `Harness.submit`
  and `Harness.send` refuse it with a toast (so Enter, queued requests, steers from the user and a bot's next request
  never reach the backend), and `message_session` answers that it is read-only. `send`'s command looks again before
  the backend runs, for a folder removed since it was shown: it marks the session gone and ends the turn with the
  read-only line. Compact Conversation and `/compact` refuse a gone session the same way (`Harness.compact`), so no
  summary is asked of the backend in a folder that is gone.

## Consequences

- Moving into another session's folder now takes one command's round trip; tests that show a session in another
  folder settle before reading `root()`.
- The strip costs one pass over the shown tabs more per frame (`TabGroups.segments`, linear, hash lookups), and none
  when no session started another. LongBench numbers are in `docs/research/stability.md`.
- Bots do not start sessions of their own (ADR 0076), so groups are one level deep today; the rule holds for deeper
  lines.

## Tests

- `TabGroupsLawsTest`: every tab in exactly one segment; a group's tabs in tab order and contiguous once ordered;
  ordering is idempotent; collapse then expand is the identity; a folded group shows its root and the shown tab only,
  so folding never hides the shown tab; a session apart
  is plain; a group holds its root's line; a new child lands at its group's end; a dragged tab stays in its group; a
  dragged group stays whole; the hue is stable; kept holds exactly what the open sessions name, names and colours
  included; an unset name and hue give the root's title and the hashed hue; a name or hue set is the one shown and
  touches nothing else; giving an edit up brings back the name and hue from before it. `WorkspaceLawsTest`'s
  round trip covers folded groups, sessions apart, and groups' names and colours.
- `TabGroupsTest`: started sessions join their starter's group at its end; a folded group counts hidden, working and
  waiting tabs and pulses, and opens for a hidden session; folding the shown child's group shows the root, or keeps the
  child's tab when the root's is closed; Ungroup and
  Remove from Group keep the tabs and are kept; Close Group asks, then closes the tabs only; the chip moves the group
  and a tab stays in it; the workspace keeps folded groups and sessions apart and reads old files; a session whose
  worktree is gone keeps the window where it is, shows the read-only line, refuses Send and `message_session`, and
  works again once its folder is back; deleting the shown session to show a gone one, sending into a folder removed
  since it was shown, and compacting a gone session never reach the backend; Edit Group… opens under the chip, the
  typed name replaces the selected one and shows on the chip at once, a swatch colours it, Enter keeps both and
  the workspace writes them, Escape gives an edit up, an empty name brings the root's title back; a group never
  edited keeps its hashed hue. `WorkspaceTest`: a session brought back
  at launch whose worktree was removed is read-only.
- `TabGroupShots` renders the group open, folded with a waiting session, a read-only session, and the Edit Group
  popover open and closed, light and dark. `MenuHandlersTest`: a menu at its node gets the node's place;
  `InteractionTest`: a field that appears focused selects its text.
