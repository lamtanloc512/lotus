package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.files.PeekFolder;
import lotus.studio.domain.files.Builds;
import lotus.studio.domain.files.Builds.Root;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.Peek;
import lotus.studio.domain.files.ProjectTree;

/**
 * Looks one level into a listed folder (ADR 0091): a build file in each subfolder, the folder's own
 * pom or Gradle settings for its name and declared roots, and under a source root the listings down
 * each subfolder's chain of single folders, at most {@link #LISTINGS} listings a look and {@link
 * ProjectTree#CHAIN} deep. Performs {@link PeekFolder}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class FolderPeek implements Performer<PeekFolder> {

  /** The most folders one look lists down chains, so a wide package costs a bound. */
  static final int LISTINGS = 2_000;

  /** The most of a build file that is read. */
  private static final int BUILD_FILE = 256 * 1024;

  @Override
  public Class<PeekFolder> performs() {
    return PeekFolder.class;
  }

  @Override
  public Peek perform(PeekFolder request) {
    var folder = request.folder();
    var entries = request.entries();
    var names = new HashSet<String>();
    for (var e : entries) {
      names.add(e.name());
    }
    boolean build = Builds.module(names);
    Optional<String> name = Optional.empty();
    var declared = new LinkedHashMap<Path, Root>();
    if (names.contains("pom.xml")) {
      var pom = head(folder.resolve("pom.xml"));
      name = pom.flatMap(Builds::mavenName);
      pom.map(Builds::mavenRoots)
          .orElse(Map.of())
          .forEach((d, r) -> declared.put(folder.resolve(d).normalize(), r));
    }
    for (var s : Builds.SETTINGS_FILES) {
      if (name.isEmpty() && names.contains(s)) {
        name = head(folder.resolve(s)).flatMap(Builds::gradleName);
      }
    }
    var modules = new HashSet<Path>();
    var chains = new HashMap<Path, List<Entry>>();
    int budget = LISTINGS;
    for (var e : entries) {
      if (!e.folder()) {
        continue;
      }
      for (var f : Builds.MODULE_FILES) {
        if (Files.isRegularFile(e.path().resolve(f))) {
          modules.add(e.path());
          break;
        }
      }
      if (!request.compacts() || Builds.conventional(e.path()).isPresent()) {
        continue;
      }
      var at = e.path();
      for (int depth = 0; depth < ProjectTree.CHAIN && budget > 0; depth++) {
        List<Entry> listed;
        try {
          listed = FolderList.list(at);
        } catch (IOException err) {
          break;
        }
        budget--;
        chains.put(at, listed);
        if (listed.size() != 1 || !listed.getFirst().folder()) {
          break;
        }
        at = listed.getFirst().path();
      }
    }
    return new Peek(build, name, declared, modules, chains);
  }

  private static Optional<String> head(Path file) {
    try (var in = Files.newInputStream(file)) {
      return Optional.of(new String(in.readNBytes(BUILD_FILE), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return Optional.empty();
    }
  }
}
