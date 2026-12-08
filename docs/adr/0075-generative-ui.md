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
  - `Surface.read` folds A2UI v0.9 messages (`createSurface` with its theme's `primaryColor` and `sendDataModel`,
    `updateComponents`, `updateDataModel`, which removes the path when it has no `value`, `deleteSurface`) into one
    `Surface`: as a JSON array, JSONL or one message, with or without `"version"`, or one bare object
    `{"surfaceId","components","data"}`. `Surface.read(text, before)` continues surfaces earlier texts made
    (`Surface.all`). `Surface.partial` reads a text cut short as far as it goes (`Json.partial`: cut after the last
    object or array that closed, the rest closed). A surface needs a `root` component. What does not read is an error
    saying why, never an exception.
  - `Data` reads, writes and removes the model by JSON pointer.
  - `Functions` runs the calls a prop may make: `formatString` (`${/path}` places), `formatNumber`, `formatCurrency`,
    `formatDate`, `pluralize`, `required`, `regex`, `length`, `numeric`, `email`, `and`, `or`, `not`. An unknown call
    reads as missing.
  - `SurfaceView.view(surface, kit, on, assets)` draws it with the kit's components: the basic catalog (`Text` h1–h5,
    caption and body; `Row`, `Column` with `justify`, `align` and `weight`; `List`; `Card`; `Divider`; `Tabs`;
    `Modal`, whose trigger opens its content in a card under it with a close button; `Button`; `TextField` short,
    long (a multi-line editor), number and obscured (dots; typing appends, deleting takes from the end);
    `CheckBox` as a switch; `ChoicePicker` as the spec's default `displayStyle`, `checkbox`, one option per row (a radio for
    `mutuallyExclusive`, the default variant, a check box for `multipleSelection`, the whole row pressed), or as chips
    with `displayStyle: "chips"`, `filterable`; `Slider` dragged on its track or
    stepped with − and +; `DateTimeInput` as a field in the shape `enableDate` and `enableTime` ask, held to `min`
    and `max`; `Image` with the picture the host gives for its address (`Assets.images`), sized by its variant;
    `Icon` from the kit's icons; `Video` and `AudioPlayer` as a link that opens them) and a lotus catalog: `Table`,
    `Chart` (bar, line, pie, one `Drawing` in the terminal palette's series colours, `Charts`) and `Stat`. The
    theme's `primaryColor` becomes the kit's primary (`Theme.withPrimary`).
  - Checks: an input's `checks` (`{"condition", "message"}` or a call with a `message`) and `validationRegexp` show
    what is wrong under it once it has a value or a button was tried. A button pressed while any check on the
    surface fails sends nothing but marks the surface tried, so every message shows.
  - What the view keeps of its own (the shown tab, an open modal, a filter, a tried button) lives under `/_ui` in the
    model (`SurfaceView.OWN`), never sent with an action.
  - What the user does is a `Signal`: `Changed(path, value)`, `Acted(name, context, model)` with the context read at
    the press and the whole model when the surface asks for it, `Opened(url)`. `Acted.message` is the v0.9 client
    message, the model in its `metadata.a2uiClientDataModel`.
  - An unknown component, a missing one, a cycle or more than 32 levels or 1,000 components is a muted line; while
    the block is still being written a missing component is left out instead.
  - `Json` is a copy of `lotus.agent.Json` with its readers public, since the module cannot depend on `lotus-agent`.
- **In the conversation, a block.** A reply's fenced block whose language is `a2ui` is drawn as its surface
  (`GenUi.block`, from `HarnessView.reply`). It continues the surfaces the session's earlier replies made
  (`GenUi.before`, worked out once per item), so an agent can answer an action by updating the same surface. A block
  still being written, or cut short, is drawn as far as it reads with a line saying so; one that does not read at
  all is shown as code under a line saying why. It works the same on every backend and needs no change to the
  session format: the block is the reply's text.
- **What the user enters stays per block, across launches.** `Chat.forms` keeps a model per block, keyed by session,
  item and the block's place (`GenUi.prefix`). `Harness.UiSignal` with `Changed` writes it and saves every form to
  `~/.lotuspad/forms.json` (`AgentPort.saveForms`, the 200 changed last); a launch reads them back (`FormsKept`).
  A conversation part is memoized on the forms of its own items only (`GenUi.within`), so a keystroke rebuilds one
  part. LongBench `frames` before and after, 500 and 2,000 items: the same time within noise, about 1–2% more
  allocated by the view.
- **Pictures.** A relative path or `file:` address is read from the session's folder as the chat reads pictures. An
  `http(s)` address is fetched once a turn ends (`Harness.pictures`, `GenUi.fetch`: at most 16 a turn, 8 MB each)
  and kept in `Chat.pictures`.
- **An action is the next request.** `Acted` sends `GenUi.request`: a line naming the action and the v0.9 client
  message as JSON. It goes through `Harness.submit`, so a busy session steers. The composer's draft is kept.
  `Opened` opens the link as a chat link does.
- **The agent is told, briefly, and may not be.** `lotus.agent.UiBlocks.INSTRUCTIONS` (about 450 tokens) names the
  block, the shape and the catalog. It goes at the end of Lotuspad's own prompt (`AgentOptions.generativeUi`), as
  Claude Code's `--append-system-prompt`, and as Codex's developer instructions (`-c developer_instructions` for
  `codex exec`, `developerInstructions` on the app-server's `thread/start` and `thread/resume`; checked against
  codex-cli 0.173.0's schema). The setting **Agent › Conversation › Generative UI** (`agent.generative_ui`, on)
  turns it off; the command-line backends read it when they start a process (`UiBlocks.on`). Every backend's
  Context lists it as its own row (`UiBlocks.part`).

Laws: `DataLawsTest` (a path reads what was set, the last set wins, setting what is there changes nothing, removing
what was set leaves nothing), `SurfaceLawsTest` (one message per component reads as one message of them all; the
last component of an id wins; continuing a surface is reading both texts as one; a whole text read partially is the
text read, and a text cut short holds only components the whole has), `FunctionsLawsTest` (`not` twice is the
value, `and` and `or` of one value are it, `required` holds exactly for text that is not blank, a template without
places is itself), `ChartsLawsTest`, `JsonLawsTest`; `SurfaceViewTest` and `GenUiTest` draw the catalog, inputs
write their paths, an action carries its context, a failing check holds a button back, a modal opens.

## Consequences

- No HTML, script or 3D in the chat. A browser in the sidebar (`lotus-browser`) is left for later.
- A modal opens in the conversation's flow under its trigger, not over the window.
- An obscured field edits only at its end.
- A date has no calendar to pick from; it is typed.
- A picture from the web shows once the turn that wrote it ends.
