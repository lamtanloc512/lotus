package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.api.Insets;

/**
 * The menus a right click opens in Lotuspad (on a file, a folder, a tab, the editor's text or a session) and
 * what their commands do. Pure: revealing, trashing and copying go through {@link Pad.Shell}, in commands.
 */
final class Menus {

    private Menus() {
    }

    /**
     * An open menu.
     *
     * @param at     where it opened
     * @param target what it is about
     */
    record Menu(Anchor at, Target target) {
        Menu {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(target, "target");
        }
    }

    /** What a menu is about. */
    sealed interface Target permits File, Folder, Tab, Text, Session, Plus, ModePick, ModelPick, Usage {
    }

    /** The composer's "+": add files and more. */
    record Plus() implements Target {
    }

    /** The composer's mode picker. */
    record ModePick() implements Target {
    }

    /** The composer's model and effort picker. */
    record ModelPick() implements Target {
    }

    /** How full the context window is. */
    record Usage() implements Target {
    }

    /** A file in the folder panel. */
    record File(Path path) implements Target {
    }

    /** A folder in the folder panel. */
    record Folder(Path path) implements Target {
    }

    /** Tab {@code index}. */
    record Tab(int index) implements Target {
    }

    /** The editor's text. */
    record Text() implements Target {
    }

    /** The agent's session {@code index}. */
    record Session(int index) implements Target {
    }

    /** Messages of the menus. */
    sealed interface Msg extends Pad.Msg permits ShowMenu, CloseMenu, Reveal, Trash, Copy, CloseOthers, CloseRight,
            CloseSaved, NewFileIn, Mention, DeleteSession, Done {
    }

    /** Open the menu for {@code target} at {@code at}. */
    record ShowMenu(Target target, Anchor at) implements Msg {
    }

    /** Close the menu (a click outside it, Escape). */
    record CloseMenu() implements Msg {
    }

    /** Show {@code path} in the Finder. */
    record Reveal(Path path) implements Msg {
    }

    /** Move {@code path} to the Trash. */
    record Trash(Path path) implements Msg {
    }

    /** Put {@code text} on the clipboard. */
    record Copy(String text) implements Msg {
    }

    /** Close every tab but {@code index} (tabs with unsaved changes stay). */
    record CloseOthers(int index) implements Msg {
    }

    /** Close the tabs right of {@code index} (tabs with unsaved changes stay). */
    record CloseRight(int index) implements Msg {
    }

    /** Close the tabs without unsaved changes. */
    record CloseSaved() implements Msg {
    }

    /** Start a new file in {@code folder}: a new tab, and the save bar asking for its name there. */
    record NewFileIn(Path folder) implements Msg {
    }

    /** Mention {@code path} to the agent: it goes into the composer as {@code @path}. */
    record Mention(Path path) implements Msg {
    }

    /** Delete the agent's session {@code index} (not while it works). */
    record DeleteSession(int index) implements Msg {
    }

    /** A desktop command ended; {@code what} names it for the status bar. */
    record Done(String what, Result<Boolean> result) implements Msg {
    }

