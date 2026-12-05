package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The right-hand panel's Customize section: what the agent may use besides Lotuspad's own tools ({@link AgentSetup}),
 * read off the UI thread for the folder the shown session works in. Plugins turn on and off with a switch, and a
 * press on a skill, command or subagent opens its file.
 */
final class Customize {

    private Customize() {
    }

    /** What the section is told. */
    sealed interface Msg extends Pad.Msg {
    }

    /** Read again what the agent may use in the shown session's folder. */
    record Read() implements Msg {
    }

    /** What the agent may use in {@code root} was read. */
    record Was(Path root, AgentSetup setup) implements Msg {
    }

    /** Turn the plugin {@code id} on or off. */
    record Turn(String id, boolean on) implements Msg {
    }

    /** A change could not be made. */
    record Failed(String what, String why) implements Msg {
    }

    /** Open the file of a skill, command or subagent. */
    record OpenPart(Path file) implements Msg {
    }

    /** What the section's + menu adds. */
    enum Adding {
        /** An MCP server in {@code ~/.lotuspad/mcp.json}. */
        MCP("MCP Server", Icons.SERVER),
        /** A skill. */
        SKILL("Skill", Icons.SPARKLES),
        /** A custom command. */
        COMMAND("Command", Icons.HASH),
        /** A subagent. */
        AGENT("Subagent", Icons.BOT),
        /** A marketplace, or a plugin from a folder. */
        PLUGIN("Plugins", Icons.PACKAGE);

        final String label;
        final lotus.api.Icon icon;

        Adding(String label, lotus.api.Icon icon) {
            this.label = label;
            this.icon = icon;
        }

        java.util.Optional<NewParts.Kind> part() {
            return switch (this) {
                case SKILL -> java.util.Optional.of(NewParts.Kind.SKILL);
                case COMMAND -> java.util.Optional.of(NewParts.Kind.COMMAND);
                case AGENT -> java.util.Optional.of(NewParts.Kind.AGENT);
                case MCP, PLUGIN -> java.util.Optional.empty();
            };
        }
    }

    /**
     * The add dialog: what it adds, its fields as typed, and where it stands.
     *
     * @param adding  what it adds
     * @param name    the name of the server or part
     * @param detail  the server's command line or address, the part's description, or where plugins come from
     * @param project whether a part is the project's ({@code .claude}) rather than the user's
     * @param market  the marketplace whose plugins it lists, once one was added, or {@code ""}
     * @param busy    whether the disk or the network is being asked
     * @param error   why the last try failed, or {@code ""}
     */
    record Form(Adding adding, String name, String detail, boolean project, String market, boolean busy, String error)
            implements Harness.Dialog {

        Form {
            java.util.Objects.requireNonNull(adding, "adding");
            java.util.Objects.requireNonNull(name, "name");
            java.util.Objects.requireNonNull(detail, "detail");
            java.util.Objects.requireNonNull(market, "market");
            java.util.Objects.requireNonNull(error, "error");
        }

        static Form of(Adding adding) {
            return new Form(adding, "", "", false, "", false, "");
        }

        Form busy(boolean b) {
            return new Form(adding, name, detail, project, market, b, b ? "" : error);
        }

        Form failed(String why) {
            return new Form(adding, name, detail, project, market, false, why);
        }
    }

    /** Open the add dialog for {@code adding}. */
    record Add(Adding adding) implements Msg {
    }

    /** The dialog's name as typed. */
    record Name(String text) implements Msg {
    }

    /** The dialog's second field as typed. */
    record Detail(String text) implements Msg {
    }

    /** Make the part the project's, or the user's. */
    record Whose(boolean project) implements Msg {
    }

    /** Add what the dialog says. */
    record Submit() implements Msg {
    }

    /** Install {@code plugin} of marketplace {@code market}. */
    record Install(String market, String plugin) implements Msg {
    }

