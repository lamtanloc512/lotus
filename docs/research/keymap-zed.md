# Lotuspad's keys follow Zed's

> Vietnamese reader copy: [keymap-zed.vi.md](keymap-zed.vi.md). Keep both in sync in the same commit.

Decision: Lotuspad's default shortcuts are the shortcuts of the Zed editor, platform by platform. The source is Zed's
default key maps (`default-macos.json`, `default-linux.json`, `default-windows.json` on Zed's `main`), read for the
shortcuts only: nothing of those files is copied, the key map is our own table of keys per command
(`lotus-pad/.../ZedKeys.java`). Where Zed's Linux or Windows key is not the macOS key with Command read as Ctrl, the
table follows Zed's file for that platform.

## How it is built

- **One table.** `ZedKeys.ROWS` has a row per command: the Zed action it follows, its context, and its keys on macOS,
  Linux and Windows (alternatives separated by `|`, strokes of a sequence by a space). `PadCommands.keys(platform)` makes
  the default `Keymap` from it; the keys of the editor's own commands (`Command.press`) are read from it too, so Undo,
  Move Line Up and the rest show the key the editor really handles. `mod` is Command on macOS and Ctrl elsewhere; `ctrl`
  is always Control (Zed's ⌃G, ⌃` and ⌃Space are Control on macOS).
- **Sequences.** Zed's `⌘K ⌘S`, `⌘K Z`, `⌘K ⌘←` need the runtime to wait for a second key. `Handler.OnKey` takes
  strokes separated by spaces, `lotus.core.Chords` (pure) says what typed strokes do against the bindings on the path from
  the focused box up to the root, and `Interaction` keeps the waiting strokes in `Reach.chord` with the clock:
  the first box (deepest first) that has the strokes as a binding or as the start of a longer one answers; a longer
  binding makes the strokes wait; the next stroke completes, continues or cancels them; Escape cancels; an unknown
  second stroke cancels and types nothing, and a completed sequence's last key is never typed into the focused field.
  A binding that is exactly the waiting strokes (⌘K in the terminal, say, beside ⌘K ⌘S) fires after
  `Chords.REST`, one second, with no further key, as Zed does. A waiting chord never survives a change of focus, a click
  or an input method composing. The window root's `onChord` tells the program the strokes waiting, and the status bar
  shows them (`⌘K …`). Menus, the palette and the context menus write sequences as Zed does (`⌘K ⌘S`, `Ctrl+K Ctrl+S`).
- **Contexts.** A key belongs to a context, as in Zed: `app` (the window), `agent` (the agent view), `terminal` (the
  terminal panel) and `git` (the Git page of the sidebar). Each is bound on its own box, so a key there is heard before
  the window's: ⌘. stops the agent in the agent view and is Zed's quick fix in the editor. The user's key map names a
  context in `[brackets]` and may write sequences (`mod-k mod-f = code.format-selection`).
- **The checks.** `PadCommandsTest` and `KeymapZedTest`: no two commands on one key, and no key the start of another, on
  any platform; no key the editor takes for text is bound to a command; every row names a command; the keys of the
  editor's commands are keys `EditKeys` handles, as that command; chords of every length fire once and nothing else
  (`ChordsLawsTest`); this document lists every row.

## Keys that differ from Zed on purpose

- The agent: Zed binds ⌘N to a new thread in its panel, and ⌘Enter to send; so `file.new` is a new session in the agent
  view, ⌘Enter sends from the composer, and `agent.toggle` (⌘?) switches the agent and the editor. The approval card's
  Allow, Always allow and Deny are Zed's ⌘Y, ⌥⌘Y and ⌥⌘Z (Alt+Shift+A, Q, X on Linux and Windows).
- Commands Zed has no key for keep ours where nothing collides: `agent.show` ⇧⌘A, `view.close-pane` ⌃⌥\\, `agent.stop`
  (⌘. in the agent view, ⌥⌘. everywhere), `edit.fold-all` and `edit.unfold-all` (⌥⇧⌘[ ]), ⇧F2 for renaming a file.
- Zed's ⌃↑ ⌃↓ (paragraphs), ⌃T (transpose), the kill ring and the sub-word moves are not in the editor.

## Not added

Zed's commands Lotuspad has no equivalent of, or that are not cheap: Save All (⌘⌥S), Reopen Closed Tab (⇧⌘T: needs a
list of closed tabs in the model), Split Left and Up, panes by direction in a tree (Right and Down go to the next pane,
Left and Up to the previous), Swap Pane, Pin Tab (⌘K ⇧↩), the model selector (⌘⌥/: a menu that opens from the keyboard
needs a place), Hover (⌘K ⌘I), fold at level, recursive fold, Toggle Block Comments, Undo
Selection, Organize Imports, Rewrap, the git panel's push and pull
chords, the debugger, collaboration, the extensions and everything of Zed's own UI. A key sequence that presses an
editor key (Zed's ⌘K ⌘0, fold all) is not supported: a sequence runs a command.

## The table

`Old key` is the key before this change, as macOS wrote it (Ctrl elsewhere). A context other than `app` is in the note.

| Command id | Title | Zed action | macOS | Linux | Windows | Old key | Note |
|---|---|---|---|---|---|---|---|
| `file.new` | New (Session or File) | `workspace::NewFile` | ⌘N | Ctrl+N | Ctrl+N | ⌘N |  |
| `file.open-folder` | Open Folder… | `workspace::Open` | ⌘O | Ctrl+K Ctrl+O | Ctrl+K Ctrl+O | ⌘O | Zed has no Ctrl+O on Linux and Windows, only Ctrl+K Ctrl+O. |
| `file.go-to-file` | Go to File… | `file_finder::Toggle` | ⌘P | Ctrl+P | Ctrl+P | ⌘P |  |
| `file.save` | Save | `workspace::Save` | ⌘S | Ctrl+S | Ctrl+S | ⌘S |  |
| `file.save-as` | Save As… | `workspace::SaveAs` | ⇧⌘S | Ctrl+Shift+S | Ctrl+Shift+S | ⇧⌘S |  |
| `file.close-tab` | Close Tab | `pane::CloseActiveItem` | ⌘W | Ctrl+W, Ctrl+F4 | Ctrl+W, Ctrl+F4 | ⌘W | Ctrl+F4 as well on Linux and Windows. |
| `file.rename` | Rename… | none | ⇧F2 | Shift+F2 | Shift+F2 | F2 | Zed binds F2 to renaming the symbol in the editor (`code.rename-symbol`). Zed's file rename is a key in its project panel; ⇧F2 here is ours. |
| `file.reveal` | Reveal in Finder | `editor::RevealInFileManager` | ⌘K R | Ctrl+K R | Ctrl+K R | - | Zed's `editor::RevealInFileManager`. |
| `edit.context-menu` | Open Context Menu at the Caret | `project_panel::OpenContextMenu` | ⇧F10 | Shift+F10 | Shift+F10 | - | Zed binds it in its project panel; here it opens the editor's menu hanging from the caret. |
| `tab.close-others` | Close Other Tabs | `pane::CloseOtherItems` | ⌥⌘T | Ctrl+Alt+T | Ctrl+Alt+Shift+T | ⌥⌘T | On Windows Zed adds Shift. |
| `tab.close-left` | Close Tabs to the Left | `pane::CloseItemsToTheLeft` | ⌘K E | Ctrl+K E | Ctrl+K E | - |  |
| `tab.close-right` | Close Tabs to the Right | `pane::CloseItemsToTheRight` | ⌘K T | Ctrl+K T | Ctrl+K T | - |  |
| `tab.close-clean` | Close Saved Tabs | `pane::CloseCleanItems` | ⌘K U | Ctrl+K U | Ctrl+K U | - |  |
| `tab.close-all` | Close All Tabs | `pane::CloseAllItems` | ⌘K W | Ctrl+K W | Ctrl+K W | - |  |
| `view.next-tab` | Next Tab | `pane::ActivateNextItem` | ⌥⌘→, ⇧⌘], ⌃⇥ | Ctrl+PgDn, Ctrl+Tab | Ctrl+PgDn, Ctrl+Tab | ⌃⇥ | Ctrl+Tab stays (Zed's tab switcher; here it steps to the next tab). ⌘} is the same key as ⇧⌘]. |
| `view.previous-tab` | Previous Tab | `pane::ActivatePreviousItem` | ⌥⌘←, ⇧⌘[, ⌃⇧⇥ | Ctrl+PgUp, Ctrl+Shift+Tab | Ctrl+PgUp, Ctrl+Shift+Tab | ⌃⇧⇥ | Ctrl+Shift+Tab stays (Zed's tab switcher). |
| `view.tab-1` | Show Tab 1 | `pane::ActivateItem 0` | ⌃1 | Alt+1 | Alt+1 | ⌘1 | Zed's `pane::ActivateItem`. |
| `view.tab-2` | Show Tab 2 | `pane::ActivateItem 1` | ⌃2 | Alt+2 | Alt+2 | ⌘2 |  |
| `view.tab-3` | Show Tab 3 | `pane::ActivateItem 2` | ⌃3 | Alt+3 | Alt+3 | ⌘3 |  |
| `view.tab-4` | Show Tab 4 | `pane::ActivateItem 3` | ⌃4 | Alt+4 | Alt+4 | ⌘4 |  |
| `view.tab-5` | Show Tab 5 | `pane::ActivateItem 4` | ⌃5 | Alt+5 | Alt+5 | ⌘5 |  |
| `view.tab-6` | Show Tab 6 | `pane::ActivateItem 5` | ⌃6 | Alt+6 | Alt+6 | ⌘6 |  |
| `view.tab-7` | Show Tab 7 | `pane::ActivateItem 6` | ⌃7 | Alt+7 | Alt+7 | ⌘7 |  |
| `view.tab-8` | Show Tab 8 | `pane::ActivateItem 7` | ⌃8 | Alt+8 | Alt+8 | ⌘8 |  |
| `view.tab-9` | Show Tab 9 | `pane::ActivateItem 8` | ⌃9 | Alt+9 | Alt+9 | ⌘9 |  |
| `view.tab-last` | Show Last Tab | `pane::ActivateLastItem` | ⌃0 | Alt+0 | Alt+0 | - | Zed's `pane::ActivateLastItem`. |
| `view.pane-1` | Focus Pane 1 | `workspace::ActivatePane 0` | ⌘1 | - | - | - | macOS only, as Zed (Linux and Windows use Alt+N for tabs). |
| `view.pane-2` | Focus Pane 2 | `workspace::ActivatePane 1` | ⌘2 | - | - | - |  |
| `view.pane-3` | Focus Pane 3 | `workspace::ActivatePane 2` | ⌘3 | - | - | - |  |
| `view.pane-4` | Focus Pane 4 | `workspace::ActivatePane 3` | ⌘4 | - | - | - |  |
| `view.pane-5` | Focus Pane 5 | `workspace::ActivatePane 4` | ⌘5 | - | - | - |  |
| `view.pane-6` | Focus Pane 6 | `workspace::ActivatePane 5` | ⌘6 | - | - | - |  |
| `view.pane-7` | Focus Pane 7 | `workspace::ActivatePane 6` | ⌘7 | - | - | - |  |
| `view.pane-8` | Focus Pane 8 | `workspace::ActivatePane 7` | ⌘8 | - | - | - |  |
| `view.pane-9` | Focus Pane 9 | `workspace::ActivatePane 8` | ⌘9 | - | - | - |  |
| `view.split-right` | Split Right | `pane::SplitRight` | ⌘\, ⌘K → | Ctrl+\, Ctrl+K → | Ctrl+\, Ctrl+K → | ⌘\ | ⌘K → is Zed's Atom-style split; ⌘\ as in VS Code. |
| `view.split-down` | Split Down | `pane::SplitDown` | ⌘K ↓ | Ctrl+K ↓ | Ctrl+K ↓ | ⇧⌘\ | Only the sequence; the old ⇧⌘\ is gone (Zed binds it to nothing, `⌘\|` is go to bracket). |
| `view.next-pane` | Focus Next Pane | `workspace::ActivatePaneRight, ActivatePaneDown` | ⌘K ⌘→, ⌘K ⌘↓ | Ctrl+K Ctrl+→, Ctrl+K Ctrl+↓ | Ctrl+K Ctrl+→, Ctrl+K Ctrl+↓ | ⌃⌥→ | Lotuspad's panes are an ordered list, so Right and Down both go to the next pane, Left and Up to the previous one. |
| `view.previous-pane` | Focus Previous Pane | `workspace::ActivatePaneLeft, ActivatePaneUp` | ⌘K ⌘←, ⌘K ⌘↑ | Ctrl+K Ctrl+←, Ctrl+K Ctrl+↑ | Ctrl+K Ctrl+←, Ctrl+K Ctrl+↑ | ⌃⌥← |  |
| `view.close-pane` | Close Pane | none | ⌃⌥\ | Ctrl+Alt+\ | Ctrl+Alt+\ | ⌃⌥\ | Ours (Zed has no key for closing a pane). |
| `markdown.preview` | Open Markdown Preview | `markdown::OpenPreview` | ⇧⌘V | Ctrl+Shift+V | Ctrl+Shift+V | - | Only while a Markdown file is shown; a terminal's own Ctrl+Shift+V pastes first. |
| `markdown.preview-side` | Open Markdown Preview to the Side | `markdown::OpenPreviewToTheSide` | ⌘K V | Ctrl+K V | Ctrl+K V | - | The keyboard stays in the file. |
| `view.folder-panel` | Folder Panel | `workspace::ToggleLeftDock` | ⌘B | Ctrl+B | Ctrl+B | ⌘B |  |
| `view.right-panel` | Toggle Right Panel | `workspace::ToggleRightDock` | ⌥⌘B, ⌘R | Ctrl+Alt+B | Ctrl+Alt+B | ⌥⌘B | Zed's right dock. ⌘R is its second key on macOS. |
| `view.terminal` | Terminal | `terminal_panel::Toggle, workspace::ToggleBottomDock` | ⌃`, ⌘J | Ctrl+`, Ctrl+J | Ctrl+`, Ctrl+J | ⌃` | Zed toggles its bottom dock with ⌘J and the terminal panel with Ctrl+`; here both open the terminal. |
| `terminal.new` | New Terminal | `workspace::NewTerminal` | ⌃⇧` | Ctrl+Shift+` | Ctrl+Shift+` | ⌃⇧` | Ctrl+~ is Ctrl+Shift+` on Linux and Windows. In a terminal ⌘N (macOS, Windows) makes a new terminal, as in Zed. |
| `git.files` | Show Folder Panel | `project_panel::ToggleFocus` | ⇧⌘E | Ctrl+Shift+E | Ctrl+Shift+E | - | Shows the folder panel (Zed focuses its project panel). Took ⇧⌘E from "Show Editor". |
| `git.panel` | Show Git Panel | `git_panel::ToggleFocus` | ⌃⇧G | Ctrl+Shift+G | Ctrl+Shift+G | - | Control, not Command, on macOS. |
| `view.outline` | Show Outline | `outline_panel::ToggleFocus` | ⇧⌘B | Ctrl+Shift+B | Ctrl+Shift+B | - | Shows the sidebar's outline page (Zed focuses its outline panel). |
| `agent.toggle` | Toggle Agent and Editor | `agent::ToggleFocus` | ⇧⌘/ | Ctrl+Shift+/ | Ctrl+Shift+/ | - | Zed's `agent::ToggleFocus` (⌘?): shows the agent, or the editor when the agent is already shown. |
| `agent.show` | Show Agent | none | ⇧⌘A | Ctrl+Shift+A | Ctrl+Shift+A | ⇧⌘A | Ours (Zed has no key); nothing of Zed's uses it. |
| `view.command-palette` | Command Palette… | `command_palette::Toggle` | ⇧⌘P | Ctrl+Shift+P, F1 | Ctrl+Shift+P, F1 | ⇧⌘P | F1 as well on Linux and Windows. |
| `view.theme-selector` | Select Color Theme… | `theme_selector::Toggle` | ⌘K ⌘T | Ctrl+K Ctrl+T | Ctrl+K Ctrl+T | ⇧⌘T (Use Tab's Theme) | Zed's theme selector key, now the picker with a live preview; Use Tab's Theme for Syntax Colours keeps no key and runs from the palette. |
| `view.wrap` | Toggle Word Wrap | `editor::ToggleSoftWrap` | ⌘K Z | Ctrl+K Ctrl+Z, Ctrl+K Z | Ctrl+K Ctrl+Z, Ctrl+K Z | - | Ctrl+K Ctrl+Z as well on Linux and Windows. |
| `view.close-panel` | Close Panel | `menu::Cancel` | ⎋ | Esc | Esc | ⎋ | Escape closes the open panel or menu. |
| `app.settings` | Settings… | `zed::OpenSettings` | ⌘, | Ctrl+, | Ctrl+, | ⌘, | Zed's ⌘, (Ctrl+,). |
| `view.zoom-in` | Zoom In | `zed::IncreaseBufferFontSize` | ⌘=, ⇧⌘= | Ctrl+=, Ctrl+Shift+= | Ctrl+=, Ctrl+Shift+= | - | The code size a point larger, kept as the setting. |
| `view.zoom-out` | Zoom Out | `zed::DecreaseBufferFontSize` | ⌘- | Ctrl+- | Ctrl+- | - | The code size a point smaller. |
| `view.zoom-reset` | Reset Zoom | `zed::ResetBufferFontSize` | ⌘0 | Ctrl+0 | Ctrl+0 | - | The default code size. |
| `app.keymap` | Open Key Map | `zed::OpenKeymap` | ⌘K ⌘S | Ctrl+K Ctrl+S | Ctrl+K Ctrl+S | - | Opens `~/.lotuspad/keymap`. |
| `app.settings-file` | Open Settings File | `zed::OpenSettingsFile` | ⌥⌘, | Ctrl+Alt+, | Ctrl+Alt+, | - | Opens `~/.lotuspad/settings.json`. |
| `app.quit` | Quit | `zed::Quit` | ⌘Q | Ctrl+Q | Ctrl+Q | ⌘Q |  |
| `find.show` | Find and Replace… | `buffer_search::Deploy` | ⌘F | Ctrl+F | Ctrl+F | ⌘F, ⌥⌘F | The old ⌥⌘F alias is gone: Zed binds it to its text finder. |
| `find.next` | Find Next | `search::SelectNextMatch` | ⌘G | F3, Ctrl+Alt+G | F3 | ⌘G | F3 on Linux and Windows; ⌃⌥G as well on Linux. |
| `find.previous` | Find Previous | `search::SelectPreviousMatch` | ⇧⌘G | Shift+F3, Ctrl+Alt+Shift+G | Shift+F3 | ⇧⌘G | ⇧F3 on Linux and Windows. |
| `find.in-files` | Find in Files… | `pane::DeploySearch` | ⇧⌘F | Ctrl+Shift+F | Ctrl+Shift+F | ⇧⌘F |  |
| `find.match-case` | Match Case | `search::ToggleCaseSensitive` | ⌥⌘C | Alt+C | Alt+C | ⌥⌘C |  |
| `find.whole-word` | Whole Word | `search::ToggleWholeWord` | ⌥⌘W | Alt+W | Alt+W | ⌥⌘W |  |
| `find.regex` | Regular Expression | `search::ToggleRegex` | ⌥⌘X | Alt+R | Alt+R | ⌥⌘R | Alt+R on Linux and Windows (Zed's `search::ToggleRegex`). |
| `find.in-selection` | In Selection | `search::ToggleSelection` | ⌥⌘L | Ctrl+Alt+Shift+L | Alt+L | ⌥⌘L |  |
| `go.line` | Go to Line… | `go_to_line::Toggle` | ⌃G | Ctrl+G | Ctrl+G | ⌘L | Control, not Command, on macOS; Ctrl+G on Linux and Windows, where Find Next is F3, so the old clash is gone (it was Ctrl+L before). |
| `go.symbol-in-file` | Go to Symbol in File… | `outline::Toggle` | ⇧⌘O | Ctrl+Shift+O | Ctrl+Shift+O | ⇧⌘O |  |
| `go.symbol-in-project` | Go to Symbol in Project… | `project_symbols::Toggle` | ⌘T | Ctrl+T | Ctrl+T | ⌘T |  |
| `code.complete` | Show Completions | `editor::ShowCompletions` | ⌃Space | Ctrl+Space | Ctrl+Space | ⌃Space | Control, not Command (macOS may use it for input sources). |
| `code.definition` | Go to Definition | `editor::GoToDefinition` | F12 | F12 | F12 | F12 |  |
| `code.declaration` | Go to Declaration | `editor::GoToDeclaration` | ⌃F12 | - | - | - | Zed has none on Linux and Windows. |
| `code.type-definition` | Go to Type Definition | `editor::GoToTypeDefinition` | ⌘F12 | Ctrl+F12 | - | ⌥F12 | Zed has none on Windows. The old ⌥F12 is Zed's "definition in a split". |
| `code.implementation` | Go to Implementation | `editor::GoToImplementation` | ⇧F12 | Shift+F12 | Ctrl+F12 | ⌘F12 | The old ⇧F12 (references) moved to ⌥⇧F12. |
| `code.references` | Find References | `editor::FindAllReferences` | ⌥⇧F12 | Alt+Shift+F12 | Alt+Shift+F12 | ⇧F12, ⌥⇧F12 |  |
| `code.usages` | Show Usages | none | ⌥⌘F7 | Ctrl+Alt+F7 | Ctrl+Alt+F7 | - | Ours (Zed has none): JetBrains' Show Usages, a popup of the uses at the caret; pressed again, or the popup's header button, it opens them as a results tab. On Linux a desktop may take Ctrl+Alt+F7 to switch consoles. |
| `references.next` | Go to Next Reference | none | F4 | F4 | F4 | - | Ours (Zed has no next-result action; its F4 starts the debugger, which Lotuspad lacks). Also JetBrains' and VS Code's keys. Works while a results tab exists. |
| `references.previous` | Go to Previous Reference | none | ⇧F4 | Shift+F4 | Shift+F4 | - | The same, backwards. |
| `code.incoming-calls` | Show Incoming Calls | `call_hierarchy::ShowIncomingCalls` | ⌘K ⌘H | Ctrl+K Ctrl+H | Ctrl+K Ctrl+H | ⌥⇧H | The old ⌥⇧H is gone. |
| `code.back` | Go Back | `pane::GoBack` | ⌃- | Ctrl+Alt+- | Alt+-, Alt+← | ⌃- | Control on macOS. Ctrl+Alt+- on Linux, Alt+- or Alt+← on Windows. |
| `code.forward` | Go Forward | `pane::GoForward` | ⌃⇧- | Ctrl+Alt+Shift+- | Alt+=, Alt+→ | ⌃⇧- | Control on macOS. Ctrl+Alt+Shift+- on Linux, Alt+= or Alt+→ on Windows. |
| `code.format` | Format Document | `editor::Format` | ⇧⌘I | Ctrl+Shift+I | Alt+Shift+F | ⌥⇧F | The old ⇧⌥F stays on Windows (Zed's key there). |
| `code.format-selection` | Format Selection | `editor::FormatSelections` | - | - | Ctrl+K Ctrl+F | - | Zed has this key on Windows only. |
| `code.signature` | Show Signature | `editor::ShowSignatureHelp` | ⌘I | Ctrl+I | Ctrl+I | ⇧⌘Space |  |
| `code.rename-symbol` | Rename Symbol… | `editor::Rename` | F2 | F2 | F2 | ⇧F6 | The old ⇧F6 is gone. |
| `code.quick-fix` | Quick Fix… | `editor::ToggleCodeActions` | ⌘. | Ctrl+. | Ctrl+. | ⌥↩ | The old ⌥↩ is gone (Zed: open excerpts). Took ⌘. from "Stop" in the editor. |
| `code.problems` | Show Problems | `diagnostics::Deploy` | ⇧⌘M | Ctrl+Shift+M | Ctrl+Shift+M | ⇧⌘M |  |
| `code.next-problem` | Go to Next Problem | `editor::GoToDiagnostic` | F8 | F8 | F8 | - | New command. |
| `code.previous-problem` | Go to Previous Problem | `editor::GoToPreviousDiagnostic` | ⇧F8 | Shift+F8 | Shift+F8 | - | New command. |
| `code.next-change` | Go to Next Change | `editor::GoToHunk` | ⌘F8 | Alt+. | Alt+. | - | New command: the next run of changed lines (the gutter's bars). |
| `code.previous-change` | Go to Previous Change | `editor::GoToPreviousHunk` | ⇧⌘F8 | Alt+, | Alt+, | - | New command. |
| `agent.inline-assist` | Inline Assist | `assistant::InlineAssist` | ⌃↩ | Ctrl+Enter | Ctrl+Enter | ⌘K | Control+Enter on macOS (⌘K is a prefix now). |
| `agent.add-selection` | Add to Agent Thread | `agent::AddSelectionToThread` | ⇧⌘. | Ctrl+Shift+. | Ctrl+Shift+. | ⇧⌘. | Zed's ⌘>. |
| `agent.effort-cycle` | Change Effort | none | ⇧⌘D | Ctrl+Shift+D | Ctrl+Shift+D | - | Context `agent`. New command: the next effort the running model takes, as opencode's variant cycle (⇧⌘D) does. |
| `agent.stop` | Stop | none | ⌘. | Ctrl+. | Ctrl+. | ⌘. | Context `agent`. Zed has no stop key. In the agent view ⌘. stops (agent context); ⌥⌘. stops anywhere, because ⌘. is Zed's quick fix in the editor. |
| `agent.stop` | Stop | none | ⌥⌘. | Ctrl+Alt+. | Ctrl+Alt+. | ⌘. | Zed has no stop key. In the agent view ⌘. stops (agent context); ⌥⌘. stops anywhere, because ⌘. is Zed's quick fix in the editor. |
| `agent.allow` | Allow | `agent::AllowOnce` | ⌘Y | Alt+Shift+A | Alt+Shift+A | - | Context `agent`. New command: answers the approval card, in the agent view. |
| `agent.allow-always` | Always Allow | `agent::AllowAlways` | ⌥⌘Y | Alt+Shift+Q | Alt+Shift+Q | - | Context `agent`. New command. |
| `agent.reject` | Deny | `agent::RejectOnce` | ⌥⌘Z | Alt+Shift+X | Alt+Shift+X | - | Context `agent`. New command. |
| `task.run` | Run Task… | `task::Spawn` | ⇧⌘R | Alt+Shift+T | Alt+Shift+T | ⌥⇧T |  |
| `task.rerun` | Rerun Last Task | `task::Rerun` | ⌥⌘R | Alt+T, Ctrl+Shift+R | Alt+T, Ctrl+Shift+R | ⌥T | Ctrl+Shift+R as well on Linux and Windows. |
| `git.toggle-blame` | Toggle Line Blame | `git::Blame` | ⌥⌘G B | Alt+G B | Alt+G B | - | Zed's `git::Blame` toggles its blame gutter; here it toggles the caret line's blame. |
| `git.toggle-change` | Show or Hide Change at Caret | `editor::ToggleSelectedDiffHunks` | ⌘' | Ctrl+' | Ctrl+' | - | New command: opens the change at the caret inline (its removed lines above it), or closes it. A press on the gutter's bar does the same. |
| `git.expand-changes` | Expand All Changes | `editor::ExpandAllDiffHunks` | ⇧⌘' | Ctrl+Shift+' | Ctrl+Shift+' | - | New command. |
| `git.collapse-changes` | Collapse All Changes | `editor::CollapseAllDiffHunks` | - | - | - | - | New command; Zed has no key for it. |
| `git.stage-change` | Stage Change at Caret | `git::ToggleStaged` | ⌥⌘Y | Ctrl+Alt+Y | Ctrl+Alt+Y | - | New command. In the agent view ⌥⌘Y is Always Allow (agent context). |
| `git.restore-change` | Restore Change at Caret | `git::Restore` | ⌥⌘Z | Ctrl+Alt+Z | Ctrl+Alt+Z | - | New command: puts the base lines back, one undo step. In the agent view ⌥⌘Z is Deny (agent context). |
| `git.commit` | Commit | `git::Commit` | ⌘↩ | Ctrl+Enter | Ctrl+Enter | - | Context `git`. In the Git panel (git context). |
| `git.stage-all` | Stage All Changes | `git::StageAll` | ⌃⌘Y | Ctrl+Space | Ctrl+Space | - | Context `git`. In the Git panel. |
| `git.unstage-all` | Unstage All Changes | `git::UnstageAll` | ⌃⇧⌘Y | Ctrl+Shift+Space | Ctrl+Shift+Space | - | Context `git`. In the Git panel. |
| `terminal.new` | New Terminal | `workspace::NewTerminal` | ⌘N | - | Ctrl+N | ⌃⇧` | Context `terminal`. Ctrl+~ is Ctrl+Shift+` on Linux and Windows. In a terminal ⌘N (macOS, Windows) makes a new terminal, as in Zed. |
| `terminal.clear` | Clear Terminal | `terminal::Clear` | ⌘K | Ctrl+Shift+L | Ctrl+Shift+L | - | Context `terminal`. Clears the screen and the scrollback and keeps the prompt; the program is not told. |
| `edit.undo` | Undo | `editor::Undo` | ⌘Z | Ctrl+Z | Ctrl+Z | ⌘Z |  |
| `edit.redo` | Redo | `editor::Redo` | ⇧⌘Z | Ctrl+Shift+Z | Ctrl+Shift+Z | ⇧⌘Z |  |
| `edit.cut` | Cut | `editor::Cut` | ⌘X | Ctrl+X | Ctrl+X | ⌘X |  |
| `edit.copy` | Copy | `editor::Copy` | ⌘C | Ctrl+C | Ctrl+C | ⌘C |  |
| `edit.paste` | Paste | `editor::Paste` | ⌘V | Ctrl+V | Ctrl+V | ⌘V |  |
| `edit.select-all` | Select All | `editor::SelectAll` | ⌘A | Ctrl+A | Ctrl+A | ⌘A |  |
| `edit.select-line` | Select Line | `editor::SelectLine` | ⌘L | Ctrl+L | Ctrl+L | - | New in the editor. |
| `edit.add-next-match` | Add Next Occurrence | `editor::SelectNext` | ⌘D | Ctrl+D | Ctrl+D | ⌘D |  |
| `edit.select-all-matches` | Select All Occurrences | `editor::SelectAllMatches` | ⇧⌘L | Ctrl+Shift+L | Ctrl+Shift+L | ⇧⌘L |  |
| `edit.expand-selection` | Expand Selection | `editor::SelectLargerSyntaxNode` | ⌃⇧⌘→ | Alt+Shift+→ | Alt+Shift+→ | - | New in the editor, VS Code's keys (ADR 0120). By the language server's `textDocument/selectionRange`, else by the text's shape. |
| `edit.shrink-selection` | Shrink Selection | `editor::SelectSmallerSyntaxNode` | ⌃⇧⌘← | Alt+Shift+← | Alt+Shift+← | - | New in the editor (ADR 0120). Gives back the selection before the last expand. |
| `edit.add-caret-above` | Add Caret Above | `editor::AddSelectionAbove` | ⌥⌘↑ | Alt+Shift+↑ | Ctrl+Alt+↑ | ⌥⌘↑ | Zed also binds ⌃⌘P. |
| `edit.add-caret-below` | Add Caret Below | `editor::AddSelectionBelow` | ⌥⌘↓ | Alt+Shift+↓ | Ctrl+Alt+↓ | ⌥⌘↓ | Zed also binds ⌃⌘N. |
| `edit.move-line-up` | Move Line Up | `editor::MoveLineUp` | ⌥↑ | Alt+↑ | Alt+↑ | - |  |
| `edit.move-line-down` | Move Line Down | `editor::MoveLineDown` | ⌥↓ | Alt+↓ | Alt+↓ | - |  |
| `edit.duplicate-line-up` | Duplicate Line Up | `editor::DuplicateLineUp` | ⌥⇧↑ | Ctrl+Alt+Shift+↑ | Alt+Shift+↑ | - |  |
| `edit.duplicate-line-down` | Duplicate Line Down | `editor::DuplicateLineDown` | ⌥⇧↓ | Ctrl+Alt+Shift+↓ | Alt+Shift+↓ | - |  |
| `edit.delete-line` | Delete Line | `editor::DeleteLine` | ⇧⌘K | Ctrl+Shift+K | Ctrl+Shift+K | - |  |
| `edit.join-lines` | Join Lines | `editor::JoinLines` | ⌃J | Ctrl+Shift+J | Ctrl+Shift+J | - |  |
| `edit.toggle-comment` | Toggle Comment | `editor::ToggleComments` | ⌘/ | Ctrl+/ | Ctrl+/ | - |  |
| `edit.indent` | Indent Lines | `editor::Indent` | ⌘] | Ctrl+] | Ctrl+] | - | Indents the lines, with or without a selection (Tab inserts a tab). |
| `edit.outdent` | Outdent Lines | `editor::Outdent` | ⌘[ | Ctrl+[ | Ctrl+[ | - |  |
| `edit.newline-below` | New Line Below | `editor::NewlineBelow` | ⌘↩ | - | - | - | Ctrl+Enter is the inline assist's on Linux and Windows, as in Zed. |
| `edit.newline-above` | New Line Above | `editor::NewlineAbove` | ⇧⌘↩ | Ctrl+Shift+Enter | Ctrl+Shift+Enter | - |  |
| `edit.go-to-bracket` | Go to Matching Bracket | `editor::MoveToEnclosingBracket` | ⌃M | Ctrl+M | Ctrl+Shift+\ | - | ⌘⇧\ (Zed's ⌘\\|) as well on macOS. |
| `edit.fold` | Fold | `editor::Fold` | ⌥⌘[ | Ctrl+Shift+[ | Ctrl+Shift+[ | ⌥⌘[ |  |
| `edit.unfold` | Unfold | `editor::UnfoldLines` | ⌥⌘] | Ctrl+Shift+] | Ctrl+Shift+] | ⌥⌘] |  |
| `edit.fold-all` | Fold All | `editor::FoldAll (Zed: ⌘K ⌘0)` | ⌥⇧⌘[ | Ctrl+Alt+Shift+[ | Ctrl+Alt+Shift+[ | ⌥⇧⌘[ | Zed folds all with ⌘K ⌘0; that needs a sequence that presses an editor key, not done. The key stays ours. |
| `edit.unfold-all` | Unfold All | `editor::UnfoldAll (Zed: ⌘K ⌘J)` | ⌥⇧⌘] | Ctrl+Alt+Shift+] | Ctrl+Alt+Shift+] | ⌥⇧⌘] | Zed: ⌘K ⌘J (not done). The key stays ours. |

### Commands with no default key

| Command id | Title | Old key |
|---|---|---|
| `file.reopen-encoding` | Reopen with Encoding… | - |
| `file.save-encoding` | Save with Encoding… | - |
| `file.open-terminal` | Open in Terminal | - |
| `agent.compact` | Compact Conversation | - |
| `agent.new-worktree-session` | New Session in a Worktree | - |
| `agent.add-problems` | Add Problems to Agent Thread | - |
| `agent.show-editor` | Show Editor | ⇧⌘E |
| `app.language-servers` | Language Servers… | - |
| `edit.copy-trimmed` | Copy and Trim | - |
| `task.tests` | Run Tests | - |
| `view.minimap` | Toggle Minimap | - |
| `git.permalink` | Copy Permalink to Line | - |
| `git.file-history` | View File History | - |
| `git.line-commit` | Show Commit for Line | - |
| `git.compare-head` | Compare with HEAD | - |
| `review.open` | Review Session Changes | - |
| `git.new-branch` | New Branch… | - |
| `code.restart-servers` | Restart Language Servers | - |
| `code.server-settings` | Open Language Server Settings | - |
| `code.outgoing-calls` | Show Outgoing Calls | - |
