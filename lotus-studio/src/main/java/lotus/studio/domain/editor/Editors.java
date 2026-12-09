package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The files open in the editor, in tab order, the one shown, and a file waiting for the user to say
 * whether to save it before it closes. Value type.
 *
 * <p>Laws: no two tabs show one file; the one shown, when any, is a tab; so is the one asked about.
 *
 * @param tabs the tabs, left to right
 * @param shown the file whose tab is shown, or empty when none is open
 * @param asking a file with unsaved edits the user asked to close, or empty
 */
public record Editors(List<Tab> tabs, Optional<Path> shown, Optional<Path> asking) {

  /** Nothing open. */
  public static final Editors NONE = new Editors(List.of(), Optional.empty(), Optional.empty());

  public Editors {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    Objects.requireNonNull(asking, "asking");
  }

  /** The tab showing {@code file}, if open. */
  public Optional<Tab> tab(Path file) {
    return tabs.stream().filter(t -> t.file().equals(file)).findFirst();
  }

  /** The tab shown, if any. */
  public Optional<Tab> current() {
    return shown.flatMap(this::tab);
  }
}
