package lotus.examples;

import static lotus.examples.Kit.Dark.ACCENT;
import static lotus.examples.Kit.Dark.ACCENT_SOFT;
import static lotus.examples.Kit.Dark.AMBER;
import static lotus.examples.Kit.Dark.BG;
import static lotus.examples.Kit.Dark.BODY;
import static lotus.examples.Kit.Dark.FAINT;
import static lotus.examples.Kit.Dark.GREEN;
import static lotus.examples.Kit.Dark.GREEN_BG;
import static lotus.examples.Kit.Dark.LINE;
import static lotus.examples.Kit.Dark.MUTED;
import static lotus.examples.Kit.Dark.RAISED;
import static lotus.examples.Kit.Dark.RED;
import static lotus.examples.Kit.Dark.RED_BG;
import static lotus.examples.Kit.Dark.SIDEBAR;
import static lotus.examples.Kit.Dark.SURFACE;
import static lotus.examples.Kit.Dark.TEXT;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Ui;

/**
 * A mock of a desktop app that runs coding agents in git worktrees: a sidebar of worktrees, the selected
 * agent's conversation and a composer. Written in the {@code Msg} + {@code update} style. The data is made
 * up; the point is the UI.
 */
public final class AgentPanel {

    private AgentPanel() {
    }

    /** What an agent is doing. */
    public enum Status {
        RUNNING("Running", GREEN, GREEN_BG),
        WAITING("Needs review", AMBER, Color.hex(0x2B2410)),
        IDLE("Idle", FAINT, RAISED);

        final String label;
        final Color color;
        final Color background;

        Status(String label, Color color, Color background) {
            this.label = label;
            this.color = color;
            this.background = background;
        }
    }

    /** Who wrote a line of the conversation. */
    public enum Role { USER, AGENT, EDIT }

    /** One line of the conversation; for an edit, {@code text} is the file and {@code detail} the diff size. */
    public record Line(Role role, String text, String detail) {
    }

    /** A worktree with its agent and conversation. */
    public record Worktree(String id, String name, String branch, String agent, Status status, List<Line> lines) {
        public Worktree {
            lines = List.copyOf(lines);
        }
    }

    /** The state: every worktree and which one is open. */
    public record Model(List<Worktree> worktrees, String selected) {
        public Model {
            worktrees = List.copyOf(worktrees);
        }

        Worktree current() {
            return worktrees.stream().filter(w -> w.id().equals(selected)).findFirst().orElse(worktrees.getFirst());
        }

        Model withStatus(String id, Status status) {
            var out = new ArrayList<Worktree>();
            for (var w : worktrees) {
                out.add(w.id().equals(id) ? new Worktree(w.id(), w.name(), w.branch(), w.agent(), status, w.lines()) : w);
            }
            return new Model(out, selected);
        }
    }

    /** Messages. */
    public sealed interface Msg permits Select, Stop, NewAgent {
    }

    /** Open a worktree. */
    public record Select(String id) implements Msg {
    }

    /** Stop the open worktree's agent. */
    public record Stop() implements Msg {
    }

