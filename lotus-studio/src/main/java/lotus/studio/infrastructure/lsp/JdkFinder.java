package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.nio.file.Files;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.files.FindJdk;
import lotus.studio.domain.files.Jdk;

/**
 * Performs {@link FindJdk}: the JDK the Java server compiles against is where the source of {@code
 * java.lang.Object} it gives came from ({@link JdkSources#home}); its {@code lib/src.zip} is opened
 * once as a read-only folder ({@link JdkSources#open}).
 *
 * <p>Engine (OOP shell): blocks; the port is thread-safe.
 */
@Singleton
public final class JdkFinder implements Performer<FindJdk> {

  private final LanguagePort port;

  @Inject
  public JdkFinder(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FindJdk> performs() {
    return FindJdk.class;
  }

  @Override
  public Optional<Jdk> perform(FindJdk request) throws Exception {
    var object = port.typeSource(request.root(), "java.lang.Object");
    if (object.isEmpty()) {
      return Optional.empty();
    }
    var origin = object.get().resolveSibling(Library.ORIGIN);
    if (!Files.isRegularFile(origin)) {
      return Optional.empty();
    }
    var home = JdkSources.home(Files.readString(origin).strip());
    if (home.isEmpty()) {
      return Optional.empty();
    }
    return JdkSources.open(home.get()).map(r -> new Jdk(r.zip(), r.label()));
  }
}
