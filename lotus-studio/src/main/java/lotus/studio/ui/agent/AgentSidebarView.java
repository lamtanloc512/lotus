package lotus.studio.ui.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ProjectSessions;
import lotus.studio.domain.agent.SessionAge;
import lotus.studio.domain.agent.SessionLibrary;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.pickers.Pickers;

/**
 * The Agent view's sidebar (ADR 0114), on {@link ChatLook#sidebar}: a New Session button, then the
 * projects, the open folder's with its branch and its sessions under it ({@link ProjectSessions}),
 * each a row with its title and its age, the one shown selected, the latest {@link
 * ProjectSessions#SHOWN} and then Show more. Pure view.
 *
 * <p>Cost: drawn once per sessions, library, folds, projects, branch and theme ({@link #view} keeps
 * the last by identity), and never more than {@link ProjectSessions#MORE} rows, so a frame costs
 * the same however many sessions the folder keeps.
 */
public final class AgentSidebarView {

  private AgentSidebarView() {}

  /** The height and corners of the New Session button. */
  static final float NEW_SESSION_HEIGHT = 36, NEW_SESSION_RADIUS = 10;

  /** A row's height, before the workbench's text scale, and its corners. */
  static final float ROW_HEIGHT = 32, ROW_RADIUS = 12;

  /** The size of a session's age. */
  static final float AGE_SIZE = 11;

  /** What the sidebar was last drawn from, and what it drew. */
  private record Drawn(
      List<Session> sessions,
      int current,
      SessionLibrary library,
      Set<String> flipped,
      int width,
      Pickers pickers,
      Optional<Path> root,
      Optional<Repo> repo,
      Theme theme,
      Node.Box<Message> node) {

    boolean draws(Studio s, Theme t) {
      var a = s.agent();
      return sessions == a.sessions()
          && current == a.current()
          && library == a.library()
          && flipped == a.flipped()
          && width == a.sidebar()
          && pickers == s.pickers()
          && root.equals(s.folder().root())
          && repo == s.git().repo()
          && theme == t;
    }
  }

  private static volatile Drawn last;

  /** The sidebar for {@code s}. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var drawn = last;
    if (drawn != null && drawn.draws(s, k.theme())) {
      return drawn.node();
    }
    var node = draw(s, k);
    var a = s.agent();
    last =
        new Drawn(
            a.sessions(),
            a.current(),
            a.library(),
            a.flipped(),
            a.sidebar(),
            s.pickers(),
            s.folder().root(),
            s.git().repo(),
            k.theme(),
            node);
    return node;
  }

  private static Node.Box<Message> draw(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var start =
        k.item(
                Kit.Size.LG,
                false,
                List.of(
                    ui.spacer(),
                    k.icon(Icons.CIRCLE_PLUS, 16).color(look.ink()),
                    k.text("New Session", Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(look.ink())
                        .noWrap(),
                    ui.spacer()))
            .height(NEW_SESSION_HEIGHT * t.textScale())
            .radius(NEW_SESSION_RADIUS)
            .border(1, t.border())
            .background(look.page())
            .onPress((Message) new AgentMessage.NewSession())
            .access(Access.of(Role.BUTTON).label("New Session"));
    var header =
        ui.row(
                k.text("Projects", Type.SM).color(look.muted()),
                ui.spacer(),
                k.iconButton(Icons.PLUS, new FilesMessage.Choose(), Kit.Size.XS, "Add Project"))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.of(t.space(2), t.space(2), 0, t.space(3)));
    var list =
        ui.column(projects(s, k)).gap(t.space(0.25f)).padding(Insets.symmetric(0, t.space(2)));
    return ui.column(
            ui.column(start).padding(Insets.of(t.space(3), t.space(3), 0, t.space(3))),
            header,
            ui.column(list).grow(1).scrollY())
        .width(s.agent().sidebar())
        .background(look.sidebar());
  }

  /**
   * The projects, the open folder's first when the list does not hold it: each a row with its name,
   * the open one's with its branch and its sessions under it.
   */
  private static List<Node.Keyed<Message>> projects(Studio s, Kit<Message> k) {
    var root = s.folder().root();
    var p = s.pickers();
    var projects = new ArrayList<>(p.projects());
    var active = root.map(r -> ProjectSessions.project(projects, p.owner(), r));
    if (active.isPresent() && !projects.contains(active.get())) {
      projects.addFirst(active.get());
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var project : projects) {
      boolean open = active.isPresent() && active.get().equals(project);
      var branch = open ? PickerRules.branch(s).orElse("") : "";
      boolean selected = open || root.isPresent() && root.get().equals(project);
      rows.add(projectRow(k, project, branch, selected, open).key(project.toString()));
      if (open) {
        rows.addAll(sessions(s.agent(), project, k));
      }
    }
    return rows;
  }

