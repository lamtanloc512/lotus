# 90. Project and branch pickers in the title bar

> Vietnamese reader copy: [0090-title-bar-pickers.vi.md](0090-title-bar-pickers.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** The open folder and its branch were shown only in the sidebar: the Projects panel and the Git page's
  branch row ([ADR 0018](0018-git.md)). With the sidebar closed, or on another page, nothing in the window said which
  project or branch it was working on, and switching either took the sidebar. The title bar ([ADR 0007](0007-window-chrome.md))
  has room after the Agent/Editor switch.

## Decision

- **Two quiet buttons** after the Agent/Editor switch, in both views and on every platform's bar (macOS after the
  window buttons' room, Windows and Linux in the same place): the project's name (the open folder's), and the branch
  with the git branch icon, or the commit's short id when detached (`TitlePickers.buttons`). The branch button is there
  only when the folder is in a repository. It reads the branch from `Changes.State.repo`, the status the watcher already
  reads again when `.git` or a ref changes, so it follows a checkout or commit made outside Lotuspad with no new reads.
- **They give way first.** Each button has a give-up rank (branch 2, project 1) and clips, so a narrow window cuts the
  branch, then the project name, before the tabs lose any width. The bar keeps `dragWindow()`; the buttons are
  pressable, so a drag that starts on them does not move the window, as with every other button on the bar.
- **A picker is a popover under its button** (`Kit.popover` at the button's `Anchor`): a field that filters as one
  types and a list of at most `Picking.SHOWN` rows; ↑ ↓ walk, Enter chooses, Escape or a click outside closes. Its
  state is `TitlePickers.Open` in `Palette.State.title`, beside the theme picker's; one picker at a time.
- **The project picker** lists what the folder panel lists as projects (`PadView.folders`: the working project first,
  checked, then the others in the order added), each with its parent folder, and Open Folder… (`Pad.OpenFolder`, ⌘O).
  Choosing a project sends `Projects.Open`, the Projects panel's own message.
- **The branch picker** asks `GitPort.branches` and `GitPort.worktrees` in one command when it opens ("Reading the
  branches…" until then; a failure closes it with a toast). It lists the local branches as git orders them, the current
  one checked and each with its ↑ ↓ against its upstream, then the repository's other worktrees, then Create Branch….
  Choosing a branch sends `GitPanel.Ask`; a branch checked out in another worktree (git would refuse to switch to it)
  opens that worktree with `Projects.Open`, as does a worktree's row. Create Branch… turns the field into the new
  branch's name; Enter makes it at HEAD and checks it out (`GitPanel.SwitchTo(name, true)`, offered only for a name
  `GitPanel.validBranch` accepts).
- **Switching asks on a dirty tree.** `GitPanel.Ask(branch)` switches at once when the tree is clean and otherwise asks
  first through an alert ([ADR 0085](0085-alerts-and-toasts.md)): changes to tracked files go with the switch or git
  refuses it. Dirty is `GitPanel.dirty`: a changed, renamed or conflicted entry; untracked and ignored files do not
  count. The Git page's branch menu (`Menus.Branches`) sends the same message, so both places switch the same way.
- **Filter.** `TitlePickers.filter(items, name, typed)` keeps the items whose name holds every word typed, ignoring
  case, in their order. The rows are the filtered items, then the actions (Open Folder…, Create Branch…), which stay
  whatever is typed.
- **Readers.** Each button is a button named "Project …" or "Branch …" with its expanded state; the open picker is a
  dialog named "Open project" or "Switch branch", holding a list named "Projects" or "Branches" of list items with
  their checked and selected states.

Laws in `TitlePickersLawsTest`: no words keep every item in order; what is kept is a subsequence whose names hold
every word; typing more never brings an item back; an item's own name keeps it; the actions are always last after
the filtered items; a tree is dirty exactly when a tracked file changed or conflicts. `TitlePickersTest` drives both
pickers headless: open, filter, choose with the keys, the alert on a dirty tree, a branch in another worktree, Create
Branch…, the branch button following the status and gone outside a repository, and the reader's tree. Pictures:
`TitleShots` (Lotus Light and Lotus Dark, closed, each picker open, the Agent view, a narrow window).
