package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.PlanReview;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Timeline;
import lotus.studio.domain.agent.TimelineMessage;
import lotus.studio.domain.agent.TimelinePanel;
import lotus.studio.domain.markdown.Memo;

/**
 * The Agent view's Timeline (ADR 0124): the right panel's tab that shows the session's plan as a
 * task tree under a Progress card, and the pill over the composer that shows how far the plan is
 * while it has open tasks. Pure functions of the model.
 *
 * <p>Cost: the plan is found once per change of the session's items, the Progress card is kept
 * while its counts and the look stay, and the tasks are a split keyed per task whose unchanged
 * tasks are the same instances from one plan to the next, so a step that changes one task redraws
 * its row alone (ADR 0078). The pill looks for its plan back to the newest request only.
 */
public final class TimelineView {

  private TimelineView() {}

  /** The width of a task's own bar. */
  private static final float TASK_BAR = 48;

  /** The pill's widest bar. */
  private static final float PILL_BAR = 360;

  /** The newest plan of a session's items, looked for once per list of items. */
  private static final Memo<Same, Optional<PlanReview.Latest>> LATEST = new Memo<>(32, 32, s -> 1);

  /** The plan made for the newest request of a session's items, looked for once per list. */
  private static final Memo<Same, Optional<Timeline>> CURRENT = new Memo<>(32, 32, s -> 1);

  /** The timeline of a plan's steps, made once per list of steps. */
  private static final Memo<PlanKey, Timeline> TIMELINES = new Memo<>(32, 32, p -> 1);

  /**
   * Tasks seen lately, so a task that did not change is the same instance in the next plan and its
   * row is kept.
   */
  private static final Memo<Timeline.Task, Timeline.Task> TASKS =
      new Memo<>(1024, 1 << 18, t -> t.title().length() + t.note().length() + 1);

  /** A plan's steps, by identity, and whether it was made for the newest request. */
  private record PlanKey(Same todos, boolean current) {}

  /** What the Progress card is drawn from. */
  private record ProgressKey(Timeline.Tally tally, Hashed theme) {}

  /** The Progress cards drawn lately: the same counts in the same look are the same card. */
  private static final Memo<ProgressKey, Node.Box<Message>> PROGRESS = new Memo<>(16, 16, p -> 1);

  /** What the pill is drawn from. */
  private record PillKey(Timeline.Tally tally, boolean shown, Hashed theme) {}

  /** The pills drawn lately: the same counts, toggle and look are the same pill. */
  private static final Memo<PillKey, Node.Box<Message>> PILLS = new Memo<>(16, 16, p -> 1);

  /** A value whose hash is worked out once: a look is compared on every frame. */
  private record Hashed(Object of, int hash) {
    Hashed(Object of) {
      this(of, of.hashCode());
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Hashed h && h.hash == hash && (h.of == of || h.of.equals(of));
    }

    @Override
    public int hashCode() {
      return hash;
    }
  }