  private static Node.Box<Message> projectRow(
      Kit<Message> k, Path project, String branch, boolean selected, boolean open) {
    var ui = k.ui();
    var t = k.theme();
    var name =
        project.getFileName() == null ? project.toString() : project.getFileName().toString();
    var label =
        k.text(name, Type.SM).color(selected ? t.foreground() : t.mutedForeground()).maxLines(1);
    Node<Message> chip =
        branch.isEmpty()
            ? ui.row()
            : ui.row(
                    k.icon(Icons.GIT_BRANCH, 12).color(t.mutedForeground()),
                    k.text(branch, Type.XS)
                        .color(t.mutedForeground())
                        .fontFamily(t.fonts().mono())
                        .maxLines(1)
                        .maxWidth(t.space(30)))
                .gap(t.space(1))
                .align(Align.CENTER);
    var row =
        shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.icon(Icons.FOLDER, 14).color(t.mutedForeground())),
                    (selected ? label.fontWeight(FontWeight.MEDIUM) : label).grow(1),
                    chip)),
            k);
    return open ? row : row.onPress(new FilesMessage.Open(project));
  }

  /**
   * Project {@code project}'s session rows: the latest {@link ProjectSessions#SHOWN} (or {@link
   * ProjectSessions#MORE} when the user asked), the one shown selected, then Show more or Show less
   * when it has more than {@link ProjectSessions#SHOWN}.
   */
  private static List<Node.Keyed<Message>> sessions(Agent a, Path project, Kit<Message> k) {
    var flip = Agent.sessions(project);
    boolean more = a.open(flip, false);
    var page = ProjectSessions.latest(a, more ? ProjectSessions.MORE : ProjectSessions.SHOWN);
    long now = a.library().now();
    var current = a.session().id();
    var out = new ArrayList<Node.Keyed<Message>>(page.entries().size() + 1);
    for (var e : page.entries()) {
      var age = e.at() == Long.MAX_VALUE ? "" : SessionAge.of(now, e.at());
      out.add(
          row(e, age, e.live() && e.id().equals(current), k)
              .key("session:" + project + ":" + e.id()));
    }
    if (page.total() > ProjectSessions.SHOWN) {
      var label = more ? "Show less" : "Show more";
      out.add(
          shaped(
                  k.item(
                      Kit.Size.DEFAULT,
                      false,
                      List.of(
                          k.slot(k.ui().row()),
                          k.text(label, Type.SM)
                              .color(ChatLook.of(k.theme()).muted())
                              .maxLines(1))),
                  k)
              .onPress(new AgentMessage.Flip(flip))
              .key("more:" + project));
    }
    return out;
  }

  private static Node.Box<Message> row(
      ProjectSessions.Entry e, String age, boolean selected, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var when = k.text(age, Type.XS).fontSize(AGE_SIZE * t.textScale()).color(look.muted()).noWrap();
    Message open = e.live() ? new AgentMessage.Select(e.id()) : new AgentMessage.Reopen(e.id());
    var row =
        shaped(
                k.item(
                    Kit.Size.DEFAULT,
                    false,
                    List.of(
                        k.slot(ui.row()),
                        k.text(e.title(), Type.SM).color(look.ink()).maxLines(1).grow(1),
                        when)),
                k)
            .onPress(open);
    if (!selected) {
      return row;
    }
    return row.background(look.selected())
        .hover(Style.empty().background(Colors.over(k.hover(), look.selected())))
        .active(Style.empty().background(Colors.over(k.pressed(), look.selected())));
  }

  /** {@code row} as tall and as round as a row of the sidebar. */
  private static Node.Box<Message> shaped(Node.Box<Message> row, Kit<Message> k) {
    return row.height(ROW_HEIGHT * k.theme().textScale()).radius(ROW_RADIUS);
  }
}
