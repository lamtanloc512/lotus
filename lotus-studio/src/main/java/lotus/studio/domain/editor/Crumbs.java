package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The folders of the editor's breadcrumbs: the way from the project's folder down to the shown
 * file's own. Pure.
 *
 * <p>Laws ({@code CrumbsLawsTest}): each segment's folder holds the file, the next one is a folder
 * in it, and the last is the file's own; for a file in the project the first is the project's
 * folder and the labels joined by {@code /}, with the file's name, are the file's path from the
 * project folder's name; a file outside the project goes from the top of its path.
 */
public final class Crumbs {

  private Crumbs() {}

  /**
   * A folder on the way to the file.
   *
   * @param label what the bar says
   * @param folder the folder
   */
  public record Segment(String label, Path folder) {
    public Segment {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(folder, "folder");
    }
  }

  /**
   * The folders from the project's ({@code root}, when a folder is open) down to {@code file}'s
   * own: the project folder by its name, then each folder under it; a file outside the project gets
   * every folder of its path from the top.
   */
  public static List<Segment> segments(Optional<Path> root, Path file) {
    var parent = file.getParent();
    if (parent == null) {
      return List.of();
    }
    var out = new ArrayList<Segment>();
    var project =
        root.filter(r -> file.startsWith(r) && r.getFileName() != null && !file.equals(r));
    var start = project.orElse(parent.getRoot());
    project.ifPresent(r -> out.add(new Segment(r.getFileName().toString(), r)));
    var at = start;
    for (var name : start == null ? parent : start.relativize(parent)) {
      if (name.toString().isEmpty()) {
        continue;
      }
      at = at == null ? name : at.resolve(name);
      out.add(new Segment(name.toString(), at));
    }
    return List.copyOf(out);
  }
}
