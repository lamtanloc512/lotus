package lotus.studio.ui.git;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.git.GitTree;
import lotus.studio.domain.git.Repo;
import lotus.studio.ui.files.FileSymbols;

/**
 * The sidebar's Git page, in the folder panel's place while shown: Changes and History tabs with
 * the options menu, the branch (a menu to switch or make one) and the button that fetches, pulls,
 * pushes or publishes; on Changes the commit message with Commit and Amend, then the changes in
 * groups under a row that stages, unstages or discards them all, as a list or a tree of their
 * folders, each file with its letter, the button that discards its changes not staged and the
 * button or box that stages or unstages it, a press opening its diff; on History the commits of
 * HEAD, each opening to the files it changed. Pure view.
 *
 * <p>Cost: the page is drawn once per status, page state and theme ({@link #panel} keeps the last
 * one by identity), so a frame that changed neither builds nothing.
 */
public final class GitPageView {

  private GitPageView() {}

  /** How wide the page is: the folder panel's width. */
  static final float WIDTH = 260;

  /** What the page was last drawn from, and what it drew. */
  private record Drawn(
      Optional<Repo> repo, GitState.Run run, GitPage page, Theme theme, Node<Message> node) {}

  private static volatile Drawn last;

  /** The page for {@code s}, while shown. */
  public static Optional<Node<Message>> panel(Studio s, Kit<Message> k) {
    var g = s.git();
    if (!g.page().shown()) {
      return Optional.empty();
    }
    var drawn = last;
    if (drawn != null
        && drawn.repo() == g.repo()
        && drawn.run() == g.run()
        && drawn.page() == g.page()
        && drawn.theme() == k.theme()) {
      return Optional.of(drawn.node());
    }
    var node = draw(g, k);
    last = new Drawn(g.repo(), g.run(), g.page(), k.theme(), node);
    return Optional.of(node);
  }

  private static Node<Message> draw(GitState g, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (g.repo().isEmpty()) {
      var why =
          g.run() == GitState.Run.IDLE ? "This folder is not in a git repository." : "Reading git…";
      var empty =
          ui.column(
                  header(k, "Git"),
                  ui.column(k.text(why, Type.SM).color(t.mutedForeground()))
                      .padding(Insets.all(t.space(4))))
              .grow(1);
      return ui.column(empty).width(WIDTH);
    }
    return ui.column(page(g.repo().get(), g.page(), k).grow(1)).width(WIDTH);
  }

