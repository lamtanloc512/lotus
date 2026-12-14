package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Change;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.Message;

/** What happens in the editor. Value types. */
public sealed interface EditorMessage extends Message {

  /** Indent {@code file}'s lines by {@code indent} from now on: what Tab, Enter and guides use. */
  record SetIndent(Path file, lotus.api.Indent indent) implements EditorMessage {
    public SetIndent {
      java.util.Objects.requireNonNull(file, "file");
      java.util.Objects.requireNonNull(indent, "indent");
    }
  }

  /** Show {@code file} in a tab, reading it first when it is not open. */
  record Open(Path file) implements EditorMessage {
    public Open {
      Objects.requireNonNull(file, "file");
    }
  }

  /** {@code file}, read. */
  record Read(Path file, Result<Contents> contents) implements EditorMessage {}

  /**
   * Show {@code file} in the preview tab, reading it first when it is not open; with {@code
   * preview_tabs.enabled} off it opens as {@link Open} does.
   */
  record Preview(Path file) implements EditorMessage {
    public Preview {
      Objects.requireNonNull(file, "file");
    }
  }

  /** {@code file}, read for the preview tab. */
  record Previewed(Path file, Result<Contents> contents) implements EditorMessage {}

  /** Keep {@code file}'s tab: it is no longer the preview tab (a double click on it). */
  record Keep(Path file) implements EditorMessage {}

  /** Show the tab of {@code file}. */
  record Show(Path file) implements EditorMessage {}

  /** The user edited {@code file}'s text. */
  record Edit(Path file, Change change) implements EditorMessage {}

  /** The caret or the selection in {@code file}'s editor moved to {@code at}. */
  record Caret(Path file, Position at) implements EditorMessage {}

  /** Save the tab shown (⌘S); an untitled document asks for a path first (Save As). */
  record Save() implements EditorMessage {}

  /** A new untitled document in a tab of its own, shown (⌘N, the title bar's +). */
  record New() implements EditorMessage {}

  /** Save the tab shown at a path typed in Save As's bar (⇧⌘S). */
  record SaveAsShow() implements EditorMessage {}

  /** Save As's path is now {@code text}. */
  record SaveAsTyped(String text) implements EditorMessage {
    public SaveAsTyped {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Save at the path typed. */
  record SaveAsConfirm() implements EditorMessage {}

  /** Close Save As's bar, saving nothing. */
  record SaveAsCancel() implements EditorMessage {}

  /**
   * {@code file} written: the text now on disk, or why not; its tab closes after when {@code
   * thenClose}.
   */
  record Written(Path file, Result<Rope> written, boolean thenClose) implements EditorMessage {}

  /** Close {@code file}'s tab, asking first when it has unsaved edits. */
  record Close(Path file) implements EditorMessage {}

  /** Close the tab shown (⌘W). */
  record CloseShown() implements EditorMessage {}

  /** Close every tab but {@code keep}'s, asking about those with unsaved edits. */
  record CloseOthers(Path keep) implements EditorMessage {}

  /**
   * Close the tabs left of {@code file}'s ({@code left}) or right of it, asking about those with
   * unsaved edits.
   */
  record CloseBeside(Path file, boolean left) implements EditorMessage {}

  /** Close every tab without unsaved edits. */
  record CloseSaved() implements EditorMessage {}

  /** Close every tab, asking about those with unsaved edits. */
  record CloseAll() implements EditorMessage {}

  /**
   * Copy the lines the shown editor's selection touches, without their common indentation and the
   * white space at their ends (Copy and Trim).
   */
  record CopyTrimmed() implements EditorMessage {}

  /** {@code lines} lines were put on the clipboard, or not. */
  record Copied(Result<Boolean> copied, long lines) implements EditorMessage {}

  /**
   * Wear the shown file, read as a TextMate or VS Code theme, as the syntax colours of every editor
   * (Use Tab's Theme for Syntax Colours); a file that is not one puts the look's colours back.
   */
  record UseSyntax() implements EditorMessage {}

  /** The answer to "save before closing?". */
  record Answer(Choice choice) implements EditorMessage {}

  /** {@code files}, open in text tabs, may have changed on disk: read them again. */
  record DiskChanged(Set<Path> files) implements EditorMessage {
    public DiskChanged {
      files = Set.copyOf(files);
    }
  }

  /** {@code file} read again after a change on disk: what it holds, empty when it is gone. */
  record Reread(Path file, Result<Optional<Contents>> contents) implements EditorMessage {}

  /** The answer to "{@code file} changed on disk while edited". */
  record Resolve(Path file, DiskChoice choice) implements EditorMessage {}

  /**
   * {@code from} was renamed {@code to} (a file, or a folder with the files under it): their tabs
   * follow, keeping their edits.
   */
  record Moved(Path from, Path to) implements EditorMessage {
    public Moved {
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(to, "to");
    }
  }

  /**
   * The {@code .editorconfig} properties of {@code file}, read to save it: the first step of a
   * save; its tab closes after when {@code thenClose}.
   */
  record Configured(Path file, Map<String, String> config, boolean thenClose)
      implements EditorMessage {
    public Configured {
      Objects.requireNonNull(file, "file");
      config = Map.copyOf(config);
    }
  }

  /**
   * {@code file}'s text as it was when the save asked for it ({@code before}), formatted, or empty
   * when nothing formats it: the second step of a save.
   */
  record Formatted(
      Path file,
      Rope before,
      Map<String, String> config,
      boolean thenClose,
      Result<Optional<Rope>> formatted)
      implements EditorMessage {
    public Formatted {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(before, "before");
      config = Map.copyOf(config);
    }
  }

  /**
   * The {@code .editorconfig} properties of {@code file}, just opened: its indent and line break.
   */
  record Shaped(Path file, Result<Map<String, String>> config) implements EditorMessage {}

  /**
   * Typing rested in {@code file} while it held {@code text}: write it as it is, if it still does.
   */
  record Autosave(Path file, Rope text) implements EditorMessage {
    public Autosave {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
    }
  }

  /** What the user may answer when a file with edits changed on disk. */
  enum DiskChoice {
    /** Take the disk's text; the edits are dropped. */
    RELOAD,
    /** Keep the edits; saving writes them over the disk's text. */
    KEEP
  }

  /** What the user may answer when closing a file with unsaved edits. */
  enum Choice {
    SAVE,
    DISCARD,
    CANCEL
  }
}
