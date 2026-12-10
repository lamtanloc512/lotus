package lotus.studio.infrastructure.git;

import jakarta.inject.Singleton;
import lotus.git.GitCli;
import lotus.git.GitPort;

/**
 * The one git command line every git performer runs through: one instance, so writes to a
 * repository run one at a time ({@link GitCli} holds a lock per repository) and reads take no lock.
 * Without git installed it is {@link GitPort#NONE}, and no folder is a repository.
 *
 * <p>Engine (OOP shell): thread-safe; any command's thread may call it.
 */
@Singleton
public final class Gits {

  private final GitPort port;

  public Gits() {
    var cli = GitCli.onPath();
    this.port = cli.available() ? cli : GitPort.NONE;
  }

  /** The git the performers run. */
  public GitPort port() {
    return port;
  }
}
