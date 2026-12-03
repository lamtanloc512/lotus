# The command registry

> Vietnamese reader copy: [command-registry.vi.md](command-registry.vi.md).

Task 2.3 of the Lotuspad plan. Written 2026-12-02 against `main` at `f0e509b`.

## The problem

Lotuspad's commands live in three places that do not know about each other:

- the macOS menu bar, `Lotuspad.MENUS`: `lotus.api.Menu` items that press a keystroke;
- the key bindings, `PadView.keys`: 39 `onKey("mod-s", msg)` bindings on the window's root;
- the right-click menus, `Menus.entries`: `MenuEntry` items that send a message and show a shortcut
  typed by hand (`.shortcut("⌘N")`).

Nothing lists the commands, so there can be no command palette, no key map the user edits and no Vim
mode. The three places already drift. The right-click menus show ⌥⌘N, ⌥⌘C and ⌥⇧⌘C, which nothing
binds, and they show macOS glyphs on every platform.

## Decision

1. A command is a value, `Command<S, M>`: an id, a title, a category and an action. The action is either
   `Send`, a function from the state to the message (empty when the command is disabled), or `Press`, a
   keystroke the focused text field handles itself (Undo, Copy, Move Line Up).
2. Keys are a separate value, `Keymap`: rules that bind a key sequence in a context to a command id, or
   unbind it. The defaults and the user's key map have the same format, and `defaults.then(user)` overlays
   one on the other.
3. One `CommandRegistry<S, M>` feeds three outputs through pure functions. `keys` gives the `onKey`
   bindings for a box, `menus` gives the `lotus.api.Menu` list for the menu bar, and `palette` filters
   commands by a query. `problems` lists every broken reference and key conflict.
4. The types live in `lotus.pad`, are generic in `S` and `M`, and use nothing but `lotus.api`. They move to
   `lotus.api` unchanged when a second program needs them.
5. Dispatch does not change. The view still attaches `onKey` bindings, the runtime still bubbles keys from
   the focus, and menu items still press keystrokes. No change to `lotus.api`, `lotus.core` or
   `lotus.desktop`.

## The types

All four are immutable records (the `paradigm-choice` table: data and pure functions).

### `Command<S, M>`

```java
record Command<S, M>(Command.Id id, String title, String category, Command.Action<S, M> action)

record Id(String value)                  // "file.save": lower-case words joined by dots, at least two
sealed interface Action<S, M> permits Send, Press
record Send<S, M>(Function<? super S, Optional<M>> message)   // empty: disabled in this state
record Press<S, M>(String keystroke)                         // the focused text field does the work

static Command<S, M> send(String id, String title, String category, M message)       // always enabled
static Command<S, M> when(String id, String title, String category,
                          Function<? super S, Optional<M>> message)
static Command<S, M> press(String id, String title, String category, String keystroke)
Optional<M> message(S state)    // Send: the function; Press: empty
boolean enabled(S state)        // Send: the message is present; Press: always
```

The message depends on the state because several of today's keys do. ⌘N sends `NewSession` in the
agent view and `NewDoc` in the editor, ⌥⌘T closes the tabs other than the active one, and F2 renames the
open file. One function returning `Optional<M>` makes "enabled" and "the message" a single fact. A
separate `enabled` predicate would leave a message to compute for a disabled command, and today's code
shows what that leads to: F2 with no open file sends `PanelClose` because `onKey` needs some message.

`Press` exists because the runtime owns text editing. Undo, Cut, Copy, Paste, Select All and the line
commands of task 1.12 are `EditKeys` in `lotus.core`, not messages. The Edit menu and the editor's
right-click menu already reach them by pressing their keystroke (`Menu.edit()`, `MenuEntry.presses`).
Registering them as `Press` commands puts them in the menu bar, the palette and the conflict check
without inventing messages for them.

### `Keymap`

