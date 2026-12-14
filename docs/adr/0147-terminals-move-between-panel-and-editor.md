# 147. Terminals move between the panel and the editor area

> Vietnamese reader copy: [0147-terminals-move-between-panel-and-editor.vi.md](0147-terminals-move-between-panel-and-editor.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** A terminal lived only in the panel under the editor, its tabs fixed in the order they
  were made: they could not be reordered, shown beside a file, or split into a pane.

## Decision

**A terminal is shown in one place, the panel or the editor area.** The terminals stay one value
(`Terminals`, every running program); `Terminals.docked` names those shown in the editor area,
`panel()` the rest. In the editor a terminal is a tab, `Tab.Term(file, id)`, its file a stand-in
(`TermPaths`: `.terminal/<id>`), its body the terminal's grid (`TerminalView.screen`) and its pill
its title with the terminal icon.

**Dragged freely**: a panel tab (`TerminalMessage.DragTab`) dropped on another panel tab takes its
place (`TerminalRules.moved`); dropped on a pane's strip or middle, or the empty editor, it becomes
a tab there, on a pane's edge it splits the pane (`Docking.dragged`, through the panes' own drop
rules with `from` -1). An editor terminal tab dropped on the panel's strip goes back there, shown
(`Docking.draggedFromEditor`, from `PanesMessage.DragTab`). While a drag goes on, the panel's strip
marks where it would land with a bar, the panes with their zones. The same moves are commands, Move
Terminal to Editor Area and Move Terminal to Panel, and the tab's right-click menu.

**The two stay in line** (`TerminalsFollowTabs`, `Docking.kept`): closing a terminal's editor tab
stops it, as closing its panel tab would; a terminal that ends takes its editor tab with it.

## Consequences

- The panes keep a drop mark from outside them until its drag ends (`PanesRules.settle`), and keep
  it when no tab is open (`Panes.sync`).
- Terminals in the editor area come back in the panel at the next launch: the workspace keeps the
  terminals' folders, not where they were shown.
- Laws: `TermPathsLawsTest`, `DockingLawsTest` (docked exactly when the editor has the tab; there and
  back leaves it shown in the panel; closing the tab stops it, `kept` idempotent), the panel's laws
  in `TerminalRulesTest` over docking, undocking and moving; end to end with the pointer,
  `StudioTerminalDockTest`, with shots `studio-terminal-*`.
