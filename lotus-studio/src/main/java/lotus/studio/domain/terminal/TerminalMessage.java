package lotus.studio.domain.terminal;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Drag;
import lotus.api.Result;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.studio.domain.Message;

/**
 * What happens in the terminal panel. {@link Started} and {@link Shown} come from the processes,
 * not the user, through the {@code Inbox}. Value types.
 */
public sealed interface TerminalMessage extends Message {

  /** Show or hide the panel (⌃`); shown with no tab, it starts a shell. */
  record Toggle() implements TerminalMessage {}

  /** A new shell in the open folder. */
  record NewShell() implements TerminalMessage {}

  /**
   * Start a shell in each of {@code folders} (empty: the home folder), as the window left them,
   * showing the one at place {@code shown}, the panel open when {@code open}; only while the panel
   * has no tab.
   */
  record Restore(List<Optional<Path>> folders, int shown, boolean open) implements TerminalMessage {
    public Restore {
      folders = List.copyOf(folders);
    }
  }

  /**
   * Run {@code line} through the user's login shell in a new tab named {@code title}, in {@code
   * folder}, or the open folder when none is named.
   */
  record Run(String title, String line, Optional<Path> folder) implements TerminalMessage {
    public Run {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(line, "line");
      Objects.requireNonNull(folder, "folder");
    }

    /** Run {@code line} in the open folder. */
    public Run(String title, String line) {
      this(title, line, Optional.empty());
    }
  }

  /** Show tab {@code id}. */
  record Pick(int id) implements TerminalMessage {}

  /** Close tab {@code id}, ending its program. */
  record Close(int id) implements TerminalMessage {}

  /** End tab {@code id}'s program, keeping its tab. */
  record Stop(int id) implements TerminalMessage {}

  /** Clear tab {@code id}'s screen and scrollback (Clear Terminal). */
  record Clear(int id) implements TerminalMessage {}

  /**
   * Copy tab {@code id}'s selection (⌘C); it stays selected unless {@code
   * terminal.keep_selection_on_copy} is off.
   */
  record Copy(int id) implements TerminalMessage {}

  /** Tab {@code id}'s program started, as {@code program} (its file's name). */
  record Started(int id, String program) implements TerminalMessage {
    public Started {
      Objects.requireNonNull(program, "program");
    }
  }

  /**
   * Tab {@code id}'s screen now, parsed off the UI thread, and the {@code replies} the terminal
   * owes its program (answers to DA, DSR).
   */
  record Shown(int id, Terminal terminal, String replies) implements TerminalMessage {
    public Shown {
      Objects.requireNonNull(terminal, "terminal");
      Objects.requireNonNull(replies, "replies");
    }
  }

  /** Tab {@code id}'s program ended, or could not be run. */
  record Ended(int id, Result<Exit> exit) implements TerminalMessage {}

  /** Bytes for tab {@code id}'s program, as text: a key's sequence. */
  record Input(int id, String text) implements TerminalMessage {}

  /** Text typed into tab {@code id}. */
  record Typed(int id, String text) implements TerminalMessage {}

  /** Text pasted into tab {@code id}. */
  record Pasted(int id, String text) implements TerminalMessage {}

  /** An input method composes {@code text} in tab {@code id} ({@code ""}: it stopped). */
  record Composed(int id, String text) implements TerminalMessage {}

  /** Tab {@code id}'s grid took the keyboard, or lost it. */
  record Focused(int id, boolean focused) implements TerminalMessage {}

  /** Tab {@code id}'s grid holds {@code columns} by {@code rows}. */
  record Sized(int id, int columns, int rows) implements TerminalMessage {}

  /**
   * Tab {@code id}'s grid kept the size it asked for a moment: only now is its program told, so a
   * panel dragged taller resizes a full-screen program once, not at every frame of the drag.
   */
  record SizeRested(int id, int columns, int rows) implements TerminalMessage {}

  /** The mouse on tab {@code id}'s grid. */
  record Mouse(int id, Cells.Mouse mouse) implements TerminalMessage {}

  /** Scroll tab {@code id} {@code rows} back (negative: forward). */
  record Scroll(int id, int rows) implements TerminalMessage {}

  /** A write to tab {@code id} finished. */
  record Wrote(int id, Result<Boolean> result) implements TerminalMessage {}

  /** A resize or a stop was done, or failed. */
  record Done(Result<Boolean> result) implements TerminalMessage {}

  /** The panel's top edge was dragged. */
  record Resize(Drag drag) implements TerminalMessage {}

  /**
   * Panel tab {@code id} dragged: dropped on another panel tab it takes that tab's place, on the
   * editor area it moves there (a pane's tab strip or middle, or an edge, which splits the pane);
   * the keys under the pointer say where, and while it moves the panel and the panes show where it
   * would land.
   */
  record DragTab(int id, Drag drag) implements TerminalMessage {
    public DragTab {
      java.util.Objects.requireNonNull(drag, "drag");
    }
  }

  /** Show terminal {@code id} in the editor area, in the focused pane, instead of the panel. */
  record ToEditor(int id) implements TerminalMessage {}

  /** Show terminal {@code id}, shown in the editor area, in the panel again, last and shown. */
  record ToPanel(int id) implements TerminalMessage {}
}