```java
record Keymap(List<Keymap.Rule> rules)           // no two rules share a context and keys

record Context(String name)                       // Context.APP is "app"; later "vim.normal", "composer"
record Keys(List<String> strokes)                 // "ctrl-k ctrl-s", each stroke in normal form
static Keys Keys.parse(String text)               // strokes split on spaces; throws on an unknown key
List<Keystroke> Keys.resolve(Platform platform)
sealed interface Rule permits Bind, Unbind
record Bind(Context context, Keys keys, Command.Id command)
record Unbind(Context context, Keys keys)
sealed interface Match permits Run, Pending, None // Run(Command.Id)

static Keymap empty()
static Keymap of(List<Rule> rules)                // throws if two rules share a context and keys
static Bind bind(Context context, String keys, String command)
static Unbind unbind(Context context, String keys)
Keymap then(Keymap over)                          // over's rules win
List<Bind> bindings()                             // the Bind rules, in order
Optional<Keys> first(Context context, Command.Id command)   // the first one-stroke binding
Match match(Platform platform, List<Context> active, List<Keystroke> typed)
List<String> conflicts(Platform platform)
```

A stroke is kept symbolic (`mod` stays `mod`), because the view does not know the platform; the runtime
resolves `mod` when a key arrives, as `onKey` does today. `Keys` writes each stroke in one normal form:
the modifiers in the order `mod ctrl alt shift cmd`, aliases folded (`option` to `alt`, `command` to
`cmd`), and the key's own token. So `shift-mod-k` and `mod-shift-k` are the same keys, and a user rule
for either replaces a default for the other.

`then` replaces each rule of the base whose context and keys the overlay also has, in place, and appends
the overlay's other rules. An `Unbind` stays in the result even when it removed nothing, so that `then` is
associative. A user who moves Save from ⌘S to ⌘⇧X writes two rules, `Unbind(app, mod-s)` and
`Bind(app, mod-shift-x, file.save)`. Key map editors in VS Code and Zed write the same two entries.

