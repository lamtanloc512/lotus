package lotus.studio.application.window;

import lotus.studio.application.Request;

/**
 * What the title bar's caption buttons ask of the window itself, where the system gives the window
 * no decorations to ask it of (Linux): minimize it, or maximize it and restore it again. Answers
 * {@code true}. Value types.
 */
public sealed interface WindowControl extends Request<Boolean> {

  /** Minimize the window. */
  record Minimize() implements WindowControl {}

  /** Maximize the window, or restore it when it already is maximized. */
  record Maximize() implements WindowControl {}
}
