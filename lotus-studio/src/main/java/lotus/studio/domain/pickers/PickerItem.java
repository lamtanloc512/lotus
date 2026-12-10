package lotus.studio.domain.pickers;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Icon;
import lotus.studio.domain.Message;

/** One row of a title bar picker. Value type. */
public sealed interface PickerItem {

  /** What the row says, and what the filter reads. */
  String name();

  /** The faint line after the name, or empty. */
  String detail();

  /** Whether it is the one in use (checked). */
  boolean current();

  /** A project's folder. */
  record Folder(Path path, String name, String detail, boolean current) implements PickerItem {
    public Folder {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
    }
  }

  /**
   * A local branch; {@code elsewhere} is the worktree it is checked out in, when that is not the
   * open checkout.
   */
  record Branch(String name, String detail, boolean current, Optional<Path> elsewhere)
      implements PickerItem {
    public Branch {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
      Objects.requireNonNull(elsewhere, "elsewhere");
    }
  }

  /** A checkout of the repository, with its branch or detached commit. */
  record Worktree(Path path, String name, String detail, boolean current) implements PickerItem {
    public Worktree {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
    }
  }

  /**
   * A row that is always last, whatever was typed: Open Folder…, Create Branch…; choosing it sends
   * {@code msg}.
   */
  record Action(String name, Icon icon, Message msg) implements PickerItem {
    public Action {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(icon, "icon");
      Objects.requireNonNull(msg, "msg");
    }

    @Override
    public String detail() {
      return "";
    }

    @Override
    public boolean current() {
      return false;
    }
  }
}
