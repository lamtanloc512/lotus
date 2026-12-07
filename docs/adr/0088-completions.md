# 88. Completions

> Vietnamese reader copy: [0088-completions.vi.md](0088-completions.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-07
- **Status:** Accepted
- **Context:** The completion list showed a server's label, a line of detail and inserted a flat text. What the
  protocol gives beyond that was dropped: the edits that go with an item (an import at the top of the file), the
  details and documentation a server fills in only when asked (`completionItem/resolve`), a snippet's tab stops and an
  item's command. Measured against the real servers on 2026-12-07, TypeScript, Python and C items arrived with no
  detail, and a Java class picked from the list was never imported.

## Decision

- **Edits that go with an item.** `Lsp.Completion.also` holds the item's `additionalTextEdits`, in the positions of
  the text the server was asked about. `Lsp.accept` makes the word's replacement and those edits as one batch
  (`Lsp.apply`); an edit that overlaps the word is left out, and the caret ends just after the inserted word, moved by
  what the edits before it added or removed. Laws in `LspLawsTest` (`acceptingIsTheWordAndItsEditsInOneBatch`,
  `anEditOverTheWordIsLeftOut`).
