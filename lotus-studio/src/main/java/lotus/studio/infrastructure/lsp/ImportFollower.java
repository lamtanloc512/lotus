package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FollowImport;
import lotus.studio.domain.lsp.Followed;
import lotus.studio.domain.lsp.ImportPaths;
import lotus.studio.domain.lsp.LibraryPaths;

/**
 * Performs {@link FollowImport}: the definition at the place clicked (the entry of a package when
 * there are several, {@link ImportPaths#entry}); when the server gives none, the address its
 * document links give the path, a folder's first file that is on the disk ({@link
 * ImportPaths#files}); a file the path names that is not there is said missing.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ImportFollower implements Performer<FollowImport> {

  private final LanguagePort port;

  @Inject
  public ImportFollower(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FollowImport> performs() {
    return FollowImport.class;
  }

  @Override
  public Followed perform(FollowImport r) throws Exception {
    if (port.language(r.file()).isEmpty()) {
      return Followed.NOWHERE;
    }
    var places = port.definition(r.file(), r.at());
    if (!places.isEmpty()) {
      var one = ImportPaths.entry(places, r.path()).orElseThrow();
      if (!LibraryPaths.holds(one.file()) && !Files.exists(one.file())) {
        return onDisk(one.file().toUri().toString());
      }
      return new Followed(List.of(one), Optional.empty(), Optional.empty());
    }
    for (var link : port.links(r.file())) {
      if (link.holds(r.at())) {
        return onDisk(link.target());
      }
    }
    return Followed.NOWHERE;
  }

  /**
   * Where a link to {@code target} leads: a {@code file:} address to the first of the files it may
   * mean that is on the disk, or missing when none is; any other address as it is.
   */
  static Followed onDisk(String target) {
    Path path;
    try {
      var uri = new URI(target.strip());
      if (!"file".equalsIgnoreCase(uri.getScheme())) {
        return new Followed(List.of(), Optional.of(target), Optional.empty());
      }
      path = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
    } catch (URISyntaxException | RuntimeException e) {
      return new Followed(List.of(), Optional.of(target), Optional.empty());
    }
    for (var f : ImportPaths.files(path)) {
      if (Files.isRegularFile(f)) {
        return new Followed(List.of(), Optional.of(f.toUri().toString()), Optional.empty());
      }
    }
    return new Followed(List.of(), Optional.empty(), Optional.of(path));
  }
}
