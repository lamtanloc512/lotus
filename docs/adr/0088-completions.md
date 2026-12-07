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
- **Resolving an item.** Lotuspad declares `completionItem.resolveSupport` (documentation, detail,
  `additionalTextEdits`), Markdown documentation and label details. When the server has a `resolveProvider`, each
  listed item gets a `ref` (`Lsp.Completion.ref`), and `LspClients` keeps the server's items of the last list only, by
  that ref, so an item goes back whole (its `data` too) and nothing piles up; an item of an older list is not asked.
  `LanguagePort.resolve(file, completion)` asks (`LspPolicy.Kind.RESOLVE`, passive: a newer one supersedes it) and
  `Lsp.resolved(listed, answer)` keeps what goes in and where from the listing (the list was filtered by it), takes
  the answer's documentation, its detail when it gave one (a whole signature or type, fuller than a listing's) and its
  edits when the listing had none, and sets `ref` to 0. Laws in `LspLawsTest` (`resolvingSettlesAndKeepsWhatGoesIn`); through a real process in
  `LspCompletionTest` (`ScriptedServer` lists and resolves).
- **The chosen item, explained.** When the list opens, the choice moves or typing changes what is shown, the chosen
  row is resolved if it can be (`Code.resolveChosen`, a `Code.Resolved` answer for that list and ref; a failed answer
  settles the item as it is, so it is not asked again). A chosen item with documentation shows a card beside the list
  (`Code.DOC_WIDTH`, scrolling past `Code.DOC_HEIGHT`): its detail in the code's font, then its documentation read as
  Markdown, as the hover card reads it. Test in `CodeTest` (`theChosenCompletionIsResolvedAndItsDocumentationShownBesideTheList`);
  pictures from `CompletionShots`.
- **Accepted before it was resolved.** An item typed while it can still be resolved and with no edits of its own (jdtls
  gives a class's import only when asked) is typed at once and resolved after (`Code.Imports`): its edits that end at
  or before where the word began are made (`Lsp.late`), if the text up to there is unchanged since; the caret goes after
  the word while nothing was typed since, else stays where typing left it, moved by those edits. The word and its
  import are two steps of undo. Laws in `LspLawsTest` (`lateEditsLeaveTheTypedWordAndWhatFollows`); test in `CodeTest`
  (`aCompletionTypedBeforeItWasResolvedGetsItsImportWhenTheAnswerComes`).
- **Snippets are read, not flattened.** `Snippet.parse` reads the protocol's snippet syntax by hand and never fails
  (what does not read is text): stops, nested placeholders, choices (the first), variables (their default, else
  nothing) and escapes. A stop written again mirrors the first placeholder given for it; a stop inside its own
  placeholder is nothing. `Lsp.Completion.insert` is the snippet's text and `stops` where Tab goes in it (empty when the
  only stop is the end), replacing `Lsp.flatten`. Laws in `SnippetLawsTest` (plain text reads as itself; a snippet
  built from parts reads as their text, its stops numbered upwards with the final one last, each stop's ranges in order
  and holding the same text).
- **Tab walks a snippet's places.** Accepting an item with stops selects its first place and keeps a `Tabstops` in
  `Code.State` (pure: the first range of each stop, in visiting order, and which one the user is at). While it is
  there and no list is open, the editor gives Tab (`Code.NextStop`), Shift-Tab (`Code.PreviousStop`) and Escape
  (`Code.Dismiss`) to it; Tab from the final place puts the caret there and ends it, as does the caret leaving the
  snippet. Every edit carries it through the edit's `Delta` (`Tabstops.through`): the place the user is at takes in
  text typed at its ends, the others do not; a late import moves it whole (`Tabstops.shifted`). A stop written more than
  once is selected at its first place only: the editor has one selection, so mirrors are not typed into together. Laws
  in `TabstopsLawsTest`; through the real Tab key in `CodeTest` (`aSnippetSelectsItsPlacesOneTabAtATime`).
- **An item's command.** `Lsp.Completion.command` keeps the name of the command an item carries. Once it is typed,
  one that ends in `triggerParameterHints` asks for the signature of the call it opened (when Settings shows signatures
  as you type) and `editor.action.triggerSuggest` lists completions again; a command for the server alone is not run.
  The signature's answer counts while the caret is where the completion put it, even before the editor has said so
  (`Pad.Model.found`). Test in `CodeTest` (`aCompletionThatAsksForTheSignatureShowsItInsideTheCall`).
