package lotus.studio.infrastructure.lsp;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FindPackage;

/**
 * Looks for a package's folder in the JDK's sources: lists the modules at the sources' root and
 * asks {@link JdkSources#folder} for the first that holds it. Performs {@link FindPackage}.
 *
 * <p>Engine (OOP shell): reads the archive's file system; holds nothing.
 */
@Singleton
public final class PackageFinder implements Performer<FindPackage> {

  @Override
  public Class<FindPackage> performs() {
    return FindPackage.class;
  }

  @Override
  public Optional<Path> perform(FindPackage request) throws IOException {
    try (var list = Files.list(request.zip())) {
      var modules = list.filter(Files::isDirectory).sorted().toList();
      return JdkSources.folder(request.zip(), modules, request.name(), Files::isDirectory);
    }
  }
}