    /** Start a new agent (a no-op in this mock). */
    public record NewAgent() implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Select(var id) -> Next.of(new Model(m.worktrees(), id));
            case Stop _ -> Next.of(m.withStatus(m.selected(), Status.IDLE));
            case NewAgent _ -> Next.of(m);
        };
    }

    // ---- view ---------------------------------------------------------------------------------

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        return ui.row(sidebar(m, ui), main(m.current(), ui)).background(BG);
    }

    private static Node<Msg> sidebar(Model m, Ui<Msg> ui) {
        return ui.column(
                        ui.row(Kit.badge(ui, "L", 24, ACCENT, Color.WHITE),
                                ui.text("lotus").fontSize(15).fontWeight(FontWeight.BOLD).color(TEXT))
                                .gap(10).align(Align.CENTER).padding(Insets.of(4, 8, 0, 8)),
                        Kit.vspace(ui, 18),
                        ui.row(ui.text("WORKTREES").fontSize(11).fontWeight(FontWeight.SEMI_BOLD).color(FAINT))
                                .padding(Insets.of(0, 10, 6, 10)),
                        ui.column(ui.each(m.worktrees(), Worktree::id, w -> worktreeRow(w, w.id().equals(m.selected()), ui)))
                                .gap(2),
                        ui.spacer(),
                        Kit.button(ui, "+  New agent", new NewAgent(), ACCENT, Color.WHITE).height(38))
                .width(268).padding(16).background(SIDEBAR);
    }

    private static Node<Msg> worktreeRow(Worktree w, boolean selected, Ui<Msg> ui) {
        var row = ui.row(
                        Kit.dot(ui, 8, w.status().color),
                        ui.column(ui.text(w.name()).fontSize(13).fontWeight(FontWeight.MEDIUM).color(selected ? TEXT : BODY),
                                ui.text(w.branch()).fontSize(11).color(FAINT)).gap(3).grow(1),
                        ui.text(w.agent()).fontSize(11).color(selected ? MUTED : FAINT))
                .gap(10).align(Align.CENTER).padding(Insets.symmetric(9, 10)).radius(8)
                .onPress(new Select(w.id()));
        return selected ? row.background(RAISED) : row;
    }

    private static Node<Msg> main(Worktree w, Ui<Msg> ui) {
        return ui.column(header(w, ui), ui.row().height(1).background(LINE), conversation(w, ui), composer(w, ui))
                .grow(1);
    }

    private static Node<Msg> header(Worktree w, Ui<Msg> ui) {
        var status = ui.row(Kit.dot(ui, 6, w.status().color),
                        ui.text(w.status().label).fontSize(12).fontWeight(FontWeight.MEDIUM).color(w.status().color))
                .gap(6).align(Align.CENTER).padding(Insets.symmetric(4, 10)).radius(999).background(w.status().background);
        return ui.row(
                        ui.column(ui.text(w.name()).fontSize(15).fontWeight(FontWeight.SEMI_BOLD).color(TEXT),
                                ui.text(w.branch() + "  ·  " + w.agent()).fontSize(12).color(MUTED)).gap(4),
                        status,
                        ui.spacer(),
                        Kit.button(ui, "Open PR", new NewAgent(), RAISED, TEXT),
                        Kit.button(ui, "Stop", new Stop(), RED_BG, RED))
                .gap(12).align(Align.CENTER).padding(Insets.symmetric(0, 24)).height(68);
    }

    private static Node<Msg> conversation(Worktree w, Ui<Msg> ui) {
        // the lines are a collection, so they are keyed (by position: lines are only ever appended)
        var indices = IntStream.range(0, w.lines().size()).boxed().toList();
        return ui.column(ui.each(indices, i -> i, i -> line(w, w.lines().get(i), ui)))
                .gap(18).padding(Insets.of(24, 28, 24, 28)).grow(1);
    }

    private static Node<Msg> line(Worktree w, Line line, Ui<Msg> ui) {
        return switch (line.role()) {
            case USER -> ui.row(ui.spacer(),
                    ui.row(ui.text(line.text()).fontSize(14).color(TEXT))
                            .padding(Insets.symmetric(10, 14)).radius(12).background(RAISED));
            case AGENT -> ui.row(Kit.badge(ui, w.agent().substring(0, 1), 28, ACCENT, Color.WHITE),
                    ui.column(ui.text(w.agent()).fontSize(12).fontWeight(FontWeight.SEMI_BOLD).color(ACCENT_SOFT),
                            ui.text(line.text()).fontSize(14).color(BODY)).gap(6))
                    .gap(12);
            case EDIT -> ui.row(
                    ui.row(Kit.dot(ui, 6, GREEN),
                            ui.text("Edited").fontSize(13).color(MUTED),
                            ui.text(line.text()).fontSize(13).fontWeight(FontWeight.MEDIUM).color(TEXT),
                            ui.text(line.detail()).fontSize(12).color(GREEN))
                            .gap(8).align(Align.CENTER).padding(Insets.symmetric(9, 12)).radius(10)
                            .background(SURFACE))
                    .padding(Insets.of(0, 0, 0, 40));
        };
    }

    private static Node<Msg> composer(Worktree w, Ui<Msg> ui) {
        return ui.row(
                        ui.row(ui.text("Ask " + w.agent() + " to change something…").fontSize(14).color(FAINT),
                                ui.spacer(),
                                Kit.button(ui, "Send", new NewAgent(), ACCENT, Color.WHITE))
                                .gap(12).align(Align.CENTER).padding(Insets.of(10, 10, 10, 16)).radius(12)
                                .background(SURFACE).grow(1))
                .padding(Insets.of(0, 24, 24, 24));
    }

    // ---- sample data ---------------------------------------------------------------------------

    /** The program with made-up worktrees. */
    public static Program<Model, Msg> program() {
        var worktrees = List.of(
                new Worktree("auth", "fix-auth-redirect", "fix/auth-redirect", "Claude", Status.RUNNING, List.of(
                        new Line(Role.USER, "The login page loops back to itself after sign-in. Can you fix it?", ""),
                        new Line(Role.AGENT, "Found it: the session cookie is cleared before the redirect runs.", ""),
                        new Line(Role.EDIT, "src/auth/session.ts", "+12 −4"),
                        new Line(Role.AGENT, "Moved the clear into the logout path and added a regression test.", ""),
                        new Line(Role.EDIT, "test/auth/redirect.test.ts", "+38"),
                        new Line(Role.USER, "Great. Run the whole auth suite before you open the PR.", ""))),
                new Worktree("search", "search-latency", "perf/search-cache", "Codex", Status.WAITING, List.of(
                        new Line(Role.USER, "Search takes 900 ms on large projects. Profile it.", ""),
                        new Line(Role.AGENT, "Most of the time is spent re-reading the index on every keystroke.", ""),
                        new Line(Role.EDIT, "src/search/index.rs", "+64 −21"))),
                new Worktree("docs", "docs-onboarding", "docs/onboarding", "Claude", Status.IDLE, List.of(
                        new Line(Role.USER, "Draft a getting-started page for new contributors.", ""))),
                new Worktree("ui", "settings-redesign", "ui/settings", "OpenCode", Status.RUNNING, List.of(
                        new Line(Role.USER, "Split the settings page into tabs.", ""))));
        return Program.of(new Model(worktrees, "auth"), AgentPanel::view, AgentPanel::update);
    }
}
