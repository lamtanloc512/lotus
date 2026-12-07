# 73. Accessibility

> Vietnamese reader copy: [0073-accessibility.vi.md](0073-accessibility.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted. Step 1 built (2026-12-05), step 2 built (2026-12-06), step 3 built (2026-12-06), step 4 built
  (2026-12-06), step 5 built (2026-12-06), step 6 built (2026-12-06); the checks by hand on a Mac for steps 3 and 4, on
  Windows for step 5, and with a reader for step 6 are still to do.
- **Context:** No screen reader can read a lotus-ui window today:
  - A box has no role, name or state.
  - The runtime gives the operating system no tree.
  - `lotus.platform`, which was to hold this, is only planned.

  VoiceOver on macOS, Narrator and NVDA on Windows, and Orca on Linux see one empty view. What exists is the other half:
  - keyboard focus and Tab order ([ADR 0017](0017-keyboard.md));
  - reduced motion ([ADR 0002](0002-animation.md));
  - contrast checks in `Colors` ([ADR 0021](0021-looks.md)).

  The goal is that every control in `lotus.kit` and every screen of Lotuspad can be found, named, read and worked with a screen reader, on the three desktops. The goal includes the text in editors, inputs and the terminal. When no reader listens, frames must cost exactly what they cost now.

## Three ways weighed

- **A. AccessKit's C library through the FFM API.**
  - One tree format (nodes with a role, a name, a state, bounds, children, text runs and actions).
  - Adapters to NSAccessibility (macOS), UI Automation (Windows) and AT-SPI (Linux).
  - Licensed MIT or Apache-2.0.
  - The C API has every piece needed:
    - `accesskit_macos_subclassing_adapter_new`, `accesskit_windows_subclassing_adapter_new` and `accesskit_unix_adapter_new`, each taking an activation, an action and a deactivation callback;
    - `accesskit_tree_update_*` and `accesskit_node_set_*` to describe nodes;
    - `*_update_if_active` to send changes, which does nothing while no reader listens;
    - text runs with character lengths and positions, `text_selection`, and the `SET_TEXT_SELECTION` and `REPLACE_SELECTED_TEXT` actions.
  - Cost: one native library per platform to ship and load, built by someone else.
- **B. Our own bridge per platform.**
  - macOS: NSAccessibility through `Objc`, which already adds classes whose methods call back into Java.
  - Windows: a UI Automation COM provider through FFM.
  - Linux: AT-SPI over D-Bus.
  - Three large, separate pieces of work, each with its own bugs. COM providers written by hand through FFM are hard to get right.
- **C. `javax.accessibility`.** It needs AWT peers, and our windows are JWM's, not AWT's. It is not usable.

## Decision

Take A. Semantics are data in `lotus.api`. The tree is a pure function in `lotus.core`. The bridge is one engine in `lotus.desktop`. It ships in six steps, each with its laws.

**1. Semantics as data (`lotus.api`)**

- `Access`, a value set on a box's `Style`:
  - `role` (`lotus.api.Role`);
  - `label` and `description`;
  - `value`;
  - `checked` (`Checked`: on, off, mixed);
  - `expanded`, `selected` and `disabled`;
  - `level` (headings, tree rows);
  - `live` (`Politeness`: polite or assertive);
  - `hidden`.
- It is a monoid like `Style`. Combining is per field, and the right side wins.
- Shortcuts: `box.role(Role.BUTTON)`, `box.label("Save")`, `box.checked(on)`.
- `Role` is a closed enum, sized to what the kit and Lotuspad draw:
  - controls: `BUTTON`, `LINK`, `CHECKBOX`, `SWITCH`, `RADIO`, `RADIO_GROUP`, `SLIDER`;
  - text entry: `TEXT_FIELD`, `TEXT_AREA`;
  - tabs: `TAB`, `TAB_LIST`, `TAB_PANEL`;
  - lists, trees and menus: `LIST`, `LIST_ITEM`, `TREE`, `TREE_ITEM`, `MENU`, `MENU_ITEM`, `MENU_BAR`;
  - windows and messages: `DIALOG`, `ALERT`, `STATUS`;
  - content: `HEADING`, `IMAGE`, `PROGRESS`, `TOOLBAR`, `GROUP`, `REGION`, `SCROLL_VIEW`, `SPLITTER`, `TERMINAL`, `DOCUMENT`;
  - `TEXT`, text that is only read;
  - `NONE`: the box is not a node, and what it holds stands in the box around it.
- A box that names no role gets one from what it already is, so most of an app works with no change:

  | The node | Its role |
  |---|---|
  | Has a press handler | `BUTTON` |
  | `Input` | `TEXT_FIELD` |
  | `Editor` | `TEXT_AREA` (`DOCUMENT` when read-only) |
  | `Grid` | `TERMINAL` |
  | `Picture`, or `Drawing` | `IMAGE` |
  | `Graphic` with no label or tooltip | left out |
  | Scrolling box | `SCROLL_VIEW` |
  | Splitter (`onDrag`) | `SPLITTER` |
  | Stack layer that takes the presses | `DIALOG` |
  | Windowed column, and each of its children | `LIST`, `LIST_ITEM` |
  | `Text` | `TEXT` |
  | Other boxes | `GROUP` when labelled or tipped, else not a node: what they hold stands in the box around them |

- A box's **name** comes from the first of these that it has:
  1. its `label`;
  2. its `tooltip` (so every icon button the `Kit.tips` reader names is already named);
  3. for a role named by what it shows (button, link, checkbox, switch, radio, tab, menu item, heading, tree item,
     slider, progress, image), the text inside it, joined and cut at 256 characters. Inside such a role only what can be
     pressed or focused, or has a role of its own, stays a node; the rest is its name.
  - An input with no label is named by its placeholder, and its value is its `value`.
- `Cmd.announce(text, politeness)` says something without moving focus, through one live region that the window owns. Two uses: a toast, and an agent turn that ends.

**2. The tree (`lotus.core`, pure)**

- `AccessTree.of(frame, focus, announcement, previous)` builds the tree from the placed frame, the focused `NodeId`,
  the last `Announcement` and the last tree:
  - roles, names and states;
  - focus, from `Interaction`;
  - bounds: the box's laid-out rectangle, and on a scrolling node its offsets; `AccessTree.screen(id)` takes the
    offsets of the scrolling nodes around it away, which is `Measured.screen`;
  - children in reading order.
- It is one walk per laid-out tree, beside `Index`. A step that changes no `Measured` builds nothing.
- **Reuse by identity:**
  - A placed box whose node is the same instance, with the same state read from `Interaction`, gives the same tree node instance.
  - The update sent to the platform holds only nodes that are not the same as last time. One changed checkbox sends one node, however long the session.
- **Scrolling is one node.** A scrolling box carries its offset (`Offsets`, [ADR 0072](0072-compositor.md)) as its own transform. A scroll changes that node alone, not every row under it.
- **Windowed columns** ([ADR 0061](0061-windowed-transcript.md)) give only their placed children. Each child carries its position in the set and the set's size, so a reader still says "item 812 of 2,000".
- **Hidden from readers:**
  - ghosts (`exit`);
  - pass-through layers with nothing to read;
  - everything under a layer that takes the presses, as macOS hides a window under a modal sheet.
- **Text:**
  - An `Input` or `Editor` gives its shown lines as text runs. Each run carries character lengths and positions from the text measurer, the caret and selection as `text_selection`, and word starts.
  - An editor gives its visible lines and the caret's line. A reader still moves by character, word and line; a long file is never sent whole.
  - A terminal `Grid` gives its screen rows the same way.
- **Ids:** a stable 64-bit id per `NodeId`, kept in a bounded table that drops the ids of boxes that are gone. Sub-ids name the text runs inside a box.

**3. Actions as events (`lotus.core`)**

- What a reader asks for arrives as an `Interaction` event, `Interaction.Read(action, target)` (`AccessAction`):
  - click, focus, scroll into view;
  - expand and collapse;
  - increment and decrement;
  - show the context menu;
  - set the text selection, replace the selected text.
- The step turns it into what the same act by pointer or keys already sends. A click on a button sends the button's press message, so there is no second way for a program to behave.

**4. The bridge (`lotus.desktop`, OOP)**

- `AccessKit`, an engine per window (`AutoCloseable`).
- It loads the AccessKit C library through FFM and makes the platform's adapter:
  - **macOS:** `accesskit_macos_subclassing_adapter_new` on the window's content view, reached through `Objc` from JWM's window.
  - **Windows:** `accesskit_windows_subclassing_adapter_new` on the window's HWND. It must be made before the window is shown, so `Host` makes it before `setVisible`.
  - **Linux:** `accesskit_unix_adapter_new`. It needs no window handle.
- **Nothing is built until a reader listens.** The activation callback makes `Host` build the whole tree once. From then on, after each frame that made a new `Measured`, `Host` sends the update through `*_update_if_active`. The deactivation callback stops it.
- **Threads.**
  - Callbacks can come on another thread: AT-SPI's always do, and Windows' may.
  - They only queue `Interaction.Read` and wake the host, as JWM's events do.
  - The tree is built and sent on the UI thread.
  - On macOS, AppKit's calls already come on the UI thread.
- **When the library is missing.** A missing or unloadable library leaves the app as it is today. `Report` says so once.

**5. The kit and Lotuspad**

- Each `Kit` component sets its role and state:
  - `toggle` → `SWITCH` with `checked`;
  - `segmented` → `RADIO_GROUP` of `RADIO`s;
  - `tab` → `TAB` with `selected`;
  - `menu` and `contextMenu` → `MENU` of `MENU_ITEM`s;
  - `modal` → `DIALOG`, named by its heading;
  - `toasts` → `STATUS`, announced;
  - `spinner` and `shimmer` → `PROGRESS` with no value, named "Loading" unless given a label;
  - `iconButton` → `BUTTON`, named by its tip.
- In Lotuspad:
  - the folder panel and the Outline become a `TREE` of `TREE_ITEM`s with level and expanded;
  - the title bar's tabs become a `TAB_LIST`;
  - the transcript becomes a `LIST` of items;
  - the status bar becomes a `STATUS`;
  - the activity bar becomes a `TOOLBAR`.

**6. Order of work**

1. `Access`, `Role`, inferred roles, `AccessTree`, `Interaction.Read`, `Cmd.announce`, the dump and the laws below. All
   headless, done on any machine. **Built.**
2. Roles in the kit and Lotuspad, with the "named" law run over every `Showcase` screen. **Built.**
3. The macOS bridge. Checked by hand with VoiceOver and Accessibility Inspector on a Mac. **Built; the check by hand
   is still to do.**
4. Text in editors, inputs and the terminal. **Built; the check by hand is still to do.**
5. The Windows and Linux bridges. Windows checked with Narrator. Linux checked with a session bus and `pyatspi` in CI.
   **Built; Linux checked in CI, the Windows check by hand is still to do.**
6. Announcements in Lotuspad: toasts, a finished agent turn, a failed task. **Built; the check with a reader is still
   to do.**

**Shipping the library**

- Pinned to one AccessKit C release (0.23.2 at the time of writing).
- One shared library per platform and CPU:
  - macOS universal `.dylib`;
  - Linux x64 and arm64 `.so`;
  - Windows x64 and arm64 `.dll`.
- Taken from the release's binaries if it publishes shared ones, else built from the pinned tag in CI by each runner (Rust and CMake). Each file is checked by its SHA-256.
- Packaged beside JWM's library in every package, and in the AOT training run.

## Step 1 as built

- `lotus.api`: `Role`, `Access` (with `Checked` and `Politeness`), `Style.access`, `role` and `label`, and the same on
  `Node.Box`; `Cmd.announce(text)` and `Cmd.announce(text, how)`, a `Cmd.Leaf` the `Loop` keeps as an `Announcement`
  (its text, how and a count) instead of running it.
- `lotus.core`: `AccessTree`, `AccessNode` (id, path, `Access` with its role and name resolved, bounds, scroll offsets,
  place in its set, actions, children) and `AccessAction` (`CLICK`, `FOCUS`, `SCROLL_INTO_VIEW`,
  `SHOW_CONTEXT_MENU`). `Interaction.Read` runs them through what the pointer and keys run: a press's message, Tab's
  focus with its ring, the reveal that Tab scrolls with, a right click's menu at the box's middle.
- Ids: `ROOT` is 1, `ANNOUNCER` 2, boxes from 16; a box keeps its id while it stays a node, the table is rebuilt each
  walk, so the ids of boxes gone are dropped.
- The announcer is a `STATUS` node with zero bounds, the last child of the root; every new announcement is a new node
  instance, so it is sent even when it says what the last one said.
- Headless: `Headless.access()` and `Headless.read(action, id)`.
- Laws: `AccessLawsTest` (`lotus-api`, the monoid, and `Style`'s monoid with `access` set through `Gen`) and
  `AccessTreeLawsTest` (`lotus-core`, every law below that needs no text runs or kit).

## Step 2 as built

- **Naming rules** in `AccessTree`:
  - A box inside a role named by its content that says a role other than `TEXT` is a node of its own and is left out
    of the name. A tab's spinner is a `PROGRESS` "Loading" beside the tab, not part of the tab's name.
  - A `DIALOG` with no label is named by its first `HEADING`.
  - A pressable box that says `Role.NONE` is no control: a scrim, or a popover's layer that closes on a press outside
    its panel. The layer still hides what it covers.
- **The kit:**
  - `segment` is a `RADIO` with `checked`, and `segmented` a `RADIO_GROUP`.
  - `toggle` is a `SWITCH` with `checked`; `toggle(on, msg, label)` names it.
  - `tab` is a `TAB` with `selected`, and `sidebarItem` carries `selected`.
  - `spinner` is a `PROGRESS` named "Loading", and `shimmer` a `PROGRESS` named by what it shows.
  - `menu` is a `MENU`. Its items are `MENU_ITEM`s with their label, detail, disabled and checked. Its headers are
    `HEADING`s.
  - `popover`'s layer is `NONE`.
  - `modal` is one `DIALOG`: its scrim and inner stack are `NONE`.
  - `toast` is a `STATUS`, or an `ALERT` for an error. Its close button is "Dismiss".
  - `heading` is a `HEADING`.
  - `input(value, hint, onChange, size, label)` names the field itself.
  - `Node.Editor.label` names an editor.
- **Lotuspad:**
  - The folder panel's windowed column is a `TREE` named by the folder. Its rows are `TREE_ITEM`s with a level from 1
    and `expanded` on folders. The windowed column gives each row its place among all the rows.
  - The Outline is a `TREE` of `TREE_ITEM`s in the same way.
  - The editor's tabs ("Open files"), the session tabs ("Sessions") and the agent's file tabs ("Agent files") are
    `TAB_LIST`s.
  - The activity bar is a `TOOLBAR`.
  - The status bar is a `REGION` named "Status bar", not a `STATUS`. It holds the caret's place, and a live region
    would read it at every key.
  - Every editor is named: by its file, else "Message", "Commit message", "Comment", "New name", "Command" or its
    language's code.
  - Settings name their switches, fields and steppers by the setting's title ("Increase Tab Size").
  - The command palette and the theme picker are `DIALOG`s named by what they are, with a `NONE` scrim.
- **Laws:**
  - `AccessTreeLawsTest` generates `NONE` boxes and leaves them out of the controls it expects.
  - It adds `aDialogIsNamedByItsLabelElseItsFirstHeading` and `aNameLeavesOutWhatIsANodeOfItsOwn`.
  - `NamedLawTest` (`lotus-pad`) runs the named law over the README's screens (`Showcase.agent` and `Showcase.editor`,
    light and dark), the editor with its panels, the git and search pages, the find bar, quick open, a menu, the
    palette and three Settings pages. `aReaderWalksTheEditorAsItIsDrawn` checks the tree, the tab list, the bars and
    the editor's name. `aMenuIsAMenuAndADialogIsOneDialog` checks menus, a single dialog, switches and radios.

## Step 3 as built

- **The library.** `lotus-desktop/native/build-accesskit.sh <file> [rust target]` builds AccessKit C from the tag
  `0.23.2`, checked against its commit, with `cargo build --release --locked`, stripped (about 2 MB). The release's
  binaries are not taken: building from the pinned tag needs only Rust, gives the same source on every runner, and
  makes one file per CPU.
  - `build-app.sh` builds it for the app's CPU into `Contents/lib/libaccesskit.dylib`. Without `cargo` the app is
    built without it and says so.
  - The CI builds the Linux `.so` (cached by the script's hash) and runs the bridge's tests against it.
- **Where it is looked for** (`AccessKit.places`): `-Dlotus.accesskit` or `LOTUS_ACCESSKIT`, `java.library.path`, the
  running Java's `lib` (the Mac app), the folder above it (a jpackage app's `lib`), `~/.lotuspad/native`. A missing
  library, one without the macOS adapter, or `-Dlotus.access=off` leaves the window as before; `Report` says why once
  (`accessibility: off, …`).
- **`AccessUpdate`** (pure): an `AccessTree` as the nodes AccessKit is told, with the C enums' codes.
  - A full update (every node and the tree's info, toolkit "Lotus") when a reader starts; after it, the nodes of
    `AccessTree.changes` and the focus.
  - The root is a `WINDOW` named by the window's title.
  - Coordinates: AccessKit wants physical pixels, top-down from the window's top left, and a node's transform applies
    to its own bounds and to all below. The root's transform scales by the screen's scale. A scrolled node's transform
    moves its content by its offsets, and its own bounds are moved the other way first. So a scroll is one node in an
    update, and every node lands where `AccessTree.screen` says, times the scale.
- **`AccessKit`** (FFM engine, one per process): writes an `AccessUpdate` into an `accesskit_tree_update`, reads an
  `accesskit_action_request` (action at byte 0, node at byte 24 of 80), and drives the macOS subclassing adapter
  (`accesskit_macos_subclassing_adapter_for_window`, `…_update_if_active`, `…_update_view_focus_state`,
  `accesskit_macos_queued_events_raise`, `…_free`).
- **`AccessBridge`** (one per window, `AutoCloseable`): the adapter on the window's content view and three native
  stubs.
  - The activation callback builds the whole tree; after every painted frame `Host` calls `update`, which costs one
    native call that returns at once while no reader listens.
  - `Host` builds a new tree only when the laid-out frame instance, the scrolls, the focus or the announcement
    changed, or a scroll is still moving.
  - The action callback reads the request, frees it, and queues `Interaction.Read` of the node it names on the UI
    thread (`App.runOnUIThread`). An action no node offers, or a node gone, does nothing.
  - A callback that throws is reported and answers the last focus, never into the library.
  - Window focus in and out goes to `update_view_focus_state`; `Host.close` frees the adapter.
  - `Host` makes it right after the window, before the layer: the adapter swaps the content view's class, and aborts
    the process if something already observes the view (key-value observing). `Objc.reportsItsOwnClass` checks that
    first, and a view already observed turns accessibility off instead.
- **JWM:** `WindowMac.getNSWindow()` (a native added to `lotus-jwm`'s `WindowMac.mm`). A JWM library built before it
  throws `UnsatisfiedLinkError`, which turns accessibility off for that run.
- **Laws and tests** (`lotus-desktop`):
  - `AccessUpdateLawsTest`: every role has its own code and none is `WINDOW`; action codes come back as their
    actions; a full update has every node once with children the tree has; an unchanged tree sends nothing and a
    scroll only scroll views; every node, composed through its ancestors' transforms, stands where the tree places it
    in physical pixels (any scale from 1 to 3, after scrolls); states, sets and live regions are carried.
  - `AccessKitNativeTest` (against the real library): the update the library holds names every node, role, state,
    action and the root's scale; a request is read as its action and node.
  - `AccessBridgeTest`: the callbacks called through their native stubs, as an adapter calls them: nothing before a
    reader, the whole tree on activation, then empty updates; a click request presses the button once; other actions
    and unknown nodes do nothing; every request is freed; closing twice is safe.
  - Both skip where no library is found.
- **Not checked on a Mac yet.** Built and tested on Linux only: the macOS adapter, the coordinates VoiceOver
  highlights, and JWM's new native. To check on a Mac:
  1. `mvn -q install -DskipTests`, then `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (Rust installed), or
     run from the build with `-Dlotus.accesskit=<the dylib>`.
  2. Turn VoiceOver on (⌘F5). Move with VO-→ through the title bar's tabs, the folder tree, the editor and the status
     bar: each says its role and name, and the cursor's box sits on what is drawn (Retina and not).
  3. VO-Space on a button presses it, and on a tree row opens the file; VO-⇧M on a row should open its menu.
  4. Scroll the folder panel: the boxes follow.
  5. Accessibility Inspector: the window's children, roles and frames match `Headless.access().dump()`.
  6. `~/Library/Logs/Lotuspad.log` has no `accessibility:` line.
- **Measured.** Nothing in `lotus-core` or the views changed, so `LongBench` is unchanged. With no reader, a frame
  costs one native call; with a reader, one tree build per changed frame and an update the size of what changed.
  Measuring with a reader on waits for a Mac.

## Step 4 as built

- **Text runs (`lotus.core`).** A node with text carries an `AccessText` (`AccessNode.text`) and one run id per run
  (`AccessNode.runs`):
  - `AccessText` holds the runs and the selection as offsets in the box's whole text (`anchor`, `focus`; -1 for
    none). A `Run` is a row's characters, or up to 255 of them (`AccessText.RUN_LIMIT`, AccessKit's word starts are
    one byte): where it begins, its text, each character's length in chars, its caret x and width from the run's
    left, the characters that begin a word, and its bounds as boxes are laid out.
  - A character is a grapheme; one longer than 63 chars is cut at code points (`AccessTexts.CHARACTER_LIMIT`), so its
    UTF-8 length fits AccessKit's byte.
  - A row that ends a line ends with its `\n`, a character of width 0.
  - What a box shows is read by `AccessTexts`, which `Interaction.texts(state, measurer)` makes: a field's value
    with its caret and selection while it has the focus, scrolled as it is drawn; an editor's visible rows (soft
    wrapped and folded as drawn, x from `Editors.caretX`); a terminal's screen up to its last line or its cursor,
    a wide character two cells, the cursor as the caret. At most `TEXT_LIMIT` characters a box.
  - `AccessTexts` compares the editors' states by identity, so an unchanged frame builds no tree.
- **Ids and reuse.** A run's id is kept by its box and start (`RunKey`). A run equal to the last tree's is that
  instance, and an equal text is the last tree's, so typing on a line keeps the runs before it.
  `AccessTree.run(id)`, `textPlace(run, character)` and `runPlace(node, offset)` turn run places and offsets into
  each other.
- **Text actions.** Fields and editors offer `SET_TEXT_SELECTION`; those that take text offer
  `REPLACE_SELECTED_TEXT`. `Interaction.Read` carries `Data`: `Select(anchor, focus)` focuses the box as Tab does and
  selects as the keyboard does (a read-only editor too); `Replace(text)` types as a commit does. A reader's typing in
  a read-only editor changes nothing, as the keyboard's does not.
- **The bridge (`lotus.desktop`).** `AccessUpdate` pushes each run as a `TEXT_RUN` child after its node's other
  children: its value, bounds, the characters' UTF-8 lengths, positions, widths and word starts, left to right. The
  node's `text_selection` names runs and characters, and is left out when either end is in no run. A changed node
  pushes only the runs that are not the same instance as before. `AccessKit.read` also reads a request's data (a
  value's text, copied before the request is freed, or a selection), and `AccessBridge.read` turns the selection's
  run places into a `Read.Select` of the text that holds both ends. `Host` builds the tree with the texts and counts
  the editors' states and the focused field's editing in what makes a tree new.
- **Tests.**
  - `AccessTextLawsTest` (core): each run is the text at its place in whole characters; a character stands where the
    caret is drawn and the selection is the editor's; every character is found again by its offset; typing on a line
    keeps the runs before it; a reader's selecting and typing do what the keys do, in fields too; a terminal reads
    its screen and cursor; a read-only editor selects but takes no text; a long cluster still fits a byte per
    character; an unchanged frame builds no new tree.
  - `AccessTextUpdateLawsTest` (desktop): runs follow their node's children with their UTF-8 lengths; an edit pushes
    its node and only the runs that changed; a selection read from run places is the selection of its offsets; a
    request without what it needs does nothing.
  - `AccessKitNativeTest`: the library's own text of an update holds the runs, their character data, the selection
    and the text actions; a request's value and selection are read at their offsets. `AccessBridgeTest`: a reader
    selects by runs and types into an editor through the native callback, and the next update holds the changed line
    only.
- **Not checked on a Mac yet.** To check, after step 3's checks:
  1. In an editor, VO-→ reads by character, VO-⌘→ (or the rotor) by word and line, and the cursor sits on the
     character drawn.
  2. Typing moves VoiceOver's caret with it; ⇧→ is read as a selection.
  3. In the composer and a Settings field, the value is read and VO-typing goes in.
  4. A terminal tab reads its screen; the cursor is the caret.
  5. Accessibility Inspector: the text area's `AXSelectedTextRange` and `AXNumberOfCharacters` agree with the editor.
- **Measured.** No frame path changed: the texts are read only while a tree is built, which a host does only while a
  reader listens, so `LongBench` is unchanged. With a reader, a tree reads at most `TEXT_LIMIT` characters a box,
  the visible rows of an editor, and is rebuilt only when the frame, the scrolls, the focus or an editor's state
  changed.

## Step 5 as built

- **One bridge, three adapters.** `AccessBridge.open(Target, …)` takes a `Target`: `Mac(nsWindow)`, `Windows(hwnd)`
  or `Unix()`. Behind it an `Adapter` (make, update, focus, bounds, free) drives the platform's functions, which
  `AccessKit.macos()`, `windows()` and `unix()` find in the library; a library without the one this system needs
  leaves the window as before and says so once.
  - **Windows:** `accesskit_windows_subclassing_adapter_new` on the window's `HWND`, made on the UI thread before
    the window is shown. `update_if_active` gives back queued events, which `accesskit_windows_queued_events_raise`
    sends. UI Automation tracks the window's focus itself, so there is no focus call.
  - **Linux:** `accesskit_unix_adapter_new` on the accessibility bus (AT-SPI), with a deactivation callback.
    `Host` tells it where the window is on screen (`set_root_window_bounds`, the frame and the content in screen
    pixels) when it is made, resized or moved, since AT-SPI on X11 cannot see that itself; window focus goes to
    `update_window_focus_state`.
- **The HWND.** JWM's Windows library offers no getter. `Win32.newWindow()` lists the UI thread's windows through
  `user32` (`EnumThreadWindows`, `GetClassNameW`, `IsWindowVisible`, `GetPropW`) right after the window is made, and
  takes the window of JWM's class `JWM_WINDOW` whose `JWM` property is the Java window's own pointer
  (`Native._ptr`, which JWM sets there with `SetPropW`), else the one hidden window of that class that carries the
  property (JWM's own hidden helper window, of the same class on the same thread, carries none, and counting it once
  found two windows and no answer, so the bridge and the drawn Windows frame were never made); none or several gives no answer rather than a wrong one, and turns
  accessibility off for that window (`accessibility: off, the window's HWND was not found`). The choice is the pure
  `Win32.pick`.
- **Threads.** AT-SPI calls every callback on a thread of its own. The bridge never builds a tree there:
  - Activation off the UI thread answers no tree and queues `begin` on the UI thread (`App.runOnUIThread`), which
    forgets what was sent and calls `update`; the adapter, finding no tree yet, asks the factory again from the UI
    thread, which builds the whole tree.
  - Deactivation queues forgetting what was sent, so the next activation gets the whole tree again.
  - The last tree sent is kept in a `volatile` field; an action reads it once, then queues its `Interaction.Read`.
  - macOS (AppKit) and Windows call activation on the UI thread, which builds the tree at once as in step 3.
- **Shipping.** `app-image.sh` builds the library into the runtime's `lib` of the Linux and Windows images (the
  AppImage and the zip), where `AccessKit.places` looks; without `cargo` the image is made without it and says so.
- **Not supported by AccessKit 0.23 on Linux:** typing through AT-SPI's `EditableText` ("editing operation is not
  supported"). Orca reads, moves the caret and selects (`Text.setSelection` works); typing still comes from the
  keyboard.
- **Tests.**
  - `AtSpiBridgeTest` (real AT-SPI): opens a bridge on a headless app with two buttons and a text field, then a
    Python script reads it through `pyatspi` as Orca would: it finds the app by the window's title, walks the tree
    (`frame "Lotus test"`, `push button "Save"`, `push button "Open"`, `entry "Name"` with its text), presses Save
    through the `Action` interface, and selects the field's first five characters through the `Text` interface. The
    app's state shows the press, and the field's selection is 0 to 5. It skips without the library, a session bus
    or a Python that imports `pyatspi`. The CI installs `at-spi2-core`, `python3-pyatspi` and `gir1.2-atspi-2.0` and
    runs `mvn verify` under `dbus-run-session`.
  - `AccessBridgeTest`: an adapter that asks from its own thread gets no tree there and the whole tree from the UI
    thread; after a deactivation the next activation gets the whole tree again.
  - `Win32LawsTest`: the window picked is the one hidden JWM window of the thread, or none, never JWM's helper window.
- **Not checked on Windows yet.** Built and tested on Linux only: the Windows adapter, the HWND lookup, and
  coordinates under Narrator. To check on Windows:
  1. `mvn -q install -DskipTests`, then `lotus-pad/packaging/windows/build-windows.sh target/dist` in Git Bash with
     Rust installed, or run from the build with `-Dlotus.accesskit=<accesskit.dll>`.
  2. Turn Narrator on (Ctrl+Win+Enter). Move with Caps Lock+→ through the title bar's tabs, the folder tree, the
     editor and the status bar: each says its role and name, and Narrator's box sits on what is drawn (at 100% and
     at 150% scale).
  3. Caps Lock+Enter on a button presses it; on a tree row it opens the file.
  4. In an editor, Narrator reads by character, word and line (Caps Lock+←/→, Ctrl variants), and follows the caret.
  5. Accessibility Insights for Windows: the window's UIA tree matches `Headless.access().dump()`.
  6. No `accessibility:` line in the log.
- **Linux by hand (optional, beyond CI):** run Lotuspad in a desktop session with Orca on (`orca`, or Super+Alt+S on
  GNOME); Orca reads the tabs, the tree, buttons and the editor's lines, and Accerciser shows the same tree.
- **Measured.** No frame path changed: the Windows and Linux hosts do what macOS's did in step 3, one native call per
  painted frame while no reader listens, so `LongBench` is unchanged. Moving or resizing a window on X11 adds one
  native call.

## Step 6 as built

- **Toasts** (`Toasts.said`): every notification is said as it shows (`show`, `pin`, and a `replace` that ends a pinned
  one): its title, then its message, joined by a full stop unless the title ends in punctuation. An error is
  `ASSERTIVE`, every other tone `POLITE`. A pinned notification's updates in place (a download's progress) say
  nothing, and closing one says nothing. The card stays a `STATUS` or `ALERT` without `live`, so nothing is read
  twice.
