package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
 * The sub-agents of a session, drawn: the card in the conversation where the agent started them (a
 * row each, with what it is doing now and for how long), the dialog that follows one of them as it
 * works (its task and its own conversation, drawn as the session's is), and the rows of the
 * right-hand panel, each with the model it runs on and what its own calls used ({@link #spent}).
 * Pure views. Read-only: nothing here sends the user's words to a sub-agent; the user talks to the
 * main agent alone.
 */
final class SubAgentsView {

  private SubAgentsView() {}

  /**
   * The card of sub-agents {@code agents} that session {@code s} started together: a row each,
   * opening its dialog.
   */
  static Node<Pad.Msg> card(Session s, List<Session.SubAgent> agents, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var head =
        ui.row(
                k.icon(Icons.BOT, 14).color(t.mutedForeground()),
                k.text("Subagents", Type.XS)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.mutedForeground())
                    .grow(1),
                k.text(tally(agents), Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, t.space(1)));
    var rows =
        ui.column(ui.each(agents, Session.SubAgent::id, a -> row(s, a, k))).gap(t.space(0.5f));
    return ui.column(head, rows)
        .gap(t.space(2))
        .padding(Insets.all(t.space(2)))
        .radius(t.radiusMd())
        .border(1, t.border())
        .background(t.card());
  }

  /**
   * How many of {@code agents} work and how many ended, each kind named once: "2 running · 1 done".
   */
  static String tally(List<Session.SubAgent> agents) {
    var parts = new ArrayList<String>();
    for (var state : Session.AgentState.values()) {
      long n = agents.stream().filter(a -> a.state() == state).count();
      if (n > 0) {
        parts.add(
            n
                + " "
                + switch (state) {
                  case RUNNING -> "running";
                  case WAITING -> "asking";
                  case BACKGROUND -> "in the background";
                  case DONE -> "done";
                  case FAILED -> "failed";
                  case STOPPED -> "stopped";
                });
      }
    }
    return String.join(" · ", parts);
  }

  /**
   * One sub-agent as a row of the card: its picture, name and kind, its task in a line, what it
   * does now, how long it has worked and its state; a press opens it.
   */
  private static Node<Pad.Msg> row(Session s, Session.SubAgent a, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var name =
        ui.row(
                k.text(a.label(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1),
                a.role().isBlank() || a.role().equals(a.label())
                    ? ui.row()
                    : k.text(a.role(), Type.XS).color(t.mutedForeground()).maxLines(1).giveUp(1))
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    lines.add(name.key("name"));
    if (!a.task().isBlank()) {
      lines.add(
          k.text(firstLine(a.task()), Type.XS).color(t.mutedForeground()).maxLines(1).key("task"));
    }
    lines.add(k.text(latest(a), Type.XS).color(t.foreground()).maxLines(1).key("now"));
    var middle = ui.column(lines).gap(t.space(0.5f)).grow(1).width(0);
    var time =
        a.seconds() == 0
            ? ui.row()
            : k.text(HarnessView.clock(a.seconds()), Type.XS)
                .fontFamily(t.fonts().mono())
                .color(t.mutedForeground())
                .noWrap();
    return ui.row(
            avatar(a, k), middle, ui.row(time, mark(a, k)).gap(t.space(2)).align(Align.CENTER))
        .gap(t.space(3))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(2), t.space(2.5f)))
        .radius(t.radiusMd())
        .hover(Style.empty().background(k.hover()))
        .active(Style.empty().background(k.pressed()))
        .transition(Kit.COLORS)
        .onPress(new Harness.OpenAgent(s.id(), a.id()));
  }

  /** A sub-agent's picture: the robot on a tile, in its state's colour. */
  private static Node<Pad.Msg> avatar(Session.SubAgent a, Kit<Pad.Msg> k) {
    var t = k.theme();
    float side = t.space(8);
    return k.ui()
        .row(k.icon(Icons.BOT, 16).color(tone(a, k)))
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, (side - 16) / 2))
        .width(side)
        .height(side)
        .radius(t.radiusMd())
        .background(tone(a, k).withAlpha(0.12));
  }

  private static Color tone(Session.SubAgent a, Kit<Pad.Msg> k) {
    var t = k.theme();
    return switch (a.state()) {
      case RUNNING -> a.session().phase() == Session.Phase.ASKING ? t.warning() : t.info();
      case WAITING -> t.warning();
      case BACKGROUND -> t.info();
      case DONE -> t.success();
      case FAILED -> t.destructive();
      case STOPPED -> t.mutedForeground();
    };
  }

  /**
   * A sub-agent's state mark, keyed by the state, so a change is a new mark: a spinner easing into
   * its check or cross, as a tool card's does.
   */
  static Node<Pad.Msg> mark(Session.SubAgent a, Kit<Pad.Msg> k) {
    return mark(a, k, false);
  }

  /**
   * The mark, with an icon in place of the words while it asks when {@code compact}: a column of
   * marks stays even.
   */
  static Node<Pad.Msg> mark(Session.SubAgent a, Kit<Pad.Msg> k, boolean compact) {
    var ui = k.ui();
    var t = k.theme();
    boolean asking = a.session().phase() == Session.Phase.ASKING;
    Node<Pad.Msg> mark =
        switch (a.state()) {
          case RUNNING ->
              !asking
                  ? k.spinner(14, t.info())
                  : compact
                      ? k.icon(Icons.HAND, 14).color(t.warning())
                      : k.text("Needs your OK", Type.XS).color(t.warning()).noWrap();
          case WAITING ->
              compact
                  ? k.icon(Icons.MESSAGE_SQUARE, 14).color(t.warning())
                  : k.text("Asks the main agent", Type.XS).color(t.warning()).noWrap();
          case BACKGROUND -> k.spinner(14, t.info());
          case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
          case FAILED -> k.icon(Icons.X, 14).color(t.destructive());
          case STOPPED -> k.icon(Icons.SQUARE, 12).color(t.mutedForeground());
        };
    return ui.row(
            List.of(
                ui.row(mark)
                    .align(Align.CENTER)
                    .enter(lotus.kit.Motion.swap())
                    .exit(lotus.kit.Motion.fadeOut())
                    .key(a.state().name() + (asking ? "-asking" : ""))))
        .align(Align.CENTER);
  }

  /**
   * What a sub-agent is doing now, in a line: the tool it runs and on what, thinking, writing; once
   * it ended, the start of its answer or why it failed. Pure.
   */
  static String latest(Session.SubAgent a) {
    var s = a.session();
    if (s.phase() == Session.Phase.ASKING) {
      return "Waiting for your OK";
    }
    return switch (a.state()) {
      case RUNNING -> HarnessView.doing(s);
      case WAITING ->
          question(a)
              .map(q -> "Asks the main agent: " + firstLine(q))
              .orElse("Asks the main agent");
      case BACKGROUND -> s.items().isEmpty() ? "Working in the background" : HarnessView.doing(s);
      case DONE ->
          last(
                  s,
                  i ->
                      i instanceof Session.Reply r && !r.text().isBlank()
                          ? Optional.of(r.text())
                          : Optional.empty())
              .map(SubAgentsView::firstLine)
              .orElse("Done");
      case FAILED ->
          last(
                  s,
                  i ->
                      i instanceof Session.Notice(var text, var error) && error
                          ? Optional.of(text)
                          : Optional.empty())
              .map(SubAgentsView::firstLine)
              .orElse("Failed");
      case STOPPED -> "Stopped";
    };
  }

  /**
   * The question sub-agent {@code a} asked the main agent last ({@code ask_parent}), if any. Pure.
   */
  static Optional<String> question(Session.SubAgent a) {
    return last(
        a.session(),
        i ->
            i instanceof Session.Tool t && t.name().equals("ask_parent")
                ? lotus.agent.Json.object(t.input()).flatMap(o -> o.text("question"))
                : Optional.empty());
  }

  private static Optional<String> last(
      Session s, java.util.function.Function<Session.Item, Optional<String>> pick) {
    for (var item : s.items().reversed()) {
      var found = pick.apply(item);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  /**
   * The first line of {@code text} as words, without Markdown's marks (headings, bullets, emphasis,
   * code, links).
   */
  static String firstLine(String text) {
    var line =
        text.strip()
            .lines()
            .findFirst()
            .orElse("")
            .strip()
            .replaceAll("^(#+|[-*+>]|\\d+[.)])\\s+", "")
            .replaceAll("!?\\[([^\\]]*)]\\([^)]*\\)", "$1")
            .replaceAll("(\\*\\*|__|`)", "")
            .replaceAll("(^|\\s)[*_]([^*_\\s][^*_]*)[*_](?=\\s|[.,:;!?]|$)", "$1$2");
    return line.length() > 120 ? line.substring(0, 119) + "…" : line;
  }

  /** The sub-agent of {@code s}, at any depth, whose own conversation holds call {@code call}. */
  static Optional<Session.SubAgent> owner(Session s, String call) {
    for (var a : s.agents()) {
      var own =
          a.session().items().stream()
              .anyMatch(i -> i instanceof Session.Tool t && t.call().equals(call));
      if (own) {
        return Optional.of(a);
      }
      var deeper = owner(a.session(), call);
      if (deeper.isPresent()) {
        return deeper;
      }
    }
    return Optional.empty();
  }

  /**
   * Who asks about {@code calls}: "The agent", a sub-agent by name, or the agent and its subagents
   * together.
   */
  static String asker(Session s, List<Session.Tool> calls) {
    var names =
        calls.stream()
            .map(c -> owner(s, c.call()).map(Session.SubAgent::label).orElse(""))
            .distinct()
            .toList();
    if (names.size() == 1) {
      return names.getFirst().isEmpty()
          ? "The agent wants to:"
          : names.getFirst() + " (subagent) wants to:";
    }
    return "The agent and its subagents want to:";
  }

  /** What the status line says while the agent waits on {@code n} sub-agents. */
  static String waiting(long n) {
    return n == 1 ? "Waiting for 1 subagent" : "Waiting for " + n + " subagents";
  }

  /**
   * Where a sub-agent is, in words, with its time: "Working · 1m 05s", "Done in 42s", "Failed",
   * "Stopped".
   */
  static String status(Session.SubAgent a) {
    var time = a.seconds() == 0 ? "" : HarnessView.clock(a.seconds());
    return switch (a.state()) {
      case RUNNING ->
          a.session().phase() == Session.Phase.ASKING
              ? "Needs your OK"
              : time.isEmpty() ? "Working" : "Working · " + time;
      case WAITING -> "Asks the main agent";
      case BACKGROUND -> time.isEmpty() ? "In the background" : "In the background · " + time;
      case DONE -> time.isEmpty() ? "Done" : "Done in " + time;
      case FAILED -> time.isEmpty() ? "Failed" : "Failed after " + time;
      case STOPPED -> "Stopped";
    };
  }

  /**
   * What a sub-agent's own model calls used, as its backend reported them ({@link Session.Usage}):
   * its context after its last call and the tokens it wrote, "12.4K context · 1.2K out"; {@code ""}
   * before it reported any. Its usage is its own: the session's is not in it, nor it in the
   * session's. Pure.
   */
  static String spent(Session.SubAgent a) {
    var u = a.session().usage();
    var parts = new ArrayList<String>();
    if (u.context() > 0) {
      parts.add(HarnessView.tokens(u.context()) + " context");
    }
    if (u.output() > 0) {
      parts.add(HarnessView.tokens(u.output()) + " out");
    }
    return String.join(" · ", parts);
  }

  // ---- the dialog
  // ---------------------------------------------------------------------------------

  /**
   * Sub-agent {@code v.agent()} as it works, over most of the window: its name, kind, model and
   * state over its task and its own conversation, drawn as the session's (replies, thinking, tool
   * cards that open and close), which follows what comes in while it is scrolled to the end.
   * Escape, the close button or the dimmed page closes it.
   */
  static Node<Pad.Msg> dialog(
      Pad.Model m, Harness.AgentView v, Kit<Pad.Msg> k, lotus.kit.Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var found = m.harness().byId(v.session()).flatMap(s -> s.agent(v.agent()));
    var close = k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM);
    Node.Box<Pad.Msg> header;
    Node.Box<Pad.Msg> body;
    if (found.isEmpty()) {
      header =
          ui.row(
              k.text("Subagent", Type.SM)
                  .fontWeight(FontWeight.SEMI_BOLD)
                  .color(t.foreground())
                  .grow(1),
              close);
      body =
          ui.column(k.muted("This subagent is no longer in the session."))
              .padding(Insets.all(t.space(6)));
    } else {
      var a = found.get();
      var facts = new ArrayList<Node.Keyed<Pad.Msg>>();
      facts.add(
          k.text(a.label(), Type.SM)
              .fontWeight(FontWeight.SEMI_BOLD)
              .color(t.foreground())
              .maxLines(1)
              .key("name"));
      if (!a.role().isBlank() && !a.role().equals(a.label())) {
        facts.add(k.badge(a.role(), Kit.Variant.SECONDARY).key("role"));
      }
      if (!a.model().isBlank()) {
        facts.add(
            k.text(HarnessView.modelName(a.model()), Type.XS)
                .color(t.mutedForeground())
                .maxLines(1)
                .key("model"));
      }
      if (!spent(a).isEmpty()) {
        facts.add(
            k.text(spent(a), Type.XS)
                .fontFamily(t.fonts().mono())
                .color(t.mutedForeground())
                .noWrap()
                .key("spent"));
      }
      // a sub-agent that asks says so in its mark alone; the status would say it again
      boolean asking =
          a.state() == Session.AgentState.RUNNING && a.session().phase() == Session.Phase.ASKING
              || a.state() == Session.AgentState.WAITING;
      var state =
          asking
              ? ui.row(mark(a, k))
              : ui.row(mark(a, k), k.text(status(a), Type.XS).color(t.mutedForeground()).noWrap());
      header =
          ui.row(
              avatar(a, k),
              ui.row(facts).gap(t.space(2)).align(Align.CENTER).grow(1).width(0),
              state.gap(t.space(1.5f)).align(Align.CENTER),
              close);
      var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
      if (!a.task().isBlank()) {
        parts.add(
            ui.column(
                    k.text("Task", Type.XS)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.mutedForeground()),
                    HarnessView.prose(a.task().strip(), k))
                .gap(t.space(1.5f))
                .padding(Insets.symmetric(t.space(3), t.space(3.5f)))
                .radius(t.radiusLg())
                .background(t.muted())
                .key("task"));
      }
      var elapsed = a.seconds() == 0 ? Optional.<Integer>empty() : Optional.of(a.seconds());
      parts.addAll(HarnessView.transcript(m, a.session(), elapsed, k));
      if (a.session().items().isEmpty() && a.state() == Session.AgentState.RUNNING) {
        parts.add(k.text("Starting…", Type.SM).color(t.mutedForeground()).key("starting"));
      } else if (a.session().items().isEmpty() && a.state() == Session.AgentState.BACKGROUND) {
        parts.add(
            k.text("Working in the background; its answer comes when it ends.", Type.SM)
                .color(t.mutedForeground())
                .key("starting"));
      }
      if ((a.state() == Session.AgentState.RUNNING || a.state() == Session.AgentState.BACKGROUND)
          && a.session().phase() != Session.Phase.ASKING) {
        if (!HarnessView.lives(a.session())) {
          parts.add(
              HarnessView.working(
                      a.session(), elapsed, m.prefs().options().text(GitAiSettings.SPINNER), k)
                  .key("working"));
        }
      } else if (a.state() == Session.AgentState.WAITING) {
        parts.add(
            k.text("It waits for the main agent's answer to its question.", Type.SM)
                .color(t.warning())
                .key("waiting"));
      } else if (a.session().phase() == Session.Phase.ASKING) {
        parts.add(
            k.text("It waits for your answer under the conversation.", Type.SM)
                .color(t.warning())
                .key("asking"));
      }
      body =
          ui.column(
                  ui.column(
                          ui.column(parts)
                              .gap(t.space(4))
                              .maxWidth(900)
                              .padding(Insets.symmetric(t.space(6), t.space(6)))
                              .selectable())
                      .align(Align.CENTER))
              .grow(1)
              .height(0)
              .scrollY(lotus.api.ScrollAnchor.END);
    }
    header =
        header
            .gap(t.space(3))
            .align(Align.CENTER)
            .height(t.space(14))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(
                List.of(
                    header.key("header"),
                    k.separator().key("rule"),
                    body.key("agent-" + v.agent())))
            .grow(1)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    // most of the window, whatever its size: the panel fills it but for a margin
    return ui.stack(
        scrim
            .enter(lotus.api.Offstage.fade(lotus.kit.Motion.ENTER))
            .exit(lotus.kit.Motion.fadeOut()),
        ui.column(
                panel
                    .enter(lotus.kit.Motion.dialog())
                    .exit(lotus.kit.Motion.leave(lotus.kit.Motion.dialog())))
            .padding(Insets.symmetric(t.space(8), t.space(12))));
  }

  // ---- the right-hand panel
  // ------------------------------------------------------------------------

  /** Every sub-agent of {@code s}, those inside others after them, a row each that opens it. */
  static Node<Pad.Msg> panelRows(Session s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    var keys = new java.util.HashSet<String>();
    for (var e : all(s)) {
      var key = keys.add(e.path()) ? e.path() : e.path() + "#" + rows.size();
      keys.add(key);
      var a = e.agent();
      var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
      lines.add(k.text(a.label(), Type.XS).color(t.foreground()).maxLines(1).key("name"));
      lines.add(k.text(latest(a), Type.XS).color(t.mutedForeground()).maxLines(1).key("now"));
      var about =
          java.util.stream.Stream.of(
                  a.model().isBlank() ? "" : HarnessView.modelName(a.model()), spent(a))
              .filter(x -> !x.isEmpty())
              .collect(java.util.stream.Collectors.joining(" · "));
      if (!about.isEmpty()) {
        lines.add(k.text(about, Type.XS).color(t.mutedForeground()).maxLines(1).key("about"));
      }
      rows.add(
          ui.row(
                  mark(a, k, true),
                  ui.column(lines).gap(t.space(0.25f)).grow(1).width(0),
                  a.seconds() == 0
                      ? ui.row()
                      : k.text(HarnessView.clock(a.seconds()), Type.XS)
                          .fontFamily(t.fonts().mono())
                          .color(t.mutedForeground())
                          .noWrap())
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(
                  Insets.of(
                      t.space(1),
                      t.space(1.5f),
                      t.space(1),
                      t.space(1.5f) + t.space(4) * e.depth()))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .active(Style.empty().background(k.pressed()))
              .transition(Kit.COLORS)
              .onPress(new Harness.OpenAgent(s.id(), a.id()))
              .key(key));
    }
    return ui.column(rows).gap(t.space(0.5f));
  }

  /**
   * A sub-agent, how deep it sits (0 for one the session started) and its path: the ids from the
   * session's own sub-agent down to it, so one agent named under two parents has two paths.
   */
  record Placed(Session.SubAgent agent, int depth, String path) {}

  /** Every sub-agent of {@code s}, depth first, each followed by its own. Pure. */
  static List<Placed> all(Session s) {
    var out = new ArrayList<Placed>();
    walk(s, 0, "", out);
    return out;
  }

  private static void walk(Session s, int depth, String above, List<Placed> out) {
    for (var a : s.agents()) {
      var path = above.isEmpty() ? a.id() : above + "/" + a.id();
      out.add(new Placed(a, depth, path));
      walk(a.session(), depth + 1, path, out);
    }
  }

  /** How many of {@code s}'s own sub-agents still work. */
  static long running(Session s) {
    return s.agents().stream().filter(a -> a.state() == Session.AgentState.RUNNING).count();
  }
}