  /** A sidebar page's title row: what the page is, in small capitals, as high as the tabs. */
  private static Node.Box<Message> header(Kit<Message> k, String title) {
    var t = k.theme();
    return k.ui()
        .row(
            k.text(title.toUpperCase(Locale.ROOT), Type.XS)
                .fontWeight(FontWeight.SEMI_BOLD)
                .color(t.mutedForeground())
                .maxLines(1)
                .grow(1))
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(3)));
  }

  private static Node.Box<Message> page(Repo repo, GitPage p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var status = repo.status();
    var sections = GitRules.sections(status, p.grouping());
    int files = repo.changes();
    var tabs =
        ui.row(
                k.segment(
                    files == 0 ? "Changes" : "Changes " + files,
                    p.tab() == GitPage.Tab.CHANGES,
                    (Message) new GitPageMessage.ShowTab(GitPage.Tab.CHANGES),
                    Kit.Size.XS),
                k.segment(
                    "History",
                    p.tab() == GitPage.Tab.HISTORY,
                    (Message) new GitPageMessage.ShowTab(GitPage.Tab.HISTORY),
                    Kit.Size.XS),
                ui.spacer(),
                k.iconMenuButton(
                    Icons.SLIDERS_HORIZONTAL,
                    at -> (Message) new GitPageMessage.ShowOptions(at),
                    Kit.Size.XS,
                    "View options"))
            .gap(t.space(0.5f))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.symmetric(0, t.space(2)));
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(branchRow(repo, p, k).key("branch"));
    p.draft()
        .ifPresent(draft ->
            parts.add(
                ui.row(
                        k.input(
                                draft,
                                "New branch name",
                                GitPageMessage.BranchName::new,
                                true,
                                Kit.Size.SM,
                                "New branch name")
                            .onKey("enter", new GitPageMessage.CreateBranch())
                            .onKey("escape", new GitPageMessage.CancelBranch())
                            .grow(1),
                        k.button(
                            "Create",
                            (Message) new GitPageMessage.CreateBranch(),
                            GitRules.validBranch(draft.strip())
                                ? Kit.Variant.PRIMARY
                                : Kit.Variant.SECONDARY,
                            Kit.Size.SM))
                    .gap(t.space(1))
                    .align(Align.CENTER)
                    .key("new-branch")));
    var pad = Insets.of(0, t.space(3), t.space(2), t.space(3));
    if (p.tab() == GitPage.Tab.HISTORY) {
      return ui.column(tabs, ui.column(parts).gap(t.space(2)).padding(pad), history(p, k).grow(1));
    }
    parts.add(message(repo, p, k).key("message"));
    var rows = new ArrayList<Node.Keyed<Message>>();
    bulk(sections, k).ifPresent(b -> rows.add(b.key("bulk")));
    for (var section : sections) {
      rows.add(group(k, p, section).key(section.key()));
    }
    if (sections.isEmpty()) {
      rows.add(
          k.text(
                  "Nothing to commit: the working tree matches "
                      + (status.head().oid().isEmpty() ? "the empty repository" : "HEAD")
                      + ".",
                  Type.SM)
              .color(t.mutedForeground())
              .key("clean"));
    }
    var list =
        ui.column(rows)
            .gap(t.space(3))
            .padding(Insets.of(t.space(1), t.space(3), t.space(4), t.space(3)))
            .grow(1)
            .scrollY();
    return ui.column(tabs, ui.column(parts).gap(t.space(2)).padding(pad), list);
  }

  /** Stage All or Unstage All over the groups, and Discard All for what is not staged. */
  private static Optional<Node<Message>> bulk(List<GitRules.Section> sections, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var entries =
        sections.stream()
            .filter(x -> x.side() != GitRules.Side.CONFLICT)
            .flatMap(x -> x.entries().stream())
            .distinct()
            .toList();
    if (entries.isEmpty()) {
      return Optional.empty();
    }
    var unstaged = GitRules.paths(entries.stream().filter(Git.Entry::unstaged).toList());
    var staged = GitRules.paths(entries.stream().filter(Git.Entry::staged).toList());
    var count =
        k.text(entries.size() == 1 ? "1 change" : entries.size() + " changes", Type.XS)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1)
            .giveUp(1);
    Node<Message> button =
        unstaged.isEmpty()
            ? k.button(
                "Unstage All",
                (Message) new GitPageMessage.Unstage(staged),
                Kit.Variant.GHOST,
                Kit.Size.XS)
            : k.button(
                "Stage All",
                (Message) new GitPageMessage.Stage(unstaged),
                Kit.Variant.GHOST,
                Kit.Size.XS);
    Node<Message> discard =
        unstaged.isEmpty()
            ? ui.row()
            : k.button(
                "Discard All…",
                (Message) new GitPageMessage.DiscardAsk(unstaged),
                Kit.Variant.GHOST,
                Kit.Size.XS);
    return Optional.of(
        ui.row(count, discard, button)
            .gap(t.space(1))
            .align(Align.CENTER)
            .onContextMenu(
                a -> new GitPageMessage.ShowMenu(new GitPage.OnBulk(a, unstaged, staged))));
  }

  /** The branch and its menu, and the button that talks to the remote. */
  private static Node<Message> branchRow(Repo repo, GitPage p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var head = repo.status().head();
    var name =
        head.branch().isEmpty()
            ? head.oid().isEmpty() ? "no commit yet" : "detached at " + GitRules.shortId(head.oid())
            : head.branch();
    var branch =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(Icons.GIT_BRANCH, 14).color(t.mutedForeground()),
                    k.text(name, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
            .onPressAt(at -> (Message) new GitPageMessage.ShowBranches(at))
            .access(Access.of(Role.BUTTON).label("Branch " + name))
            .grow(1);
    var sync = GitRules.sync(head, repo.origin());
    if (sync.isEmpty()) {
      return ui.row(branch);
    }
    var what = sync.get();
    var label =
        switch (what) {
          case PULL -> "Pull ↓" + head.behind() + (head.ahead() > 0 ? " ↑" + head.ahead() : "");
          case PUSH -> "Push ↑" + head.ahead();
          case PUBLISH -> "Publish";
          case FETCH -> "Fetch";
        };
    var icon =
        switch (what) {
          case PULL -> Icons.ARROW_DOWN;
          case PUSH, PUBLISH -> Icons.ARROW_UP;
          case FETCH -> Icons.REFRESH;
        };
    var running = p.syncing();
    var text = running.map(GitPage.Sync::doing).orElse(label);
    var button =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(running.isPresent() ? Icons.LOADER_CIRCLE : icon, 13)
                        .color(t.mutedForeground()),
                    k.text(text, Type.XS).color(t.foreground()).maxLines(1)))
            .border(1, t.border());
    return ui.row(
            branch,
            running.isPresent()
                ? button
                : button.onPress((Message) new GitPageMessage.SyncNow(what)))
        .gap(t.space(1))
        .align(Align.CENTER);
  }

  private static Node<Message> message(Repo repo, GitPage p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    float size = t.size(Type.SM);
    int lines = Math.clamp(p.message().split("\n", -1).length, 2, 8);
    var editor =
        ui.editor(p.message(), text -> (Message) new GitPageMessage.Typed(text))
            .label("Commit message")
            .lineNumbers(false)
            .autofocus(true)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .captures(Map.of("mod-enter", (Message) new GitPageMessage.Commit()))
            .key("commit-message");
    var hint =
        !p.message().isEmpty()
            ? ""
            : p.amend() ? "Message (empty keeps the last commit's)" : "Message (⌘↩ to commit)";
    var placeholder =
        ui.column(k.text(hint, Type.SM).color(t.mutedForeground()).maxLines(1))
            .padding(Insets.of(0, 0, 0, size));
    var box =
        ui.column(ui.stack(placeholder, editor))
            .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
            .radius(t.radiusMd())
            .border(1, t.fieldBorder())
            .background(t.fieldBackground());
    boolean ready = GitRules.canCommit(p, Optional.of(repo));
    var label = p.busy() ? "Committing…" : p.amend() ? "Amend" : "Commit";
    var commit =
        k.button(
                label,
                (Message) new GitPageMessage.Commit(),
                ready ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY,
                Kit.Size.SM)
            .grow(1);
    var amend =
        ui.row(
                k.toggle(p.amend(), (Message) new GitPageMessage.Amend(), "Amend"),
                k.text("Amend", Type.XS).color(t.mutedForeground()))
            .gap(t.space(1))
            .align(Align.CENTER)
            .onPress(new GitPageMessage.Amend());
    return ui.column(box, ui.row(commit, amend).gap(t.space(2)).align(Align.CENTER))
        .gap(t.space(1.5f));
  }

  /** A group's title with its count and the buttons for all of it, then its files. */
  private static Node<Message> group(Kit<Message> k, GitPage p, GitRules.Section section) {
    var ui = k.ui();
    var t = k.theme();
    var entries = section.entries();
    var head =
        ui.row(
                k.text(section.title().toUpperCase(Locale.ROOT), Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground())
                    .grow(1),
                k.badge(String.valueOf(entries.size()), Kit.Variant.SECONDARY),
                actions(k, section.side(), entries))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(7));
    var rows = new ArrayList<Node.Keyed<Message>>();
    if (p.listing() == GitPage.Listing.LIST) {
      for (var e : entries) {
        rows.add(row(k, e, section.side(), 0, true).key(e.path()));
      }
    } else {
      var folded = new HashSet<String>();
      var prefix = section.key() + ":";
      for (var f : p.folded()) {
        if (f.startsWith(prefix)) {
          folded.add(f.substring(prefix.length()));
        }
      }
      for (var r : GitTree.rows(entries, GitRules::pathOf, folded)) {
        rows.add(
            switch (r) {
              case GitTree.Folder<Git.Entry> f -> folder(k, section, f).key("folder:" + f.path());
              case GitTree.Leaf<Git.Entry> l ->
                  row(k, l.item(), section.side(), l.depth() + 1, false).key(l.item().path());
            });
      }
    }
    return ui.column(head, ui.column(rows));
  }

  /**
   * The buttons that act on {@code entries} at once: discard what is not staged, and stage or
   * unstage. Where there is nothing to discard an empty place keeps the rows' letters and boxes in
   * line.
   */
  private static Node<Message> actions(
      Kit<Message> k, GitRules.Side side, List<Git.Entry> entries) {
    var ui = k.ui();
    var t = k.theme();
    var unstaged = entries.stream().filter(Git.Entry::unstaged).map(GitRules::pathOf).toList();
    Node<Message> discard =
        side == GitRules.Side.STAGED || side == GitRules.Side.CONFLICT
            ? ui.row()
            : unstaged.isEmpty()
                ? ui.row().width(k.metrics(Kit.Size.XS).height())
                : k.iconButton(
                    Icons.UNDO,
                    (Message) new GitPageMessage.DiscardAsk(unstaged),
                    Kit.Size.XS,
                    "Discard");
    return ui.row(discard, move(k, side, entries)).gap(t.space(1)).align(Align.CENTER);
  }

  /** The button or box that moves {@code entries} across the index. */
  private static Node<Message> move(Kit<Message> k, GitRules.Side side, List<Git.Entry> entries) {
    var paths = GitRules.paths(entries);
    return switch (side) {
      case STAGED ->
          k.iconButton(
              Icons.MINUS, (Message) new GitPageMessage.Unstage(paths), Kit.Size.XS, "Unstage");
      case UNSTAGED, CONFLICT ->
          k.iconButton(Icons.PLUS, (Message) new GitPageMessage.Stage(paths), Kit.Size.XS, "Stage");
      case BOTH -> box(k, GitRules.check(entries), GitRules.toggle(entries));
    };
  }

  /** A box of three states, as a checkbox draws them: empty, a dash for some, a tick for all. */
  private static Node<Message> box(Kit<Message> k, GitRules.Check check, Message onPress) {
    var ui = k.ui();
    var t = k.theme();
    var mark =
        switch (check) {
          case NONE -> ui.row();
          case SOME -> k.icon(Icons.MINUS, 11).color(t.primaryForeground());
          case ALL -> k.icon(Icons.CHECK, 11).color(t.primaryForeground());
        };
    var shape =
        ui.row(ui.spacer(), mark, ui.spacer()).width(14).height(14).radius(3).align(Align.CENTER);
    var drawn =
        check == GitRules.Check.NONE
            ? shape.border(1, t.fieldBorder()).background(t.fieldBackground())
            : shape.background(t.primary());
    return ui.row(ui.spacer(), drawn, ui.spacer())
        .width(22)
        .height(22)
        .align(Align.CENTER)
        .onPress(onPress);
  }

  /** A folder of the tree: its chevron, icon and name; a press folds it. */
  private static Node.Box<Message> folder(
      Kit<Message> k, GitRules.Section section, GitTree.Folder<Git.Entry> f) {
    var t = k.theme();
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.ui().row().width(f.depth() * t.space(4)),
                k.icon(f.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                    .color(t.mutedForeground()),
                k.icon(f.open() ? Icons.FOLDER_OPEN : Icons.FOLDER, 14).color(t.mutedForeground()),
                k.text(f.name(), Type.SM)
                    .color(t.foreground())
                    .maxLines(1)
                    .keepEnd()
                    .grow(1)
                    .giveUp(1),
                actions(k, section.side(), f.items())))
        .onPress(new GitPageMessage.Fold(GitRules.foldKey(section.key(), f.path())))
        .onContextMenu(a ->
            new GitPageMessage.ShowMenu(
                new GitPage.OnFolder(
                    a,
                    f.path(),
                    GitRules.paths(f.items().stream().filter(Git.Entry::unstaged).toList()),
                    GitRules.paths(f.items().stream().filter(Git.Entry::staged).toList()),
                    section.side() == GitRules.Side.STAGED)));
  }

  /**
   * A file's row, indented {@code depth} steps: its picture, name (and folder in a list), its
   * letter and the button or box that moves it across; a press opens its diff, or a conflict the
   * file itself.
   */
  private static Node.Box<Message> row(
      Kit<Message> k, Git.Entry e, GitRules.Side side, int depth, boolean withFolder) {
    var ui = k.ui();
    var t = k.theme();
    var path = GitRules.pathOf(e);
    int slash = path.lastIndexOf('/');
    var name = slash < 0 ? path : path.substring(slash + 1);
    var folder = slash < 0 || !withFolder ? "" : path.substring(0, slash);
    boolean staged =
        switch (side) {
          case STAGED -> true;
          case UNSTAGED, CONFLICT -> false;
          case BOTH -> !e.unstaged();
        };
    var tint = GitMarks.color(Git.Tint.of(e), t);
    Message open =
        side == GitRules.Side.CONFLICT || e.path().endsWith("/")
            ? new GitPageMessage.OpenFile(path)
            : new GitPageMessage.OpenDiff(path, staged);
    var content = new ArrayList<Node<Message>>();
    if (depth > 0) {
      content.add(ui.row().width(depth * t.space(4)));
    }
    content.add(FileSymbols.file(k, name));
    if (withFolder) {
      content.add(k.text(name, Type.SM).color(t.foreground()).maxLines(1));
      content.add(
          k.text(folder, Type.XS)
              .color(t.mutedForeground())
              .maxLines(1)
              .keepEnd()
              .grow(1)
              .giveUp(1));
    } else {
      content.add(k.text(name, Type.SM).color(t.foreground()).maxLines(1).grow(1));
    }
    content.add(
        k.text(GitRules.letter(e, staged), Type.XS)
            .fontFamily(t.fonts().mono())
            .color(tint)
            .width(10));
    content.add(actions(k, side, List.of(e)));
    boolean conflict = side == GitRules.Side.CONFLICT;
    return k.item(Kit.Size.SM, false, content)
        .onPress(open)
        .onContextMenu(a ->
            new GitPageMessage.ShowMenu(
                new GitPage.OnFile(
                    a,
                    path,
                    staged,
                    e instanceof Git.Untracked,
                    conflict,
                    e.staged(),
                    e.unstaged())));
  }

  /** The History page: the commits of HEAD, newest first; a commit opens to its files. */
  private static Node.Box<Message> history(GitPage p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    if (p.log().isEmpty()) {
      rows.add(k.text("Reading the history…", Type.SM).color(t.mutedForeground()).key("reading"));
    } else if (p.log().get().isEmpty()) {
      rows.add(k.text("No commits yet.", Type.SM).color(t.mutedForeground()).key("none"));
    }
    var zone = ZoneId.systemDefault();
    for (var c : p.log().orElse(List.of())) {
      boolean open = p.expanded().filter(x -> x.oid().equals(c.oid())).isPresent();
      var summary =
          k.text(c.summary().isEmpty() ? "(no message)" : c.summary(), Type.SM)
              .color(t.foreground())
              .maxLines(1);
      var line =
          ui.row(
                  k.text(c.author() + " · " + GitRules.date(c.time(), zone), Type.XS)
                      .color(t.mutedForeground())
                      .maxLines(1)
                      .grow(1)
                      .giveUp(1),
                  k.text(GitRules.shortId(c.oid()), Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(t.mutedForeground()))
              .gap(t.space(2))
              .align(Align.CENTER);
      var item =
          k.item(
                  Kit.Size.SM,
                  open,
                  List.of(
                      k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                          .color(t.mutedForeground()),
                      ui.column(summary, line).gap(t.space(0.5f)).grow(1)))
              .height(t.space(12))
              .onPress(new GitPageMessage.Expand(c.oid()));
      rows.add(item.key(c.oid()));
      if (open) {
        var files = p.expanded().orElseThrow().files();
        if (files.isEmpty()) {
          rows.add(
              ui.row(k.text("Reading…", Type.XS).color(t.mutedForeground()))
                  .padding(Insets.of(0, 0, 0, t.space(8)))
                  .key(c.oid() + "-reading"));
        }
        for (var f : files.orElse(List.of())) {
          rows.add(touched(k, f).key(c.oid() + ":" + f.path()));
        }
      }
    }
    return ui.column(rows)
        .padding(Insets.of(t.space(1), t.space(3), t.space(4), t.space(3)))
        .windowed()
        .scrollY();
  }

  /** A file a commit changed: its picture, name, folder and letter; a press opens it. */
  private static Node.Box<Message> touched(Kit<Message> k, Git.Touched f) {
    var t = k.theme();
    var path = f.path();
    int slash = path.lastIndexOf('/');
    var name = slash < 0 ? path : path.substring(slash + 1);
    var folder = slash < 0 ? "" : path.substring(0, slash);
    var tint =
        switch (f.code()) {
          case 'A', 'C' -> t.success();
          case 'D' -> t.destructive();
          case 'R' -> t.info();
          default -> t.warning();
        };
    var where = f.code() == 'R' ? f.from() + " →" : folder;
    var item =
        k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.ui().row().width(t.space(4)),
                FileSymbols.file(k, name),
                k.text(name, Type.SM).color(t.foreground()).maxLines(1),
                k.text(where, Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .keepEnd()
                    .grow(1)
                    .giveUp(1),
                k.text(String.valueOf(f.code()), Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(tint)
                    .width(10)));
    return f.code() == 'D' ? item : item.onPress(new GitPageMessage.OpenFile(path));
  }

  /** The menu open over the page, as a layer over the window, if one is open. */
  public static Optional<Node<Message>> menu(Studio s, Kit<Message> k) {
    return s.git()
        .page()
        .menu()
        .map(m -> k.contextMenu(m.at(), new GitPageMessage.CloseMenu(), entries(s, m), 260));
  }

  private static List<MenuEntry<Message>> entries(Studio s, GitPage.Menu menu) {
    var out = new ArrayList<MenuEntry<Message>>();
    var p = s.git().page();
    switch (menu) {
      case GitPage.Branches(var at, var branches) -> {
        out.add(
            MenuEntry.<Message>item("New Branch…", new GitPageMessage.NewBranch())
                .icon(Icons.PLUS));
        out.add(MenuEntry.separator());
        for (var b : branches) {
          if (b.remote()) {
            continue;
          }
          var row = MenuEntry.<Message>item(b.name(), new GitPageMessage.SwitchTo(b.name(), false));
          out.add(b.current() ? row.checked(true) : row);
        }
      }
      case GitPage.Options(var at) -> {
        out.add(
            MenuEntry.<Message>item(
                    "View as List", new GitPageMessage.SetListing(GitPage.Listing.LIST))
                .checked(p.listing() == GitPage.Listing.LIST));
        out.add(
            MenuEntry.<Message>item(
                    "View as Tree", new GitPageMessage.SetListing(GitPage.Listing.TREE))
                .checked(p.listing() == GitPage.Listing.TREE));
        out.add(MenuEntry.separator());
        for (var grouping : GitPage.Grouping.values()) {
          out.add(
              MenuEntry.<Message>item(
                      "Group: " + grouping.label(), new GitPageMessage.SetGrouping(grouping))
                  .checked(p.grouping() == grouping));
        }
      }
      case GitPage.OnFile f -> file(s, f, out);
      case GitPage.OnFolder f -> folder(s, f, out);
      case GitPage.OnBulk(var at, var unstaged, var staged) -> {
        out.add(
            pick("Stage All", new GitPageMessage.Stage(unstaged))
                .icon(Icons.PLUS)
                .enabled(!unstaged.isEmpty()));
        out.add(
            pick("Unstage All", new GitPageMessage.Unstage(staged))
                .icon(Icons.MINUS)
                .enabled(!staged.isEmpty()));
        out.add(MenuEntry.separator());
        out.add(
            pick("Discard All…", new GitPageMessage.DiscardAsk(unstaged))
                .icon(Icons.UNDO)
                .destructive()
                .enabled(!unstaged.isEmpty()));
      }
    }
    return out;
  }

  private static MenuEntry.Item<Message> pick(String label, Message then) {
    return MenuEntry.item(label, (Message) new GitPageMessage.Pick(then));
  }

  /** A changed file's menu: stage or unstage it, discard or trash it, its diff, where it is. */
  private static void file(Studio s, GitPage.OnFile f, List<MenuEntry<Message>> out) {
    var top = s.git().top().orElseThrow();
    var file = top.resolve(f.path()).normalize();
    var path = f.path();
    if (f.staged()) {
      out.add(pick("Unstage File", new GitPageMessage.Unstage(List.of(path))).icon(Icons.MINUS));
    } else {
      out.add(
          pick(
                  f.conflict() ? "Mark as Resolved" : "Stage File",
                  new GitPageMessage.Stage(List.of(path)))
              .icon(Icons.PLUS));
    }
    if (!f.staged() && !f.conflict()) {
      out.add(
          pick(
                  f.untracked() ? "Delete File…" : "Discard Changes…",
                  new GitPageMessage.DiscardAsk(List.of(path)))
              .icon(Icons.UNDO)
              .destructive());
    }
    out.add(
        pick("Trash File", new PanelMessage.Trash(file)).icon(Icons.TRASH).enabled(!f.conflict()));
    out.add(MenuEntry.separator());
    out.add(
        pick(PanelRules.finder(s.commands().platform()), new PanelMessage.Reveal(file))
            .icon(Icons.FOLDER_OPEN));
    out.add(pick("Copy Path", new PanelMessage.Copy(file.toString())));
    out.add(pick("Copy Relative Path", new PanelMessage.Copy(path)));
    out.add(MenuEntry.separator());
    out.add(
        pick("Open File Diff", new GitPageMessage.OpenDiff(path, f.staged()))
            .icon(Icons.FILE_CODE)
            .enabled(!f.untracked() && !f.conflict()));
    out.add(pick("View File", new GitPageMessage.OpenFile(path)));
  }

  /** A folder's menu: stage, unstage or discard what is below it, trash it, where it is. */
  private static void folder(Studio s, GitPage.OnFolder f, List<MenuEntry<Message>> out) {
    var top = s.git().top().orElseThrow();
    var folder = top.resolve(f.path()).normalize();
    var all = Stream.concat(f.unstaged().stream(), f.staged().stream()).distinct().toList();
    if (!f.unstaged().isEmpty() && !f.stagedSide()) {
      out.add(pick("Stage Folder", new GitPageMessage.Stage(f.unstaged())).icon(Icons.PLUS));
    }
    if (!f.staged().isEmpty()) {
      out.add(pick("Unstage Folder", new GitPageMessage.Unstage(f.staged())).icon(Icons.MINUS));
    }
    if (!f.unstaged().isEmpty() && !f.stagedSide()) {
      out.add(
          pick("Discard Folder…", new GitPageMessage.DiscardAsk(f.unstaged()))
              .icon(Icons.UNDO)
              .destructive());
    }
    out.add(pick("Trash Folder", new PanelMessage.Trash(folder)).icon(Icons.TRASH));
    out.add(MenuEntry.separator());
    out.add(
        pick(PanelRules.finder(s.commands().platform()), new PanelMessage.Reveal(folder))
            .icon(Icons.FOLDER_OPEN));
    out.add(
        pick(
            "Copy Paths",
            new PanelMessage.Copy(
                String.join(
                    "\n", all.stream().map(p -> top.resolve(p).normalize().toString()).toList()))));
    out.add(pick("Copy Relative Paths", new PanelMessage.Copy(String.join("\n", all))));
  }
}