    /**
     * What the dialog asked for was made in {@code root}: the setup read after it, a file to open, and the marketplace
     * to list (the dialog stays to install from it), or none (it closes).
     */
    record Made(Path root, AgentSetup setup, java.util.Optional<Path> open, java.util.Optional<String> market)
            implements Msg {
    }

    /** What the dialog asked for could not be made. */
    record Refused(String why) implements Msg {
    }

    /** The folder the shown session works in. */
    static Path root(Pad.Model m) {
        var h = m.harness();
        return h.layout().root(h.session().id(), m.root());
    }

    /** Reads what the agent may use in the shown session's folder. */
    static Cmd<Pad.Msg> read(Pad.Model m, Pad.Env env) {
        var root = root(m);
        var agent = env.agent();
        return Cmd.perform(() -> agent.setup(root), r -> r.fold(s -> new Was(root, s),
                e -> new Failed("Could not read the agent's skills and plugins", e)));
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var h = m.harness();
        return switch (msg) {
            case Read() -> Next.of(m, read(m, env));
            case Was(var root, var setup) -> Next.of(m.harness(h.layout(h.layout().chat(h.layout().chat()
                    .setup(root, setup)))));
            case Turn(var id, var on) -> {
                var agent = env.agent();
                var store = agent.plugins();
                if (store.isEmpty()) {
                    yield Toasts.show(m, Kit.Tone.ERROR, "Plugins are not kept here", id);
                }
                var root = root(m);
                yield Next.of(m, Cmd.perform(() -> {
                    store.get().enable(id, on);
                    agent.reload();
                    return agent.setup(root);
                }, r -> r.fold(s -> new Was(root, s), e -> new Failed("Could not turn " + id + (on ? " on" : " off"), e))));
            }
            case Failed(var what, var why) -> Toasts.show(m, Kit.Tone.ERROR, what, why);
            case OpenPart(var file) -> Harness.update(m, new Harness.OpenInEditor(file.toString()), env);
            case Add(var adding) -> Next.of(m.harness(h.dialog(java.util.Optional.of(Form.of(adding)))));
            case Name(var text) -> form(m).map(f -> Next.<Pad.Model, Pad.Msg>of(dialog(m, new Form(f.adding(), text, f.detail(), f.project(),
                    f.market(), f.busy(), f.error())))).orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
            case Detail(var text) -> form(m).map(f -> Next.<Pad.Model, Pad.Msg>of(dialog(m, new Form(f.adding(), f.name(), text, f.project(),
                    f.market(), f.busy(), f.error())))).orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
            case Whose(var project) -> form(m).map(f -> Next.<Pad.Model, Pad.Msg>of(dialog(m, new Form(f.adding(), f.name(), f.detail(),
                    project, f.market(), f.busy(), f.error())))).orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
            case Submit() -> form(m).filter(f -> !f.busy()).map(f -> submit(m, f, env)).orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
            case Install(var market, var plugin) -> form(m).filter(f -> !f.busy()).map(f -> {
                var agent = env.agent();
                var root = root(m);
                return Next.<Pad.Model, Pad.Msg>of(dialog(m, f.busy(true)), Cmd.perform(() -> {
                    store(agent).install(market, plugin);
                    agent.reload();
                    return agent.setup(root);
                }, r -> r.fold(s -> new Made(root, s, java.util.Optional.empty(), java.util.Optional.of(market)),
                        Refused::new)));
            }).orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
            case Made(var root, var setup, var open, var market) -> {
                var stored = m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup))));
                var shown = market.isPresent() ? form(stored).map(f -> dialog(stored, new Form(f.adding(), f.name(),
                        "", f.project(), market.get(), false, ""))).orElse(stored)
                        : stored.harness(stored.harness().dialog(java.util.Optional.empty()));
                yield open.map(file -> Harness.update(shown, new Harness.OpenInEditor(file.toString()), env))
                        .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(shown));
            }
            case Refused(var why) -> form(m).map(f -> Next.<Pad.Model, Pad.Msg>of(dialog(m, f.failed(why))))
                    .orElseGet(() -> Toasts.show(m, Kit.Tone.ERROR, "Could not add it", why));
        };
    }

    private static java.util.Optional<Form> form(Pad.Model m) {
        return m.harness().dialog().filter(Form.class::isInstance).map(Form.class::cast);
    }

    private static Pad.Model dialog(Pad.Model m, Form f) {
        return m.harness(m.harness().dialog(java.util.Optional.of(f)));
    }

    private static lotus.agent.PluginStore store(AgentPort agent) throws java.io.IOException {
        return agent.plugins().orElseThrow(() -> new java.io.IOException("Plugins are not kept here"));
    }

    private static Path settings(AgentPort agent) throws java.io.IOException {
        return agent.settingsFolder().orElseThrow(() -> new java.io.IOException("Settings are not kept here"));
    }

    /** Checks the dialog's fields, then makes what it asks for off the UI thread. */
    private static Next<Pad.Model, Pad.Msg> submit(Pad.Model m, Form f, Pad.Env env) {
        var agent = env.agent();
        var root = root(m);
        Cmd<Pad.Msg> work;
        switch (f.adding()) {
            case MCP -> {
                var server = NewParts.server(f.name().strip(), f.detail());
                if (server instanceof lotus.api.Result.Err<?> e) {
                    return Next.of(dialog(m, f.failed(e.message())));
                }
                var made = ((lotus.api.Result.Ok<lotus.agent.McpServers.Server>) server).value();
                work = Cmd.perform(() -> {
                    addServer(settings(agent).resolve("mcp.json"), made);
                    agent.reload();
                    return agent.setup(root);
                }, r -> r.fold(s -> new Made(root, s, java.util.Optional.empty(), java.util.Optional.empty()),
                        Refused::new));
            }
            case SKILL, COMMAND, AGENT -> {
                var kind = f.adding().part().orElseThrow();
                var name = f.name().strip();
                var problem = NewParts.nameProblem(name);
                if (problem.isPresent()) {
                    return Next.of(dialog(m, f.failed(problem.get())));
                }
                boolean project = f.project();
                var description = f.detail();
                work = Cmd.perform(() -> {
                    var base = project ? root.resolve(".claude") : settings(agent);
                    var file = NewParts.file(kind, base, name);
                    if (java.nio.file.Files.exists(file)) {
                        throw new java.io.IOException(file + " is there already");
                    }
                    java.nio.file.Files.createDirectories(file.getParent());
                    java.nio.file.Files.writeString(file, NewParts.text(kind, name, description),
                            java.nio.file.StandardOpenOption.CREATE_NEW);
                    agent.reload();
                    return new Made(root, agent.setup(root), java.util.Optional.of(file), java.util.Optional.empty());
                }, r -> r.fold(made -> made, Refused::new));
            }
            case PLUGIN -> {
                var text = f.detail().strip();
                if (text.isEmpty()) {
                    return Next.of(dialog(m, f.failed("Give owner/repo, a git address, or a folder")));
                }
                work = Cmd.perform(() -> {
                    var added = store(agent).add(text);
                    agent.reload();
                    var setup = agent.setup(root);
                    return switch (added) {
                        case lotus.agent.PluginStore.Added.Market(var shelf) -> new Made(root, setup,
                                java.util.Optional.empty(), java.util.Optional.of(shelf.market().name()));
                        case lotus.agent.PluginStore.Added.Plugin p -> new Made(root, setup, java.util.Optional.empty(),
                                java.util.Optional.empty());
                    };
                }, r -> r.fold(made -> made, Refused::new));
            }
            default -> throw new IllegalStateException();
        }
        return Next.of(dialog(m, f.busy(true)), work);
    }

    /**
     * Adds {@code server} to the settings file {@code file}, keeping all else it holds; refuses a name it has, and a
     * file it cannot read. Writes a new file beside it, then moves it in place.
     */
    static void addServer(Path file, lotus.agent.McpServers.Server server) throws java.io.IOException {
        var text = java.nio.file.Files.isRegularFile(file) ? java.nio.file.Files.readString(file) : "";
        if (lotus.agent.McpServers.parseEither(text).servers().stream().anyMatch(s -> s.name().equals(server.name()))) {
            throw new java.io.IOException("There is a server named " + server.name() + " already");
        }
        var changed = lotus.agent.McpServers.put(text, server).orElseThrow(() -> new java.io.IOException(
                file.getFileName() + " is not a JSON object with an mcpServers object; fix it first"));
        java.nio.file.Files.createDirectories(file.getParent());
        var next = file.resolveSibling(file.getFileName() + ".new");
        java.nio.file.Files.writeString(next, changed);
        java.nio.file.Files.move(next, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    // ---- the view ----------------------------------------------------------------------------------

    /** The section's body: a note on the backend, then the plugins, MCP servers, skills, commands and subagents. */
    static Node<Pad.Msg> body(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var chat = m.harness().layout().chat();
        var setup = chat.setup(root(m));
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        parts.add(actions(k).key("actions"));
        note(chat.running().provider()).ifPresent(n -> parts.add(ui.row(k.icon(Icons.INFO, 13).color(t.mutedForeground()),
                        k.text(n, Type.XS).color(t.mutedForeground()).grow(1))
                .gap(t.space(2)).align(Align.START).key("note")));
        if (setup.isEmpty()) {
            parts.add(k.text("No plugins, MCP servers, skills or commands yet. Skills go in ~/.lotuspad/skills or the"
                    + " project's .claude/skills; MCP servers in ~/.lotuspad/mcp.json.", Type.XS)
                    .color(t.mutedForeground()).key("empty"));
        }
        if (!setup.plugins().isEmpty()) {
            parts.add(group(k, "Plugins", ui.column(ui.each(setup.plugins(), AgentSetup.Plugin::id,
                    p -> plugin(k, setup, p))).gap(t.space(1))).key("plugins"));
        }
        if (!setup.servers().isEmpty()) {
            parts.add(group(k, "MCP servers", ui.column(ui.each(setup.servers(), AgentSetup.Server::name,
                    s -> server(k, s))).gap(t.space(1))).key("servers"));
        }
        if (!setup.skills().isEmpty()) {
            parts.add(group(k, "Skills", rows(k, Icons.SPARKLES, setup.skills())).key("skills"));
        }
        if (!setup.commands().isEmpty()) {
            parts.add(group(k, "Commands", rows(k, Icons.HASH, setup.commands())).key("commands"));
        }
        if (!setup.agents().isEmpty()) {
            parts.add(group(k, "Subagents", rows(k, Icons.BOT, setup.agents())).key("agents"));
        }
        for (int i = 0; i < Math.min(3, setup.problems().size()); i++) {
            parts.add(ui.row(k.icon(Icons.WARNING, 13).color(t.warning()),
                            k.text(setup.problems().get(i), Type.XS).color(t.mutedForeground()).grow(1))
                    .gap(t.space(2)).align(Align.START).key("problem" + i));
        }
        return ui.column(parts).gap(t.space(3));
    }

    /** What the panel says when the backend reads its own settings, not these. */
    static java.util.Optional<String> note(AgentSettings.Provider provider) {
        return switch (provider) {
            case CLAUDE_CODE -> java.util.Optional.of("Claude Code reads its own skills, plugins and MCP servers from"
                    + " ~/.claude. What is listed here is for Lotuspad's own agent.");
            case CODEX -> java.util.Optional.of("Codex reads its own settings from ~/.codex. What is listed here is for"
                    + " Lotuspad's own agent.");
            case ANTHROPIC, OPENAI -> java.util.Optional.empty();
        };
    }

    /**
     * The section's actions at the top of its body, two labelled tonal buttons sharing the width: Add, which opens
     * the menu of what may be added, and Reload, which reads everything again.
     */
    static Node<Pad.Msg> actions(Kit<Pad.Msg> k) {
        var t = k.theme();
        var add = labelled(k, Icons.PLUS, "Add…").onPressAt(at -> new Menus.ShowMenu(new Menus.AddToAgent(), at))
                .tooltip("Add an MCP server, skill, command, subagent or plugin");
        var reload = labelled(k, Icons.REFRESH, "Reload").onPress(new Read())
                .tooltip("Read the plugins, servers, skills and commands from disk again");
        return k.ui().row(add, reload).gap(t.space(2));
    }

    private static Node.Box<Pad.Msg> labelled(Kit<Pad.Msg> k, lotus.api.Icon icon, String label) {
        var t = k.theme();
        return k.item(Kit.Size.DEFAULT, false, List.of(k.ui().spacer(), k.icon(icon, 15).color(t.foreground()),
                        k.text(label, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()).noWrap(),
                        k.ui().spacer()))
                .background(k.tonal()).hover(Style.empty().background(k.tonalHover()))
                .active(Style.empty().background(k.tonalPressed())).width(0).grow(1);
    }

    // ---- the add dialog ----------------------------------------------------------------------------

    /** The add dialog over the window. */
    static Node<Pad.Msg> dialog(Pad.Model m, Form f, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var cancel = new Harness.CloseDialog();
        var submit = new Submit();
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        parts.add(ui.row(k.icon(f.adding().icon, 18).color(t.mutedForeground()),
                        k.text(title(f.adding()), Type.LG).fontWeight(FontWeight.SEMI_BOLD))
                .gap(t.space(2)).align(Align.CENTER).key("title"));
        parts.add(k.text(about(f.adding()), Type.SM).color(t.mutedForeground()).key("about"));
        if (f.adding() != Adding.PLUGIN) {
            parts.add(field(k, "Name", k.input(f.name(), f.adding() == Adding.MCP ? "github" : "release-notes", Name::new,
                    true, Kit.Size.SM)).key("name"));
        }
        var second = switch (f.adding()) {
            case MCP -> field(k, "Command or address", k.input(f.detail(),
                    "npx -y @modelcontextprotocol/server-github  or  https://…/mcp", Detail::new, false, Kit.Size.SM));
            case PLUGIN -> field(k, "From", k.input(f.detail(), "owner/repo, a git address, or a folder", Detail::new,
                    true, Kit.Size.SM));
            case SKILL, COMMAND, AGENT -> field(k, "What it is for", k.input(f.detail(), "One line the agent reads",
                    Detail::new, false, Kit.Size.SM));
        };
        parts.add(second.key("detail"));
        if (f.adding().part().isPresent()) {
            parts.add(field(k, "For", k.segmented(k.segment("You · ~/.lotuspad", !f.project(), new Whose(false)),
                    k.segment("This project · .claude", f.project(), new Whose(true)))).key("whose"));
        }
        if (f.adding() == Adding.PLUGIN && !f.market().isEmpty()) {
            parts.add(shelf(m, f, k).key("shelf"));
        }
        if (!f.error().isEmpty()) {
            parts.add(ui.row(k.icon(Icons.WARNING, 14).color(t.destructive()),
                            k.text(f.error(), Type.SM).color(t.destructive()).grow(1))
                    .gap(t.space(2)).align(Align.START).key("error"));
        }
        var go = f.busy() ? k.button(f.adding() == Adding.PLUGIN ? "Adding…" : "Working…", submit, Kit.Variant.SECONDARY,
                Kit.Size.SM) : k.button(f.adding() == Adding.PLUGIN ? "Add" : f.adding().part().isPresent()
                ? "Create" : "Add", submit, Kit.Variant.PRIMARY, Kit.Size.SM);
        parts.add(ui.row(f.busy() ? k.spinner(14, t.mutedForeground()) : ui.row(), ui.spacer(),
                k.button(f.market().isEmpty() ? "Cancel" : "Done", cancel, Kit.Variant.GHOST, Kit.Size.SM), go)
                .gap(t.space(2)).align(Align.CENTER).key("buttons"));
        var panel = ui.column(parts).gap(t.space(4)).padding(t.space(6)).width(t.space(130)).shrinkTo(0)
                .radius(t.radiusLg()).border(1, t.border()).background(t.background()).shadow(k.shadowLg())
                .onKey("enter", submit).onKey("escape", cancel);
        var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
        return k.modal(scrim, panel);
    }

    private static String title(Adding a) {
        return switch (a) {
            case MCP -> "Add MCP Server";
            case SKILL -> "New Skill";
            case COMMAND -> "New Command";
            case AGENT -> "New Subagent";
            case PLUGIN -> "Add Plugins";
        };
    }

    private static String about(Adding a) {
        return switch (a) {
            case MCP -> "A command Lotuspad starts, or an address it calls. It goes in ~/.lotuspad/mcp.json, and the"
                    + " agent connects with its next request.";
            case SKILL -> "Instructions the agent loads when a task needs them. The file opens for you to write.";
            case COMMAND -> "A prompt you start with /name in the composer. The file opens for you to write.";
            case AGENT -> "A helper the agent can hand a focused task to. The file opens for you to write.";
            case PLUGIN -> "A marketplace in the Claude Code format (owner/repo or a git address) lists plugins to"
                    + " install; a folder with a plugin installs it.";
        };
    }

    private static Node.Box<Pad.Msg> field(Kit<Pad.Msg> k, String label, Node<Pad.Msg> control) {
        return k.ui().column(k.text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(k.theme().mutedForeground())
                .key("label"), control.key("control")).gap(k.theme().space(1.5f));
    }

    /** The marketplace just added: its plugins, each installed or with Install. */
    private static Node<Pad.Msg> shelf(Pad.Model m, Form f, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var setup = m.harness().layout().chat().setup(root(m));
        var shelf = setup.markets().stream().filter(s -> s.market().name().equals(f.market())).findFirst();
        var entries = shelf.flatMap(lotus.agent.PluginStore.Shelf::list).map(lotus.agent.Plugins.Marketplace::plugins)
                .orElse(List.of());
        var rows = ui.column(ui.each(entries, lotus.agent.Plugins.Entry::name, e -> {
            boolean installed = setup.plugins().stream().anyMatch(p -> p.name().equals(e.name())
                    && p.market().equals(f.market()));
            boolean unsupported = e.source() instanceof lotus.agent.Plugins.Unsupported;
            Node<Pad.Msg> action = installed ? k.text("Installed", Type.XS).color(t.success())
                    : unsupported ? k.text("Not supported", Type.XS).color(t.mutedForeground())
                    : k.button("Install", new Install(f.market(), e.name()), Kit.Variant.OUTLINE, Kit.Size.XS);
            return ui.row(ui.column(k.text(e.name(), Type.SM).color(t.foreground()).maxLines(1).key("name"),
                                    k.text(e.description(), Type.XS).color(t.mutedForeground()).maxLines(2).key("about"))
                            .gap(t.space(0.5f)).grow(1).width(0),
                    action).gap(t.space(3)).align(Align.CENTER).padding(Insets.symmetric(t.space(1.5f), t.space(2)));
        })).gap(t.space(0.5f)).scrollY().maxHeight(t.space(70));
        return ui.column(k.text(f.market() + " · " + entries.size() + (entries.size() == 1 ? " plugin" : " plugins"),
                        Type.XS).fontWeight(FontWeight.SEMI_BOLD).color(t.mutedForeground()).key("head"),
                rows.key("rows")).gap(t.space(1.5f)).padding(t.space(2)).radius(t.radiusMd()).border(1, t.border());
    }

    private static Node.Box<Pad.Msg> group(Kit<Pad.Msg> k, String title, Node<Pad.Msg> rows) {
        var t = k.theme();
        return k.ui().column(k.text(title, Type.XS).fontWeight(FontWeight.SEMI_BOLD).color(t.mutedForeground()).key("title"),
                rows.key("rows")).gap(t.space(1));
    }

    private static Node<Pad.Msg> plugin(Kit<Pad.Msg> k, AgentSetup setup, AgentSetup.Plugin p) {
        var ui = k.ui();
        var t = k.theme();
        var gives = p.enabled() ? setup.gives(p.name()) : "Off";
        var about = gives.isEmpty() ? p.description() : gives;
        var head = ui.row(k.text(p.name(), Type.SM).color(p.enabled() ? t.foreground() : t.mutedForeground())
                                .maxLines(1).giveUp(1),
                        k.text(p.market().isEmpty() ? p.version() : "@" + p.market()
                                + (p.version().isEmpty() ? "" : " · " + p.version()), Type.XS)
                                .color(t.mutedForeground()).maxLines(1).giveUp(2).grow(1),
                        k.toggle(p.enabled(), new Turn(p.id(), !p.enabled())))
                .gap(t.space(2)).align(Align.CENTER);
        var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
        lines.add(head.key("head"));
        if (!about.isEmpty()) {
            lines.add(k.text(about, Type.XS).color(t.mutedForeground()).maxLines(2).key("about"));
        }
        if (!p.unused().isEmpty()) {
            lines.add(k.text("Not used here: " + String.join(", ", p.unused()), Type.XS).color(t.mutedForeground())
                    .maxLines(1).key("unused"));
        }
        return ui.column(lines).gap(t.space(0.5f)).padding(Insets.symmetric(t.space(1), t.space(2)));
    }

    private static Node<Pad.Msg> server(Kit<Pad.Msg> k, AgentSetup.Server s) {
        var ui = k.ui();
        var t = k.theme();
        Color dot = switch (s.state()) {
            case CONNECTED -> t.success();
            case FAILED -> t.destructive();
            case WAITING -> t.border();
        };
        var status = switch (s.state()) {
            case CONNECTED -> s.tools().size() == 1 ? "1 tool" : s.tools().size() + " tools";
            case FAILED -> s.why();
            case WAITING -> "Starts with the next request";
        };
        var row = ui.row(ui.row().width(7).height(7).radius(4).background(dot),
                        k.text(s.shortName(), Type.SM).color(t.foreground()).maxLines(1).giveUp(1),
                        k.text(s.origin().label(), Type.XS).color(t.mutedForeground()).maxLines(1).giveUp(2).grow(1),
                        k.text(status, Type.XS).color(s.state() == AgentSetup.State.FAILED ? t.destructive()
                                : t.mutedForeground()).maxLines(1).giveUp(3))
                .gap(t.space(2)).align(Align.CENTER).padding(Insets.symmetric(t.space(1), t.space(2)));
        return s.state() == AgentSetup.State.CONNECTED ? row.tooltip(String.join(", ", s.tools()))
                : s.state() == AgentSetup.State.FAILED ? row.tooltip(s.why()) : row;
    }

    private static Node<Pad.Msg> rows(Kit<Pad.Msg> k, lotus.api.Icon icon, List<AgentSetup.Part> parts) {
        var ui = k.ui();
        var t = k.theme();
        return ui.column(ui.each(parts, p -> p.name() + "@" + p.file(), p -> k.item(Kit.Size.SM, false, List.of(
                        k.icon(icon, 13).color(t.mutedForeground()),
                        k.text(p.name(), Type.SM).color(t.foreground()).maxLines(1).giveUp(1),
                        k.text(p.origin().label(), Type.XS).color(t.mutedForeground()).maxLines(1).giveUp(2).grow(1)))
                .onPress(new OpenPart(p.file()))
                .tooltip(p.description().isEmpty() ? p.file().toString() : p.description())));
    }
}
