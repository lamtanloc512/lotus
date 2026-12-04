# 25. Buttons

> Vietnamese reader copy: [0025-buttons.vi.md](0025-buttons.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted
- **Context:** After Claude's settings

## Decision

every button lies flat, with no sheen, edge or shadow, told apart by its fill. `PRIMARY` is solid and is the one affirmative action of a view (Send, Approve, Save); `SECONDARY` is tonal, a veil of the text colour (`Kit.tonal()`, 6% black or 10% white, with `tonalHover()` and `tonalPressed()` a step each), for standalone actions (Open, Sign in, Load models, Stage); `OUTLINE` is a hairline edge on nothing, for toolbars; `GHOST` is for Cancel, Discard, Close, icon buttons and actions inside rows. Inputs have a hairline edge and no shadow. Settings rows are a title and a line of explanation with the control on the right, spaced, with no rule between them; the model's fields are saved together from a bar fixed under the page that says "Unsaved changes" with Discard and Save only while they differ from what is saved (`Settings.Open.changed()`). Laws: `ButtonLawsTest` (flat, a tonal fill shows at rest on the page, a card and the grey, hover and press are visible steps, labels have 4.5:1 contrast on their fill) and `SettingsTest.onlyAnEditLeavesSomethingToSave`.
