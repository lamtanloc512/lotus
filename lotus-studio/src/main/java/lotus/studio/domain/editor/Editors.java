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
 * After every message the panes hold every tab and the focused pane shows the one shown ({@link
 * Panes#sync}).
 *
 * @param tabs the tabs, left to right
 * @param shown the file whose tab is shown, or empty when none is open: the focused pane's
 * @param asking a file with unsaved edits the user asked to close, or empty
 * @param panes how the editor area is split into panes, each showing some of the tabs
 * @param saveAs the path being typed for Save As, while its bar is open
 * @param waiting files with unsaved edits to ask about, in turn, once {@code asking} is answered
 * @param preview the preview tab's file: opened with one click, shown in italics, and replaced by
 *     the next file opened so until it is kept (a double click or an edit); always a tab
 */
public record Editors(
    List<Tab> tabs,
    Optional<Path> shown,
    Optional<Path> asking,
    Panes panes,
    Optional<SaveAs> saveAs,
    List<Path> waiting,
    Optional<Path> preview) {

  /** Nothing open. */
  public static final Editors NONE =
      new Editors(
          List.of(),
          Optional.empty(),
          Optional.empty(),
          Panes.ONE,
          Optional.empty(),
          List.of(),
          Optional.empty());

  public Editors {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    Objects.requireNonNull(asking, "asking");
    Objects.requireNonNull(panes, "panes");
    Objects.requireNonNull(saveAs, "saveAs");
    waiting = List.copyOf(waiting);
    var tabbed = tabs;
    preview = preview.filter(p -> tabbed.stream().anyMatch(t -> t.file().equals(p)));
  }

  /**
   * {@code tabs} split into {@code panes}, Save As as {@code saveAs}, {@code waiting}, no preview.
   */
  public Editors(
      List<Tab> tabs,
      Optional<Path> shown,
      Optional<Path> asking,
      Panes panes,
      Optional<SaveAs> saveAs,
      List<Path> waiting) {
    this(tabs, shown, asking, panes, saveAs, waiting, Optional.empty());
  }

  /** {@code tabs} split into {@code panes}, Save As as {@code saveAs}, no file waiting. */
  public Editors(
      List<Tab> tabs,
      Optional<Path> shown,
      Optional<Path> asking,
      Panes panes,
      Optional<SaveAs> saveAs) {
    this(tabs, shown, asking, panes, saveAs, List.of());
  }

  /** {@code tabs} split into {@code panes}, no Save As asked. */
  public Editors(List<Tab> tabs, Optional<Path> shown, Optional<Path> asking, Panes panes) {
    this(tabs, shown, asking, panes, Optional.empty());
  }

  /** {@code tabs} in one pane, which {@link Panes#sync} fills. */
  public Editors(List<Tab> tabs, Optional<Path> shown, Optional<Path> asking) {
    this(tabs, shown, asking, Panes.ONE);
  }

  public Editors panes(Panes p) {
    return p == panes ? this : new Editors(tabs, shown, asking, p, saveAs, waiting, preview);
  }

  /** These tabs with {@code file} shown, as {@link Panes#sync} found it. */
  public Editors shown(Optional<Path> file) {
    return file.equals(shown)
        ? this
        : new Editors(tabs, file, asking, panes, saveAs, waiting, preview);
  }

  /** These tabs with Save As asking {@code s}, or not asking. */
  public Editors saveAs(Optional<SaveAs> s) {
    return s.equals(saveAs) ? this : new Editors(tabs, shown, asking, panes, s, waiting, preview);
  }

  /** These tabs with {@code file}'s tab the preview, or none. */
  public Editors preview(Optional<Path> file) {
    return file.equals(preview)
        ? this
        : new Editors(tabs, shown, asking, panes, saveAs, waiting, file);
  }

  /** Whether {@code file}'s tab is the preview tab. */
  public boolean previewing(Path file) {
    return preview.filter(file::equals).isPresent();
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