`match` walks the active contexts from the innermost. In each context, an exact binding returns `Run` (the
first in rule order, and before any longer binding), a binding that `typed` starts returns `Pending`, and
otherwise the walk goes on outward. Nothing matching
returns `None`. Today's keys are single strokes and go through `onKey`; `match` is there for sequences
(Vim's `g g`, Emacs-style `ctrl-k ctrl-s`), and a law ties the two together.

`conflicts(platform)` reports two bindings in one context whose keys are equal, or one a prefix of the
other, once `mod` is resolved for that platform. `mod-g` and `ctrl-g` differ as text and collide on
Windows and Linux.

### `MenuBar`

```java
record MenuBar(List<MenuBar.Menu> menus)
record Menu(String title, List<Item> items)
sealed interface Item permits Ref, Renamed, Separator
record Ref(Command.Id command)                    // shows the command's title
record Renamed(Command.Id command, String label)  // shows label instead
```

The menu bar is a layout of command ids, kept apart from the commands. One command can sit in two menus,
and `Renamed` covers a menu that names a command for its place. Today's Agent menu has "New Session" and
the File menu has "New (Session or File)", and both press ⌘N.

### `CommandRegistry<S, M>`

```java
record CommandRegistry<S, M>(List<Command<S, M>> commands)   // unique ids, in order

static CommandRegistry<S, M> of(List<Command<S, M>> commands) // throws on a repeated id
Optional<Command<S, M>> find(Command.Id id)
List<Key<M>> keys(Keymap keymap, Keymap.Context context, S state)  // record Key<M>(String keystroke, M message)
List<lotus.api.Menu> menus(MenuBar bar, Keymap keymap)
List<Command<S, M>> palette(String query)
List<String> problems(Keymap keymap, MenuBar bar, Platform platform)
```

`keys` returns, in key map order, every one-stroke binding in `context` whose command is a registered
`Send` command enabled in `state`, with its message. The view puts them on the box:
`for (var k : registry.keys(keymap, APP, m)) box = box.onKey(k.keystroke(), k.message());`.

`menus` turns each `Ref` and `Renamed` into a `lotus.api.Menu.Command` that presses a keystroke. For a
`Press` command it is the command's own keystroke; for a `Send` command it is `keymap.first(APP, id)`.
An item it cannot resolve (an unknown id, a `Send` command with no one-stroke binding in `app`) is left
out, and `problems` names it.

`palette` matches the query, lower-cased and stripped, as a subsequence of `category + ": " + title`. It
ranks titles that start with the query first, then titles that contain it, then commands whose category
and title together contain it (`find reg` for Find: Regular Expression), then the rest, and keeps registry
order within a rank (the tiers are `Search.tier`, shared with quick open and the symbol pickers). A blank
query returns every command in registry order. Filtering out disabled commands is the caller's choice
(task 2.4), since `palette` does not see the state.

`problems` returns one readable line per fault:

- a key map rule names an unregistered command;
- a key map rule binds a `Press` command (the text field owns that key, so the binding would never fire);
- two bindings conflict on `platform` (`Keymap.conflicts`);
- an `app` binding uses the keystroke of a `Press` command, so a focused text field swallows it;
- a menu item names an unregistered command;
- a menu item names a `Send` command with no one-stroke binding in `app`.

## Laws

Each law is a jqwik property in `KeymapLawsTest` or `CommandRegistryLawsTest`.

| Law | Statement |
|---|---|
| Overlay identity | `Keymap.empty().then(k).equals(k)` and `k.then(Keymap.empty()).equals(k)`: an empty user key map changes nothing |
| Overlay associativity | `a.then(b).then(c).equals(a.then(b.then(c)))` |
| Overlay wins | for every keys `t` in a context, the command `a.then(b)` runs for `t` (or none) is `b`'s when `b` has a rule for `t`, else `a`'s. `Pending` depends on the longer bindings left in both, so the whole `match` answer equals the owner's only when neither binds a sequence that `t` starts |
| Normal form | `Keys.parse(k.toString()).equals(k)`; two spellings of the same keys parse equal |
| One rule per keys | `Keymap.of` throws when two rules share a context and keys, in any spelling |
| Lookup matches bindings | with no conflicts, every binding `b` gives `match(p, [b.context], b.keys) == Run(b.command)` and every proper prefix of `b.keys` gives `Pending` |
| Inner context wins | a binding in the innermost active context shadows one for the same keys further out |
| Conflicts are found | two bindings in one context whose keys collide on `p` show up in `conflicts(p)`; bindings in different contexts never do |
| Keys resolve | every key from `registry.keys(keymap, c, s)` is a one-stroke binding in `c` of a registered `Send` command, and its message is `command.message(s)`; every such enabled binding is there |
| Menus resolve | when `problems` is empty, `menus` has the bar's titles and one item per `Ref` or `Renamed`, labelled as the layout says, and each item's keystroke runs its command (`match` gives `Run(id)`, or it is the `Press` keystroke) |
| Problems are found | an unknown id in the key map or the menu bar shows up in `problems`, naming it |
| Palette is a subset | `palette(q)` holds only registered commands, each once |
| Palette is stable | commands of the same rank keep registry order; a blank query returns all commands in registry order |
| Palette narrows | `palette(q + c)` is contained in `palette(q)` |

Lotuspad's own table adds one example-based test: on every platform, `problems` of the real registry, key
map and menu bar is empty.

## Where the types live

`lotus.api` holds `Menu`, `Keystroke` and `Handler.OnKey`, so the registry would sit well beside them. It
stays out for now. Lotuspad is the only program with a menu bar or a palette (`lotus.examples` has
neither), and `java-api-design` says a public API is a promise forever. Code in `lotus.pad` can change
freely. The types are generic in `S` and `M` and import only `lotus.api` and `java.base`, so moving them is
a package rename.

`lotus.kit` is the design system: tokens and components. The palette's look (task 2.4) stayed in `lotus.pad`
(`Palette`, `Picking`): its list is built from kit components, and the field it shares with the symbol
pickers needs an editor with captured keys, which the kit has no component for. The command model does not
belong in the kit either.

## How the later tasks plug in

**2.4, command palette (built, `Palette`).** A layer over either view (a `ui.stack` layer after the
menus, so it works in the Agent view, which has no bar). Its state, `Palette.State`, is the open bar (text
and chosen row) and the commands run from it in this run of the app, most recent first, at most five, not
on disk; it lives in `Code.State` beside the symbol picker's, so `Pad.Model`'s constructor calls did not
change. The rows are `Palette.listed(registry, state, recent, typed)`, a pure function: the registry's `Send`
commands that give a message in the state (a disabled command is left out, as the open question said it
could be), except the palette itself, each once. An empty field starts with the recent commands that still
qualify, then registry order. Typed text keeps what `registry.palette(query)` ranks, so the category
counts. Each row shows the category, the title and `keymap.first(APP, id)` as `Keystroke.label(platform)`
(⇧⌘P on macOS, Ctrl+Shift+P elsewhere); a command with several bindings shows the first. Enter or a click
sends the command's message for the state through `Pad.update`, as its key would, and closes the bar;
Escape closes it and changes nothing. The field and the window of rows that follows the chosen row are
`Picking`, shared with the symbol pickers.

`Press` commands are not listed. A pressed key reaches the focused node, and the palette's own field is
the focused node until its layer is gone; no `Effect` or `Cmd` presses a key for the program after a frame,
so the keystroke cannot be sent to the editor that had focus before. Focus does come back by itself:
when the bar's field leaves the tree, the runtime focuses the first `autofocus` node again (the editor, or
the composer in the Agent view). Listing Undo, Copy and the rest needs a new `lotus.api.Cmd` or
`Interaction.Effect` that presses a key for the focused node (open question 8). Only runs from the palette
count as recent: a key sends a bare message, with no command id to record.

