# 55. Pasting files and pictures into the chat

> Vietnamese reader copy: [0055-paste-into-chat.vi.md](0055-paste-into-chat.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

the paste key in the composer takes what the clipboard holds besides text, as Claude's apps do: files copied in the Finder are mentioned as files added with "+" are (`@path` in the folder, the absolute path outside it), and a picture (a screenshot, an image copied from a page) becomes a PNG file that is mentioned, so it goes to the model as an image. It is a general editor feature: `Node.Editor.onPasteFiles(files -> msg)` (`Assist.onPasteFiles`); only an editor that has it asks for files (`Interaction.RequestPaste(files)`), and when the clipboard holds some (`Interaction.Paste(text, files)`) it gets the message instead of the text; with none, or in any other editor, the text is pasted as always. The desktop host reads them on macOS (`lotus.desktop.Pasteboard`: the pasteboard items' `public.file-url`, file reference URLs resolved; else the PNG, or the TIFF converted by `sips`, read with AppKit's own `dataForType:` since JWM's clipboard reads strings only, written to `$TMPDIR/lotus-paste/Pasted <time>.png`); `Headless.clipboardFiles` stands in for it in tests. Lotuspad copies a picture from outside the folder into `~/.lotuspad/pasted` (`Harness.kept`; a name taken gets a number), since a temporary file does not last; `lotus.agent.Attachments.picture` lets a picture go to the model from the folder or from there, and every backend (AgentScope, Codex) uses it, so a mention that leaves both still sends nothing. Laws and examples: `AttachmentsLawsTest` (a picture goes from the project or the pasted ones only), `PasteFilesTest` (files go to the program and no text is pasted; with none the text is; an editor that takes none pastes the text), `HarnessTest` (pasted files are mentioned; a picture from outside is kept).
