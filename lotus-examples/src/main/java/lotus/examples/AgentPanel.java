package lotus.examples;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Keystroke;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.ScrollAnchor;
import lotus.api.Ui;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * A mock of a desktop app that runs coding agents in git worktrees: a sidebar of worktrees, the
 * selected agent's conversation and a composer. Written in the {@code Msg} + {@code update} style.
 * The data is made up; the point is the UI.
 *
 * <p>Keyboard: the composer has focus when the window opens; Enter sends the draft (each worktree
 * keeps its own), and the agent answers a moment later from a background command. {@code alt-up}
 * and {@code alt-down} switch worktrees, {@code mod-period} stops the agent, Tab walks every
 * control.
 */
public final class AgentPanel {

  private AgentPanel() {}

  /** What an agent is doing. */
  public enum Status {
    RUNNING("Running"),
    WAITING("Needs review"),
    IDLE("Idle");

    final String label;

    Status(String label) {
      this.label = label;
    }

    Color tone(Theme t) {
      return switch (this) {
        case RUNNING -> t.success();
        case WAITING -> t.warning();
        case IDLE -> t.mutedForeground();
      };
    }
  }

  /** Who wrote a line of the conversation. */
  public enum Role {
    USER,
    AGENT,
    EDIT
  }

  /**
   * One line of the conversation; for an edit, {@code text} is the file and {@code detail} the diff
   * size.
   */
  public record Line(Role role, String text, String detail) {}

  /** A worktree with its agent, conversation and unsent draft. */
  public record Worktree(
      String id,
      String name,
      String branch,
      String agent,
      Status status,
      List<Line> lines,
      String draft) {
    public Worktree {
      lines = List.copyOf(lines);
    }

    Worktree(String id, String name, String branch, String agent, Status status, List<Line> lines) {
      this(id, name, branch, agent, status, lines, "");
    }

    Worktree with(Status status, List<Line> lines, String draft) {
      return new Worktree(id, name, branch, agent, status, lines, draft);
    }
  }

  /** The state: every worktree and which one is open. */
  public record Model(List<Worktree> worktrees, String selected) {
    public Model {
      worktrees = List.copyOf(worktrees);
    }

    Worktree current() {
      return worktrees.stream()
          .filter(w -> w.id().equals(selected))
          .findFirst()
          .orElse(worktrees.getFirst());
    }

    Model withStatus(String id, Status status) {
      return change(id, w -> w.with(status, w.lines(), w.draft()));
    }

    Model change(String id, UnaryOperator<Worktree> f) {
      var out = new ArrayList<Worktree>();
      for (var w : worktrees) {
        out.add(w.id().equals(id) ? f.apply(w) : w);
      }
      return new Model(out, selected);
    }

    Model cycle(int delta) {
      int at = worktrees.indexOf(current());
      int to = Math.floorMod(at + delta, worktrees.size());
      return new Model(worktrees, worktrees.get(to).id());
    }
  }

  /** Messages. */
  public sealed interface Msg permits Select, Stop, NewAgent, Draft, Send, Replied, Cycle {}

  /** The open worktree's draft became {@code text}. */
  public record Draft(String text) implements Msg {}

  /** Send the open worktree's draft to its agent. */
  public record Send() implements Msg {}

  /** The agent of worktree {@code id} answered. */
  public record Replied(String id, Result<String> answer) implements Msg {}

  /** Open the worktree {@code delta} places down the list (wrapping). */
  public record Cycle(int delta) implements Msg {}

  /** Open a worktree. */
  public record Select(String id) implements Msg {}

  /** Stop the open worktree's agent. */
  public record Stop() implements Msg {}

  /** Start a new agent (a no-op in this mock). */
  public record NewAgent() implements Msg {}

  static Next<Model, Msg> update(Model m, Msg msg, Duration thinking) {
    return switch (msg) {
      case Select(var id) -> Next.of(new Model(m.worktrees(), id));
      case Cycle(var delta) -> Next.of(m.cycle(delta));
      case Stop _ -> Next.of(m.withStatus(m.selected(), Status.IDLE));
      case NewAgent _ -> Next.of(m);
      case Draft(var text) ->
          Next.of(m.change(m.selected(), w -> w.with(w.status(), w.lines(), text)));
      case Send _ -> {
        var w = m.current();
        var asked = w.draft().strip();
        if (asked.isEmpty()) {
          yield Next.of(m);
        }
        var lines = new ArrayList<>(w.lines());
        lines.add(new Line(Role.USER, asked, ""));
        var next = m.change(w.id(), x -> x.with(Status.RUNNING, lines, ""));
        yield Next.of(
            next, Cmd.perform(() -> answer(w, asked, thinking), r -> new Replied(w.id(), r)));
      }
      case Replied(var id, var answer) ->
          Next.of(
              m.change(
                  id,
                  w -> {
                    var lines = new ArrayList<>(w.lines());
                    lines.add(
                        new Line(
                            Role.AGENT,
                            answer.fold(ok -> ok, err -> "I could not finish: " + err),
                            ""));
                    return w.with(Status.WAITING, lines, w.draft());
                  }));
    };
  }

