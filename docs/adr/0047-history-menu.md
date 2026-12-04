# 47. History menu

> Vietnamese reader copy: [0047-history-menu.vi.md](0047-history-menu.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

earlier sessions are grouped by day (`SessionList.days`: Today, Yesterday, the weekday, the date), newest first, each with its title, project folder, how long ago and how many files it changed; the open sessions stay first; a file that cannot be read is a quiet row "Session from 3 Dec, 10:31 — cannot be read" (the time from the file's name, `SessionList.stamp`, never the parser's words in the title) whose detail has the reason and whose press reveals the file (`SessionStore.Entry.path`); the menu is 340 px wide and scrolls inside the window when it is long (`Menus.fitted`); opening it lists what is kept again with the clock (`Harness.Stored`), so relative times count from then and this run's own sessions are known by their files (`Library.kept`). Laws in `SessionListLawsTest`.
