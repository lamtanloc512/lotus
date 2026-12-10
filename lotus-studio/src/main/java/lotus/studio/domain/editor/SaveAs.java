package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Save As, while its bar is open: the tab it saves, the path typed (relative to the open folder, or
 * whole), and whether the tab closes once saved. Value type.
 *
 * @param file the tab's file, or an untitled document's stand-in ({@link Untitled})
 * @param text the path typed
 * @param thenClose the tab closes once it is saved: Save was the answer to closing it
 */
public record SaveAs(Path file, String text, boolean thenClose) {
  public SaveAs {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(text, "text");
  }

  public SaveAs file(Path f) {
    return new SaveAs(f, text, thenClose);
  }

  public SaveAs text(String t) {
    return new SaveAs(file, t, thenClose);
  }
}
