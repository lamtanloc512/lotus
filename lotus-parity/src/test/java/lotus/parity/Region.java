package lotus.parity;

import static lotus.parity.Finder.around;
import static lotus.parity.Finder.inside;
import static lotus.parity.Finder.key;
import static lotus.parity.Finder.keyStarting;
import static lotus.parity.Finder.keyed;
import static lotus.parity.Finder.keyedHolding;
import static lotus.parity.Finder.shaped;
import static lotus.parity.Finder.text;
import static lotus.parity.Finder.textStarting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lotus.core.Rect;
import lotus.parity.ParityTest.Scene;

/**
 * A part of the window compared between the apps, in the scene that shows it, with how to find it
 * in each app's tree.
 *
 * @param name the region's name, as the allowlist and the pictures name it
 * @param scene the scene it is compared in
 * @param pad where Lotuspad draws it
 * @param studio where Studio draws it
 */
record Region(String name, Scene scene, Finder pad, Finder studio) {

  private static final float WIDE = 600;

  static final List<Region> ALL =
      Stream.concat(
              Stream.of(
                  new Region(
                      "title-bar",
                      Scene.BASE,
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE),
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE)),
                  new Region(
                      "activity-bar",
                      Scene.BASE,
                      key("activity"),
                      around(keyed("files"::equals), r -> r.height() > 300)),
                  new Region(
                      "folder-panel",
                      Scene.BASE,
                      around(text("PROJECT"), r -> r.height() > 300),
                      around(text("PROJECT"), r -> r.height() > 300)),
                  new Region("tab-strip", Scene.BASE, keyStarting("tab-"), keyStarting("TabKey[")),
                  new Region("code-area", Scene.BASE, keyStarting("doc-"), keyStarting("doc:")),
                  new Region(
                      "status-bar",
                      Scene.BASE,
                      around(keyed("caret"::equals), r -> r.width() >= WIDE),
                      around(keyed("caret"::equals), r -> r.width() >= WIDE)),
                  new Region(
                      "project-picker",
                      Scene.PROJECT_PICKER,
                      inside(keyed("title-picker"::equals), shaped(Region::picker)),
                      inside(keyed("title-picker"::equals), shaped(Region::picker))),
                  new Region(
                      "project-picker-title-bar",
                      Scene.PROJECT_PICKER,
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE),
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE)),
                  new Region(
                      "branch-picker",
                      Scene.BRANCH_PICKER,
                      inside(keyed("title-picker"::equals), shaped(Region::picker)),
                      inside(keyed("title-picker"::equals), shaped(Region::picker))),
                  new Region("find-bar", Scene.FIND, key("FIND"), key("find-bar")),
                  new Region("go-to-line", Scene.GO_TO_LINE, key("GO_TO_LINE"), key("go-to-line")),
                  new Region(
                      "command-palette",
                      Scene.PALETTE,
                      inside(keyed("palette"::equals), shaped(Region::card)),
                      inside(keyed("palette"::equals), shaped(Region::card))),
                  new Region("go-to-file", Scene.GO_TO_FILE, key("QUICK_OPEN"), key("go-to-file")),
                  new Region(
                      "settings",
                      Scene.SETTINGS,
                      inside(keyed("dialog"::equals), keyed("panel"::equals)),
                      inside(keyed("settings"::equals), keyed("panel"::equals))),
                  new Region(
                      "terminal-panel",
                      Scene.TERMINAL,
                      around(keyed(k -> k.startsWith("terminal-")), r -> r.height() >= 200),
                      around(keyed(k -> k.startsWith("terminal-")), r -> r.height() >= 200)),
                  new Region(
                      "git-page",
                      Scene.GIT,
                      around(textStarting("Changes"), r -> r.height() > 300),
                      around(textStarting("Changes"), r -> r.height() > 300)),
                  new Region(
                      "untitled-title-bar",
                      Scene.UNTITLED,
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE),
                      around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE)),
                  new Region("save-as", Scene.SAVE_AS, key("SAVE_AS"), key("save-as")),
                  new Region(
                      "run-buttons", Scene.RUN_BUTTONS, keyStarting("doc-"), keyStarting("doc:")),
                  new Region(
                      "conflict-editor", Scene.CONFLICTS, keyStarting("doc-"), keyStarting("doc:")),
                  new Region("conflict-count", Scene.CONFLICTS, key("conflicts"), key("conflicts")),
                  new Region(
                      "search-filters",
                      Scene.SEARCH_FILTERS,
                      around(text("files to include"), r -> r.height() > 150),
                      around(text("files to include"), r -> r.height() > 150)),
                  new Region(
                      "expand-selection",
                      Scene.EXPAND_SELECTION,
                      keyStarting("doc-"),
                      keyStarting("doc:")),
                  new Region(
                      "split-panes",
                      Scene.SPLIT,
                      around(keyed("pane-0"::equals), r -> r.width() >= WIDE),
                      around(keyed("PaneKey[leaf=0]"::equals), r -> r.width() >= WIDE))),
              Stream.of(sections(), chat(), sidebar(), view(), header(), crew(), timeline())
                  .flatMap(List::stream))
          .toList();

  /**
   * The commands both apps have that the Keymap section shows without scrolling; the agent's other
   * commands sit lower in Lotuspad's list than in Studio's, below the section's fold.
   */
  private static List<String> sharedCommands() {
    return List.of(
        "file.new",
        "file.open-folder",
        "file.go-to-file",
        "file.save",
        "file.reopen-encoding",
        "file.save-encoding",
        "file.save-as",
        "file.close-tab",
        "file.rename",
        "file.reveal",
        "file.reveal-in-project",
        "file.open-terminal",
        "agent.stop");
  }

  /**
   * The settings dialog's panel in every scene that shows a section of it; for the Keymap section,
   * the key map row and the row of each command both apps have.
   */
  private static List<Region> sections() {
    var keymap =
        Stream.concat(
            Stream.of(
                new Region(
                    "settings-keymap",
                    Scene.SETTINGS_KEYMAP,
                    around(text("Key map"), r -> r.width() >= WIDE),
                    around(text("Key map"), r -> r.width() >= WIDE))),
            sharedCommands().stream()
                .map(id ->
                    new Region("settings-keymap-" + id, Scene.SETTINGS_KEYMAP, key(id), key(id))));
    var panels =
        Stream.of(Scene.values())
            .filter(s -> s.section != null && s != Scene.SETTINGS_KEYMAP)
            .map(s ->
                new Region(
                    "settings-" + s.section.toLowerCase(Locale.ROOT),
                    s,
                    inside(keyed("dialog"::equals), keyed("panel"::equals)),
                    inside(keyed("settings"::equals), keyed("panel"::equals))));
    return Stream.concat(panels, keymap).toList();
  }

  /**
   * The agent's conversation beside the editor ({@link Fixture#session}), by the part each region
   * shows, in both looks of its turn: open as it is untouched, with its steps and thinking opened,
   * and closed. A part is keyed by the session's id and its first item, a group of steps by its
   * first call; the apps give the session other ids.
   */
  private static List<Region> chat() {
    return List.of(
        part(Scene.AGENT_CHAT, "agent-request", "0"),
        part(Scene.AGENT_CHAT, "agent-thought", "1"),
        part(Scene.AGENT_CHAT, "agent-steps", "steps:c1"),
        part(Scene.AGENT_CHAT, "agent-answer", "4"),
        new Region("agent-composer", Scene.AGENT_CHAT, key("composer"), key("composer")),
        part(Scene.AGENT_CHAT_OPEN, "agent-open-request", "0"),
        part(Scene.AGENT_CHAT_OPEN, "agent-open-thought", "1"),
        part(Scene.AGENT_CHAT_OPEN, "agent-open-steps", "steps:c1"),
        part(Scene.AGENT_CHAT_OPEN, "agent-open-answer", "4"),
        part(Scene.AGENT_CHAT_FOLDED, "agent-folded-request", "0"),
        part(Scene.AGENT_CHAT_FOLDED, "agent-folded-answer", "4"));
  }

  /**
   * The Agent view's sidebar: its New Session button, the row of the session shown (selected, never
   * written, so with no age), the rows of the sessions kept on disk that both apps show (each keyed
   * {@code session:<project>:<id>}, its id the same in both), and Show more.
   */
  private static List<Region> sidebar() {
    var out = new ArrayList<Region>();
    out.add(
        new Region(
            "agent-new-session",
            Scene.AGENT_SIDEBAR,
            around(text("New Session"), r -> r.height() == 36),
            around(text("New Session"), r -> r.height() == 36)));
    Finder shown = keyedHolding(k -> k.startsWith("session:"), "Build check");
    out.add(new Region("agent-sidebar-shown", Scene.AGENT_SIDEBAR, shown, shown));
    for (var kept : Fixture.KEPT.subList(0, 6)) {
      Finder row = key(k -> k.startsWith("session:") && k.endsWith(":" + kept.id()));
      out.add(new Region("agent-sidebar-" + kept.id(), Scene.AGENT_SIDEBAR, row, row));
    }
    out.add(
        new Region(
            "agent-sidebar-more", Scene.AGENT_SIDEBAR, keyStarting("more:"), keyStarting("more:")));
    for (var place : List.of("review", "setup", "bots", "settings")) {
      Finder row = key("place:" + place);
      out.add(new Region("agent-sidebar-place-" + place, Scene.AGENT_SIDEBAR, row, row));
    }
    out.add(
        new Region(
            "agent-sidebar-projects",
            Scene.AGENT_SIDEBAR,
            key("projects-header"),
            key("projects-header")));
    out.add(
        new Region(
            "agent-sidebar-provider", Scene.AGENT_SIDEBAR, key("provider"), key("provider")));
    return out;
  }

  /**
   * The sidebar's scenes of ADR 0124 over {@link Fixture#CREW}: Needs you, the started sessions
   * under their parent with each row's mark, the search, the filter menu, a pinned row, and a row
   * under the pointer with its menu open. A session's row is found by its title, since the apps
   * give the seeded sessions other ids.
   */
  private static List<Region> crew() {
    var out = new ArrayList<Region>();
    out.add(
        new Region("agent-needs-heading", Scene.AGENT_SIDEBAR_NEEDS, key("needs"), key("needs")));
    Finder waits = keyedHolding(k -> k.startsWith("needs:"), "Review the diff");
    out.add(new Region("agent-needs-row", Scene.AGENT_SIDEBAR_NEEDS, waits, waits));
    for (var c : Fixture.CREW) {
      var name = c.title().toLowerCase(Locale.ROOT).replace(' ', '-');
      Finder row = keyedHolding(k -> k.startsWith("session:"), c.title());
      out.add(new Region("agent-nested-" + name, Scene.AGENT_SIDEBAR_NESTED, row, row));
    }
    out.add(new Region("agent-search", Scene.AGENT_SIDEBAR_SEARCH, key("search"), key("search")));
    out.add(
        new Region(
            "agent-search-projects",
            Scene.AGENT_SIDEBAR_SEARCH,
            key("projects-header"),
            key("projects-header")));
    Finder menu = inside(keyed("menu"::equals), shaped(Region::card));
    out.add(new Region("agent-filter-menu", Scene.AGENT_SIDEBAR_FILTER, menu, menu));
    Finder notes = keyedHolding(k -> k.startsWith("session:"), "Notes");
    out.add(new Region("agent-pinned-row", Scene.AGENT_SIDEBAR_PINNED, notes, notes));
    out.add(new Region("agent-hover-row", Scene.AGENT_SIDEBAR_HOVER, notes, notes));
    out.add(new Region("agent-row-menu", Scene.AGENT_SIDEBAR_HOVER, menu, menu));
    return out;
  }

  /**
   * The Agent view's content, the conversation across the content card: the session's header (the
   * folder, the title, the context count), the request, the finished turn's thinking, steps and
   * answer with its end, and the composer, each where the full-width layout places it.
   */
  private static List<Region> view() {
    return List.of(
        new Region("agent-view-header", Scene.AGENT_VIEW, key("header"), key("header")),
        part(Scene.AGENT_VIEW, "agent-view-request", "0"),
        part(Scene.AGENT_VIEW, "agent-view-thought", "1"),
        part(Scene.AGENT_VIEW, "agent-view-steps", "steps:c1"),
        part(Scene.AGENT_VIEW, "agent-view-answer", "4"),
        new Region("agent-view-composer", Scene.AGENT_VIEW, key("composer"), key("composer")));
  }

  /**
   * The session header of ADR 0124 on an orchestrator's session: the header with its switcher, the
   * switcher, Environment and "…" popovers, a sub-agent's task and read-only line, and the
   * Trajectory and Statistics tabs.
   */
  private static List<Region> header() {
    return List.of(
        new Region("agent-team-header", Scene.AGENT_TEAM, key("header"), key("header")),
        new Region("agent-switcher", Scene.AGENT_SWITCHER, popover(), popover()),
        new Region("agent-environment", Scene.AGENT_ENVIRONMENT, popover(), popover()),
        new Region("agent-more", Scene.AGENT_MORE, popover(), popover()),
        new Region("agent-subagent-header", Scene.AGENT_SUBAGENT, key("header"), key("header")),
        new Region("agent-subagent-task", Scene.AGENT_SUBAGENT, key("task"), key("task")),
        new Region(
            "agent-subagent-read-only", Scene.AGENT_SUBAGENT, key("read-only"), key("read-only")),
        new Region(
            "agent-trajectory",
            Scene.AGENT_TRAJECTORY,
            keyStarting("trajectory-"),
            keyStarting("trajectory-")),
        new Region(
            "agent-statistics",
            Scene.AGENT_STATISTICS,
            keyStarting("statistics-"),
            keyStarting("statistics-")));
  }

  /**
   * The plan's pill over the composer, with the composer under it, and once pressed the right-hand
   * panel's tabs, its Timeline (from the Progress card down) and the pill again, its button now
   * closing the Timeline (ADR 0124).
   */
  private static List<Region> timeline() {
    Finder body = around(text("Progress"), r -> r.height() > 300);
    Finder tabs = around(text("Timeline"), r -> r.width() > 300 && r.height() < 60);
    return List.of(
        new Region("agent-plan-pill", Scene.AGENT_PLAN_PILL, key("plan-pill"), key("plan-pill")),
        new Region("agent-plan-composer", Scene.AGENT_PLAN_PILL, key("composer"), key("composer")),
        new Region("agent-timeline-tabs", Scene.AGENT_TIMELINE, tabs, tabs),
        new Region("agent-timeline", Scene.AGENT_TIMELINE, body, body),
        new Region(
            "agent-timeline-pill", Scene.AGENT_TIMELINE, key("plan-pill"), key("plan-pill")));
  }

  /**
   * Region {@code name} of {@code scene}: the conversation's part keyed {@code <session>:<rest>}.
   */
  private static Region part(Scene scene, String name, String rest) {
    Finder part = key(k -> k.matches("s\\d+:" + Pattern.quote(rest)));
    return new Region(name, scene, part, part);
  }

  /** The card of the menu or popover open over the window. */
  private static Finder popover() {
    return inside(keyed("menu"::equals), shaped(r -> r.width() < ParityTest.WINDOW.width()));
  }

  /** A box smaller than the window and tall enough to be a dialog's card. */
  private static boolean card(Rect r) {
    return r.width() < ParityTest.WINDOW.width() && r.height() > 100;
  }

  /** A box as wide as a title bar picker's card. */
  private static boolean picker(Rect r) {
    return r.width() == 340 && r.height() > 40;
  }

  /** The regions compared in {@code scene}. */
  static List<Region> in(Scene scene) {
    return ALL.stream().filter(r -> r.scene() == scene).toList();
  }
}
