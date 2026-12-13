# 0124. The Agent view's navigation: one list of sessions, a header that switches, three ways to read a session

- Status: Proposed
- Date: 2026-12-11
- Area: Lotuspad's Agent view (`PadView`'s title bar, `HarnessView`, the sidebar, the right panel), then Lotus Studio's (`ui.agent`, kept equal by the parity test)

## Context

After ADR 0114 the Agent view names the shown session three times: a tab in the title bar, a row in the sidebar and the header over the chat. The tabs and the sidebar are two lists of the same sessions, with two ways to open, order and group them. A sub-agent's work can only be read inside its parent's transcript. A session's numbers (tokens, cache, time per step) and its whole run (each call in order, with its timing) have no page of their own. The project, branch and local changes sit in three places (title bar pickers, Overview, the Git page).

## Decision

One list of sessions, in the sidebar. The header over the conversation says where one is and switches between a session and its sub-agents. A session reads three ways, as tabs under the header. Every feature stays.

### Title bar in the Agent view

- The sidebar toggle, the Agent/Editor switch, and on the right the right panel's toggle. No session tabs, no History button, no project or branch picker in this view; the Editor view keeps its title bar as it is.
- ⌃Tab and ⌃⇧Tab go to the next and previous session in the sidebar's order; ⌘1 to ⌘9 to the first nine shown.

### Sidebar

From the top:

