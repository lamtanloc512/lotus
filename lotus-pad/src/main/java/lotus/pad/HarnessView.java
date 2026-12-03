package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Json;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The harness's views: the sessions and changes in the side panel, the conversation with tool cards and
 * approvals, the composer, the model setup card, and the file and diff dialogs. Pure functions of the
 * state, built from the Auvyx kit only.
 */
final class HarnessView {

    private HarnessView() {
    }

    // ---- side panel --------------------------------------------------------------------------------

    static Node<Pad.Msg> sidebar(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var header = ui.row(section(k, "Projects"), ui.spacer(), k.iconButton(Icons.PLUS, new Projects.Add(), Kit.Size.XS))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.of(0, t.space(2), 0, t.space(3)));
        var list = ui.column(projects(m, k)).gap(t.space(0.25f)).padding(Insets.symmetric(0, t.space(2)));
        var changes = Harness.changes(h);
        var changed = changes.isEmpty()
                ? ui.column(k.text("No changes yet", Type.XS).color(t.mutedForeground())).padding(Insets.symmetric(t.space(1), t.space(3)))
                : ui.column(ui.each(changes, FileChange::path, c -> changeRow(k, c))).gap(t.space(0.25f))
                        .padding(Insets.symmetric(0, t.space(2)));
        var changesHeader = ui.row(section(k, "Changes"), ui.spacer(),
                        k.text(changes.isEmpty() ? "" : totals(changes), Type.XS).color(t.mutedForeground()),
                        changes.isEmpty() ? ui.row() : k.button("Review", new Review.Show(), Kit.Variant.GHOST, Kit.Size.XS))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        return ui.column(header, ui.column(list).grow(1).scrollY(), k.separator(), changesHeader,
                        ui.column(changed).scrollY().height(220))
                .width(m.prefs().sidebar());
    }

    /**
     * The projects: each folder with its branch when it is a git repository, and its other worktrees under it
     * when opened. The folder the editor and new sessions work in is the selected row.
     */
    private static List<Node.Keyed<Pad.Msg>> projects(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var p = m.projects();
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var root : p.roots()) {
            var git = Optional.ofNullable(p.git().get(root));
            boolean several = git.map(g -> g.worktrees().size() > 1).orElse(false);
            boolean open = p.expanded().contains(root);
            var name = root.getFileName() == null ? root.toString() : root.getFileName().toString();
            Node<Pad.Msg> lead = several
                    ? k.iconButton(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, new Projects.Toggle(root), Kit.Size.XS)
                    : k.slot(k.icon(Icons.FOLDER, 14).color(t.mutedForeground()));
            var branch = git.map(g -> g.at(root).label()).orElse("");
            rows.add(projectRow(k, lead, name, branch, m.root().equals(root), root, true).key(root.toString()));
            if (several && open) {
                for (var w : git.get().worktrees()) {
                    if (w.path().equals(root)) {
                        continue;
                    }
                    var wname = w.path().getFileName() == null ? w.path().toString() : w.path().getFileName().toString();
                    var indent = k.slot(k.icon(Icons.GIT_BRANCH, 13).color(t.mutedForeground()));
                    rows.add(ui.row(ui.row().width(t.space(4)),
                                    projectRow(k, indent, wname, w.label(), m.root().equals(w.path()), w.path(), false)
                                            .grow(1))
                            .key(w.path().toString()));
                }
            }
        }
        return rows;
    }

    private static Node.Box<Pad.Msg> projectRow(Kit<Pad.Msg> k, Node<Pad.Msg> lead, String name, String branch,
                                                boolean selected, java.nio.file.Path folder, boolean root) {
        var ui = k.ui();
        var t = k.theme();
        var label = k.text(name, Type.SM).color(selected ? t.foreground() : t.mutedForeground()).maxLines(1);
        Node<Pad.Msg> chip = branch.isEmpty() ? ui.row() // the branch, in the code font, after the name
                : ui.row(k.icon(Icons.GIT_BRANCH, 12).color(t.mutedForeground()),
                        k.text(branch, Type.XS).color(t.mutedForeground()).fontFamily(t.fonts().mono()).maxLines(1)
                                .maxWidth(t.space(30))) // a long branch gives way to the folder's name
                .gap(t.space(1)).align(Align.CENTER);
        return k.item(Kit.Size.DEFAULT, selected, List.of(lead, (selected ? label.fontWeight(FontWeight.MEDIUM) : label).grow(1),
                        chip)) // as the shown tab
                .onPress(new Projects.Open(folder))
                .onContextMenu(a -> new Menus.ShowMenu(new Menus.Project(folder, root), a));
    }

    private static Node<Pad.Msg> section(Kit<Pad.Msg> k, String name) {
        return k.text(name.toUpperCase(Locale.ROOT), Type.XS).fontWeight(FontWeight.SEMI_BOLD)
                .color(k.theme().mutedForeground());
    }

    private static String totals(List<FileChange> changes) {
        int a = 0;
        int r = 0;
        for (var c : changes) {
            var n = c.counts();
            a += n[0];
            r += n[1];
        }
        return "+" + a + " −" + r;
    }

    private static Node<Pad.Msg> changeRow(Kit<Pad.Msg> k, FileChange c) {
        var ui = k.ui();
        var t = k.theme();
        var n = c.counts();
        var name = c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
        return k.item(Kit.Size.DEFAULT, false, List.of(PadView.fileGlyph(k, name, 14),
                        k.text(c.path(), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                        k.text("+" + n[0], Type.XS).color(t.success()), k.text("−" + n[1], Type.XS).color(t.destructive())))
                .onPress(new Harness.OpenDiff(c.path()));
    }

    // ---- the conversation -------------------------------------------------------------------------

    static Node<Pad.Msg> main(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var s = h.session();
        // each part keyed by what it is, never by its place: a new item is new to the runtime (it enters) and an
        // item that grows (a reply streaming in) or a status line that moves down stays the same node
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (!h.ready()) {
            keyed.add(setup(h, k).key("setup"));
        }
        if (s.items().isEmpty()) {
            var root = h.layout().root(s.id(), m.root());
        var folder = root.getFileName() == null ? root.toString() : root.getFileName().toString();
            keyed.add(ui.column(k.heading("What should the agent do in " + folder + "?", Type.XL),
                    k.muted("It reads the folder, edits files and runs commands there. You review every change as a"
                            + " diff, and approve edits and commands as the mode below says."))
                    .gap(t.space(2)).padding(Insets.of(t.space(16), 0, 0, 0)).key("empty"));
        }
        if (h.library().reopened().contains(s.id()) && !s.items().isEmpty()) {
            keyed.add(k.text(REOPENED, Type.SM).color(t.mutedForeground()).key("reopened"));
        }
        for (int i = 0; i < s.items().size(); i++) {
            var item = s.items().get(i);
            if (item instanceof Session.Checkpoint || item instanceof Session.Tool tool && tool.name().equals("todo_write")) {
                continue; // kept for rewinding; the plan shows as its own card
            }
            keyed.add(entering(item instanceof Session.User(var text) ? request(text, s, i, k) : item(item, s, k), k)
                    .key(s.id() + ":" + i));
        }
        if (s.phase() == Session.Phase.ASKING) {
            keyed.add(entering(approval(s, k), k).key("asking"));
        } else if (s.phase() == Session.Phase.RUNNING) {
            keyed.add(entering(working(s, h.layout().elapsed(s.id()), k), k).key("working"));
        }
        var transcript = ui.column(ui.column(keyed).gap(t.space(4)).maxWidth(820).padding(Insets.symmetric(t.space(6), t.space(6))))
                .align(Align.CENTER).grow(1).scrollY(lotus.api.ScrollAnchor.END);
        // what went wrong or finished shows as a notification in the corner, not as a line here
        return ui.column(header(m, k).key("header"), transcript.key("transcript-" + s.id()), composer(m, k).key("composer"))
                .grow(1);
    }

    // ---- the working status --------------------------------------------------------------------

    /** {@code part} coming into the transcript: it fades in and rises a few pixels into place. */
    private static Node.Box<Pad.Msg> entering(Node<Pad.Msg> part, Kit<Pad.Msg> k) {
        var box = part instanceof Node.Box<Pad.Msg> b ? b : k.ui().column(part);
        return box.enter(lotus.kit.Motion.rise());
    }

    /**
     * The line that ends the transcript while the agent works: a spinner, what it is doing now in a shimmering
     * label, and how long ago the request went out (counted in the model by {@link Harness.Second}).
     */
    static Node<Pad.Msg> working(Session s, Optional<Integer> elapsed, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var label = k.shimmer(k.text(doing(s) + "…", Type.SM).color(t.mutedForeground()).maxLines(1)).giveUp(1).clip();
        Node<Pad.Msg> time = elapsed.<Node<Pad.Msg>>map(n -> k.text(clock(n), Type.XS).color(t.mutedForeground())
                .fontFamily(t.fonts().mono()).noWrap()).orElseGet(ui::row);
        return ui.row(k.spinner(14, t.mutedForeground()), label, time).gap(t.space(2)).align(Align.CENTER);
    }

    /**
     * What a working session is doing now, from its transcript: the tool it runs and on what, else thinking,
     * writing the answer, or waiting for the model (after the request, or after a tool's result). Pure.
     */
    static String doing(Session s) {
        var items = s.items();
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i) instanceof Session.User) {
                break;
            }
            if (items.get(i) instanceof Session.Tool tool && tool.state() == Session.ToolState.RUNNING) {
                return running(tool);
            }
        }
        for (int i = items.size() - 1; i >= 0; i--) {
            switch (items.get(i)) {
                case Session.Checkpoint _, Session.Plan _ -> {
                }
                case Session.Thought _ -> {
                    return "Thinking";
                }
                case Session.Reply _ -> {
                    return "Writing the answer";
                }
                default -> {
                    return "Waiting for the model";
                }
            }
        }
        return "Waiting for the model";
    }

    /** What a running tool is doing, as the status line says it. */
    static String running(Session.Tool tool) {
        var input = tool.input();
        return switch (tool.name()) {
            case "read_file" -> "Reading " + tool.path();
            case "list_files" -> "Listing " + (tool.path().isEmpty() ? "the folder" : tool.path());
            case "glob_files" -> "Finding files matching " + arg(input, "pattern");
            case "grep_files" -> "Searching for " + arg(input, "pattern");
            case "write_file" -> "Writing " + tool.path();
            case "edit_file", "multi_edit" -> "Editing " + tool.path();
            case "execute" -> "Running " + cut(shown(input, "command").strip().lines().findFirst().orElse("a command"));
            case "web_fetch" -> arg(input, "url").isBlank() ? "Fetching a page" : "Fetching " + host(arg(input, "url"));
            case "todo_write" -> "Planning";
            default -> "Using " + tool.name();
        };
    }

    private static String cut(String text) {
        return text.length() > 60 ? text.substring(0, 59) + "…" : text;
    }

    /** {@code seconds} as the status line's clock: {@code 9s}, {@code 1m 05s}, {@code 1h 02m}. */
    static String clock(int seconds) {
        if (seconds < 60) {
            return seconds + "s";
        }
        if (seconds < 3600) {
            return seconds / 60 + "m " + String.format(Locale.ROOT, "%02ds", seconds % 60);
        }
        return seconds / 3600 + "h " + String.format(Locale.ROOT, "%02dm", seconds / 60 % 60);
    }

    /**
     * A tool card's state mark, keyed by the state, so a change is a new mark: the old one fades out as the new one
     * grows in (a spinner easing into its check or cross).
     */
    private static Node<Pad.Msg> toolState(Session.Tool tool, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        Node<Pad.Msg> mark = switch (tool.state()) {
            case RUNNING -> k.spinner(14, t.info());
            case ASKING -> k.text("Needs your OK", Type.XS).color(t.warning());
            case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
            case FAILED -> k.icon(Icons.X, 14).color(t.destructive());
            case DENIED -> k.text("Not run", Type.XS).color(t.mutedForeground());
        };
        return ui.row(List.of(ui.row(mark).align(Align.CENTER).enter(lotus.kit.Motion.swap())
                .exit(lotus.kit.Motion.fadeOut()).key(tool.state().name()))).align(Align.CENTER);
    }

    /** What a session read back from disk says above its transcript: the model's side is not restored yet. */
    static final String REOPENED = "The agent does not remember this conversation by itself any more: your next message"
            + " gives it what was said and done so far.";

    /** The conversation's header: the folder and the session, how much context it uses. */
    private static Node<Pad.Msg> header(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var s = h.session();
        var root = h.layout().root(s.id(), m.root());
        var folder = root.getFileName() == null ? root.toString() : root.getFileName().toString();
        double used = s.usage().context() / (double) contextWindow(h.model());
        var usage = k.item(Kit.Size.SM, false, List.of(ui.stack(k.icon(Icons.ring(1), 14).color(t.border()),
                        k.icon(Icons.ring(used), 14).color(used > 0.8 ? t.warning() : t.mutedForeground())),
                k.text(tokens(s.usage().context()), Type.XS).color(t.mutedForeground())))
                .onPress(new Harness.ShowRight(Harness.RightTab.CONTEXT));
        return ui.row(k.text(folder, Type.SM).color(t.mutedForeground()).maxLines(1),
                        k.text("/", Type.SM).color(t.border()),
                        k.text(s.title(), Type.SM).color(t.foreground()).maxLines(1).grow(1), usage)
                .gap(t.space(2)).align(Align.CENTER).height(t.space(11)).padding(Insets.symmetric(0, t.space(4)));
    }

    // ---- the right-hand panel ------------------------------------------------------------------

    /** The Agent view's right-hand panel: the session's context in numbers, or its changes, as tabs. */
    static Node.Box<Pad.Msg> right(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var tab = h.layout().tab();
        var tabs = ui.row(panelTab(k, "Context", Icons.ring(0.66), tab == Harness.RightTab.CONTEXT,
                        new Harness.ShowRight(Harness.RightTab.CONTEXT)),
                panelTab(k, "Changes", Icons.FILE_CODE, tab == Harness.RightTab.CHANGES,
                        new Harness.ShowRight(Harness.RightTab.CHANGES)),
                ui.spacer())
                .gap(t.space(1)).align(Align.CENTER).height(t.space(11)).padding(Insets.symmetric(0, t.space(2)));
        Node<Pad.Msg> body = switch (tab) {
            case CONTEXT -> context(m, k);
            case CHANGES -> changes(m, k);
        };
        return ui.column(tabs, k.separator(), ui.column(body).grow(1).scrollY().key("right-" + tab));
    }

    private static Node<Pad.Msg> panelTab(Kit<Pad.Msg> k, String label, lotus.api.Icon icon, boolean shown, Pad.Msg msg) {
        var ui = k.ui();
        var t = k.theme();
        return k.item(Kit.Size.SM, shown, List.of(k.tabIcon(icon, shown), k.tabLabel(label, shown))).onPress(msg);
    }

    /** The session in numbers, as label over value. */
    private static Node<Pad.Msg> context(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var s = h.session();
        int window = contextWindow(h.model());
        int requests = 0;
        int replies = 0;
        int tools = 0;
        for (var item : s.items()) {
            switch (item) {
                case Session.User _ -> requests++;
                case Session.Reply _ -> replies++;
                case Session.Tool _ -> tools++;
                default -> {
                }
            }
        }
        var facts = new java.util.LinkedHashMap<String, String>();
        facts.put("Session", s.title());
        facts.put("Messages", String.valueOf(s.items().stream().filter(i -> !(i instanceof Session.Checkpoint)).count()));
        facts.put("Model", modelName(h.model()) + (h.model().isEmpty() ? "" : "  ·  " + h.effort().label() + " effort"));
        facts.put("Mode", modeName(s.mode()));
        facts.put("Context limit", String.format(Locale.ROOT, "%,d", window));
        facts.put("Context used", String.format(Locale.ROOT, "%,d", s.usage().context()));
        facts.put("Usage", Math.round(100.0 * s.usage().context() / window) + "%");
        facts.put("Output tokens", String.format(Locale.ROOT, "%,d", s.usage().output()));
        facts.put("Your messages", String.valueOf(requests));
        facts.put("Agent messages", String.valueOf(replies));
        facts.put("Tool calls", String.valueOf(tools));
        facts.put("Files changed", String.valueOf(s.changes().size()));
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var e : facts.entrySet()) {
            rows.add(ui.column(k.text(e.getKey(), Type.XS).color(t.mutedForeground()),
                    k.text(e.getValue(), Type.SM).color(t.foreground())).gap(t.space(0.5f)).key(e.getKey()));
        }
        return ui.column(rows).gap(t.space(4)).padding(Insets.all(t.space(5)));
    }

    /** The session's changed files, each a click from its diff. */
    private static Node<Pad.Msg> changes(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var list = Harness.changes(m.harness());
        if (list.isEmpty()) {
            return ui.column(k.text("No changes yet", Type.SM).color(t.mutedForeground())).padding(Insets.all(t.space(5)));
        }
        var head = ui.row(k.text(totals(list), Type.XS).color(t.mutedForeground()).grow(1),
                        k.button("Review All", new Review.Show(), Kit.Variant.OUTLINE, Kit.Size.XS))
                .gap(t.space(2)).align(Align.CENTER).padding(Insets.symmetric(t.space(1), t.space(2)));
        return ui.column(head, ui.column(ui.each(list, FileChange::path, c -> changeRow(k, c))).gap(t.space(0.25f)))
                .padding(Insets.all(t.space(2)));
    }

    /** The Editor view's right-hand panel: the conversation, beside the code. */
    static Node.Box<Pad.Msg> beside(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var top = ui.row(k.icon(Icons.SPARKLES, 14), k.text("Agent", Type.SM).fontWeight(FontWeight.MEDIUM),
                        ui.spacer(), k.iconButton(Icons.PLUS, new Harness.NewSession(), Kit.Size.SM))
                .gap(t.space(1.5f)).align(Align.CENTER).height(t.space(11)).padding(Insets.of(0, t.space(2), 0, t.space(4)));
        return ui.column(top, k.separator(), ((Node.Box<Pad.Msg>) main(m, k)).key("beside")).grow(1);
    }

    private static Node<Pad.Msg> setup(Harness.State h, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var or = ui.row(ui.column(k.separator()).grow(1), k.text("or", Type.XS).color(t.mutedForeground()),
                ui.column(k.separator()).grow(1)).gap(t.space(3)).align(Align.CENTER);
        var console = ui.row(k.button("Sign in with Anthropic", new Harness.SignIn(), Kit.Variant.OUTLINE),
                        k.text("Uses your Anthropic Console account (API usage), through the ant command line.", Type.XS)
                                .color(t.mutedForeground()).grow(1))
                .gap(t.space(3)).align(Align.CENTER);
        var codex = ui.row(k.button("Use Codex with ChatGPT", new Harness.SignInCodex(), Kit.Variant.OUTLINE),
                        k.text("Runs OpenAI's Codex command line on this folder; Codex signs in with your ChatGPT plan.",
                                Type.XS).color(t.mutedForeground()).grow(1))
                .gap(t.space(3)).align(Align.CENTER);
        return k.card(k.cardHeader("Connect a model", "Paste an Anthropic API key to let the agent work. It is saved"
                        + " in ~/.lotuspad/agent.properties, readable by you only. Other providers: edit that file."),
                k.cardSection(ui.column(ui.row(k.input(h.keyDraft(), "sk-ant-…", Harness.KeyDraft::new, Kit.Size.DEFAULT).grow(1)
                                        .onKey("enter", new Harness.SaveKey()),
                                k.button("Save", new Harness.SaveKey(), Kit.Variant.PRIMARY, Kit.Size.DEFAULT))
                        .gap(t.space(2)).align(Align.CENTER), or, console, codex).gap(t.space(3))));
    }

    /** A request, and under it the way back to before it, when the agent is not working. */
    private static Node<Pad.Msg> request(String text, Session s, int index, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var bubble = item(new Session.User(text), s, k);
        if (s.busy()) {
            return bubble;
        }
        var back = k.item(Kit.Size.XS, false, List.of(k.icon(Icons.UNDO, 12).color(t.mutedForeground()),
                        k.text("Revert", Type.XS).color(t.mutedForeground())))
                .onPress(new Harness.AskRewind(s.id(), index));
        return ui.column(bubble, ui.row(ui.spacer(), back)).gap(t.space(1));
    }

    private static Node<Pad.Msg> item(Session.Item item, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        return switch (item) {
            case Session.User(var text) -> ui.row(ui.spacer(), ui.column(prose(text, k))
                    .padding(Insets.symmetric(t.space(2.5f), t.space(3.5f))).radius(t.radiusLg())
                    .background(t.muted()).maxWidth(620));
            case Session.Reply(var _, var text) -> reply(text, k);
            case Session.Thought(var _, var text) -> ui.column(k.text("Thinking", Type.XS).fontWeight(FontWeight.MEDIUM)
                            .color(t.mutedForeground()), k.text(text.strip(), Type.SM).color(t.mutedForeground()))
                    .gap(t.space(1)).padding(Insets.of(0, 0, 0, t.space(3)));
            case Session.Tool tool -> toolCard(tool, s, k);
            case Session.Notice(var text, var error) -> k.text(text, Type.SM)
                    .color(error ? t.destructive() : t.mutedForeground());
            case Session.Checkpoint _ -> ui.row();
            case Session.Plan(var todos) -> plan(todos, k);
            case Session.Summary(var text) -> ui.column(
                            ui.row(k.icon(Icons.HISTORY, 14).color(t.mutedForeground()),
                                    k.text("Conversation compacted. The agent goes on from this summary:", Type.XS)
                                            .fontWeight(FontWeight.MEDIUM).color(t.mutedForeground())).gap(t.space(1.5f))
                                    .align(Align.CENTER),
                            k.text(text.strip(), Type.SM).color(t.mutedForeground()))
                    .gap(t.space(2)).padding(Insets.all(t.space(3))).radius(t.radiusMd()).border(1, t.border());
        };
    }

    /** The agent's plan: each step with a mark for done, in progress or to do. */
    static Node<Pad.Msg> plan(List<lotus.agent.Todo> todos, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        long done = todos.stream().filter(x -> x.state() == lotus.agent.Todo.State.DONE).count();
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        int i = 0;
        for (var todo : todos) {
            Node<Pad.Msg> mark = switch (todo.state()) {
                case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
                case ACTIVE -> ui.stack(k.icon(Icons.CIRCLE, 14).color(t.info()), k.icon(Icons.DOT, 14).color(t.info()));
                case PENDING -> k.icon(Icons.CIRCLE, 14).color(t.border());
            };
            var text = k.text(todo.text(), Type.SM).color(todo.state() == lotus.agent.Todo.State.DONE
                    ? t.mutedForeground() : t.foreground()).grow(1);
            rows.add(ui.row(mark, todo.state() == lotus.agent.Todo.State.ACTIVE ? text.fontWeight(FontWeight.MEDIUM) : text)
                    .gap(t.space(2)).align(Align.CENTER).key(i++));
        }
        return ui.column(ui.row(k.icon(Icons.LIST, 14).color(t.mutedForeground()),
                                k.text("Plan", Type.XS).fontWeight(FontWeight.MEDIUM).color(t.mutedForeground()).grow(1),
                                k.text(done + " of " + todos.size() + " done", Type.XS).color(t.mutedForeground()))
                        .gap(t.space(1.5f)).align(Align.CENTER),
                ui.column(rows).gap(t.space(1.5f)))
                .gap(t.space(2.5f)).padding(Insets.all(t.space(3))).radius(t.radiusMd()).border(1, t.border());
    }

    /** The reply's text: paragraphs, and fenced code blocks in the code font. */
    private static Node<Pad.Msg> reply(String text, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var blocks = new ArrayList<Node<Pad.Msg>>();
        var prose = new StringBuilder();
        var code = new StringBuilder();
        boolean inCode = false;
        for (var line : text.split("\n", -1)) {
            if (line.strip().startsWith("```")) {
                if (inCode) {
                    blocks.add(codeBlock(code.toString().stripTrailing(), k));
                    code.setLength(0);
                } else if (!prose.toString().isBlank()) {
                    blocks.add(prose(prose.toString().strip(), k));
                    prose.setLength(0);
                }
                inCode = !inCode;
                continue;
            }
            (inCode ? code : prose).append(line).append('\n');
        }
        if (inCode && !code.isEmpty()) {
            blocks.add(codeBlock(code.toString().stripTrailing(), k));
        }
        if (!prose.toString().isBlank()) {
            blocks.add(prose(prose.toString().strip(), k));
        }
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < blocks.size(); i++) {
            keyed.add(blocks.get(i).key(i));
        }
        return ui.column(keyed).gap(t.space(3));
    }

    private static final Pattern ITEM = Pattern.compile("^(\\s*)([-*\u2022]|\\d+[.)])\\s+(.*)$");

    /**
     * Text as paragraphs and lists: lines that start with {@code - }, {@code * } or {@code 1. } are list items,
     * drawn with a bullet (or their number) and a hanging indent, nested by their leading spaces.
     */
    static Node<Pad.Msg> prose(String text, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var blocks = new ArrayList<Node<Pad.Msg>>();
        var para = new StringBuilder();
        Runnable flush = () -> {
            if (!para.toString().isBlank()) {
                blocks.add(k.body(para.toString().strip()).color(t.foreground()));
            }
            para.setLength(0);
        };
        for (var line : text.split("\n", -1)) {
            var m = ITEM.matcher(line);
            if (m.matches()) {
                flush.run();
                var marker = m.group(2).matches("[-*\u2022]") ? "\u2022" : m.group(2);
                int depth = m.group(1).replace("\t", "    ").length() / 2;
                blocks.add(ui.row(ui.row(k.body(marker).color(t.mutedForeground())).width(t.space(5)),
                                k.body(m.group(3)).color(t.foreground()).grow(1))
                        .padding(Insets.of(0, 0, 0, t.space(4) * depth)));
            } else if (line.isBlank()) {
                flush.run();
            } else {
                para.append(line).append('\n');
            }
        }
        flush.run();
        if (blocks.size() == 1) {
            return blocks.getFirst();
        }
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < blocks.size(); i++) {
            keyed.add(blocks.get(i).key(i));
        }
        return ui.column(keyed).gap(t.space(1.5f));
    }

    private static Node<Pad.Msg> codeBlock(String code, Kit<Pad.Msg> k) {
        var t = k.theme();
        return k.ui().column(k.text(code, Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()))
                .padding(Insets.symmetric(t.space(2.5f), t.space(3))).radius(t.radiusMd()).background(t.muted());
    }

    /**
     * A string argument of a tool's JSON input, read as the tool reads it ({@link Json}: top-level object only,
     * the last duplicate wins, escaped keys unescaped), or {@code ""} when the input is not a JSON object or lacks it.
     */
    static String arg(String json, String name) {
        return Json.object(json).flatMap(o -> o.text(name)).orElse("");
    }

    /** What a card shows for argument {@code name}: its value, or the whole raw input when that is not a JSON object. */
    static String shown(String json, String name) {
        return Json.object(json).isPresent() ? arg(json, name) : json;
    }

    /** How a tool call reads in the conversation: an icon and a sentence. */
    static String summary(Session.Tool tool) {
        var input = tool.input();
        return switch (tool.name()) {
            case "read_file" -> "Read " + tool.path();
            case "list_files" -> "Listed " + (tool.path().isEmpty() ? "the folder" : tool.path());
            case "glob_files" -> "Found files matching " + arg(input, "pattern");
            case "grep_files" -> "Searched for " + arg(input, "pattern");
            case "write_file" -> "Wrote " + tool.path();
            case "edit_file", "multi_edit" -> "Edited " + tool.path();
            case "execute" -> "Ran a command";
            case "web_fetch" -> arg(input, "url").isBlank() ? "Fetched a page" : "Fetched " + host(arg(input, "url"));
            default -> "Used " + tool.name();
        };
    }

    /** The host of an address, or the address itself (cut) when it has none. */
    static String host(String url) {
        var text = url.strip();
        try {
            var host = new java.net.URI(text).getHost();
            if (host != null && !host.isEmpty()) {
                return host;
            }
        } catch (java.net.URISyntaxException e) {
            // not an address: show what the agent wrote
        }
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }

    private static lotus.api.Icon icon(Session.Tool tool) {
        return switch (tool.name()) {
            case "read_file" -> Icons.FILE_TEXT;
            case "list_files" -> Icons.FOLDER_OPEN;
            case "glob_files", "grep_files" -> Icons.SEARCH;
            case "write_file", "edit_file", "multi_edit" -> Icons.FILE_CODE;
            case "execute" -> Icons.TERMINAL;
            case "web_fetch" -> Icons.ARROW_RIGHT;
            default -> Icons.SETTINGS;
        };
    }

    private static Node<Pad.Msg> toolCard(Session.Tool tool, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var state = toolState(tool, k);
        var head = ui.row(k.icon(icon(tool), 15), k.text(summary(tool), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                        badge(tool, s, k), state)
                .gap(t.space(2)).align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        var opens = !tool.path().isEmpty() && !tool.name().equals("list_files");
        Node.Box<Pad.Msg> card;
        if (tool.name().equals("execute")) {
            var command = shown(tool.input(), "command");
            var out = lastLines(tool.output(), 8);
            card = out.isEmpty() || tool.state() == Session.ToolState.ASKING
                    ? ui.column(head, mono("$ " + command, k))
                    : ui.column(head, mono("$ " + command + "\n" + out, k));
        } else if (tool.name().equals("web_fetch")) {
            card = ui.column(head, mono(shown(tool.input(), "url"), k));
        } else {
            card = ui.column(head);
        }
        card = card.radius(t.radiusMd()).border(1, t.border()).background(t.card());
        if (opens) {
            Pad.Msg open = s.changes().containsKey(tool.path()) ? new Harness.OpenDiff(tool.path())
                    : new Harness.OpenFile(tool.path());
            card = card.hover(Style.empty().background(t.accent())).active(Style.empty().background(k.pressed())).transition(Kit.COLORS).onPress(open);
        }
        return card;
    }

    /** {@code +a −r} for an edit or write, from its input. */
    private static Node<Pad.Msg> badge(Session.Tool tool, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        int[] n = Json.object(tool.input()).isEmpty() ? null : switch (tool.name()) {
            case "edit_file" -> new FileChange("", arg(tool.input(), "old_string"), arg(tool.input(), "new_string")).counts();
            case "multi_edit" -> editPairs(tool.input()).stream()
                    .map(e -> new FileChange("", e[0], e[1]).counts())
                    .reduce((a, b) -> new int[] {a[0] + b[0], a[1] + b[1]}).orElse(new int[] {0, 0});
            case "write_file" -> new FileChange("", "", arg(tool.input(), "content")).counts();
            default -> null;
        };
        if (n == null) {
            return ui.row();
        }
        return ui.row(k.text("+" + n[0], Type.XS).color(t.success()), k.text("−" + n[1], Type.XS).color(t.destructive()))
                .gap(t.space(1));
    }

    private static Node<Pad.Msg> mono(String text, Kit<Pad.Msg> k) {
        var t = k.theme();
        return k.ui().column(k.text(text, Type.XS).fontFamily(t.fonts().mono()).color(t.mutedForeground()))
                .padding(Insets.of(t.space(2), t.space(3), t.space(2.5f), t.space(3))).background(t.muted().withAlpha(0.6));
    }

    /** The {old_string, new_string} pairs of a multi_edit call's {@code edits} array, in order; empty when the input is not JSON. */
    static List<String[]> editPairs(String json) {
        var pairs = new ArrayList<String[]>();
        for (var edit : Json.object(json).map(o -> o.array("edits")).orElse(List.of())) {
            if (edit instanceof Json.Obj e) {
                pairs.add(new String[] {e.text("old_string").orElse(""), e.text("new_string").orElse("")});
            }
        }
        return pairs;
    }

    private static String lastLines(String text, int n) {
        var lines = text.strip().lines().toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - n), lines.size()));
    }

    /** The tools whose approval card previews their input; one whose input is not JSON shows that text as it is. */
    private static final java.util.Set<String> PREVIEWED = java.util.Set.of("edit_file", "multi_edit", "write_file",
            "execute", "web_fetch");

    /** The card that asks the user to allow what the agent waits on, with a preview of each call. */
    private static Node<Pad.Msg> approval(Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var previews = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var tool : s.asking()) {
            var unread = Json.object(tool.input()).isEmpty() && PREVIEWED.contains(tool.name());
            var preview = unread ? mono(tool.input(), k) : switch (tool.name()) {
                case "edit_file" -> diffRows(Diff.lines(arg(tool.input(), "old_string"), arg(tool.input(), "new_string")), k, 14);
                case "multi_edit" -> {
                    var blocks = new ArrayList<Node.Keyed<Pad.Msg>>();
                    var pairs = editPairs(tool.input());
                    for (int i = 0; i < pairs.size(); i++) {
                        blocks.add(diffRows(Diff.lines(pairs.get(i)[0], pairs.get(i)[1]), k, 14).key(i));
                    }
                    yield ui.column(blocks).gap(t.space(2));
                }
                case "write_file" -> diffRows(Diff.lines("", arg(tool.input(), "content")), k, 14);
                case "execute" -> mono("$ " + arg(tool.input(), "command"), k);
                case "web_fetch" -> mono(arg(tool.input(), "url"), k);
                default -> ui.row();
            };
            previews.add(ui.column(ui.row(k.icon(icon(tool), 15), k.text(summary(tool), Type.SM).fontWeight(FontWeight.MEDIUM)
                                    .color(t.foreground()).maxLines(1).grow(1)).gap(t.space(2)).align(Align.CENTER),
                            preview).gap(t.space(2)).key(tool.call()));
        }
        var rules = s.asking().stream().map(x -> lotus.agent.Permissions.ruleFor(
                lotus.agent.Permissions.Call.of(x.name(), x.input()))).flatMap(java.util.Optional::stream).toList();
        var always = rules.isEmpty() ? ui.row() : k.button("Always allow", new Harness.AnswerAlways(),
                Kit.Variant.OUTLINE);
        var buttons = ui.row(k.button("Allow", new Harness.Answer(true)), always,
                k.button("Deny", new Harness.Answer(false), Kit.Variant.GHOST), ui.spacer(),
                k.text(rules.isEmpty() ? "“Edits” mode allows file edits without asking"
                        : "Always: " + String.join(", ", rules), Type.XS).color(t.mutedForeground()).maxLines(1))
                .gap(t.space(2)).align(Align.CENTER);
        return ui.column(k.text("The agent wants to:", Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()),
                        ui.column(previews).gap(t.space(3)), buttons)
                .gap(t.space(3)).padding(Insets.all(t.space(4))).radius(t.radiusLg()).border(1, t.warning())
                .background(t.warning().withAlpha(0.06)).onKey("mod-enter", new Harness.Answer(true));
    }

    // ---- the composer ------------------------------------------------------------------------------

    /** The composer's text size and line height. */
    private static final float TEXT = 14, LINE = 1.5f;

    /** How many lines the composer grows to before it scrolls. */
    private static final int MAX_LINES = 10;

    /**
     * The composer, as in Claude's apps: a rounded box with the request (many lines; Enter sends, Shift+Enter
     * breaks the line, lists go on by themselves), and under it "+" (add files), the mode, the model and its
     * effort, how full the context window is, and send or stop.
     */
    private static Node<Pad.Msg> composer(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var s = h.session();
        int lines = Math.clamp(h.draft().split("\n", -1).length, 1, MAX_LINES);
        float height = lines * TEXT * LINE + 4;
        var editor = ui.editor(h.draft(), Harness.Draft::new).lineNumbers(false).onSubmit(new Harness.Send()).lists(true)
                .autofocus(true).style(Style.empty().fontSize(TEXT).lineHeight(LINE).color(t.foreground()).height(height))
                .key("composer-text");
        // the placeholder lies under the editor, shown while it is empty; the tree keeps its shape either way,
        // so the editor keeps its caret and undo when the first character comes
        var hint = !h.draft().isEmpty() ? "" : s.busy() ? "The agent is working… your next request is sent when it ends"
                : "Ask the agent to do something…";
        Node<Pad.Msg> field = ui.stack(ui.column(k.text(hint, Type.SM).fontSize(TEXT).color(t.mutedForeground())
                .maxLines(1)).padding(Insets.of(1, 0, 0, TEXT * 0.6f)), editor);
        var plus = k.iconMenuButton(Icons.PLUS, a -> new Menus.ShowMenu(new Menus.Plus(), a), Kit.Size.DEFAULT);
        var mode = k.item(Kit.Size.DEFAULT, false, List.of(k.icon(modeIcon(s.mode()), 14),
                        k.text(modeName(s.mode()), Type.XS).color(t.foreground()).maxLines(1),
                        k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
                .onPressAt(a -> new Menus.ShowMenu(new Menus.ModePick(), a));
        var model = k.item(Kit.Size.DEFAULT, false, List.of(k.text(modelName(h.model()), Type.XS).color(t.foreground()).maxLines(1),
                        k.text(h.effort().label(), Type.XS).color(t.mutedForeground()).maxLines(1),
                        k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
                .onPressAt(a -> new Menus.ShowMenu(new Menus.ModelPick(), a));
        double used = s.usage().context() / (double) contextWindow(h.model());
        var ring = k.item(Kit.Size.DEFAULT, false, List.of(ui.stack(k.icon(Icons.ring(1), 16).color(t.border()),
                        k.icon(Icons.ring(used), 16).color(used > 0.8 ? t.warning() : t.mutedForeground()))))
                .onPressAt(a -> new Menus.ShowMenu(new Menus.Usage(), a));
        boolean empty = h.draft().isBlank();
        var button = s.busy()
                ? k.iconButton(Icons.SQUARE, new Harness.Stop(), Kit.Size.DEFAULT, Kit.Variant.PRIMARY)
                : k.iconButton(Icons.ARROW_UP, new Harness.Send(), Kit.Size.DEFAULT,
                        empty ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY);
        // send and stop are two buttons in one place: keyed apart, one grows in as the other fades out
        var send = ui.row(List.of(button.enter(lotus.kit.Motion.swap()).exit(lotus.kit.Motion.leave(lotus.kit.Motion.swap()))
                .key(s.busy() ? "stop" : "send")));
        var tools = ui.row(plus, mode, ui.spacer(), model, ring, send).gap(t.space(1)).align(Align.CENTER);
        // the box's corners are concentric with the send button in its corner: radius = button + inset
        float inset = t.space(2.5f);
        var box = ui.column(ui.column(field).padding(Insets.symmetric(0, t.space(1))), tools)
                .gap(t.space(2)).maxWidth(820).padding(Insets.of(t.space(3), inset, inset, inset))
                .radius(k.metrics(Kit.Size.DEFAULT).radius() + inset).border(1, t.border()).background(t.card()).shadow(k.shadowXs());
        // what shows above the box comes and goes; keyed, the box (and the caret in it) stays the same node
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        var offered = commands(h);
        if (!offered.isEmpty()) {
            var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
            for (var c : offered) {
                rows.add(k.item(Kit.Size.SM, false, List.of(
                                k.text("/" + c.name(), Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()).noWrap(),
                                k.text(c.description(), Type.XS).color(t.mutedForeground()).maxLines(1).grow(1)))
                        .onPress(new Harness.Draft("/" + c.name() + " ")).key("command-" + c.name()));
            }
            parts.add(ui.column(rows).gap(t.space(0.5f)).padding(Insets.all(t.space(1.5f))).radius(t.radiusMd())
                    .border(1, t.border()).background(t.card()).maxWidth(800).key("commands"));
        }
        var waiting = h.layout().queue(s.id());
        if (!waiting.isEmpty()) {
            var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
            for (int i = 0; i < waiting.size(); i++) {
                rows.add(ui.row(k.icon(Icons.HISTORY, 13).color(t.mutedForeground()),
                                k.text(waiting.get(i).strip().lines().findFirst().orElse(""), Type.XS).color(t.foreground())
                                        .maxLines(1).grow(1),
                                k.text(i == 0 ? "Next" : "Queued", Type.XS).color(t.mutedForeground()),
                                k.iconButton(Icons.X, new Harness.Unqueue(s.id(), i), Kit.Size.XS))
                        .gap(t.space(2)).align(Align.CENTER).padding(Insets.symmetric(t.space(1), t.space(3)))
                        .radius(t.radiusMd()).background(t.muted()).key("queued-" + i));
            }
            parts.add(ui.column(rows).gap(t.space(1)).maxWidth(800).key("queue"));
        }
        parts.add(box.key("box"));
        return ui.column(parts).gap(t.space(2)).align(Align.CENTER).padding(Insets.of(0, t.space(6), t.space(5), t.space(6)));
    }

    /** The commands a draft of {@code /} and a name so far could mean: built-in, then the user's and the project's. */
    static List<lotus.agent.Skills.Command> commands(Harness.State h) {
        var d = h.draft();
        if (!d.startsWith("/") || d.chars().anyMatch(Character::isWhitespace)) {
            return List.of();
        }
        var typed = d.substring(1).toLowerCase(Locale.ROOT);
        return java.util.stream.Stream.concat(Harness.BUILT_IN.stream(), h.library().commands().stream())
                .filter(c -> c.name().toLowerCase(Locale.ROOT).startsWith(typed)).limit(8).toList();
    }

    /** The mode's name in the composer. */
    static String modeName(Session.Mode mode) {
        return switch (mode) {
            case ASK -> "Ask before edits";
            case ACCEPT_EDITS -> "Edit automatically";
            case PLAN -> "Plan mode";
            case AUTO -> "Auto";
        };
    }

    /** What the mode lets the agent do, in a line. */
    static String modeDetail(Session.Mode mode) {
        return switch (mode) {
            case ASK -> "Reads freely; asks before edits and commands";
            case ACCEPT_EDITS -> "Edits files; asks before commands";
            case PLAN -> "Reads and plans; changes nothing";
            case AUTO -> "Edits and runs commands without asking";
        };
    }

    static lotus.api.Icon modeIcon(Session.Mode mode) {
        return switch (mode) {
            case ASK -> Icons.HAND;
            case ACCEPT_EDITS -> Icons.PENCIL;
            case PLAN -> Icons.LIST;
            case AUTO -> Icons.ZAP;
        };
    }

    /** {@code claude-sonnet-5-5} as "Sonnet 5.5"; other names as they are. */
    static String modelName(String model) {
        if (model.equals(lotus.agent.codex.Codex.DEFAULT)) {
            return "Codex";
        }
        var m = java.util.regex.Pattern.compile("claude-([a-z]+)-(\\d+)-(\\d+).*").matcher(model);
        if (m.matches()) {
            return Character.toUpperCase(m.group(1).charAt(0)) + m.group(1).substring(1) + " " + m.group(2) + "." + m.group(3);
        }
        return model.isEmpty() ? "No model" : model;
    }

    /** How many tokens {@code model} reads at once. */
    static int contextWindow(String model) {
        return model.startsWith("claude") ? 1_000_000 // the current Claude models read a million tokens
                : model.equals(lotus.agent.codex.Codex.DEFAULT) ? 272_000 : 128_000;
    }

    /** {@code 42100} as "42.1K". */
    static String tokens(int n) {
        var shown = n >= 1_000_000 ? String.format(Locale.ROOT, "%.1fM", n / 1e6)
                : n >= 1_000 ? String.format(Locale.ROOT, "%.1fK", n / 1e3) : String.valueOf(n);
        return shown.replace(".0K", "K").replace(".0M", "M");
    }

    // ---- dialogs -----------------------------------------------------------------------------------

    /** The dialog over everything: a dimmed page that closes it, and the panel in the middle. */
    static Node<Pad.Msg> dialog(Pad.Model m, Harness.Dialog d, Kit<Pad.Msg> k, lotus.kit.Theme theme) {
        if (d instanceof Settings.Open o) {
            return SettingsView.dialog(m, o, k);
        }
        if (d instanceof Harness.RewindView r) {
            return rewindDialog(m, r, k, theme);
        }
        if (d instanceof GitPanel.Diff g) {
            return GitPanel.dialog(m, g, k, theme);
        }
        if (d instanceof Review.Open r) {
            return Review.dialog(m, r, k, theme);
        }
        var ui = k.ui();
        var t = k.theme();
        String path;
        Node<Pad.Msg> body;
        Node<Pad.Msg> badge = ui.row();
        switch (d) {
            case Settings.Open _ -> throw new IllegalStateException("drawn by SettingsView");
            case Harness.RewindView _ -> throw new IllegalStateException("drawn by rewindDialog");
            case GitPanel.Diff _ -> throw new IllegalStateException("drawn by GitPanel");
            case Review.Open _ -> throw new IllegalStateException("drawn by Review");
            case Harness.HeadView(var change, var head) -> {
                path = change.path();
                var n = change.counts();
                badge = ui.row(k.text("+" + n[0], Type.SM).color(t.success()), k.text("−" + n[1], Type.SM)
                        .color(t.destructive())).gap(t.space(1.5f));
                var summary = ui.row(k.text("HEAD", Type.XS).fontFamily(t.fonts().mono()).color(t.info()),
                                k.text(head.isEmpty() ? "" : FileGit.shortId(head), Type.XS).fontFamily(t.fonts().mono())
                                        .color(t.mutedForeground()),
                                k.text("against the editor's text, saved or not", Type.SM).color(t.foreground())
                                        .maxLines(1).grow(1))
                        .gap(t.space(2)).align(Align.CENTER).height(t.space(8)).padding(Insets.symmetric(0, t.space(4)));
                body = ui.column(summary, k.separator(),
                        change.before().equals(change.after()) ? k.muted("The text is as it is in HEAD.")
                                : ui.column(diffView(change, Optional.empty(), k)).grow(1).scrollY()
                                        .key("dialog-head-" + change.path()))
                        .grow(1);
            }
            case Harness.CommitView(var commit, var change) -> {
                path = change.path();
                var n = change.counts();
                badge = ui.row(k.text("+" + n[0], Type.SM).color(t.success()), k.text("−" + n[1], Type.SM)
                        .color(t.destructive())).gap(t.space(1.5f));
                var summary = ui.row(k.text(FileGit.shortId(commit.oid()), Type.XS).fontFamily(t.fonts().mono()).color(t.info()),
                                k.text(commit.summary().isEmpty() ? "(no message)" : commit.summary(), Type.SM)
                                        .color(t.foreground()).maxLines(1).grow(1),
                                k.text(commit.author() + " · " + FileGit.date(commit.time()), Type.XS)
                                        .color(t.mutedForeground()).maxLines(1))
                        .gap(t.space(2)).align(Align.CENTER).height(t.space(8)).padding(Insets.symmetric(0, t.space(4)));
                body = ui.column(summary, k.separator(),
                        change.before().equals(change.after()) ? k.muted("This commit did not change the file's text.")
                                : ui.column(diffView(change, Optional.empty(), k)).grow(1).scrollY()
                                        .key("dialog-commit-" + commit.oid()))
                        .grow(1);
            }
            case Harness.FileView(var p, var text) -> {
                path = p;
                body = ui.editor(text, x -> new Harness.Done()).grow(1)
                        .style(Style.empty().fontFamily(t.fonts().mono()).fontSize(m.prefs().codeSize()).lineHeight(1.6f)
                                .color(t.foreground())).lineNumbers(m.prefs().lineNumbers())
                        .gutter(Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground()))
                        .highlight(Languages.highlighter(Languages.of(p), theme))
                        .indent(lotus.api.Indent.detect(text, lotus.api.Indent.spaces(4)).guides(t.border()))
                        .key("dialog-file-" + p);
            }
            case Harness.DiffView(var p) -> {
                path = p;
                var s = m.harness().session();
                var change = s.changes().get(p);
                if (change == null) {
                    body = ui.column(k.muted("No changes to this file in this session.")).padding(Insets.all(t.space(6)));
                } else if (change.reviewed()) {
                    body = ui.column(k.muted("Everything the agent changed here is reviewed.")).padding(Insets.all(t.space(6)));
                } else {
                    var n = change.counts();
                    var review = s.busy() ? ui.row() : ui.row(
                            k.button("Reject all", new Harness.RejectHunk(s.id(), p, -1), Kit.Variant.GHOST, Kit.Size.SM),
                            k.button("Accept all", new Harness.AcceptHunk(s.id(), p, -1), Kit.Variant.OUTLINE, Kit.Size.SM))
                            .gap(t.space(1.5f));
                    badge = ui.row(k.text("+" + n[0], Type.SM).color(t.success()), k.text("−" + n[1], Type.SM)
                            .color(t.destructive()), review).gap(t.space(1.5f)).align(Align.CENTER);
                    body = ui.column(diffView(change, s.busy() ? Optional.empty() : Optional.of(s.id()), k)).grow(1)
                            .scrollY().key("dialog-diff-" + p);
                }
            }
        }
        var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        var header = ui.row(k.icon(PadView.fileIcon(name), 16).color(t.foreground()),
                        k.text(path, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()).maxLines(1).grow(1), badge,
                        k.button("Open in Editor", new Harness.OpenInEditor(path), Kit.Variant.OUTLINE, Kit.Size.SM),
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER).height(t.space(12)).padding(Insets.symmetric(0, t.space(4)));
        var panel = ui.column(header, k.separator(), body).width(980).height(640).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg()).clip()
                .onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(new Harness.CloseDialog());
        return k.modal(scrim, panel);
    }

    /** Asking whether to rewind: what goes, which files go back, and what happens to the user's own edits. */
    private static Node<Pad.Msg> rewindDialog(Pad.Model m, Harness.RewindView r, Kit<Pad.Msg> k,
                                              lotus.kit.Theme theme) {
        var ui = k.ui();
        var t = k.theme();
        var s = m.harness().byId(r.session());
        var files = new ArrayList<Node.Keyed<Pad.Msg>>();
        int later = 0;
        if (s.isPresent() && r.index() < s.get().items().size() && s.get().items().get(r.index()) instanceof Session.User) {
            var plan = s.get().rewind(r.index());
            later = (int) s.get().items().subList(r.index(), s.get().items().size()).stream()
                    .filter(i -> i instanceof Session.User).count();
            for (var f : plan.files()) {
                var what = f.before().isEmpty() ? "deleted: the agent made it"
                        : f.agent().isEmpty() ? "brought back" : "put back";
                var name = f.path().contains("/") ? f.path().substring(f.path().lastIndexOf('/') + 1) : f.path();
                files.add(ui.row(k.icon(PadView.fileIcon(name), 14), k.text(f.path(), Type.SM).color(t.foreground())
                                .maxLines(1).grow(1), k.text(what, Type.XS).color(t.mutedForeground()))
                        .gap(t.space(2)).align(Align.CENTER).height(t.space(7)).key(f.path()));
            }
        }
        var gone = later <= 1 ? "This request and what followed it are removed from the conversation"
                : "This request and the " + (later - 1) + (later == 2 ? " request" : " requests")
                        + " after it are removed from the conversation";
        var body = new ArrayList<Node<Pad.Msg>>();
        body.add(k.text(gone + "; the request goes back to the composer, to edit and send again.", Type.SM)
                .color(t.mutedForeground()));
        if (files.isEmpty()) {
            body.add(k.text("The agent changed no files from here on.", Type.SM).color(t.mutedForeground()));
        } else {
            body.add(k.text(files.size() == 1 ? "This file goes back to how it was before the request:"
                    : "These files go back to how they were before the request:", Type.SM).color(t.foreground()));
            body.add(ui.column(files).padding(Insets.symmetric(t.space(1), t.space(3))).radius(t.radiusMd())
                    .border(1, t.border()));
            body.add(k.text("Where you changed a file yourself since, your changes stay and only the agent's are"
                    + " undone. A file whose changes overlap the agent's is left as it is.", Type.XS)
                    .color(t.mutedForeground()));
        }
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < body.size(); i++) {
            keyed.add(body.get(i).key(i));
        }
        var panel = ui.column(
                        ui.row(k.text("Revert to this request?", Type.LG).fontWeight(FontWeight.SEMI_BOLD)
                                        .color(t.foreground()).grow(1),
                                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM)).align(Align.CENTER),
                        ui.column(keyed).gap(t.space(3)).grow(1).scrollY().key("rewind-files"),
                        ui.row(ui.spacer(), k.button("Cancel", new Harness.CloseDialog(), Kit.Variant.OUTLINE),
                                k.button("Revert", new Harness.Rewind(r.session(), r.index()), Kit.Variant.DESTRUCTIVE))
                                .gap(t.space(2)))
                .gap(t.space(4)).padding(Insets.all(t.space(6))).width(560).maxHeight(560).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg()).clip()
                .onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(new Harness.CloseDialog());
        return k.modal(scrim, panel);
    }

    /**
     * A whole file's changes, hunk by hunk, as {@code git diff} shows them; with the session's id, each hunk can
     * be accepted or rejected.
     */
    private static List<Node.Keyed<Pad.Msg>> diffView(FileChange change, Optional<String> session, Kit<Pad.Msg> k) {
        var out = new ArrayList<Node.Keyed<Pad.Msg>>();
        int shown = 0;
        int i = 0;
        int index = 0;
        for (var hunk : change.hunks()) {
            var title = k.text("@@ −" + hunk.oldStart() + " +" + hunk.newStart() + " @@", Type.XS)
                    .fontFamily(k.theme().fonts().mono()).color(k.theme().info());
            int at = index++;
            var head = session.<Node<Pad.Msg>>map(id -> k.ui().row(title, k.ui().spacer(),
                            k.button("Reject", new Harness.RejectHunk(id, change.path(), at), Kit.Variant.GHOST, Kit.Size.XS),
                            k.button("Accept", new Harness.AcceptHunk(id, change.path(), at), Kit.Variant.OUTLINE,
                                    Kit.Size.XS)).gap(k.theme().space(1)).align(Align.CENTER).grow(1))
                    .orElse(title);
            out.add(k.ui().row(head).padding(Insets.symmetric(k.theme().space(1), k.theme().space(3)))
                    .background(k.theme().info().withAlpha(0.08)).key("h" + i++));
            for (var line : hunk.lines()) {
                if (shown++ > 4000) {
                    out.add(k.muted("… more lines").key("more"));
                    return out;
                }
                out.add(diffLine(line, k).key("l" + i++));
            }
        }
        return out;
    }

    /** A few lines of a diff, at most {@code max}, for a preview outside the conversation. */
    static Node<Pad.Msg> diffPreview(List<Diff.Line> lines, Kit<Pad.Msg> k, int max) {
        return diffRows(lines, k, max);
    }

    /** A few lines of a diff, for a preview. */
    private static Node<Pad.Msg> diffRows(List<Diff.Line> lines, Kit<Pad.Msg> k, int max) {
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        int i = 0;
        for (var line : lines) {
            if (i == max) {
                rows.add(k.text("… " + (lines.size() - max) + " more lines", Type.XS).color(k.theme().mutedForeground())
                        .key("more"));
                break;
            }
            rows.add(diffLine(line, k).key(i++));
        }
        return k.ui().column(rows).radius(k.theme().radiusMd()).border(1, k.theme().border());
    }

    static Node.Box<Pad.Msg> diffLine(Diff.Line line, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var mono = t.fonts().mono();
        var tint = switch (line.kind()) {
            case ADDED -> t.success().withAlpha(0.13);
            case REMOVED -> t.destructive().withAlpha(0.13);
            case SAME -> Color.TRANSPARENT;
        };
        var sign = switch (line.kind()) {
            case ADDED -> "+";
            case REMOVED -> "−";
            case SAME -> " ";
        };
        var ink = switch (line.kind()) {
            case ADDED -> t.success();
            case REMOVED -> t.destructive();
            case SAME -> t.mutedForeground();
        };
        return ui.row(
                        k.text(line.oldLine() > 0 ? String.valueOf(line.oldLine()) : "", Type.XS).fontFamily(mono)
                                .color(t.mutedForeground().withAlpha(0.7)).width(40),
                        k.text(line.newLine() > 0 ? String.valueOf(line.newLine()) : "", Type.XS).fontFamily(mono)
                                .color(t.mutedForeground().withAlpha(0.7)).width(40),
                        k.text(sign, Type.XS).fontFamily(mono).color(ink).width(14),
                        k.text(line.text().replace("\t", "    "), Type.XS).fontFamily(mono).color(t.foreground())
                                .maxLines(1).grow(1))
                .gap(t.space(1)).padding(Insets.symmetric(t.space(0.5f), t.space(3))).background(tint);
    }
}