- **The agent** (`Harness.said`): a session that is not shown already tells of its end through a notification
  (`Harness.told`, Settings' Notify), which is said. The shown session shows none, so its window says "The agent
  finished.", "The agent stopped: …" at once when the turn failed (in the run or outside it), or "The agent needs an
  answer." when it stops to ask. A turn the user stopped says nothing.
- **Commands** (`Terminals.said`): a command's tab (a task, a run button's command, an install line) says its name
  and how it ended as it ends, "make: build, exited with code 2". A failure or a command that could not start is
  `ASSERTIVE`; one that ended well or was stopped is `POLITE`. A shell's tab says nothing.
- **One live region.** All of them go through `Cmd.announce` and the window's announcer (step 1). Two in one update
  leave the last, and saying the same words again is read again.
- **Tests.** `AnnounceLawsTest`: a notification says its title then its message, an error at once; showing, pinning
  and ending say the notification and a pinned update says nothing; a command that ends says its name and how, at
  once when it failed. `TasksTest.aTaskThatFailsIsSaidAtOnceAndOneThatEndsWellPolitely` and
  `HarnessTest.theShownSessionsTurnIsSaidWhenItEnds` read the announcer in `Headless.access()`.
- **Not checked with a reader yet.** On a Mac with VoiceOver, on Windows with Narrator and on Linux with Orca: a toast
  is read without moving the focus, an error cuts in, the end of a turn and of a task are read once.
