# 3. Design system

> Vietnamese reader copy: [0003-design-system.vi.md](0003-design-system.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

the Auvyx components' look from `auvyx-kits` (now Lotus Light and Lotus Dark; Lotuspad's default is VS Code's Modern, see Looks below), in `lotus.kit`. Views use its tokens and components only. Fonts belong to the theme: the platform's own by default (`Fonts.platform()`; code in each platform's monospaced font: SF Mono, Cascadia Mono or Consolas, the desktop's `monospace`), the bundled Auvyx faces on request (`Fonts.auvyx()`). A family can be a CSS-like stack (`"Cascadia Mono, Consolas, Courier New"`), so code never falls back to a proportional font. Text sits on CSS half-leading baselines, so it centres like in a browser.
