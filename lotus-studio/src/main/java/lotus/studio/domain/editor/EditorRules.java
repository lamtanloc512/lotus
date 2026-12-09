package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Optional;
import lotus.api.Rope;

/** What the editor's messages do to the {@link Editors}. Pure functions. */
public final class EditorRules {

  private EditorRules() {}

  /** {@code file}'s tab shown, if it is open. */
  public static Editors show(Editors e, Path file) {
    return e.tab(file).isPresent() ? new Editors(e.tabs(), Optional.of(file), e.asking()) : e;
  }

  /**
   * {@code file} read as {@code contents}: a tab for it after the one shown, and shown, indented as
   * its lines say. A file already open is shown as it is, its edits kept.
   */
  public static Editors opened(Editors e, Path file, Contents contents) {
    if (e.tab(file).isPresent()) {
      return show(e, file);
    }
    Tab tab =
        switch (contents) {
          case Contents.Text(var text, var eol) -> Tab.Doc.read(file, text, eol);
          case Contents.Unreadable(var why) -> new Tab.Other(file, why);
        };
    var tabs = new ArrayList<>(e.tabs());
    int at = e.current().map(t -> tabs.indexOf(t) + 1).orElse(tabs.size());
    tabs.add(at, tab);
    return new Editors(tabs, Optional.of(file), e.asking());
  }

  /** {@code file}'s text is now {@code text}. */
  public static Editors edited(Editors e, Path file, Rope text) {
    return replace(e, file, text, false);
  }

  /** {@code file} was written as {@code text}: that is what is on disk now. */
  public static Editors saved(Editors e, Path file, Rope text) {
    return replace(e, file, text, true);
  }

  /**
   * {@code file}'s tab closed; the tab to its right is shown, else the one to its left. The
   * question about it, if any, goes too.
   */
  public static Editors close(Editors e, Path file) {
    var tabs = new ArrayList<>(e.tabs());
    int at = -1;
    for (int i = 0; i < tabs.size(); i++) {
      if (tabs.get(i).file().equals(file)) {
        at = i;
      }
    }
    if (at < 0) {
      return e;
    }
    tabs.remove(at);
    var shown =
        !e.shown().equals(Optional.of(file))
            ? e.shown()
            : tabs.isEmpty()
                ? Optional.<Path>empty()
                : Optional.of(tabs.get(Math.min(at, tabs.size() - 1)).file());
    return new Editors(tabs, shown, e.asking().filter(a -> !a.equals(file)));
  }

  /** Ask whether to save {@code file} before it closes. */
  public static Editors ask(Editors e, Path file) {
    return e.tab(file).isPresent() ? new Editors(e.tabs(), e.shown(), Optional.of(file)) : e;
  }

  /** No question asked. */
  public static Editors answered(Editors e) {
    return new Editors(e.tabs(), e.shown(), Optional.empty());
  }

  private static Editors replace(Editors e, Path file, Rope text, boolean onDisk) {
    var tabs = new ArrayList<Tab>();
    for (var t : e.tabs()) {
      tabs.add(
          t instanceof Tab.Doc d && d.file().equals(file)
              ? (onDisk ? d.saved(text) : d.text(text))
              : t);
    }
    return new Editors(tabs, e.shown(), e.asking());
  }
}
