# 0127. Sessions that know each other's progress: the crew board and letters

> Vietnamese reader copy: [0127-crew-letters.vi.md](0127-crew-letters.vi.md). Keep both in sync in the same commit.

- Status: Proposed
- Date: 2026-12-11
- Area: `lotus.agent.Crew` and its tools on every backend, Lotuspad's `Crews` and `CrewDesk`, the Agent view (right panel, transcript, sidebar, header), then Lotus Studio's

## Context

ADR 0076 lets an agent start sessions run by bots. The talk between them goes one way: the starter reads a child with `session_status` and steers it with `message_session`. A child cannot write to its starter, sessions with the same starter do not see each other, and nobody is told when a child finishes, so the starter asks again and again or forgets. A session a bot runs starts none of its own. The user sees each session alone, in its own tab, and cannot tell at a glance which one waits, which one is stuck, or that two of them edit the same file.

A sub-agent (the `task` tool, Claude Code's Task, a Codex thread) is different. It is a call inside its session: the session waits for it and gets its answer back, it shares the session's folder, and Claude Code's and Codex's live inside their backends, where Lotuspad can read them but not write to them. This ADR is about sessions. Sub-agents stay as they are and are reached through the header's switcher (ADR 0124).

## Decision

### The crew

A **crew** is a root session and every session started from it, at any depth: the tree of `Bots.Spawned` links. Every session belongs to exactly one crew, alone when it started none. Sessions read and write only within their crew. A crew is at most 3 levels deep (the root, its children, their children) and runs at most 8 members at once. A spawn past either limit is refused with the reason. ADR 0076's rule that a session a bot runs starts none of its own becomes the depth limit.

### The board

The **board** (`Crew.Board`, pure) is one line per member:
- its title, bot and role, and its parent;
- its phase: working, waiting for the user, idle, done, failed, or closed;
- its plan's progress (done of total, from its last plan);
- its last report;
- the files it changed, and its folder or worktree and branch;
- how long it has run, and what it has spent.

The board is derived from the sessions and nothing else, so it cannot disagree with them. Each line is a function of one member's session, and the board is the lines in tree order. When one member's session changes, only its line is built again. A session keeps the few fields a line reads (the last plan's counts, the last report, the set of changed paths) as it applies events, so building a line does not walk the transcript.

When two running members have changed the same file (the same absolute path, so members in different worktrees never meet), each gets one note from Lotuspad naming the file and the other member. The board marks both lines. The note is sent once per pair and path.

### Letters

A **letter** goes from one member to another in the same crew:

```
Letter(id, from, to, kind, text, replyTo, hops)
kind ∈ { NOTE, ASK, ANSWER, RESULT }
```

- **NOTE**: information. It expects no reply.
- **ASK**: a question that expects an ANSWER.
- **ANSWER**: the reply to one ASK; `replyTo` names it.
- **RESULT**: what a member's turn came to. Lotuspad sends it itself, never the model.

`to` is a member's id, `parent`, or `all`. A letter to `all` must be a NOTE and goes to every other member.

Each letter is an item in both transcripts with the same id: going out in the sender's, coming in in the recipient's (`Session.Letter`, a new item, the session format's next version). When a model sends a letter, the call's card is folded into the letter's row.

The recipient's model reads a letter as text from another session: `[letter from <title> (<bot>), <kind>] <text>`. It is data from a peer agent, not the user's request. A letter grants nothing. Every step a member takes still asks the user as its mode says, and no member may approve another's step.

### Delivery

A pure function decides what happens to each letter (`Crew.Postbox`). Lotuspad's `Crews` carries out the decision.

| Recipient | NOTE | ASK, ANSWER, RESULT |
|---|---|---|
| Working | into its turn at the next step (ADR 0034's steer) | into its turn at the next step |
| Waiting for the user (an approval, a question) | held until the user answers | held until the user answers |
| Idle | held, then given with its next turn | starts a turn |
| Waiting in `wait_for_sessions` | returned by the wait | returned by the wait |
| Closed, or its worktree gone | refused: the sender is told at once | refused: the sender is told at once |

A letter never cuts a running tool call or a card that waits for the user.

**RESULT.** When a turn that a letter or a spawn started ends, Lotuspad sends a RESULT to the member that started it. The RESULT holds:
- the turn's last reply, cut to 4,000 characters, head and tail;
- the files it changed, with their added and removed lines;
- where its plan stands.

A turn the user started in that member's tab sends no RESULT, because the user is there; the board still shows it.

**Every ASK gets an answer.** When the recipient stops, fails or closes before it answers, Lotuspad answers for it ("<title> stopped before answering"), so nobody waits for an answer that will not come.

**No loops.** An ANSWER or RESULT expects no reply. A turn that only an ANSWER, RESULT or NOTE started, and that ends with no text, ends quietly: nothing is shown and nobody is notified. The tools' text tells the model to write only results, blockers and questions, never acknowledgements.

**Hops.** A letter carries `hops`: the number of letter-started turns since a user action in the crew. At 8 hops, letters are held and the crew shows in Needs you as "paused: many exchanges", with Resume. Any message from the user sets the count back to 0.

### Tools

The names of ADR 0076 stay, so existing prompts and allow lists keep working. Two tools are new. Every backend gets the same tools: Lotuspad's own agent as Java tools, Claude Code and Codex through `CrewServer`.

| Tool | What it does | Asks the user |
|---|---|---|
| `list_bots` | as before | no |
| `spawn_session(bot, title, prompt)` | as before; refused past the depth or running limit | as the mode says |
| `session_status(session)` | that member's line of the board, or the whole board when blank; now any member of the crew, not only the caller's children | no |
| `message_session(session, text, kind, reply_to)` | sends a letter; `session` is a member, `parent` or `all`; `kind` is `note` (the default), `ask` or `answer` | as the mode says |
| `wait_for_sessions(sessions, until, seconds)` | waits until the named members (all of them when blank) reach `until`: `result` (each has sent its RESULT), `any` (the first letter to the caller) or `idle`; at most 600 seconds; answers with the letters that came and the board | no |
| `report_progress(text)` | sets the caller's report on the board; one line, at most 200 characters | no |

Claude Code and Codex are given an MCP tool timeout of at least the longest wait. The real CLIs are tried, as ADR 0076's were.

### Interface

**The Crew tab** in the right panel, beside Timeline, Context and Changes. It shows when the shown session's crew has more than one member.

```
Crew · 3 running · 1 needs you                              [Message all]
┌ Move checkout (root)            ● running   3/5 ▓▓▓░░  12m  $0.84
├─ Bo · worker  Port client       ● needs you 2/3 ▓▓░    6m   $0.21   Open  Message
│   "Waiting for OK to run mvn test"
├─ Cy · tester  Refund tests      ◌ running   1/4 ▓░░░   4m   $0.10
│   ⚠ also changed PaymentsClient.java (Bo)
└─ Ada · explorer Find callers    ✓ done                 2m   $0.03   Review 3 files
```

- One row per member, in tree order, with:
  - its status mark (ADR 0124's marks), its bot, role and title, its phase and plan progress, its time and cost;
  - under it, its last report or an overlap warning.
- Pressing a row opens that session. Message opens a one-line composer under the row. Review opens that member's changes.
- **Message all** sends the user's text to every running member, as the user's own request.

**In the transcript:**
- a letter is one compact row, `← From Bo · ask` or `→ To Cy · note`, with its text folded after three lines;
- a RESULT is a card with the reply's start, the files changed, and Open and Review changes.

**Sidebar** (ADR 0124): a parent's row sums its crew, for example "2 running · 1 needs you", with a thin bar of the crew's plan progress. A member that waits for the user is in Needs you as before.

**Header** (ADR 0124):
- the breadcrumb runs the whole path, `root › Bo › …`;
- the ⇅ switcher lists the session's sub-agents and its crew, with different icons: a sub-agent is a call, a member is a session.

**Notifications:** a toast when a member the user is not looking at finishes or waits for the user. A paused crew is in Needs you.

**Stopping a member** that has running members under it asks first (ADR 0085): Stop all, or Only this. Only this is the default.

**Trajectory** (ADR 0124) gains a Crew mode, one lane per member on real time with a mark at each letter, once ADR 0125's times exist.

### Laws

Each law has a jqwik property test.

- The board is a function of the members' sessions: the same sessions give the same board. A change to one member rebuilds one line.
- A delivered letter is in exactly two transcripts, once going out in its sender's and once coming in in its recipient's. Delivering it again changes nothing.
- No letter leaves its crew.
- An ANSWER replies to an ASK that was sent to its own sender, and an ASK gets at most one ANSWER.
- Every ASK ends answered: by its recipient, or by Lotuspad when the recipient stops, fails or closes.
- `Postbox` is total: each kind and recipient state gives exactly one decision, the table above.
- A chain of letter-started turns with no user action stops at 8 hops.
- An overlap note is sent at most once per pair and path.
- A crew is never deeper than 3 levels and never runs more than 8 members.

### Cost

The board has at most 8 running lines, and each line is built from fields its session keeps. The shown session's frame does not grow with the other members' transcripts, and a streamed word in one member rebuilds at most its own line (rule 7). `LongBench` gains a crew of 8 members of 10,000 items each, streaming in one of them, measured before and after.

### Order of work

1. `lotus-agent`:
   - `Crew.Board`, `Crew.Postbox` and `Session.Letter`, with their laws;
   - the session format's next version, written and read, with old files still reading;
   - the tools' new parameters and texts on all three backends.
2. Lotuspad:
   - delivery, RESULT, the answer when a recipient stops, hops and overlap notes in `Crews`;
   - the Crew tab, letter rows and the RESULT card, the sidebar sum, the header path, toasts, and the stop alert;
   - the headless tests and the 1920×1080 shots.
3. The Trajectory's Crew mode, after ADR 0125.
4. Lotus Studio, kept equal by the parity test.

## Consequences

- A member knows where every other member is without asking each one, and a finished member's result reaches whoever asked for it without polling.
- Members can work in parallel on one task and coordinate. Two sessions editing one file are told so while they still can avoid a conflict.
- Letters cost tokens only when they matter. NOTEs to an idle member wait for its next turn, and quiet turns show nothing.
- The session format changes again. If it ships with ADR 0125, both changes take one format version.
- Sub-agents stay outside crews: they cannot get letters, because Claude Code's and Codex's live in their backends.
- Not decided here: a crew shared between windows, a member running on another machine, and letters with files attached.
