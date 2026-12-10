package lotus.parity;

import static lotus.parity.Finder.around;
import static lotus.parity.Finder.key;
import static lotus.parity.Finder.keyStarting;
import static lotus.parity.Finder.keyed;
import static lotus.parity.Finder.text;

import java.util.List;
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
      List.of(
          new Region(
              "title-bar",
              Scene.BASE,
              around(text("Editor"), r -> r.y() == 0 && r.width() >= WIDE),
              Finder.NONE),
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
          new Region("find-bar", Scene.FIND, Finder.NONE, Finder.NONE),
          new Region("command-palette", Scene.PALETTE, Finder.NONE, Finder.NONE),
          new Region("go-to-file", Scene.GO_TO_FILE, Finder.NONE, Finder.NONE),
          new Region("settings", Scene.SETTINGS, Finder.NONE, Finder.NONE),
          new Region("terminal-panel", Scene.TERMINAL, Finder.NONE, Finder.NONE),
          new Region("git-page", Scene.GIT, Finder.NONE, Finder.NONE),
          new Region("split-panes", Scene.SPLIT, Finder.NONE, Finder.NONE));

  /** The regions compared in {@code scene}. */
  static List<Region> in(Scene scene) {
    return ALL.stream().filter(r -> r.scene() == scene).toList();
  }
}
