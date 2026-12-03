# Model picker: what opencode does, what Lotuspad took, what it left out

> Vietnamese reader copy: [model-picker.vi.md](model-picker.vi.md). Change one, change the other in the same commit.

Date: 2026-12-05. Scope: the composer's model menu and its effort control.

## What opencode does

Read from its source (`packages/app/src/providers/models/select-dialog.tsx`, `picker-sections.ts`, `manage.tsx`,
`packages/tui/src/component/dialog-model.tsx`), not from its documentation.

- One list of the models of every connected provider. There is no provider to pick first; the search reads the
  title and the provider's name (`fuzzysort` with the keys `title` and `category`).
- Order: Favorites, then Recent (a model that is a favourite is not repeated), then a section per provider, with
  the free models split off and listed last (`splitFreeModels`). A model counts as free by `isFreeModel`.
- Provider sections fold (`store.collapsed`); a search always shows every match (`expanded` is true while the
  search is not empty).
- A free model carries a "Free" badge. A favourite carries a marker. Mod+F toggles the favourite of the active row.
- The active row has a tooltip with the model's details (`ModelTooltip`).
- A footer has "Manage models" (a dialog that hides and shows models) and "Connect provider".
- The variant (the reasoning effort) is a control of its own in the composer, with a key to cycle it.
- Picking a model closes the picker first, then records the recent model and the variant.

## What Lotuspad took

- The one searchable list, in a fixed provider order: Anthropic and each named service with a key, Codex and
  Claude Code when installed, the running one. A model of another provider switches the provider, the model and
  the effort in one step (`ModelMenu.Pick`).
- Favourites and Recent first while nothing is typed (`ModelPicks`, `Prefs.recentModels`, laws in
  `ModelPicksLawsTest` and `ModelMenuTest`). The running model leads Recent when it is not a favourite, so a menu
  that opens shows its header, the chosen row and the sections under it, without scrolling.
- Folding provider sections, the Free group last, match marks in the names, the star, ⌘F on the chosen row.
- A details card beside the menu for the chosen row, only what the provider reported. It sits on the side with
  room and falls away when neither side has it.
- Manage models as a mode of the menu (the sliders button): rows become eye toggles; hidden models never show,
  except the running one.
- The footer "Manage providers and keys…" opens Settings, with the panel's padding on every side.
- The effort chip beside the model chip, hidden when the model takes one effort, and ⇧⌘D to cycle.
- A provider still being asked has a spinner and a note under its own header; one that failed says why and does
  not block the others.
- The menu is at most 60% of the window and 420 px tall; its list scrolls inside it while the search field and the
  footer stay.

## What was left out

- Fuzzy ranking. Search keeps every model whose provider, id and name hold every word, in list order, and marks
  the first place each word is found.
- Prices, speed and capability badges in the details card: no provider list Lotuspad reads carries them.
- "Connect provider" as a second footer row: Settings' model page does both.
- Sign-in presets (opencode's `signInDefaults`).

## Checked

Headless, `ModelMenuTest` and `HoverLawTest` (every clickable of the menu, the effort chip and manage mode hovers),
and PNGs of the open menu, with favourites, in manage mode, with a failing provider, at 640 by 520 and with 400
models, in both looks. Not checked in a real window: the pointer and the keys against a live provider, and the
menu's enter and leave motion.