1. New Session (⌘N), full width.
2. A short list of places, each an icon and a name: Review changes (the project's changes, ADR 0112's review), Skills & MCP (`SetupView`), Bots, Settings. The shown one is selected.
3. **Needs you**: shown only when a session in any project waits for an approval or an answer; its rows are those sessions, newest first. Pressing one opens it at the card that waits.
4. **Projects**, with a search button (filters every project's sessions by title as one types), a filter menu (All, Running, Needs me, Pinned) and an add button (open a folder). Each project is a row with its folder icon and branch; under it its sessions, pinned first, then newest, the latest 8 and Show more (ADR 0114).
5. At the bottom, the signed-in provider of the shown session (its name and account or host), pressing it opens that provider's settings.

A session row has, left to right: a status mark (a spinner while it runs, an amber dot while it waits for the user, an accent dot when it has a reply not yet seen, nothing when idle), the title, and on the right its age; on hover a pin and a menu (Rename, Pin, Copy id, Delete with an alert, ADR 0085). A session another session started (ADR 0076) is a row under its parent, indented, behind a chevron that folds them; the parent's row shows how many run. The sidebar replaces the tab groups of ADR 0087 in this view.

### Header

- A breadcrumb: the root session's title; when a sub-agent is shown, " / " then the sub-agent's title and an up-down chevron. The chevron opens a list of the root's sub-agents: status mark, title, its agent's name, its tokens and time, a check on the shown one. Pressing the root's title goes back to it.
- After the title, the session's mode as a quiet chip (the composer's mode, same menu).
- On the right an Environment button and a "…" menu (Rename, Copy session id, Delete).
- The Environment button opens a popover: the project (name, then its path, muted), the branch or worktree (and which one the session writes to), local changes (`n files +a −b`, pressing it opens Review changes), and the sub-agents in progress (each a row that opens it).
- Showing a sub-agent shows its own transcript in the same column (its request, its steps, its answer, as the parent's), read-only except its approval and question cards.

### Three tabs under the header

**Chat** is ADR 0114's conversation.

**Trajectory** is the whole run as rows, one per recorded item, oldest first:

- A strip at the top with three lanes, Input, Model and Tools, along the session's time; a mark per request, per model call (its length) and per tool call. Pressing a mark scrolls to its row.
- Filter chips Turns, Calls, Sub-calls (sub-agents' calls) and a search field over the rows' text.
- Each row: a tag (USER, ASSISTANT, THINKING, TOOL, SYSTEM), and one line: the text, or the tool's name, its input and `→` the first line of its result, cut to the width. A turn begins with a "Turn n" mark. Pressing a row opens it in Chat at that step.

**Statistics** is one card per turn, newest last:

- The request's first line, then chips: failed calls (destructive tone), each tool with its count (`bash ×39`), "n more", and the characters the tools returned (`→ 131.2K chars`).
- A bar of the turn's time by kind (model, each tool kind).
- A grid: Context, Output, Cache hit, First token; Model time, Output speed, Tool time; then Total time as a bar.
- Folded under it, the same card per step, with "cache miss" marked where the cached share fell.
- A number the session did not record is "—", never estimated (ADR 0031).

Each tab keeps its scroll; switching sessions keeps the tab.

### Right panel

Overview (ADR 0029) stays, and gains a Timeline tab: the session's plan as a task tree.

- A Progress card: a bar, the share done as a percentage, "n/m tasks done", the time since the plan was made, and Active or Done.
- Each task: its status mark, title, a status chip (Done, Active, Pending), its note, and its own bar; a task with steps folds them.

Above the composer, while a plan has open tasks, a one-line pill: the plan's title, its bar and percentage; pressing it opens the Timeline.

### What it costs

Every list is a `ui.split` keyed by item (ADR 0078), so a streamed word redraws only its row; Trajectory and Statistics are derived from the session once per change of the session and kept by identity, never per frame. A session ten times longer costs the same per step (rule 7).

## Consequences

- Session tabs, the History button and the tab group chips leave the Agent view; the Editor view keeps its title bar and its chat panel's tabs.
- In Lotus Studio the Editor view's agent panel has that row: the open sessions as tabs (a spinner while one works, a pulsing dot while it waits for the user, its title cut at 24 characters), New Session, History, Review, and Chat or Overview (`AgentMessage.ShowBeside`, kept in `domain.agent.Panels`). A tab's close button, a middle press on it and the palette's Close Session put the session away (`AgentMessage.PutAway`, `AgentRules.putAway`): it leaves the open sessions, its file stays, and once written it is among the folder's kept ones, so History and the sidebar list it; one at work or the last one stays, and only the sidebar's Delete… removes a file, after asking. History lists the open sessions, newest first, the shown one checked, then the latest 40 kept ones by the day they were written (`domain.agent.History`: Today, Yesterday, the weekday and date, the date with its year), then New Session and New Session in a Worktree. Laws in `HistoryLawsTest` and `PanelsLawsTest`.
- In Lotus Studio a session belongs to the folder that is open, so New Session in a Worktree (History's last item and the palette's command) makes a worktree beside the checkout, on a new branch from its `HEAD`, both named by the second it was made (`domain.agent.WorktreeSession`: the folder `<checkout>-yyyyMMdd-HHmmss`, the branch `lotus/yyyyMMdd-HHmmss`; `MakeWorktree`, performed with `git worktree add -b` in `infrastructure.git.WorktreeMaker`), then opens that folder, which has no session yet and so starts a fresh one, with the sessions shown beside the code and a notification naming the folder and branch. The worktree joins its repository's project, and the worktree picker lists it. Outside a git repository it is said instead. Laws in `WorktreeSessionLawsTest`; `StudioPickersTest` runs it on a real repository.
- In Lotus Studio the overview lists, under the session's facts and plan, what the transcript says of the session (`domain.agent.Overview`, pure): its sub-agents at every depth, each under its parent with its mark and task, a press showing its transcript; the commands it left running in the background (this application's agent's `start_background`, a command moved to the background, Claude Code's `run_in_background`), the newest start of a name with the state a later read or stop gave it, and those started before the items read back from disk shown as ended, since they ended with the app that ran them (`SessionLibrary.readBack`); the commands it ran, newest first, a press showing the call; what the setup hands the chosen provider's runs, by kind, with a button to Skills & MCP; and, under Changes, what git says is changed in the open folder's repository as the Git page lists it (each file's picture, name, folder and letter in its tint, a press opening its diff, a conflict or untracked folder the file; "No changes" when the tree matches HEAD), with Review while the session itself changed files (amended 2026-12-13: it had listed only the session's own files, so edits made outside a session never showed). Each section folds by its head (`AgentMessage.Flip` on `Overview.key`). Laws in `OverviewLawsTest`; shot `studio-agent-view-overview-full`. Under the facts, the Worktrees section lists the checkouts of the folder's repository the session works in (`domain.agent.SessionTrees`, pure, over git's list of worktrees read when the folder opens and kept in `Pickers.checkouts`): its own first, then each other one it named in a tool's path or a command, then those it only changed files in, each with its branch (or its commit, detached), where it is beside the session's own and how many files it changed there; a press on another opens it as the folder. Laws in `SessionTreesLawsTest`. The bot section is not drawn yet.
- Lotuspad first, then Studio with parity scenes for the sidebar, the header with its switcher and popover, and each tab.
- What the session does not record (per-step first-token time for a backend that does not report it) shows as "—" until that backend reports it.