    /** The next state for {@code msg}. Every command closes the menu. */
    static Next<Pad.Model, Pad.Msg> update(Pad.Model model, Msg msg, Pad.Env env) {
        var m = msg instanceof ShowMenu ? model : model.menu(Optional.empty());
        var shell = env.shell();
        return switch (msg) {
            case ShowMenu(var target, var at) -> Next.of(m.menu(Optional.of(new Menu(at, target))));
            case CloseMenu() -> Next.of(m);
            case Reveal(var path) -> Next.of(m, run(() -> shell.reveal(path), "Reveal " + path.getFileName()));
            case Trash(var path) -> {
                var docs = new ArrayList<Pad.Doc>();
                for (var d : m.docs()) {
                    if (d.path().filter(p -> !p.startsWith(path)).isPresent() || d.path().isEmpty() || d.dirty()) {
                        docs.add(d);
                    }
                }
                var after = m.docs(docs, Math.min(m.active(), docs.size() - 1));
                yield Toasts.also(Next.of(after, run(() -> shell.trash(path), "Move " + path.getFileName() + " to the Trash")),
                        lotus.kit.Kit.Tone.SUCCESS, "Moved to the Trash", path.getFileName().toString());
            }
            case Copy(var text) -> Toasts.also(Next.of(m, run(() -> shell.copy(text), "Copy")), lotus.kit.Kit.Tone.SUCCESS, "Copied", text);
            case CloseOthers(var keep) -> Next.of(closeWhere(m, i -> i != keep));
            case CloseRight(var from) -> Next.of(closeWhere(m, i -> i > from));
            case CloseSaved() -> Next.of(closeWhere(m, i -> true));
            case NewFileIn(var folder) -> {
                var made = Pad.update(m, new Pad.NewDoc(), env).state();
                var rel = m.root().relativize(folder).toString();
                var name = (rel.isEmpty() ? "" : rel + "/") + "untitled.txt";
                yield Next.of(made.panel(Pad.Panel.SAVE_AS).texts(made.find(), made.replace(), made.query(), name));
            }
            case Mention(var path) -> {
                var h = m.harness();
                var rel = m.root().relativize(path).toString();
                var draft = h.draft().isEmpty() || h.draft().endsWith(" ") || h.draft().endsWith("\n")
                        ? h.draft() + "@" + rel + " " : h.draft() + " @" + rel + " ";
                yield Next.of(m.harness(h.draft(draft).view(Harness.View.AGENT)));
            }
            case DeleteSession(var i) -> {
                var h = m.harness();
                if (i < 0 || i >= h.sessions().size()) {
                    yield Next.of(m);
                }
                if (h.sessions().get(i).busy()) {
                    yield Toasts.show(m, lotus.kit.Kit.Tone.WARNING, "The session is working", "Stop it before deleting it.");
                }
                yield Next.of(m.harness(h.without(i, m.prefs().defaultMode())));
            }
            case Done(var what, var result) -> result.fold(ok -> Next.<Pad.Model, Pad.Msg>of(m),
                    err -> Toasts.show(m, lotus.kit.Kit.Tone.ERROR, what + " failed", err));
        };
    }

    /** Closes the tabs at the indices {@code which} accepts, keeping those with unsaved changes. */
    private static Pad.Model closeWhere(Pad.Model m, java.util.function.IntPredicate which) {
        var docs = new ArrayList<Pad.Doc>();
        int active = -1;
        for (int i = 0; i < m.docs().size(); i++) {
            var d = m.docs().get(i);
            if (!which.test(i) || d.dirty()) {
                if (i == m.active()) {
                    active = docs.size();
                }
                docs.add(d);
            }
        }
        if (active < 0 && !docs.isEmpty()) {
            active = docs.size() - 1;
        }
        return m.docs(docs, active);
    }

    /** Work for the desktop that may fail. */
    @FunctionalInterface
    interface Work {
        void run() throws Exception;
    }

    private static Cmd<Pad.Msg> run(Work work, String what) {
        return Cmd.perform(() -> {
            work.run();
            return true;
        }, r -> new Done(what, r));
    }

    // ---- what each menu holds ----------------------------------------------------------------------

