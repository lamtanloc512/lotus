package lotus.agent.scope;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * What the language servers say of a file, for the agent: its problems as lines such as {@code 12:5
 * error: cannot find symbol (javac)}. Lotuspad supplies it from its language servers; the agent's
 * {@code diagnostics} tool asks it, and every edit's result carries its answer. A port:
 * implementations block.
 */
@FunctionalInterface
public interface Checks {

  /**
   * The problems of {@code file} (absolute) with {@code text}; empty when no server serves the
   * file.
   *
   * @param launch start the file's server when it is not running yet (slow), or answer only if it
   *     runs
   */
  Optional<List<String>> problems(Path file, String text, boolean launch);

  /** No servers: nothing is known. */
  Checks NONE = (file, text, launch) -> Optional.empty();
}