  /** A value compared by identity: a list that is replaced, never changed, when it changes. */
  private record Same(Object of) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same other && other.of == of;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(of);
    }
  }

  /** How many task rows were drawn, for the tests that hold the cost. */
  public static volatile int rowsDrawn;

  /** What a task's row is drawn from besides the task. */
  private record RowContext(List<String> folded, Hashed theme) {}

  /** Session {@code s}'s newest plan as a timeline, if it has one. */
  static Optional<Timeline> of(Session s) {
    return LATEST
        .get(new Same(s.items()), key -> PlanReview.latest(s.items()))
        .map(TimelineView::timeline);
  }

  /**
   * The plan the pill shows: the one made for the newest request, looked for back to that request
   * only, so it costs the same however long the session is.
   */
  static Optional<Timeline> current(Session s) {
    return CURRENT.get(new Same(s.items()), key -> newest(s.items()));
  }

  private static Optional<Timeline> newest(List<Session.Item> items) {
    for (int i = items.size() - 1; i >= 0; i--) {
      switch (items.get(i)) {
        case Session.Plan(var todos) -> {
          return Optional.of(timeline(new PlanReview.Latest(todos, true)));
        }
        case Session.User _ -> {
          return Optional.empty();
        }
        default -> {}
      }
    }
    return Optional.empty();
  }

  private static Timeline timeline(PlanReview.Latest plan) {
    return TIMELINES.get(
        new PlanKey(new Same(plan.todos()), plan.current()),
        key -> {
          var made = Timeline.of(plan);
          var tasks = new ArrayList<Timeline.Task>(made.tasks().size());
          for (var t : made.tasks()) {
            tasks.add(TASKS.get(t, x -> x));
          }
          return new Timeline(tasks, made.current());
        });
  }

  // ---- the panel's tab ------------------------------------------------------------------------

  /** The Timeline tab's body for the session shown. */
  static Node.Box<Message> panel(Studio m, Kit<Message> k) {
    var a = m.agent();
    var s = a.session();
    return body(of(s), TimelinePanel.folded(a, s.id()), k);
  }

  /**
   * The tab's body: the Progress card and the tasks of {@code plan}, with the tasks whose keys are
   * in {@code folded} folded; a muted line when there is no plan.
   */
  public static Node.Box<Message> body(
      Optional<Timeline> plan, List<String> folded, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(drawn(plan, folded, k))
        .grow(1)
        .height(0)
        .scrollY()
        .clip()
        .background(t.background());
  }

  private static Node<Message> drawn(Optional<Timeline> plan, List<String> folded, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var inset = Insets.symmetric(t.space(4), t.space(4));
    if (plan.isEmpty() || plan.get().tasks().isEmpty()) {
      return ui.column(
              k.text("This session has no plan yet.", Type.SM)
                  .color(t.mutedForeground())
                  .key("none"))
          .padding(inset);
    }
    var p = plan.get();
    var parts = new ArrayList<Node.Keyed<Message>>();
    var tally = p.tally();
    parts.add(
        PROGRESS
            .get(new ProgressKey(tally, new Hashed(t)), x -> progress(tally, k))
            .key("progress"));
    if (!p.current()) {
      parts.add(
          k.text("Made for an earlier request", Type.XS).color(t.mutedForeground()).key("earlier"));
    }
    parts.add(
        ui.column(
                ui.split(
                    p.tasks(),
                    Timeline.Task::key,
                    new RowContext(folded, new Hashed(t)),
                    task -> false,
                    (task, c) -> {
                      rowsDrawn++;
                      return task(task, c.folded(), 0, k);
                    }))
            .gap(t.space(1))
            .access(Access.of(Role.LIST).label("Tasks"))
            .key("tasks"));
    return ui.column(parts).gap(t.space(4)).padding(inset);
  }

  /**
   * The Progress card: the two-tone bar, the share done, how many tasks are done, and Active or
   * Done.
   */
  static Node.Box<Message> progress(Timeline.Tally tally, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var share = Timeline.percent(tally.share());
    return AgentView.card(
            ui.column(
                ui.row(
                        k.text("Progress", Type.SM)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground())
                            .grow(1),
                        chip(tally.finished() ? Todo.State.DONE : Todo.State.ACTIVE, k))
                    .align(Align.CENTER)
                    .key("head"),
                ui.row(
                        bar(tally, t.space(2), k).grow(1).key("bar"),
                        ui.row(
                                k.text(share.substring(0, share.length() - 1), Type.XXL)
                                    .fontWeight(FontWeight.SEMI_BOLD)
                                    .color(t.foreground())
                                    .noWrap(),
                                k.text("%", Type.SM).color(t.mutedForeground()).noWrap())
                            .gap(t.space(0.5f))
                            .align(Align.END)
                            .key("share"))
                    .gap(t.space(4))
                    .align(Align.CENTER)
                    .key("bar-row"),
                k.text(tally.done() + "/" + tally.total() + " tasks done", Type.XS)
                    .color(t.mutedForeground())
                    .key("count")),
            k)
        .gap(t.space(3))
        .padding(Insets.symmetric(t.space(4), t.space(4)))
        .background(t.muted())
        .access(Access.of(Role.PROGRESS).label("Plan " + share + " done"));
  }

  /**
   * A bar {@code height} tall: the share done in the success colour, then the share active in the
   * chat's accent, on the muted track.
   */
  static Node.Box<Message> bar(Timeline.Tally tally, float height, Kit<Message> k) {
    var t = k.theme();
    double done = tally.share();
    double active = tally.activeShare();
    return segments(done, active, height, t.success(), ChatLook.of(t).accent(), k);
  }

  private static Node.Box<Message> segments(
      double done,
      double active,
      float height,
      Color doneColor,
      Color activeColor,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (done > 0) {
      parts.add(ui.row().grow((float) done).background(doneColor).key("done"));
    }
    if (active > 0) {
      parts.add(ui.row().grow((float) active).background(activeColor).key("active"));
    }
    double rest = 1 - done - active;
    if (rest > 0) {
      parts.add(ui.row().grow((float) rest).key("rest"));
    }
    return ui.row(parts)
        .height(height)
        .radius(height / 2)
        .background(t.border().withAlpha(t.darkMode() ? 0.6 : 0.5))
        .clip();
  }

  /** A task's state as a chip: Done, Active or Pending. */
  static Node.Box<Message> chip(Todo.State state, Kit<Message> k) {
    var t = k.theme();
    return switch (state) {
      case DONE -> k.status("Done", t.success());
      case ACTIVE -> k.status("Active", ChatLook.of(t).accent());
      case PENDING -> k.status("Pending", t.mutedForeground());
    };
  }

  /** A task's mark: a check when done, a dotted ring while active, a ring while pending. */
  private static Node<Message> mark(Todo.State state, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (state) {
      case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
      case ACTIVE ->
          ui.stack(
              k.icon(Icons.CIRCLE, 14).color(ChatLook.of(t).accent()),
              k.icon(Icons.DOT, 14).color(ChatLook.of(t).accent()));
      case PENDING -> k.icon(Icons.CIRCLE, 14).color(t.mutedForeground());
    };
  }

  /**
   * One task at {@code depth}: a chevron that folds its steps when it has some, its mark, title,
   * chip and note, its own bar when it has one, and its steps under it unless folded.
   */
  private static Node<Message> task(
      Timeline.Task task, List<String> folded, int depth, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean steps = !task.steps().isEmpty();
    boolean open = steps && !folded.contains(task.key());
    Node<Message> lead =
        steps
            ? k.iconButton(
                    open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                    new TimelineMessage.Fold(task.key()),
                    Kit.Size.XS,
                    open ? "Fold its steps" : "Show its steps")
                .access(
                    Access.of(Role.BUTTON)
                        .label((open ? "Fold " : "Show ") + task.title())
                        .expanded(open))
            : ui.row().width(k.metrics(Kit.Size.XS).height());
    var under = new ArrayList<Node.Keyed<Message>>();
    under.add(chip(task.state(), k).key("chip"));
    if (!task.note().isEmpty()) {
      under.add(
          k.text(task.note(), Type.XS)
              .color(t.mutedForeground())
              .maxLines(1)
              .grow(1)
              .giveUp(1)
              .key("note"));
    }
    var text =
        ui.column(
                k.text(task.title(), Type.SM)
                    .color(task.state() == Todo.State.DONE ? t.mutedForeground() : t.foreground())
                    .key("title"),
                ui.row(under).gap(t.space(2)).align(Align.CENTER).key("under"))
            .gap(t.space(1))
            .grow(1);
    var own =
        task.bar().isPresent()
            ? ownBar(task.bar().getAsDouble(), task.state(), k)
            : ui.row().width(TASK_BAR + t.space(16));
    var row =
        ui.row(
                lead,
                ui.column(mark(task.state(), k)).padding(Insets.of(t.space(0.75f), 0, 0, 0)),
                text,
                own)
            .gap(t.space(2))
            .align(Align.START)
            .padding(Insets.symmetric(t.space(1.5f), 0))
            .access(Access.of(Role.LIST_ITEM).label(task.title()));
    if (!open) {
      return row;
    }
    var children = new ArrayList<Node.Keyed<Message>>();
    for (var step : task.steps()) {
      children.add(task(step, folded, depth + 1, k).key(step.key()));
    }
    return ui.column(
        row.key("row"), ui.column(children).padding(Insets.of(0, 0, 0, t.space(6))).key("steps"));
  }

  /** A task's own bar and its share, as a percentage. */
  private static Node.Box<Message> ownBar(double share, Todo.State state, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var color = state == Todo.State.DONE ? t.success() : ChatLook.of(t).accent();
    return ui.row(
            segments(share, 0, t.space(1), color, color, k).width(TASK_BAR),
            k.text(Timeline.percent(share), Type.XS)
                .color(t.mutedForeground())
                .noWrap()
                .width(t.space(14)))
        .gap(t.space(2))
        .align(Align.CENTER)
        .padding(Insets.of(t.space(1.5f), 0, 0, 0));
  }

  // ---- the pill over the composer -------------------------------------------------------------

  /**
   * The pill over the composer while the plan made for the newest request has open tasks: its bar
   * and share, and a button that opens the Timeline in the panel or closes it; pressing it opens
   * the Timeline.
   */
  static Optional<Node.Box<Message>> pill(Studio m, Kit<Message> k) {
    var a = m.agent();
    var s = a.session();
    var plan = current(s).filter(p -> p.tally().open());
    if (plan.isEmpty()) {
      return Optional.empty();
    }
    var tally = plan.get().tally();
    boolean shown = a.right() && TimelinePanel.showsTimeline(a, s.id());
    return Optional.of(
        PILLS.get(new PillKey(tally, shown, new Hashed(k.theme())), key -> pill(tally, shown, k)));
  }

  private static Node.Box<Message> pill(Timeline.Tally tally, boolean shown, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var share = Timeline.percent(tally.share());
    var toggle =
        k.iconButton(
                Icons.PANEL_RIGHT,
                new TimelineMessage.Toggle(),
                Kit.Size.XS,
                shown ? "Close the Timeline" : "Open the Timeline")
            .access(Access.of(Role.BUTTON).label("Timeline").expanded(shown));
    var row =
        ui.row(
                k.icon(Icons.LIST, 13).color(t.mutedForeground()),
                k.text("Plan", Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .noWrap(),
                k.text(tally.done() + "/" + tally.total(), Type.XS)
                    .color(t.mutedForeground())
                    .noWrap(),
                ui.row(bar(tally, t.space(1.5f), k).grow(1).maxWidth(PILL_BAR))
                    .grow(1)
                    .align(Align.CENTER),
                k.text(share, Type.XS).color(t.mutedForeground()).noWrap(),
                toggle)
            .gap(t.space(2.5f))
            .align(Align.CENTER)
            .height(k.metrics(Kit.Size.DEFAULT).height())
            .padding(Insets.of(0, t.space(1.5f), 0, t.space(3.5f)))
            .radius(t.radiusPill())
            .border(AgentView.HAIRLINE, ChatLook.of(t).hairline())
            .background(ChatLook.of(t).composer())
            .onPress(new TimelineMessage.Show())
            .access(Access.of(Role.BUTTON).label("Plan " + share + " done, open the Timeline"));
    return k.quiet(row).maxWidth(AgentView.COMPOSER_WIDE - 20);
  }
}