    /** The entries of {@code menu} over {@code m}. */
    static List<MenuEntry<Pad.Msg>> entries(Pad.Model m, Menu menu) {
        var out = new ArrayList<MenuEntry<Pad.Msg>>();
        var finder = lotus.api.Platform.current() == lotus.api.Platform.MAC ? "Reveal in Finder" : "Show in Folder";
        switch (menu.target()) {
            case File(var path) -> {
                var rel = m.root().relativize(path).toString();
                out.add(item("Open", new Pad.Open(path, true)).icon(Icons.FILE));
                out.add(item("Ask the Agent About It", new Mention(path)).icon(Icons.SPARKLES));
                out.add(MenuEntry.separator());
                out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
                out.add(item("Copy Path", new Copy(path.toString())).icon(Icons.COPY));
                out.add(item("Copy Relative Path", new Copy(rel)));
                out.add(MenuEntry.separator());
                out.add(item("Move to Trash", new Trash(path)).icon(Icons.TRASH).destructive());
            }
            case Folder(var path) -> {
                var rel = m.root().relativize(path).toString();
                out.add(item("New File…", new NewFileIn(path)).icon(Icons.FILE_PLUS));
                out.add(item(m.expanded().contains(path) ? "Collapse" : "Expand", new Pad.Toggle(path))
                        .enabled(!path.equals(m.root())));
                out.add(item("Ask the Agent About It", new Mention(path)).icon(Icons.SPARKLES));
                out.add(MenuEntry.separator());
                out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
                out.add(item("Copy Path", new Copy(path.toString())).icon(Icons.COPY));
                out.add(item("Copy Relative Path", new Copy(rel.isEmpty() ? "." : rel)));
                if (!path.equals(m.root())) {
                    out.add(MenuEntry.separator());
                    out.add(item("Move to Trash", new Trash(path)).icon(Icons.TRASH).destructive());
                }
            }
            case Tab(var i) -> {
                var d = m.docs().get(Math.clamp(i, 0, m.docs().size() - 1));
                out.add(item("Close", new Pad.Close(i)).shortcut("⌘W"));
                out.add(item("Close Others", new CloseOthers(i)).enabled(m.docs().size() > 1));
                out.add(item("Close to the Right", new CloseRight(i)).enabled(i < m.docs().size() - 1));
                out.add(item("Close Saved", new CloseSaved()));
                out.add(MenuEntry.separator());
                out.add(item("Keep Open", new Pad.Keep(i)).icon(Icons.PIN).enabled(d.preview()));
                d.path().ifPresent(p -> {
                    out.add(item(finder, new Reveal(p)).icon(Icons.FOLDER_OPEN));
                    out.add(item("Copy Path", new Copy(p.toString())).icon(Icons.COPY));
                });
            }
            case Text() -> {
                out.add(item("Cut", new CloseMenu()).presses("mod-x").shortcut("⌘X").icon(Icons.SCISSORS));
                out.add(item("Copy", new CloseMenu()).presses("mod-c").shortcut("⌘C").icon(Icons.COPY));
                out.add(item("Paste", new CloseMenu()).presses("mod-v").shortcut("⌘V").icon(Icons.CLIPBOARD));
                out.add(MenuEntry.separator());
                out.add(item("Select All", new CloseMenu()).presses("mod-a").shortcut("⌘A"));
                out.add(item("Find and Replace…", new Pad.FindShow()).shortcut("⌘F").icon(Icons.SEARCH));
                out.add(MenuEntry.separator());
                out.add(item("Go to Definition", new Code.Define()).shortcut("F12"));
                out.add(item("Format Document", new Code.Format()).shortcut("⇧⌥F"));
                out.add(item("Show Problems", new Code.ShowProblems()).shortcut("⇧⌘M"));
                m.doc().flatMap(Pad.Doc::path).ifPresent(p -> {
                    out.add(MenuEntry.separator());
                    out.add(item("Ask the Agent About It", new Mention(p)).icon(Icons.SPARKLES));
                });
            }
            case Plus() -> {
                out.add(item("Add files…", new Harness.Attach(false)).icon(Icons.PAPERCLIP));
                out.add(item("Add a folder…", new Harness.Attach(true)).icon(Icons.FOLDER));
                out.add(item("Mention the open file", new Harness.MentionOpenFile()).icon(Icons.FILE)
                        .enabled(m.doc().flatMap(Pad.Doc::path).isPresent()));
                out.add(MenuEntry.separator());
                out.add(item("New session", new Harness.NewSession()).icon(Icons.PLUS).shortcut("\u2318N"));
            }
            case ModePick() -> {
                out.add(MenuEntry.header("Mode"));
                var now = m.harness().session().mode();
                for (var mode : lotus.agent.Session.Mode.values()) {
                    out.add(item(HarnessView.modeName(mode), new Harness.ChooseMode(mode)).icon(HarnessView.modeIcon(mode))
                            .detail(HarnessView.modeDetail(mode)).checked(mode == now));
                }
            }
            case ModelPick() -> {
                var h = m.harness();
                out.add(MenuEntry.header("Model"));
                var models = h.model().startsWith("claude") ? lotus.agent.scope.AgentSettings.CLAUDE_MODELS : List.of(h.model());
                for (var model : models) {
                    out.add(item(HarnessView.modelName(model), new Harness.PickModel(model)).detail(switch (model) {
                        case "claude-opus-5-5" -> "The most capable, for hard work";
                        case "claude-sonnet-5-5" -> "Fast and capable, for most work";
                        case "claude-haiku-5-5" -> "The fastest, for small changes";
                        default -> model;
                    }).checked(model.equals(h.model())));
                }
                out.add(MenuEntry.separator());
                out.add(MenuEntry.header("Effort"));
                for (var effort : lotus.agent.scope.AgentSettings.Effort.values()) {
                    out.add(item(effort.label(), new Harness.PickEffort(effort)).detail(switch (effort) {
                        case LOW -> "Answers at once";
                        case MEDIUM -> "Thinks a little first";
                        case HIGH -> "Thinks it through";
                        case EXTRA -> "Thinks the longest, for the hardest problems";
                    }).checked(effort == h.effort()));
                }
            }
            case Usage() -> {
            }
            case Session(var i) -> {
                out.add(item("Open", new Harness.PickSession(i)));
                out.add(item("New Session", new Harness.NewSession()).shortcut("⌘N").icon(Icons.PLUS));
                out.add(MenuEntry.separator());
                out.add(item("Delete Session", new DeleteSession(i)).icon(Icons.TRASH).destructive()
                        .enabled(i < m.harness().sessions().size() && !m.harness().sessions().get(i).busy()));
            }
        }
        return out;
    }

