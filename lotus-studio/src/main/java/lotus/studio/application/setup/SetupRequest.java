package lotus.studio.application.setup;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;
import lotus.studio.application.Request;
import lotus.studio.domain.setup.McpDraft;

/**
 * What Settings › Skills &amp; MCP asks of the disk: the store read, a switch written, an MCP
 * server saved or removed, a server tried as the agent would try it, and where secrets are kept.
 * Each answers what its type says; {@code root} is the open folder, empty when there is none. Value
 * types.
 *
 * @param <T> what it answers
 */
public sealed interface SetupRequest<T> extends Request<T> {

  /** What the store holds for {@code root}, and how it is switched; fails with why not. */
  record Read(Optional<Path> root) implements SetupRequest<Snapshot> {
    public Read {
      Objects.requireNonNull(root, "root");
    }
  }

  /**
   * {@code item} switched {@code on} for {@code target} (every target when empty, which clears it
   * instead) in the project's layer ({@code project}) or the global one; the store as it is after.
   */
  record WriteSwitch(
      Optional<Path> root,
      Item item,
      Optional<Target> target,
      Optional<Boolean> on,
      boolean project)
      implements SetupRequest<Snapshot> {
    public WriteSwitch {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(on, "on");
    }
  }

  /**
   * {@code draft} written for {@code scope}: its secrets to the secret store, then the server in
   * the scope's file. Answers the file written, or why not. When {@code replacing} names a server,
   * the dialog edits it, so its name being taken already is not a refusal.
   */
  record SaveServer(Optional<Path> root, McpDraft draft, McpScope scope, Optional<String> replacing)
      implements SetupRequest<Path> {
    public SaveServer {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(scope, "scope");
      Objects.requireNonNull(replacing, "replacing");
    }
  }

  /**
   * The MCP server {@code name} taken out of {@code scope}'s file, with the secrets that were its
   * own and that nothing left refers to. Answers the file it was in, or why not.
   */
  record RemoveServer(Optional<Path> root, String name, McpScope scope)
      implements SetupRequest<Path> {
    public RemoveServer {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(scope, "scope");
    }
  }

  /**
   * {@code draft}'s server connected to as the agent would connect to it, its references resolved
   * in {@code scope}'s namespace.
   */
  record ProbeServer(Optional<Path> root, McpDraft draft, McpScope scope)
      implements SetupRequest<McpProbe.Outcome> {
    public ProbeServer {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(scope, "scope");
    }
  }

  /** Where secrets are kept, in the words the page shows. */
  record SecretsPlace() implements SetupRequest<String> {}
}
