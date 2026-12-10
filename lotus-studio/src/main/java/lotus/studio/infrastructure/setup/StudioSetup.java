package lotus.studio.infrastructure.setup;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.SetupStore;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;
import lotus.api.Result;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.infrastructure.StudioHome;

/**
 * Lotus Studio's agent setup on disk (ADR 0082): the store in Studio's folder, the switches, and
 * the MCP servers' files and secrets. The open folder's own files are read as the user's, as its
 * {@code .lotuspad/settings.json} is: the page lists them, and starting one is the agent's to
 * decide.
 *
 * <p>Engine (OOP shell): reads and writes the disk; call it off the UI thread.
 */
public final class StudioSetup {

  private final StudioHome home;
  private SetupStore store; // made on first use: picking the secret store reads the platform

  /** The setup kept in {@code home}, {@code ~/.lotus-studio}. */
  public StudioSetup(StudioHome home) {
    this.home = Objects.requireNonNull(home, "home");
  }

  private SetupStore store() {
    var made = store;
    if (made == null) {
      made = SetupStore.of(home.root());
      store = made;
    }
    return made;
  }

  /** Where secrets are kept, in the words the page shows. */
  public String where() {
    return store().secrets().where();
  }

  /** What the store holds for {@code root} (the settings folder when none is open). */
  public Snapshot read(Optional<Path> root) {
    return store().read(folder(root), true);
  }

  /**
   * {@code item} switched {@code on} for {@code target} (every target when empty, which clears it
   * instead) in the project's layer or the global one; the store as it is after.
   */
  public Snapshot write(
      Optional<Path> root,
      Item item,
      Optional<Target> target,
      Optional<Boolean> on,
      boolean project)
      throws IOException {
    var store = store();
    store.set(project ? Optional.of(folder(root)) : Optional.empty(), item, target, on);
    return store.read(folder(root), true);
  }

  /**
   * {@code draft}'s server written for {@code scope}: its secrets in the store under the scope's
   * namespace, then the server in the scope's file; the file written.
   */
  public Path save(Optional<Path> root, McpDraft draft, McpScope scope, Optional<String> replacing)
      throws IOException {
    var folder = folder(root);
    var namespace = scope.namespace(folder);
    var saving = draft.saving(namespace);
    var file = fileOf(folder, scope, draft.name().strip());
    ServerFiles.write(file, saving, store().secrets(), replacing.isPresent());
    return file;
  }

  /**
   * The MCP server {@code name} taken out of {@code scope}'s file, with the secrets that were its
   * own and that no server left refers to; the file it was in.
   */
  public Path remove(Optional<Path> root, String name, McpScope scope) throws IOException {
    var folder = folder(root);
    var file = ServerFiles.file(home.root(), folder, scope, name);
    ServerFiles.forget(home.root(), folder, scope, name, store().secrets());
    return file;
  }

  /**
   * {@code draft}'s server connected to as the agent would connect to it, its references resolved
   * in {@code scope}'s namespace; what it answered, or why not.
   */
  public McpProbe.Outcome probe(Optional<Path> root, McpDraft draft, McpScope scope) {
    var namespace = scope.namespace(folder(root));
    var server = draft.server();
    if (server instanceof Result.Err<McpServers.Server>(var why)) {
      return new McpProbe.Outcome.Failed(why, List.of());
    }
    var value = ((Result.Ok<McpServers.Server>) server).value();
    return switch (References.resolve(value, namespace, store().lookup())) {
      case References.Outcome.Ready(var ready) -> McpProbe.probe(ready, env(), McpProbe.TIMEOUT);
      case References.Outcome.Missing missing ->
          new McpProbe.Outcome.Failed(
              "Missing " + String.join(", ", missing.names()), java.util.List.of());
    };
  }

  private Path fileOf(Path folder, McpScope scope, String name) throws IOException {
    return scope == McpScope.PROJECT
        ? ServerFiles.file(home.root(), folder, scope, name)
        : scope.file(home.root(), folder);
  }

  private Path folder(Optional<Path> root) {
    return root.orElseGet(() -> home.root());
  }

  /** The variables a command is tried with: this process's own. */
  private static Map<String, String> env() {
    return System.getenv();
  }
}
