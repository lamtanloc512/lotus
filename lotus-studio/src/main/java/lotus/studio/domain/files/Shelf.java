package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.domain.files.Libraries.Lib;

/**
 * Where a row of the panel stands in External Libraries (ADR 0098): nowhere ({@link #PLAIN}), the
 * heading of a project's libraries, a group, a scope of packages, or a library (its own row, {@code
 * top}, or a row of its folders). A library's rows are keyed under the row they hang from, so a
 * folder shown in two places is two rows. Value types.
 */
public sealed interface Shelf {

  /** What it is known by: its open state and its rows' keys. Empty for {@link #PLAIN}. */
  String id();

  /** A row of the project's own folders. */
  Shelf PLAIN = new Plain();

  /** A row of the project's own folders. */
  record Plain() implements Shelf {
    @Override
    public String id() {
      return "";
    }
  }

  /** A project's External Libraries row. */
  record Heading(Path project) implements Shelf {
    public Heading {
      Objects.requireNonNull(project, "project");
    }

    @Override
    public String id() {
      return "libs:" + project;
    }
  }

  /** A group of a project's libraries ({@code dependencies}). */
  record Group(Path project, String name) implements Shelf {
    @Override
    public String id() {
      return new Heading(project).id() + "\u0000" + name;
    }
  }

  /** The packages of one scope ({@code @types}) in a group, {@code under} its row's id. */
  record Scope(String under, String name) implements Shelf {
    @Override
    public String id() {
      return under + "\u0000" + name;
    }
  }

  /**
   * A library's row ({@code top}) or a row of its folders, {@code under} the row above it. Its id
   * names the library and its folder, so libraries that share a folder (Python's namespace
   * packages) are rows apart.
   */
  record Held(String under, Lib lib, boolean top) implements Shelf {
    @Override
    public String id() {
      return under + "\u0000" + lib.name() + "\u0000" + lib.version() + "\u0000" + lib.path();
    }
  }
}