**2.5, user key map (built, see `UserKeys`; it is kept in the model rather than in `Prefs`, being a file of its own).** Parse `~/.lotuspad/keymap` into a `Keymap` at the boundary (a `Result`, never an
exception, with a round-trip law), keep it in `Prefs`, and use `defaults.then(user)` everywhere the
defaults are used today. Show `problems` for the merged key map in the settings. The native menu bar is
installed once at start-up, so a changed key reaches the menu after a restart, unless `lotus.desktop`
learns to reinstall menus.

**2.10, Vim mode.** Modes are contexts: `vim.normal`, `vim.insert`, `vim.visual`, put innermost when Vim is
on. Sequences are `Keys` with several strokes, and `match` already answers `Pending`. What Vim still
needs is in the runtime: a way for the editor to pass unbound strokes to the program in normal mode
instead of typing them, and a pending sequence kept in the model with a timeout (`Cmd.after`). Counts
(`3dd`) belong to Vim's own state machine, which then runs the command three times.

**6.2, slash commands.** A slash command is a third trigger beside keys and menu items: a table from a name
(`/compact`) to a `Command.Id`, read by the composer. Custom commands loaded from files become `Send`
commands whose message carries the prompt, added to the registry when the folder is read. A slash command
that takes arguments sends a `Harness` message with them; the registry does not model arguments.

**7.4, extensions.** An extension contributes values: commands, key map rules and menu items. Its
commands' ids start with its own name (`ext.prettier.format`), checked at the boundary where the
extension loads, so a repeated id never reaches `CommandRegistry.of`. A sealed `Pad.Msg` cannot grow new
records, so an extension command's message is one generic record such as `Extensions.Run(Command.Id)`,
routed to the extension by the shell.

**Branches merged before this one.** They are collected on `integrate/haiku-batch`. `task/go-to-line`
adds a Find menu item "Go to Line…" and a root binding `ctrl-g`. In the registry that is
`Command.send("find.go-to-line", "Go to Line…", "Find", new Pad.GoToLineShow())`, a rule
`bind(APP, "ctrl-g", "find.go-to-line")` and `MenuBar.item` in the Find menu after a separator. The conflict
law then fails on Windows and Linux, where `mod-g` (Find Next) is also `ctrl-g`. Today's code hides it
because the first `onKey` wins, so Go to Line cannot be reached there. `task/lsp-requests` adds three root
keys, `mod-f12`, `alt-f12` and `shift-mod-space`, which are three more `Send` commands. `task/line-commands`
adds editor keys in `EditKeys` and no menu items. They become `Press` commands (`edit.move-line-up` on
`alt-up`, and so on) so the palette lists them. Since `b860af1` they work on every platform except Join
Lines (`ctrl-j`), which is still macOS only.

Both migration commits were tried on `integrate/haiku-batch` (cherry-picked, then thrown away). The menu
and key comparisons, `LotuspadTest` and `CodeTest` pass with the additions above, and the problems test
fails with exactly one line: `app: mod-g (find.next) and ctrl-g (find.go-to-line) are the same keys on
WINDOWS`.

## Rejected alternatives

