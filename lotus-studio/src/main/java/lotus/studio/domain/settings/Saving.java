package lotus.studio.domain.settings;

/**
 * What a save does besides writing the text, and what quitting keeps. Value type.
 *
 * @param trim a save takes the spaces and tabs off the ends of lines
 * @param finalNewline a save ends a text that is not empty with a line break
 * @param format a save has the file's language server format it first; until a language server runs
 *     (roadmap step 15) the switch is kept and a save goes on without it
 * @param autosave a file is saved as it is a moment after typing rests in it
 * @param hotExit quitting keeps the unsaved files and the next launch on the folder opens them
 *     again, instead of asking first
 * @param restore the next launch on a folder brings back its tabs, carets, scroll and panels
 */
public record Saving(
    boolean trim,
    boolean finalNewline,
    boolean format,
    boolean autosave,
    boolean hotExit,
    boolean restore) {

  /** Nothing done to the text; unsaved files kept on quit; the workspace restored. */
  public static final Saving DEFAULT = new Saving(false, false, false, false, true, true);

  public Saving trim(boolean on) {
    return new Saving(on, finalNewline, format, autosave, hotExit, restore);
  }

  public Saving finalNewline(boolean on) {
    return new Saving(trim, on, format, autosave, hotExit, restore);
  }

  public Saving format(boolean on) {
    return new Saving(trim, finalNewline, on, autosave, hotExit, restore);
  }

  public Saving autosave(boolean on) {
    return new Saving(trim, finalNewline, format, on, hotExit, restore);
  }

  public Saving hotExit(boolean on) {
    return new Saving(trim, finalNewline, format, autosave, on, restore);
  }

  public Saving restore(boolean on) {
    return new Saving(trim, finalNewline, format, autosave, hotExit, on);
  }
}
