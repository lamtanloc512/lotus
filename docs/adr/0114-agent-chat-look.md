# 0114. The agent chat's look

- Status: Proposed
- Date: 2026-12-10
- Area: Lotuspad's Agent view and the chat beside the editor (`HarnessView`, `QuestionCard`, `Menus`), Lotus Studio's agent panel (`ui.agent`)

## Context

The chat in Lotuspad and in Studio carries a lot: the request, thinking, the plan, sub-agents, each tool call as a card, approvals, questions, the composer with its chips, the context ring. Every part is drawn at its own size and weight, so a long turn reads as a stack of boxes, and the conversation is hard to follow. Studio must look like Lotuspad (ADR 0110, the pixel parity test), so the look is decided once for both.

## Decision

The chat is a single column of text with few boxes. Every feature it has stays; what changes is how each part is drawn. The values below are logical pixels; the colours are given for the light look, then the dark one.

### Type and colour

- Chat text is 14 px on a 24 px line. Ink `#0F1115` / `#F9FAFB`; muted ink `#81858C` / `#ADB2B8`; secondary ink (chips) `#61666B` / `#CFD3D6`; the accent `#4176E6` / `#7AAAFF`.
- The page is `#FFFFFF` / `#151517`; the sidebar `#F9FAFB` / `#1B1B1C`.

### The column

- The conversation is a column at most 880 px wide, centred in the space beside the sidebar; the composer is 912 px wide and sits under it.
- The user's request is a bubble on the right: at most two thirds of the column, `#EDF3FE` / `#2C2C2E`, radius 20, padding 10 by 16, 14 px; under it its time and a copy button, muted, 12 px.
- A turn starts with a muted header, "Working…" while it runs, then "Completed in 12s" with a chevron, over a hairline; the chevron folds the turn's process (thinking and tool calls) and leaves its answers.
- The model's text is plain 14 px on the page, Markdown as now.
- Thinking is a muted row with its icon ("Thinking", "Thought for 4s"); opened, its text is muted under it.
- Tool calls in a row are one muted summary row: an icon by the kind of the first call and their kinds joined ("Ran commands, read files, edited 2 files"). Opened, each call is a muted row: icon, its tool's name, " · ", what it did; a call that failed is in the destructive colour, and pressing a call shows its input and output as before.
- A turn ends with a row of quiet icon buttons (copy the answer, and the existing ones) and the turn's tokens and time, muted, 12 px.
- The plan, sub-agents, approvals and questions keep their cards, drawn as one style of card: radius 12, a 0.5 px hairline ring (`rgba(0,0,0,.1)` / `rgba(255,255,255,.12)`), no fill of their own, 14 px text, the card's head in 13 px medium secondary ink. The approval card keeps its buttons; its border is the hairline, its tone a small coloured mark beside the head, not a coloured border.

### The composer

- A box of radius 28 on the page colour (`#FFFFFF` / `#2C2C2E`), with the hairline ring and a soft shadow (0 4 16 at 3 %), its text 14 px with the placeholder in muted ink.
- Under the text, one row: a round + button, the mode as a chip (13 px, medium, secondary ink, chevron), then the model and effort chips on the right, the context ring, and a round send button of 32 px in the accent, its arrow white; while the turn runs it is Stop.
- Under the box, centred and muted at 12 px: the session's turns, tokens and what was served from the cache.

### The sidebar

- The Agent view's sidebar is 280 px on the sidebar colour: a New Session button (outlined, radius 10, full width), then each project with its sessions under it as rows of 32 px, radius 12, the selected one on `rgba(38,49,72,.06)` / `rgba(255,255,255,.08)`, its age on the right in muted 11 px.

### What does not change

The messages, the commands and the keys; what the right-hand panel shows (it is drawn with the same card style); the chat beside the editor, which is the same column at the panel's width, the bubble at most 85 % of it.

## Consequences

- Lotuspad's `HarnessView`, `QuestionCard` and the composer change first; Studio's `ui.agent` follows the same values, and the parity test gains scenes of the Agent view and of the chat beside the editor, light and dark.
- Pictures for review are taken at 1920 by 1080.
- Grouping tool calls means a long turn is short until opened; `Chat` keeps which groups are open per session, as it keeps the other folds.
