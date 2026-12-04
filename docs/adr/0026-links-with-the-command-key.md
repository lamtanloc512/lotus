# 26. Links with the command key

> Vietnamese reader copy: [0026-links-with-the-command-key.vi.md](0026-links-with-the-command-key.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted

## Decision

holding the command key over a character shows a link only for a name that has a definition. Layer one, in the program: `Languages.names` asks the language's own lexer (run with a palette of kinds, not colours) and a word that is a keyword, a literal, a string, a comment or markup is never a candidate, so no server is asked about it and no hand shows. Layer two: a candidate is asked after resting 120 ms (`Code.LINK_REST`, `Cmd.after`; `LinkDue`), by the server's definition request (`LinkProbed`), and is underlined only when the answer holds a place; what a server said is kept for the document's text (`Code.Answers`, bounded, forgotten by any edit; a failed request is no answer and is asked again), so moving along names the server already answered shows at once. A command-click goes to the definition only on a candidate. Laws in `NamesLawsTest` (a keyword is never a name, a plain word is, nothing in a comment or a string is) and in `CodeTest` (keyword, comment, string, number and literal: no link, no hand, no request; a name with a definition: link and hand; a name without, or with a failing server: none; an edit asks again).
