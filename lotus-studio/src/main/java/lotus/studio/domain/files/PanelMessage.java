package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.files.Libraries.Lib;

/**
 * What happens in the folder panel beyond listing and unfolding: its right-click menus and what
 * they do to files (new, rename, Trash, delete, reveal, copy a path), the alert that asks first,
 * and the tree read as a project (packages, External Libraries). Value types.
 */
public sealed interface PanelMessage extends Message {

  /** Open the menu about {@code target} at {@code at}. */
  record ShowMenu(Panel.Target target, Anchor at) implements PanelMessage {
    public ShowMenu {
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(at, "at");
    }
  }

  /** Close the menu: a click outside it, Escape. */
  record CloseMenu() implements PanelMessage {}

  /** Ask for the name of a new file in {@code folder}. */
  record NewFile(Path folder) implements PanelMessage {}

  /** Ask for the name of a new folder in {@code folder}. */
  record NewFolder(Path folder) implements PanelMessage {}

  /** Ask for a new name for {@code path}. */
  record Rename(Path path) implements PanelMessage {}

  /** The name typed so far. */
  record Typed(String text) implements PanelMessage {}

  /** Make the file or folder, or rename, with the name typed (Enter). */
  record NameConfirm() implements PanelMessage {}

  /** Close the name field, doing nothing (Escape). */
  record NameCancel() implements PanelMessage {}

  /**
   * A file or folder made or renamed: {@code what} was asked, {@code from} the folder it was made
   * in or the path renamed, and the path made, or why not.
   */
  record Made(Panel.Kind what, Path from, Result<Path> made) implements PanelMessage {}

  /** Ask before moving {@code path} to the Trash. */
  record AskTrash(Path path) implements PanelMessage {}

  /** Ask before deleting {@code path} for good. */
  record AskDelete(Path path) implements PanelMessage {}

  /**
   * Ask {@code alert} before an action another feature wants to take: the same alert, its button
   * sending the action.
   */
  record Ask(Panel.Alert alert) implements PanelMessage {
    public Ask {
      Objects.requireNonNull(alert, "alert");
    }
  }

  /** The alert's button: it closes and its action is sent. */
  record AlertConfirm() implements PanelMessage {}

  /** Cancel, Escape or the dimmed page: the alert closes and nothing is done. */
  record AlertCancel() implements PanelMessage {}

  /** Move {@code path} to the Trash; sent by the alert. */
  record Trash(Path path) implements PanelMessage {}

  /** Delete {@code path} for good; sent by the alert. */
  record Delete(Path path) implements PanelMessage {}

  /** {@code path} moved to the Trash ({@code trash}) or deleted, or why not. */
  record Removed(Path path, boolean trash, Result<Path> result) implements PanelMessage {}

  /** Show {@code path} in the system's file manager. */
  record Reveal(Path path) implements PanelMessage {}

  /** Open the system's terminal in {@code folder}. */
  record OpenTerminal(Path folder) implements PanelMessage {}

  /** Put {@code text} on the clipboard. */
  record Copy(String text) implements PanelMessage {}

  /** A desktop command ended; {@code what} names it for the notice when it failed. */
  record Done(String what, Result<Boolean> result) implements PanelMessage {}

  /** Pick {@code path}'s row, unfolding the folders above it and listing those not listed. */
  record RevealInPanel(Path path) implements PanelMessage {}

  /** Fold the panel's part {@code section} when open, open it when folded. */
  record Fold(Panel.Section section) implements PanelMessage {
    public Fold {
      java.util.Objects.requireNonNull(section, "section");
    }
  }

  /**
   * Open or close a package row that stands for {@code chain}: every folder of it, so the folders
   * stay open when packages are no longer compacted.
   */
  record ToggleChain(List<Path> chain) implements PanelMessage {
    public ToggleChain {
      chain = List.copyOf(chain);
    }
  }

  /** Open or close the External Libraries row {@code id} (a heading, a group, a scope). */
  record ToggleShelf(String id) implements PanelMessage {}

  /** Fold every folder and every External Libraries row. */
  record CollapseAll() implements PanelMessage {}

  /**
   * Unfold the picked folder, else the folder of the picked row or of the shown file, the folders
   * above it, and the folders listed under it.
   */
  record ExpandSelected() implements PanelMessage {}

  /** Show chains of single folders as one package row, or not. */
  record SetCompact(boolean on) implements PanelMessage {}

  /** Show {@code node_modules} among the project's own folders, or not. */
  record SetNodeModules(boolean on) implements PanelMessage {}

  /** {@code folder} was listed as {@code entries}: look one level into it. */
  record Listed(Path folder, List<Entry> entries) implements PanelMessage {
    public Listed {
      entries = List.copyOf(entries);
    }
  }

  /** What a look into {@code folder} found. */
  record Peeked(Path folder, Result<Peek> peek) implements PanelMessage {}

  /** {@code project}'s libraries, read. */
  record LibrariesRead(Path project, Result<List<Lib>> libs) implements PanelMessage {}

  /**
   * The Java server is ready: ask it once for its JDK, and read the project's libraries again with
   * the class path it now knows (ADR 0100).
   */
  record JavaReady() implements PanelMessage {}

  /** The Java server's JDK, asked: its sources, or none. */
  record JdkFound(Result<Optional<Jdk>> jdk) implements PanelMessage {}
}
