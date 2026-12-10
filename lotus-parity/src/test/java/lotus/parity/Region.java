package lotus.parity;

import static lotus.parity.Finder.around;
import static lotus.parity.Finder.inside;
import static lotus.parity.Finder.key;
import static lotus.parity.Finder.keyStarting;
import static lotus.parity.Finder.keyed;
import static lotus.parity.Finder.shaped;
import static lotus.parity.Finder.text;
import static lotus.parity.Finder.textStarting;

import java.util.List;
import java.util.Locale;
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
                      "split-panes",
                      Scene.SPLIT,
                      around(keyed("pane-0"::equals), r -> r.width() >= WIDE),
                      around(keyed("PaneKey[leaf=0]"::equals), r -> r.width() >= WIDE))),
              sections().stream())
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
