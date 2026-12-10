package lotus.studio.domain.terminal;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.core.vt.TermCells;
import lotus.core.vt.Terminal;

/**
 * One terminal of the panel: an interactive shell, or a command line (a task) run by the user's
 * login shell. Value type; its screen is the pure {@link Terminal} the program's output was parsed
 * into, which keeps a bounded scrollback.
 *
 * <p>Law: {@code scroll} is within {@code [0, TermCells.maxScroll(term.screen())]}.
 *
 * @param id the tab's number, for messages; never reused in one panel
 * @param title its name: the shell's, the task's, or what the program sets (OSC 0 and 2)
 * @param folder where it started; empty for the home folder
 * @param line the command line it runs; empty for an interactive shell, which closes its tab when
 *     it ends well
 * @param term the parser and screen
 * @param scroll rows back into the scrollback, 0 at the bottom
 * @param wheel the part of a wheel line not yet scrolled
 * @param status running or ended
 * @param outbox input waiting to be written
 * @param writing whether a write is under way
 * @param asked the size the grid last asked for
 * @param preedit what an input method is composing, shown at the cursor until it commits
 * @param unseen whether the program printed since the tab was last shown
 * @param focused whether its grid has the keyboard (else its cursor is an outline)
 * @param selection the cells selected with the mouse, or nothing
 */
public record TermTab(
    int id,
    String title,
    Optional<Path> folder,
    Optional<String> line,
    Terminal term,
    int scroll,
    float wheel,
    TermStatus status,
    String outbox,
    boolean writing,
    TermSize asked,
    String preedit,
    boolean unseen,
    boolean focused,
    Optional<TermCells.Selection> selection) {

  public TermTab {
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(line, "line");
    Objects.requireNonNull(term, "term");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(outbox, "outbox");
    Objects.requireNonNull(asked, "asked");
    Objects.requireNonNull(preedit, "preedit");
    Objects.requireNonNull(selection, "selection");
    scroll = Math.clamp(scroll, 0, TermCells.maxScroll(term.screen()));
  }

  /** A tab with nothing selected. */
  public TermTab(
      int id,
      String title,
      Optional<Path> folder,
      Optional<String> line,
      Terminal term,
      int scroll,
      float wheel,
      TermStatus status,
      String outbox,
      boolean writing,
      TermSize asked,
      String preedit,
      boolean unseen,
      boolean focused) {
    this(
        id,
        title,
        folder,
        line,
        term,
        scroll,
        wheel,
        status,
        outbox,
        writing,
        asked,
        preedit,
        unseen,
        focused,
        Optional.empty());
  }

  /** A new tab, running, on {@code blank}, focused. */
  public static TermTab started(
      int id, String title, Optional<Path> folder, Optional<String> line, Terminal blank) {
    return new TermTab(
        id,
        title,
        folder,
        line,
        blank,
        0,
        0,
        new TermStatus.Running(),
        "",
        false,
        TermSize.FIRST,
        "",
        false,
        true,
        Optional.empty());
  }

  /** Whether it runs an interactive shell. */
  public boolean shell() {
    return line.isEmpty();
  }

  /** Whether its program runs. */
  public boolean running() {
    return status instanceof TermStatus.Running;
  }

  public TermTab term(Terminal t) {
    return new TermTab(
        id, title, folder, line, t, scroll, wheel, status, outbox, writing, asked, preedit, unseen,
        focused, selection);
  }

  public TermTab title(String t) {
    return new TermTab(
        id, t, folder, line, term, scroll, wheel, status, outbox, writing, asked, preedit, unseen,
        focused, selection);
  }

  /** Scrolled {@code s} rows back (clamped), {@code w} of a wheel line kept. */
  public TermTab scrolled(int s, float w) {
    return new TermTab(
        id, title, folder, line, term, s, w, status, outbox, writing, asked, preedit, unseen,
        focused, selection);
  }

  public TermTab status(TermStatus s) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, s, outbox, writing, asked, preedit, unseen,
        focused, selection);
  }

  public TermTab outbox(String o, boolean w) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, o, w, asked, preedit, unseen, focused,
        selection);
  }

  public TermTab asked(TermSize size) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, outbox, writing, size, preedit,
        unseen, focused, selection);
  }

  public TermTab preedit(String text) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, outbox, writing, asked, text, unseen,
        focused, selection);
  }

  public TermTab unseen(boolean u) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, outbox, writing, asked, preedit, u,
        focused, selection);
  }

  public TermTab focused(boolean f) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, outbox, writing, asked, preedit,
        unseen, f, selection);
  }

  /** With {@code s} selected, or nothing. */
  public TermTab selection(Optional<TermCells.Selection> s) {
    return new TermTab(
        id, title, folder, line, term, scroll, wheel, status, outbox, writing, asked, preedit,
        unseen, focused, s);
  }
}
