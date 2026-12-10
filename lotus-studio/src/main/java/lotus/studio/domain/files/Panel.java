package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.studio.domain.Message;

/**
 * The folder panel's own state besides the tree: how it shows the project, the menu open on a row,
 * the field asking for a name, and the alert asking before what is hard to undo. Value type.
 *
 * @param compact whether chains of single folders in a source root show as one package row
 * @param nodeModules whether {@code node_modules} is shown among the project's own folders
 * @param menu the right-click menu open, or empty
 * @param naming the name being typed for a new file or folder or a rename, or empty
 * @param alert the question asked before an action that is hard to undo, or empty
 * @param display which entries show and in what order
 */
public record Panel(
    boolean compact,
    boolean nodeModules,
    Optional<Menu> menu,
    Optional<Naming> naming,
    Optional<Alert> alert,
    Display display) {

  /** Packages compacted, {@code node_modules} hidden, nothing open. */
  public static final Panel NONE =
      new Panel(true, false, Optional.empty(), Optional.empty(), Optional.empty(), Display.DEFAULT);

  public Panel {
    Objects.requireNonNull(display, "display");
    Objects.requireNonNull(menu, "menu");
    Objects.requireNonNull(naming, "naming");
    Objects.requireNonNull(alert, "alert");
  }

  /** A right-click menu at {@code at} about {@code target}. Value type. */
  public record Menu(Anchor at, Target target) {
    public Menu {
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(target, "target");
    }
  }

  /** What a menu is about. Value types. */
  public sealed interface Target {}

  /** A file's row. */
  public record OnFile(Path path) implements Target {}

  /** A folder's row; {@code project} when it is the project's own. */
  public record OnFolder(Path path, boolean project) implements Target {}

  /** The panel's ⋯ button: its options. */
  public record Options() implements Target {}

  /** What a name is typed for. */
  public enum Kind {
    NEW_FILE,
    NEW_FOLDER,
    RENAME
  }

  /**
   * The name field: a name typed for a new file or folder in the folder {@code target}, or for
   * {@code target} itself, renamed. Value type.
   *
   * @param kind what the name is for
   * @param target the folder a new entry goes in, or the file or folder renamed
   * @param text the name typed so far
   */
  public record Naming(Kind kind, Path target, String text) {
    public Naming {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * A question before an action that is hard to undo. Value type.
   *
   * @param title the question, naming what goes ({@code Delete notes.txt?})
   * @param message what goes, what stays and whether it can come back
   * @param confirm the label of the button that does it
   * @param action what that button sends
   */
  public record Alert(String title, String message, String confirm, Message action) {
    public Alert {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(confirm, "confirm");
      Objects.requireNonNull(action, "action");
    }
  }

  public Panel compact(boolean c) {
    return new Panel(c, nodeModules, menu, naming, alert, display);
  }

  public Panel nodeModules(boolean n) {
    return new Panel(compact, n, menu, naming, alert, display);
  }

  public Panel menu(Optional<Menu> m) {
    return new Panel(compact, nodeModules, m, naming, alert, display);
  }

  public Panel naming(Optional<Naming> n) {
    return new Panel(compact, nodeModules, menu, n, alert, display);
  }

  public Panel alert(Optional<Alert> a) {
    return new Panel(compact, nodeModules, menu, naming, a, display);
  }

  public Panel display(Display d) {
    return new Panel(compact, nodeModules, menu, naming, alert, d);
  }
}
