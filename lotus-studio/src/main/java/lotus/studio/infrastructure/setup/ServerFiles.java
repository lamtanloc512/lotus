package lotus.studio.infrastructure.setup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import lotus.agent.AtomicFile;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.McpScope;
import lotus.studio.domain.setup.McpDraft;

/**
 * The MCP servers' files on disk: the one a server of a scope is written in, adding one, removing
 * one with the secrets that were its own, and writing a dialog's server with its secrets. Engine
 * (OOP shell): reads and writes the disk; call it off the UI thread.
 */
final class ServerFiles {

  private ServerFiles() {}

  /**
   * The file {@code name} is in for the project {@code root}: the scope's file, or, for a project,
   * the project's {@code .lotuspad/mcp.json} when only that one holds it.
   */
  static Path file(Path settings, Path root, McpScope scope, String name) throws IOException {
    var file = scope.file(settings, root);
    if (scope != McpScope.PROJECT || has(file, name)) {
      return file;
    }
    var own = root.toAbsolutePath().normalize().resolve(".lotuspad").resolve("mcp.json");
    return has(own, name) ? own : file;
  }

  /**
   * Every file of servers whose secrets are kept in the settings folder: the user's, each project's
   * local file, and this project's two.
   */
  static List<Path> all(Path settings, Path root) throws IOException {
    var out = new ArrayList<Path>();
    out.add(McpScope.USER.file(settings, root));
    var projects = settings.resolve("projects");
    if (Files.isDirectory(projects)) {
      try (var each = Files.list(projects)) {
        each.map(d -> d.resolve("mcp.json")).sorted().forEach(out::add);
      }
    }
    out.add(McpScope.PROJECT.file(settings, root));
    out.add(root.toAbsolutePath().normalize().resolve(".lotuspad").resolve("mcp.json"));
    return out;
  }

  /**
   * Writes {@code saving}: refuses a name {@code file} has already before anything else, puts the
   * secrets in {@code secrets}, then the server in {@code file}. When the file cannot be written,
   * each secret put is given back the value it had before, or taken out if it had none.
   */
  static void write(Path file, McpDraft.Saving saving, Secrets secrets, boolean replacing)
      throws IOException {
    var name = saving.file().name();
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    if (!replacing
        && McpServers.parseEither(text).servers().stream().anyMatch(s -> s.name().equals(name))) {
      throw new IOException("There is a server named " + name + " in " + file + " already");
    }
    var before = new LinkedHashMap<String, Optional<String>>();
    try {
      for (var e : saving.secrets().entrySet()) {
        var was = secrets.get(References.SERVICE, e.getKey());
        secrets.put(References.SERVICE, e.getKey(), e.getValue());
        before.put(e.getKey(), was);
      }
      add(file, saving.file());
    } catch (IOException | RuntimeException e) {
      for (var b : before.entrySet()) {
        try {
          if (b.getValue().isPresent()) {
            secrets.put(References.SERVICE, b.getKey(), b.getValue().get());
          } else {
            secrets.delete(References.SERVICE, b.getKey());
          }
        } catch (IOException x) {
          e.addSuppressed(x);
        }
      }
      throw e;
    }
  }

  /**
   * {@code server} added to the settings file {@code file}, or put in place of the one of its name;
   * every other member, the other servers' and the file's own, stays as it was.
   */
  static void add(Path file, McpServers.Server server) throws IOException {
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    var changed =
        McpServers.put(text, server)
            .orElseThrow(() ->
                new IOException(
                    file.getFileName()
                        + " is not a JSON object with an mcpServers object; fix it first"));
    AtomicFile.writeString(file, changed);
  }

  /**
   * Takes the server {@code name} out of {@code scope}'s file, then deletes from {@code secrets}
   * the secrets that were its own ({@link McpScope#namespace}) and that no server left refers to. A
   * secret of another server it referred to is never deleted.
   */
  static void forget(Path settings, Path root, McpScope scope, String name, Secrets secrets)
      throws IOException {
    var file = file(settings, root, scope, name);
    var namespace = scope.namespace(root);
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    var refs = new HashSet<String>();
    McpServers.parseEither(text).servers().stream()
        .filter(s -> s.name().equals(name))
        .forEach(s ->
            References.secrets(s).stream()
                .filter(secret -> namespace.owns(name, secret))
                .forEach(refs::add));
    remove(file, name);
    for (var f : all(settings, root)) {
      if (Files.isRegularFile(f)) {
        McpServers.parseEither(Files.readString(f))
            .servers()
            .forEach(s -> refs.removeAll(References.secrets(s)));
      }
    }
    for (var secret : refs) {
      secrets.delete(References.SERVICE, secret);
    }
  }

  /**
   * Takes the server {@code name} out of the settings file {@code file}, keeping all else it holds;
   * refuses a file it cannot read and a name it does not have.
   */
  static void remove(Path file, String name) throws IOException {
    if (!Files.isRegularFile(file)) {
      throw new IOException("There is no " + file.getFileName());
    }
    var text = Files.readString(file);
    if (McpServers.parseEither(text).servers().stream().noneMatch(s -> s.name().equals(name))) {
      throw new IOException("There is no server named " + name + " in " + file.getFileName());
    }
    var changed =
        McpServers.remove(text, name)
            .orElseThrow(() ->
                new IOException(
                    file.getFileName()
                        + " is not a JSON object with an mcpServers object; fix it first"));
    AtomicFile.writeString(file, changed);
  }

  private static boolean has(Path file, String name) throws IOException {
    return Files.isRegularFile(file)
        && McpServers.parseEither(Files.readString(file)).servers().stream()
            .anyMatch(s -> s.name().equals(name));
  }
}