  /**
   * A canned answer after {@code thinking}: a real app would call the agent here. Runs off the UI
   * thread.
   */
  private static String answer(Worktree w, String asked, Duration thinking)
      throws InterruptedException {
    Thread.sleep(thinking);
    return "On it. I'll work on \u201c"
        + (asked.length() > 60 ? asked.substring(0, 60) + "\u2026" : asked)
        + "\u201d in "
        + w.branch()
        + " and report back with the diff.";
  }

  // ---- view: only kit components and theme tokens -----------------------------------------

  static Node<Msg> view(Model m, Ui<Msg> ui, Theme theme) {
    var k = new Kit<>(ui, theme);
    return ui.row(sidebar(m, k), k.separatorVertical(), main(m.current(), k))
        .background(theme.background())
        .onKey("alt-up", new Cycle(-1))
        .onKey("alt-down", new Cycle(1))
        .onKey("mod-period", new Stop());
  }

  private static Node<Msg> sidebar(Model m, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var logo =
        ui.row(
                ui.spacer(),
                k.text("L", Type.SM).fontWeight(FontWeight.BOLD).color(t.primaryForeground()),
                ui.spacer())
            .align(Align.CENTER)
            .size(k.metrics(Kit.Size.DEFAULT).height(), k.metrics(Kit.Size.DEFAULT).height())
            .radius(k.metrics(Kit.Size.DEFAULT).radius())
            .background(t.primary());
    return ui.column(
            ui.row(
                    logo,
                    ui.column(
                        k.text("lotus", Type.SM).fontWeight(FontWeight.SEMI_BOLD),
                        k.text("Agents", Type.XS).color(t.mutedForeground())))
                .gap(t.space(2.5))
                .align(Align.CENTER)
                .padding(Insets.symmetric(t.space(1), t.space(2))),
            k.space(4),
            ui.row(
                    k.text("Worktrees", Type.XS)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.mutedForeground()))
                .align(Align.CENTER)
                .height(k.metrics(Kit.Size.DEFAULT).height())
                .padding(Insets.symmetric(0, t.space(2))),
            ui.column(
                    ui.each(
                        m.worktrees(),
                        Worktree::id,
                        w ->
                            k.sidebarItem(
                                k.dot(t.space(2), w.status().tone(t)),
                                w.name(),
                                w.agent(),
                                w.id().equals(m.selected()),
                                new Select(w.id()))))
                .gap(t.space(0.5))
                .grow(1)
                .scrollY(),
            k.button("New agent", new NewAgent()))
        .width(256)
        .padding(t.space(3));
  }

  private static Node<Msg> main(Worktree w, Kit<Msg> k) {
    return k.ui().column(header(w, k), k.separator(), conversation(w, k), composer(w, k)).grow(1);
  }

  private static Node<Msg> header(Worktree w, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            ui.column(
                k.text(w.name(), Type.BASE).fontWeight(FontWeight.MEDIUM),
                k.text(w.branch() + "  \u00B7  " + w.agent(), Type.XS).color(t.mutedForeground())),
            k.status(w.status().label, w.status().tone(t)),
            ui.spacer(),
            k.button("Open PR", new NewAgent(), Kit.Variant.OUTLINE, Kit.Size.SM),
            k.button("Stop", new Stop(), Kit.Variant.DESTRUCTIVE, Kit.Size.SM))
        .gap(t.space(3))
        .align(Align.CENTER)
        .height(t.space(16))
        .padding(Insets.symmetric(0, t.space(6)));
  }

  private static Node<Msg> conversation(Worktree w, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    // the lines are a collection, so they are keyed (by position: lines are only ever appended)
    var indices = IntStream.range(0, w.lines().size()).boxed().toList();
    var thread =
        ui.column(ui.each(indices, i -> i, i -> line(w, w.lines().get(i), k)))
            .gap(t.space(6))
            .width(720);
    // a chat: it opens at the newest line and follows new lines while the user is at the bottom
    return ui.column(thread)
        .align(Align.CENTER)
        .padding(Insets.of(t.space(8), t.space(6), t.space(4), t.space(6)))
        .grow(1)
        .scrollY(ScrollAnchor.END);
  }

  private static Node<Msg> line(Worktree w, Line line, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (line.role()) {
      case USER ->
          ui.row(
              ui.spacer(),
              ui.column(k.body(line.text()))
                  .padding(Insets.symmetric(t.space(2.5), t.space(3.5)))
                  .radius(t.radiusLg())
                  .background(t.muted())
                  .maxWidth(520));
      case AGENT ->
          ui.row(
                  k.avatar(w.agent().substring(0, 1), t.space(8)),
                  ui.column(
                          k.text(w.agent(), Type.XS)
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.mutedForeground()),
                          k.body(line.text()))
                      .gap(t.space(1))
                      .grow(1))
              .gap(t.space(3));
      case EDIT -> {
        var parts = line.detail().split(" ");
        yield ui.row(
                ui.row(
                        k.dot(t.space(1.75), t.success()),
                        k.text("Edited", Type.XS).color(t.mutedForeground()),
                        k.code(line.text()).fontSize(Type.XS.size()),
                        k.text(parts[0], Type.XS).fontWeight(FontWeight.MEDIUM).color(t.success()),
                        k.text(parts.length > 1 ? parts[1] : "", Type.XS)
                            .fontWeight(FontWeight.MEDIUM)
                            .color(t.destructive()))
                    .gap(t.space(2))
                    .align(Align.CENTER)
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .radius(t.radiusLg())
                    .background(t.card())
                    .border(1, t.border())
                    .shadow(k.shadowXs()),
                ui.spacer())
            .padding(Insets.of(0, 0, 0, t.space(11)));
      }
    };
  }

  private static Node<Msg> composer(Worktree w, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var platform = Platform.current();
    var box =
        ui.column(
                ui.row(
                    k.field(
                            w.draft(),
                            "Ask " + w.agent() + " to change something\u2026",
                            Draft::new)
                        .autofocus(true)
                        .grow(1)),
                ui.row(
                        k.kbd(Keystroke.parse("enter", platform).label(platform)),
                        k.text("to send", Type.XS).color(t.mutedForeground()),
                        k.kbd(Keystroke.parse("alt-up", platform).label(platform)),
                        k.kbd(Keystroke.parse("alt-down", platform).label(platform)),
                        k.text("to switch worktree", Type.XS).color(t.mutedForeground()),
                        ui.spacer(),
                        k.button("Send", new Send(), Kit.Variant.PRIMARY, Kit.Size.SM))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .gap(t.space(4))
            .padding(Insets.of(t.space(3.5), t.space(3), t.space(3), t.space(4)))
            .radius(t.radiusXl())
            .background(t.card())
            .border(1, t.border())
            .shadow(k.shadowXs())
            .width(720)
            .onKey("enter", new Send());
    return ui.column(box)
        .align(Align.CENTER)
        .padding(Insets.of(0, t.space(6), t.space(6), t.space(6)));
  }

  // ---- sample data ---------------------------------------------------------------------------

  /** The program with made-up worktrees, in {@code theme}; agents answer after 0.9 s. */
  public static Program<Model, Msg> program(Theme theme) {
    return program(theme, Duration.ofMillis(900));
  }

  /** The program with made-up worktrees, in {@code theme}; agents answer after {@code thinking}. */
  public static Program<Model, Msg> program(Theme theme, Duration thinking) {
    var worktrees =
        List.of(
            new Worktree(
                "auth",
                "fix-auth-redirect",
                "fix/auth-redirect",
                "Claude",
                Status.RUNNING,
                List.of(
                    new Line(
                        Role.USER,
                        "After signing in, the login page sends people straight back to itself. It"
                            + " started after yesterday's session refactor. Can you find out why"
                            + " and fix it?",
                        ""),
                    new Line(
                        Role.AGENT,
                        "Found it. The refactor moved clearSession() into the middleware that runs"
                            + " before the redirect, so the new session cookie is deleted right"
                            + " after it is set and the guard sends the user back to the login"
                            + " page.",
                        ""),
                    new Line(Role.EDIT, "src/auth/session.ts", "+12 \u22124"),
                    new Line(
                        Role.AGENT,
                        "I moved the clear into the logout path only and added a regression test "
                            + "that signs in, follows the redirect and checks the dashboard loads.",
                        ""),
                    new Line(Role.EDIT, "test/auth/redirect.test.ts", "+38"),
                    new Line(
                        Role.USER, "Great. Run the whole auth suite before you open the PR.", ""))),
            new Worktree(
                "search",
                "search-latency",
                "perf/search-cache",
                "Codex",
                Status.WAITING,
                List.of(
                    new Line(Role.USER, "Search takes 900 ms on large projects. Profile it.", ""),
                    new Line(
                        Role.AGENT,
                        "Most of the time is spent re-reading the index on every keystroke.",
                        ""),
                    new Line(Role.EDIT, "src/search/index.rs", "+64 −21"))),
            new Worktree(
                "docs",
                "docs-onboarding",
                "docs/onboarding",
                "Claude",
                Status.IDLE,
                List.of(
                    new Line(Role.USER, "Draft a getting-started page for new contributors.", ""))),
            new Worktree(
                "ui",
                "settings-redesign",
                "ui/settings",
                "OpenCode",
                Status.RUNNING,
                List.of(new Line(Role.USER, "Split the settings page into tabs.", ""))));
    return Program.of(
        new Model(worktrees, "auth"),
        (m, ui) -> view(m, ui, theme),
        (m, msg) -> update(m, msg, thinking));
  }
}