| Alternative | Why not |
|---|---|
| The default keystroke as a field of `Command` | A command can have several keys (⌘F and ⌥⌘F open Find), keys differ by context and later by platform, and the user's key map needs a format anyway. One rule format for defaults and user, as Zed and VS Code do it |
| `enabled` as a predicate beside a message function | Two facts that must agree. The `PanelClose` fallbacks for F2 and ⌥⌘T exist because a disabled key still had to name a message |
| Commands as `Msg` records listed in a table | Several messages depend on the state (`CloseOthers(active)`), runtime editing has no message, and extensions cannot add records to a sealed `Msg` |
| A new dispatch path: `Handler.OnCommand`, or menu items sending command ids | Needs changes to `lotus.api`, `lotus.core` and `lotus.desktop`, and `onKey` bubbling already dispatches. Worth doing when menus must show disabled items or follow a changed key map at run time |
| Put the types in `lotus.api` now | One program uses them. Move them when a second one does |
| A key map keyed by resolved `Keystroke` | The view would need the platform, which belongs to the runtime. Headless tests run as macOS on any machine |

## The migration

The last commit moves Lotuspad onto the registry and changes no behaviour. `PadCommands` holds the
registry, the default key map and the menu bar. `PadView.keys` asks the registry for its `onKey` bindings,
and `Lotuspad.MENUS` becomes `REGISTRY.menus(MENU_BAR, KEYS)`. A test compares the derived menus with
the old literal list, and the root bindings with the old ones for the agent view, the editor view, and with
and without an open file. The right-click menus do not move. Their items act on the clicked target, not
the active one, and deriving their shortcuts from the key map would change what they show (see the open
questions).

## Open questions for the coordinator

1. After `task/go-to-line` merges, `ctrl-g` and `mod-g` collide on Windows and Linux, and the conflict test
   fails. Pick another default there, or make the defaults a function of the platform. Settled when the
   branches were merged: Go to Line is `mod-l` on every platform, and the conflict test passes.
2. Join Lines (`ctrl-j`) exists only on macOS in `EditKeys`. Register it only there (a registry built
   from the platform), or give it a key on every platform.
3. F2 with no open file and ⌥⌘T with no tab send `PanelClose`, which closes an open panel. The migration
   keeps that. Making them disabled (an empty message) is a one-line change in `PadCommands` each.
4. Agent → New Session presses ⌘N, so in the editor view it opens a new file. The migration keeps that.
5. The right-click menus show shortcuts that nothing binds (⌥⌘N, ⌥⌘C, ⌥⇧⌘C) and macOS glyphs on every
   platform. Taking them from `keymap.first(...)` fixes both, and changes what the menus show.
6. A user key map reaches the native menu bar only after a restart, and the menu bar cannot grey out a
   disabled command. Both need `lotus.desktop` to rebuild menus from the program, a change to schedule
   with 2.5.
7. `Press` commands cannot be rebound until `EditKeys` becomes data in `lotus.core`. Until then
   `problems` reports a user rule that binds one.
8. The palette does not list `Press` commands (Undo, Redo, Cut, Copy, Paste, Select All), because nothing
   lets a program press a key for the field that will have focus once its own layer closes. A `Cmd` or
   `Effect` that presses a key after the next frame, in `lotus.api` and `lotus.core`, would let it list them.

## Update (2026-12-03): sequences, platform keys and contexts

The design above holds, with these changes ([keymap-zed.md](keymap-zed.md) has the table):

- `keys` returns every binding in a context, of one stroke or of a sequence (`Box.onKey("mod-k mod-s", ...)`); the runtime
  waits for the rest (`lotus.core.Chords`). `problems` still reports a conflict between a binding and a prefix of
  another in one context.
- The default key map is made for a platform, `PadCommands.keys(platform)`, from the one table `ZedKeys`; `Command.Press`
  has a stroke per platform (an empty one where the editor has no key).
- Keys have contexts that are boxes: `app`, `agent`, `terminal`, `git`. A menu item needs a one-stroke binding only on
  macOS, the one platform with a menu bar. `Keymap.shown` and `shownAnywhere` give the keys to write beside a command:
  the first one-stroke binding, else the first sequence, as `⌘K ⌘S`.
