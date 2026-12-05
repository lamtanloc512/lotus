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
        };
    }

    // ---- the view ----------------------------------------------------------------------------------

    /** The section's body: a note on the backend, then the plugins, MCP servers, skills, commands and subagents. */
    static Node<Pad.Msg> body(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var chat = m.harness().layout().chat();
        var setup = chat.setup(root(m));
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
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

    /** The section's action: read everything again. */
    static Node<Pad.Msg> action(Kit<Pad.Msg> k) {
        return k.iconButton(Icons.REFRESH, new Read(), Kit.Size.XS).tooltip("Read again");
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
