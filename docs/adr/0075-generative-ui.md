# 75. Generative UI in the conversation

> Vietnamese reader copy: [0075-generative-ui.vi.md](0075-generative-ui.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

A reply is Markdown. Some answers read better as an interface: a table to compare, a chart, a form whose values the
agent needs, a choice of options, a few numbers side by side. A2UI describes such an interface as JSON: a flat list
of components by id, a data model they read and write by path, and actions that go back to the agent. Lotus draws
with Skia and has no browser, so HTML or an iframe cannot be shown in the chat. The three backends (Lotuspad's own
agent, Claude Code, Codex) all write text, and only the first has tools Lotuspad defines.

## Decision

- **A new module, `lotus.a2ui` (`lotus-a2ui`)**, pure, requiring only `lotus.kit`:
  - `Surface.read` folds A2UI v0.9 messages (`createSurface`, `updateComponents`, `updateDataModel`,
    `deleteSurface`) into one `Surface`: as a JSON array, JSONL or one message, with or without `"version"`, or one
    bare object `{"surfaceId","components","data"}` as a render call's arguments are written. A surface needs a
    `root` component. What does not read is an error saying why, never an exception.
  - `Data` reads and writes the model by JSON pointer.
  - `SurfaceView.view(surface, kit, on)` draws it with the kit's components: the basic catalog (`Text` h1–h5, caption
    and body, `Row`, `Column`, `List`, `Card`, `Divider`, `Tabs`, `Modal` drawn inline, `Button`, `TextField`,
    `CheckBox` as a switch, `ChoicePicker` as segments, `Slider` as a bar with − and + by a round step,
    `DateTimeInput` as a field; `Image`, `Icon`, `Video`, `AudioPlayer` as a line naming them) and a lotus catalog:
    `Table` (title, columns, rows, source, the shape OpenIntelligentUI's table catalog uses), `Chart` (bar, line,
    pie, drawn as one `Drawing` in the terminal palette's series colours, `Charts`) and `Stat`. Props are literals or
    `{"path"}`; children are ids or a template over a list. An unknown component, a missing one, a cycle or more than
    32 levels or 1,000 components is a muted line.
  - What the user does is a `Signal`: `Changed(path, value)`, `Acted(name, context)` with the context read from the
    model at the press, `Opened(url)` for `functionCall openUrl`. `Acted.message` is the v0.9 client message.
  - `Json` is a copy of `lotus.agent.Json` with its readers public; the module cannot depend on `lotus-agent`.
- **In the conversation, a block.** A reply's fenced block whose language is `a2ui` is drawn as its surface
  (`GenUi.block`, from `HarnessView.reply`); a block that does not read, as one still being written, is shown as code
  under a line saying why. It works the same on every backend and needs no change to the session format: the block is
  the reply's text.
- **What the user enters stays per block.** `Chat.forms` keeps a model per block, keyed by session, item and the
  block's place (`GenUi.prefix`). `Harness.UiSignal` with `Changed` writes it. A reply is memoized on its text and
  only its own forms, so a keystroke rebuilds one reply. The forms live in memory: a relaunch shows the agent's
  values again.
- **An action is the next request.** `Acted` sends `GenUi.request`: a line naming the action and the v0.9 client
  message as JSON. It goes through `Harness.submit`, so a busy session steers. The composer's draft is kept.
  `Opened` opens the link as a chat link does.
- **The agent is told, briefly.** `lotus.agent.UiBlocks.INSTRUCTIONS` (about 450 tokens) names the block, the shape
  and the catalog. It goes at the end of Lotuspad's own prompt, as Claude Code's `--append-system-prompt`, and as
  Codex's developer instructions (`-c developer_instructions` for `codex exec`, `developerInstructions` on the
  app-server's `thread/start`). Provider caching keeps its cost to the first request.

Laws: `DataLawsTest` (a path reads what was set, the last set wins, setting what is there changes nothing),
`SurfaceLawsTest` (one message per component reads as one message of them all; the last component of an id wins),
`ChartsLawsTest` (the axis holds every value and zero; any values draw), `JsonLawsTest`; `SurfaceViewTest` and
`GenUiTest` draw the catalog, inputs write their paths and an action carries its context.

## Consequences

- No HTML, script or 3D in the chat. A browser in the sidebar (`lotus-browser`) is left for later.
- `Image` does not load its picture yet, and an `Icon` shows its name.
- The forms are not saved with the session.
- `functionCall` other than `openUrl` and `{"call"}` values are not run; such a value reads as missing.
