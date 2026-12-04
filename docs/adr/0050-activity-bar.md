# 50. Activity bar

> Vietnamese reader copy: [0050-activity-bar.vi.md](0050-activity-bar.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted
- **Context:** As VS Code's activity bar; replaces the switcher in the sidebar's header and the Editor view's page toggles in the status bar

## Decision

the Editor view has a column of page icons at the window's left edge (`ActivityBar`, a view only, 44 px wide), one per page of the sidebar, top to bottom: Files, Git, Search (`ActivityBar.ITEMS`). It stays while the sidebar is closed. Each is a 34 px `Kit.item` with a 20 px icon, `selected` while its page shows; a press sends `StatusBar.Page`: the page that shows closes the sidebar, another page opens it there. Git's icon carries a badge with the number of files the Git page lists (ignored files left out, `99+` above 99) on `primary`. Every page added to the sidebar from now on gets its icon here, not a switch in the sidebar; the sidebar's header is its page's own (the folder's name, `Search`, the Git page's tabs). The Agent view has no activity bar: its sidebar has one page, Projects, toggled from the status bar (see [Status bar](0048-status-bar.md)). Settings stay on the title bar's gear. The sidebar's splitter measures its width from the bar's right edge (`Pad.ResizeSidebar`). Since the content keeps its key while the sidebar opens and closes, the runtime now tells the focused editor's caret again when the layout moves it (`Interaction.Area.told`), so a popup at the caret opens where the caret is. Laws: `StatusBarItemsTest` (the bar shows the page that shows; a press switches or closes), `HoverLawTest` (every button hovers in every bundled look), `PanelWidthLawsTest` (the splitter follows the pointer one pixel for one), `AssistTest` (a caret the layout moves is told again, once; a frame that moves nothing tells nothing).