- **Measured.** No frame path changed: an announcement is a leaf the `Loop` keeps, and the announcer is one node,
  rebuilt only when something is said. `LongBench` is unchanged.

## Laws (each a jqwik property, headless)

- **Named:**
  - Every box a pointer or a key can act on has a role and a non-empty name.
  - This runs over generated kit trees and every `Showcase` screen, as `HoverLawTest` does for hover.
- **Focus agrees:** the tree's focus is `Interaction`'s focused `NodeId`, always.
- **One behaviour:** `Interaction.Read(CLICK, id)` sends exactly the messages a pointer press at the centre of that box sends. Focus, expand and the text actions match their keys the same way.
- **Bounds agree:** each node's bounds are its box's rectangle on screen (`Measured.screen`), scrolling included.
- **Reuse:**
  - The same `Measured` and state give the same tree instance.
  - An update after a change holds only the nodes that changed.
  - A scroll changes only the scrolling node.
- **Hidden:** nothing under a modal layer, no ghost and no `Role.NONE` box is in the tree.
- **Sets:** a windowed child's position and set size are its index and the column's count.
- **Text:**
  - A text run's characters joined are its line's text.
  - Its positions are the measurer's caret positions.
  - The selection matches the editor's.
- **Monoid:** `Access` combine is associative, has `empty()` as identity, and the right side wins per field.

## Measured before and after

- `LongBench` and `FrameBench` with no reader must show the same numbers as now; building nothing is part of the decision.
- With a reader forced on (`-Dlotus.access=on`, a fake adapter), each frame's tree work is measured at 500 and 2,000 items. It must stay flat in the session's length: one walk per new `Measured`, and an update the size of what changed.
- The numbers go in `stability.md` in both languages.

## Consequences

- Every new control names its role and state when it is written. A press handler with no name fails the law, so the kit cannot grow a control that readers cannot see.
- `lotus.desktop` gains one native library per platform. A failure to load it costs nothing but the feature.
- `AccessTree.dump()` (`Headless.access().dump()`) writes the tree one node a line, indented: `button "Save"
  checked=on 3/12 focused`. Agents and tests read what a screen reader would read. `Headless.dump` is unchanged.
- `lotus.platform` is no longer needed for accessibility. Its row in `CLAUDE.md` keeps only what is left.

## Open questions

- Step 4 sends an editor's visible rows only. Whether VoiceOver's line navigation needs a larger window around them
  (it asks to scroll at the edge, which `SCROLL_INTO_VIEW` does not cover for text) is decided on a Mac.