    private static MenuEntry.Item<Pad.Msg> item(String label, Pad.Msg message) {
        return MenuEntry.item(label, message);
    }

    /** The open menu as a layer over everything, if one is open. */
    static Optional<lotus.api.Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
        return m.menu().map(menu -> switch (menu.target()) {
            case Usage() -> usage(m, menu.at(), k);
            case ModePick(), ModelPick() -> k.contextMenu(menu.at(), new CloseMenu(), entries(m, menu), 300);
            default -> k.contextMenu(menu.at(), new CloseMenu(), entries(m, menu));
        });
    }

    /** How full the context window is: a bar, the numbers, and a way to start afresh. */
    private static lotus.api.Node<Pad.Msg> usage(Pad.Model m, Anchor at, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var used = h.session().usage();
        int window = HarnessView.contextWindow(h.model());
        double f = Math.clamp(used.context() / (double) window, 0, 1);
        float width = 300;
        float bar = width - 2 * t.space(4);
        var track = ui.row(ui.row().width(Math.max(2, (float) (bar * f))).height(6).radius(3)
                        .background(f > 0.8 ? t.warning() : t.foreground()))
                .width(bar).height(6).radius(3).background(t.muted());
        var panel = ui.column(
                        k.text("Context window", Type.SM).fontWeight(lotus.api.FontWeight.SEMI_BOLD).color(t.foreground()),
                        track,
                        k.text(HarnessView.tokens(used.context()) + " of " + HarnessView.tokens(window) + " tokens ("
                                + Math.round(f * 100) + "%)", Type.XS).color(t.mutedForeground()),
                        k.separator(),
                        k.text("The model reads the whole session each time: the conversation, files it read, the"
                                + " system prompt and tools. It has written " + HarnessView.tokens(used.output())
                                + " tokens so far.", Type.XS).color(t.mutedForeground()),
                        k.button("New session", new Harness.NewSession(), Kit.Variant.OUTLINE, Kit.Size.SM))
                .gap(t.space(2.5f)).width(width).padding(Insets.all(t.space(4))).radius(t.radiusLg())
                .border(1, t.border()).background(t.card()).shadow(k.shadowLg());
        return k.popover(at, width, 330, panel, new CloseMenu());
    }
}
