package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.studio.application.Performer;
import lotus.studio.application.git.ReadStatus;
import lotus.studio.domain.git.Repo;

/**
 * Performs {@link ReadStatus}: one {@code git status} of the repository the folder is in, ignored
 * files included, its remote, and the git folders to follow.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class StatusReader implements Performer<ReadStatus> {

  private final Gits gits;

  @Inject
  public StatusReader(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReadStatus> performs() {
    return ReadStatus.class;
  }

  @Override
  public Optional<Repo> perform(ReadStatus request) throws IOException {
    var git = gits.port();
    var folder = request.folder();
    var root = git.root(folder);
    if (root.isEmpty()) {
      return Optional.empty();
    }
    var status = git.status(root.get(), true);
    var origin = remote(git, root.get());
    var realRoot = root.get().toRealPath();
    var inside = realRoot.relativize(folder.toRealPath());
    var top = folder.toAbsolutePath().normalize();
    for (int i = inside.toString().isEmpty() ? 0 : inside.getNameCount();
        i > 0 && top.getParent() != null;
        i--) {
      top = top.getParent();
    }
    return Optional.of(Repo.of(top, status, gitFolders(realRoot), origin));
  }

  private static Optional<Git.Remote> remote(GitPort git, Path root) {
    try {
      return Git.origin(git.remotes(root));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /**
   * Where git writes HEAD, the index and the current branch's ref: {@code .git}, or what a linked
   * worktree's points at.
   */
  static List<Path> gitFolders(Path top) throws IOException {
    var dot = top.resolve(".git");
    Path dir = dot;
    if (Files.isRegularFile(dot)) {
      var pointer = Files.readString(dot).strip();
      if (!pointer.startsWith("gitdir:")) {
        return List.of();
      }
      dir = top.resolve(pointer.substring("gitdir:".length()).strip()).normalize();
    }
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    var out = new ArrayList<Path>();
    out.add(dir);
    var heads = dir.resolve("refs").resolve("heads");
    if (Files.isDirectory(heads)) {
      out.add(heads);
    }
    return out;
  }
}
