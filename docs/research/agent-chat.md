# The agent chat: what other ADEs do, what Lotuspad does now, what is left

> Vietnamese reader copy: [agent-chat.vi.md](agent-chat.vi.md). Keep both in sync in the same commit.

Date: 2026-12-03. Scope: Lotuspad's Agent view (the transcript, tool cards, the composer) and its right-hand panel.

## What we looked at

No pages were fetched for this note: it is written from what these tools showed in their public releases up to
late 2025, so check a claim against the tool before building on it.

| Tool | What its agent chat does well |
|---|---|
| Zed (agent panel) | Rendered Markdown with selectable text; tool calls as one-line rows that expand; code blocks with copy; a per-thread "files changed" bar with Review and Reject All; model and profile pickers in the composer; a token meter. |
| Cursor (agent) | Collapsed tool groups ("Read 3 files"); inline diffs per edit with accept or reject; a checkpoint per message to go back to; a queue of messages while the agent runs; @-mention chips for files, folders, docs and the web. |
| Claude Code (desktop and terminal) | A live status line: spinner, what it does now, elapsed time, tokens; thinking shown folded; a todo list the agent keeps up to date; edits shown as diffs; Esc to interrupt and messages queued while it works. |
| OpenAI Codex app | Each task as a card with its status; a diff summary per task with "apply" or "create PR"; long command output folded; worktrees per task. |
| opencode | A terminal UI with a sidebar of context used, cost and modified files per session; tool calls folded to a line; model switching per session. |
| Conductor | Several agents side by side in worktrees; per-workspace diff review before merging; status at a glance in a list. |
| Windsurf (Cascade) | Steps folded with their outcome; a "files changed" footer per turn with Accept all and Reject all; continuing from a checkpoint. |

What they share: the transcript reads as prose, tools fold to a line once they are done, every turn ends with what
changed, the composer chooses the model, and a side panel or footer counts context and files.

## What Lotuspad does now

1. **Markdown, rendered.** Replies go through `Markdown.read` (paragraphs, headings, bold, italic, inline code,
   links, lists, quotes holding blocks, pipe tables, rules, fenced code) and `MarkdownView` draws them. Code blocks
   are read-only editors coloured by Lotuspad's highlighter in the syntax theme, with the language and a Copy
   button. Links open in the browser, or in the editor for a path in the session's folder (`path:12` or `#L12` for
   the line). A reply streaming in keeps its nodes: blocks are keyed by place, and a fence not yet closed is code
   already. `Markdown.cached` remembers what it read lately (bounded in texts and characters), so a long transcript
   does not parse every reply each frame. Hover cards use the same reader and view.
