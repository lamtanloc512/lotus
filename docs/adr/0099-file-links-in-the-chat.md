# 99. File links in the chat

> Vietnamese reader copy: [0099-file-links-in-the-chat.vi.md](0099-file-links-in-the-chat.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** A file or folder the agent named in a reply did not always open. A relative path was read against the session's folder, which is not always the folder the agent meant. A path written in prose was plain text, and an absolute path in a code span opened only with the command key held. A link to nothing did nothing.

## Decision

- **The agent writes absolute paths.** Every backend is told, whatever the generative UI setting says, to name a file or folder as a Markdown link to its absolute path: `:N` for a line, a trailing `/` for a folder, `<…>` around a target with spaces (`UiBlocks.REFERENCES`). The text goes in Claude Code's `--append-system-prompt`, in Codex's developer instructions (command line and app server), and in Lotuspad's own prompt. The a2ui instructions follow it while the setting is on (`UiBlocks.instructions`). The context view lists it as "File links".
- **The reader sees short paths.** `PathLinks` maps a reply's blocks before they are drawn:
  - A link label that is an absolute path is shortened.
  - A code span that is a whole path in the session's folder, under the home folder, or starting with `~/` becomes a link.
  - A path in prose that starts with one of those becomes a link. It ends at a space, a quote, or a closing bracket it did not open, so `app/(marketing)/page.tsx` and `app/[slug]/page.tsx` stay whole inside `( … )`.
  - Short means: inside the session's folder, the path within it; under the home folder, `~/…`; otherwise as written. The line suffix and a folder's trailing slash are kept.
  - The link's target is always the path as written, so a plain press opens it, and so does a command press.
  - It runs inside the per-block memo (`HarnessView.BLOCKS`, keyed by the session's folder), so the cost stays flat with the reply's length.
- **A press finds the file or says why not.** A plain press in the Agent view and a command press go the same way: the place is asked of the disk first (`Harness.chatPlace`), and only a regular file opens, beside the conversation for a plain press, in the editor for a command press.
  - A line range opens at its first line: `:12-20` and `#L12-L20` (`Harness.LINE_END`).
  - A bare name with a line or a range (`Harness.java:12-20`) is looked up in the project's index, as a bare name is.
  - A target's `%XX` runs are read as UTF-8 (`My%20Notes.md` is `My Notes.md`), and a `file:` address keeps its line out of the file's name (`file:///a.java:12` opens `a.java` at line 12).
  - When the session works in a folder of its own (a worktree), a path in it that is missing there is looked for at the same place in the project (`Harness.places`).
  - When nothing is found, a toast says "Nothing at <name>" with the whole path.
- **Folders.** A folder inside the project opens in the folder panel, expanded. A folder outside it is revealed in the system's file manager (`Menus.Reveal`: `open -R`, `explorer /select,`, `xdg-open` of the folder). It is never opened with the default application, which would launch a `.app` bundle.

Laws (`PathLinksLawsTest`):
- A block that names no path comes back unchanged.
- Linking twice gives the same result as linking once.
- Every link made leads, through `Harness.chatLink`, to the path that was written.
- The shown text is the written text with each path shortened.

`ChatLawsTest` covers ranges, bare names with a range, percent-encoded targets, `file:` addresses with a line, and the worktree fallback. The headless tests in `FilePreviewTest` check that:
- an absolute path in a reply reads short and a press opens it;
- a link to nothing says so, for a plain press and a command press;
- a plain press on a folder opens no preview tab: inside the project it opens the folder panel;
- a folder outside the project, a `.app` bundle too, is revealed in the file manager and never launched.

## Consequences

- Older replies, and agents that ignore the instruction, still work as before: relative paths resolve against the session's folder, and bare names are found through the index.
- A code span holding an absolute path outside the session's folder and the home folder (`/etc/hosts`) is not made a link. It still opens with the command key.
- A folder that is another project open in Lotuspad, but not the current one, is revealed in the file manager.
