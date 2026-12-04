# 30. Agent files

> Vietnamese reader copy: [0030-agent-files.vi.md](0030-agent-files.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted

## Decision

the right panel of the Agent view is the one place for the session's changes (the sidebar keeps Projects; shut, the title bar's panel button carries the count of changes). Its three parts (the session's facts, plan and commands; the divider; Changes) are each a bounded box that scrolls and clips its own content on the card's colour, so one part never draws through another (`AgentPanelTest`: the parts never share a pixel for any session). A file the agent made opens from everywhere: the turn's chips come from the turn's own `Session.Checkpoint`s (so a file a command or Codex's multi-file patch made has one too, and a path the model wrote as `./a`, `a//b` or in full finds its change through `AgentFiles.changed`), files a command made that have no text to diff (a picture, an empty file) are named by the command's note (`FolderSnapshot.Changes.NOTE`, read back by `named`) and open in an editor tab, Open file and Open in Editor resolve against the session's own folder (not the folder the window shows now), and the folder panel and quick open list the new files when a tool or a turn ends (`AgentFiles.refresh`, without waiting for the watcher). Laws: `AgentFilesLawsTest`, `FolderSnapshotTest.aNotesNamesReadBack`; each way in is `AgentFilesTest`. In the Agent view these ways in show the file in the panel's viewer (see Agent file viewer below); "opens in an editor tab" is what the Editor view does.