2. **Tool cards fold.** (Since item 10 a card is the detail of a row in a group of steps; a sub-agent's `name › tool`
   call still has its own card.) A card's header (chevron, icon, what it did, `+a −r`, its state) opens and closes it. A card
   is open while its tool runs, waits for an answer or failed, and closed once it ends well, until the user turns it
   (`Chat.flipped`: the press flips it from that default). Open, it shows the command and its output, the edit as a
   diff, or the output in the code font, clipped to 12 lines (a command's last 12) with "Show all N lines", and
   quiet buttons: Copy command, Copy output, Open file or Open diff.
3. **Text selects and copies.** The transcript is `selectable()`: dragging over rendered text selects across
   paragraphs, words and cards, and ⌘C copies it (`lotus.core.TextSelections`). Code blocks select as editors do.
   Each request and each finished turn has a Copy button.
4. **The model menu.** The composer's model chip asks the agent's service for its models (`AgentPort.models`, once
   per service, kept in `Chat.models`) and opens `ModelMenu`. OpenCode Zen lists about 28 models, so the first
   version (a two-line row per model, then four two-line effort rows) ran off the window. The menu is now a picker
   in the manner of Zed's and Cursor's:
   - A search field, focused when the menu opens. All words must be in the id or the name, ignoring case. ↑ ↓ move,
     Enter picks, Escape closes. It is the pickers' shared `Picking.field`.
   - One line per model: the name, a Free tag when the id or the name says free, the context window muted at the
     right (`200K`, `1M`), a check on the model that runs. Rows are `Kit.item` at size SM, so they hover and press as
     every row does.
   - A Recent group first (the last three models picked, kept in `Prefs.recentModels`), then all models grouped by
     the family their id names (Claude, GPT, Gemini, Grok, DeepSeek, Qwen, GLM, Kimi, Mistral, Other), in the
     service's order inside a group. Typing hides Recent.
   - The menu is at most 60% of the window and 420 px tall, placed above the chip and clamped to the window; the
     list is a scrolling column. The keys keep the chosen row in view by drawing the list from a line that puts it
     among the first rows; the wheel scrolls what is drawn.
   - The effort is one segmented row under the list with the levels the backend has: Low, Medium, High and Max
     (Max only where the effort reaches the model, not for OpenAI-compatible reasoning). It keeps the menu open.
   - A row of backends at the top when more than one is configured: Anthropic, each named service with a key, Codex
     when it is installed. Choosing one lists its models (asked once, like the rest) and changes nothing for the
     agent until a model is picked, so a half-made choice never leaves the session on a model its service lacks.
   - "Other services and keys…" opens Settings.

   Picking a model configures the agent (`Catalog.use` where the service decides the API per model, only the model
   for Codex), remembers it as recent and saves the prefs, so it applies to the next request. The context window
   shown comes from what the backend reported while it worked (Codex's token usage, Claude Code's result),
   else from the service's list when it says, else from a short table, else nothing: a model no one knows has no
   percentage until a report comes (CLAUDE.md, "Context usage"). The effort row lists the efforts the model's own list
   gives (Codex: up to six, in one row with its label above). The menu's own layer is a scrim and a panel that do not nest,
   so a press on the panel's blank parts does not close it. Laws and examples: `ModelMenuTest`.
   What a real window may still show differently: the focus the field takes when the menu opens (checked headless
   only), and the wheel's feel over the list.
5. **The right panel.** Sections that fold: Session (context used against the window with a bar, model and effort,
   what it runs on, mode, requests and tool calls, working time or the last turn's time, tokens written, files
   changed with `+a −r`), Plan (the newest todo list), Commands (each with how it ended), and Changes below a
   divider that drags to share the height (`Chat.split`).
6. **Hover everywhere.** Every pressable in the Agent view and the panel lights up under the pointer: card headers,
   links, file chips, section headers, the divider, Review's lines and notes, and the kit's controls.
7. **Quiet buttons.** Actions are ghost text buttons with an icon (Copy, Revert, Review, Open diff, Show all);
   only Send, Allow and the commit stay filled. Outline buttons in the agent's dialogs became ghost ones.
8. **The end of a turn.** Under the last item of a finished turn: Copy (the turn's answer), how many files it
   changed with `+a −r`, a chip per file that opens its diff, and Review. The thinking folds to a line ("Thinking"
   and its first words), open while it is the newest thing a working agent did.

9. **Sub-agents.** When the agent starts sub-agents (Codex's multi-agent tools, Claude Code's Task), they show
   where it started them as one Subagents card: a row each with its name and role, the first line of its task,
   what it does now ("Running mvn test", "Editing Foo.java", the start of its answer once done), how long it has
   worked and a spinner that eases into a check or a cross. A row opens a dialog over most of the window that
   follows that sub-agent as it works: its task, then its own conversation drawn as the main one is (replies,
   thinking, tool cards that open and close), scrolled to the newest, closed with Escape. The right panel lists
   every sub-agent of the session (nested ones indented) and opens the same dialog; a call a sub-agent asks about
   waits under the conversation like the agent's own, naming who asks; the status line says "Waiting for 2
   subagents" while the agent waits on them. The model is a sub-agent's own `Session`, folded by the same reducer,
   kept in the session file (format 4); Codex's child threads are routed into the turn from the moment their
   spawn names them, with what they said before, and the turn ends only when they have (CLAUDE.md, "Sub-agents").

10. **Steering (task 8.1).** While the agent works, Enter sends the request into the running turn, as Claude's
    desktop app does: the model reads it at its next step (after the tool that runs ends, before its next call), the
    turn goes on, and the request shows in the transcript as the user's, last, with a quiet "Sending at the next
    step" under it until the backend says the model has it; then it stays where it stands and what follows comes
    after it. ⌘↩ (Ctrl+Enter) queues instead, and the composer's placeholder says so while the agent works
    ("Message the agent as it works · ⌘↩ to queue"); idle, both keys send. A backend that will not take a steer
    (none running, a Codex review or compact turn, `codex exec`) puts it in the queue above the composer; a turn that
    ends before the model read a steer puts it first in the queue, so it is the next request; Stop gives unread steers
    back to the composer. The steer is `Session.Steer` (read or not) in the pure model, with its laws in
    `SteeringLawsTest`; how each backend delivers one is in [agent-harness.md](agent-harness.md), "Steering".

11. **Steps as prose (task 8.2).** The transcript reads like Claude's desktop app: a request is a bubble on the right,
   a reply is rendered Markdown with no card, and the tool calls between them fold into one muted line each ("Ran 4
   commands, read README.md" and a chevron). The pure `Steps` cuts a session's items into parts, a partition:
   a `Group` is a run of tool calls with the thinking, checkpoints and `todo_write` calls between them (it begins
   with a call, and the call id of its first tool is its key); an `Agents` run is consecutive sub-agents (their card,
   as before); every other item (a request, a reply, a notice, the plan, a summary, and a call a sub-agent made, named
   `name › tool`) ends the run and stands alone. A request sent in the middle of a turn is such a wall, so it
   splits the run into two groups. Streaming adds to the newest part only and never changes the key of an earlier
   one, so nothing is re-keyed or reopened as a turn goes on. The line is `Steps.summary`: kinds counted in the
   order they first appear (`Ran 4 commands`, `read README.md` or `read 3 files`, `edited Pad.java and 2 more`,
   `searched 2 patterns`, `fetched github.com`, `used diagnostics 2 times`), the first word capitalised, then `1
   failed` in the error colour and `1 not run` in the muted one. While the agent works in the newest group (the
   session is running and the group is its last part, `HarnessView.lives`) the line is the live one: spinner, what
   it does now (`doing`, `running`, with its ellipsis) and the clock; it becomes the summary when something follows
   or the turn ends. The separate working line stays for the time between groups (the model thinking before its
   first call, writing the answer after a run) and for a sub-agent's dialog when its newest part is not a group.
   A group is closed until the user presses it, except while a call waits for an answer or failed
   (`Steps.openByDefault`); open, it is a row per call (chevron, icon, what it did, `+a −r`, state; a command by
   what it ran), and a press on a row opens the call's detail as the card's body was (command and output, diff,
   Open file, Open diff), open by itself for a failed call (`Steps.rowOpenByDefault`). Both presses are `Chat.flipped`
   keys, `Chat.steps(session, firstCall)` and `Chat.card(session, call)`. A call of a sub-agent shown as `name › tool`
   keeps its card. The bubble is a row split 3 to 7 whose larger side holds the bubble against its right edge, so it
   is at most 70% of the width and no wider than its text; Copy and Revert stay under it while the agent is idle.
   Laws in `StepsLawsTest` (the parts in order are the items; a group holds no request, reply, notice, plan or
   summary; adding an item changes only the newest part and keeps its key; the summary names each kind once in the
   order of first appearance and counts failures; a group is open exactly when a call waits or failed) and views in
   `StepsViewTest`; the pictures come from `StepsShotsTest` (`-Dlotus.shots=<dir>`).

   ![A turn: replies between runs of steps, one run open with a failed call](../images/agent-steps.png)
   ![The same in the dark look](../images/agent-steps-dark.png)
   ![The newest run working: its live line with the clock](../images/agent-steps-live.png)
   ![The same in the dark look](../images/agent-steps-live-dark.png)

12. **Files open in the panel (2026-12-04).** The conversation should stay in view while a file is looked at; Lotuspad used to leave the Agent view for the Editor on every file click. Now a click on a file in the Agent view (a link in a reply, a tool row's Open file or Open diff, a turn's file chip, a Changes row) shows it in the right-hand panel, under a strip of tabs: Overview, then one per open file (`FilePreview`, at most 8, the file shown least recently closed first, each session with its own). The viewer is a read-only editor in the look's colours with the session's changed lines in the gutter; a file the session changed has a File | Diff switch (Diff is the hunks of the diff dialog, with accept and reject). A link with `:12` reveals and marks the line for 1.6 s. Pictures, files that cannot be shown and files that are gone each say so. Copy path, Open in Editor (and a double press on a tab, or a command-click) go to the Editor view at the line. The file is read again when a tool or a turn ends and keeps its scroll; a file open in the Editor shows its unsaved text. Escape returns the keyboard to the composer, ⌘W and Close File Preview close the shown file. The panel widens for a file (600 px, up to 1400) while the conversation keeps its 360 px basis, and its own width is remembered apart from the overview's. Laws in `FilePreviewLawsTest`, flows in `FilePreviewTest`, hover and splitter laws in `HoverLawTest` and `PanelWidthLawsTest`.

Kept from before: the working status line with its spinner, current step and clock; the queue of requests typed
while the agent works (now with ⌘↩); Revert per request (checkpoints); approvals with previews.

## What is left

- **Cost.** No price table yet, so the panel shows tokens, not money.
- **A model per session.** The menu changes the agent's settings, which every session uses; a session that keeps
  its own model needs `AgentPort.run` to take it.
- **Codex beside an API service in one menu.** The menu lists the current service's models; switching between
  Codex and an API key is still in Settings.
- **Jump to latest.** The transcript follows new content while the user is at its end (`ScrollAnchor.END`), but
  there is no button to come back after scrolling up: the view cannot see the scroll offset.
- **Message actions on hover.** The actions are always shown, quietly; showing them only under the pointer needs a
  way for a box's hover to reveal its children.
- **Edit and retry.** Revert puts the request back in the composer; a one-press Retry is not there.
- **Selection.** No auto-scroll while dragging past the transcript's edge, no Shift-click to extend, and Copy is
  not in a right-click menu for rendered text.
- **Sub-agents not yet seen in a real turn.** The Codex routing follows the app server's source and schema and a
  scripted server; a real multi-agent turn (which costs tokens) has not been run. AgentScope's own `task` tool still
  shows its calls as `name › tool` cards rather than a sub-agent.
- **Tables.** Columns share the width evenly; no alignment from the `:---:` row.
- **Steering with pictures.** A steer goes as text: a picture it mentions (`@mock.png`) is sent as an image only
  with a request of its own.
- **A steer is not editable once sent.** Claude's app lets a pending message be edited or removed; here a steer
  waiting for the next step can only be given back by Stop.
- **Viewer not seen in a real window by the author.** The viewer is checked headless and in rendered PNGs; the feel of dragging the wider panel and of Escape in a live window is not.
