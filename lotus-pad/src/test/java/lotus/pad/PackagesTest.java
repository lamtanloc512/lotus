package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Lotuspad's packages keep their law (ADR 0089): the root package {@code lotus.pad} holds the
 * Model-Update-View core, and its subpackages are libraries it uses. No subpackage names a type of
 * the root package, by an import, in its code, in a fully qualified name or in a link of its
 * documentation; and the subpackages' imports of each other have no cycle.
 */
class PackagesTest {

  private static final Path SOURCES = Path.of("src/main/java/lotus/pad");

  private static final Pattern NESTED =
      Pattern.compile("\\b(?:record|class|interface|enum)\\s+([A-Z]\\w*)");
  private static final Pattern IMPORTED =
      Pattern.compile("^import (?:static )?[\\w.]*\\.(\\w+);", Pattern.MULTILINE);
  private static final Pattern WORD = Pattern.compile("(?<![\\w.])([A-Z]\\w*)");
  private static final Pattern LINK = Pattern.compile("(?:\\{@link(?:plain)?|@see)\\s+([A-Z]\\w*)");
  private static final Pattern SUBPACKAGE_IMPORT =
      Pattern.compile("^import (?:static )?lotus\\.pad\\.([a-z]\\w*)\\.", Pattern.MULTILINE);

  @Test
  void noSubpackageNamesATypeOfTheRootPackage() {
    var root = rootTypes();
    var found = new ArrayList<String>();
    for (var file : subpackageFiles()) {
      var text = read(file);
      var where = SOURCES.relativize(file).toString();
      if (Pattern.compile("^import (?:static )?lotus\\.pad\\.[A-Z]", Pattern.MULTILINE)
          .matcher(text)
          .find()) {
        found.add(where + ": imports the root package");
      }
      if (Pattern.compile("\\blotus\\.pad\\.[A-Z]").matcher(text).find()) {
        found.add(where + ": names a root type in full");
      }
      var code = code(text);
      var own = new HashSet<String>();
      NESTED.matcher(code).results().forEach(r -> own.add(r.group(1)));
      IMPORTED.matcher(text).results().forEach(r -> own.add(r.group(1)));
      var named = new TreeSet<String>();
      WORD.matcher(code.replaceAll("(?m)^import [^\\n]*;", ""))
          .results()
          .map(r -> r.group(1))
          .filter(root::contains)
          .filter(n -> !own.contains(n))
          .forEach(named::add);
      LINK.matcher(text)
          .results()
          .map(r -> r.group(1))
          .filter(root::contains)
          .filter(n -> !own.contains(n))
          .forEach(named::add);
      if (!named.isEmpty()) {
        found.add(where + ": " + String.join(", ", named));
      }
    }
    assertThat(found).isEmpty();
  }

  @Test
  void theSubpackagesDependOnEachOtherWithoutACycle() {
    var uses = new TreeMap<String, Set<String>>();
    for (var file : subpackageFiles()) {
      var own = SOURCES.relativize(file).getName(0).toString();
      var used = uses.computeIfAbsent(own, p -> new TreeSet<>());
      SUBPACKAGE_IMPORT.matcher(read(file)).results().map(r -> r.group(1)).forEach(used::add);
      used.remove(own);
    }
    assertThat(uses).isNotEmpty();
    var cycles = new ArrayList<List<String>>();
    for (var start : uses.keySet()) {
      cycle(start, uses, new LinkedHashSet<>()).ifPresent(cycles::add);
    }
    assertThat(cycles).isEmpty();
  }

  private static Optional<List<String>> cycle(
      String at, Map<String, Set<String>> uses, LinkedHashSet<String> path) {
    if (path.contains(at)) {
      var trail = new ArrayList<>(path);
      trail.add(at);
      return Optional.of(trail.subList(trail.indexOf(at), trail.size()));
    }
    path.add(at);
    for (var next : uses.getOrDefault(at, Set.of())) {
      var found = cycle(next, uses, path);
      if (found.isPresent()) {
        return found;
      }
    }
    path.remove(at);
    return Optional.empty();
  }

  private static Set<String> rootTypes() {
    try (var files = Files.list(SOURCES)) {
      return files
          .map(f -> f.getFileName().toString())
          .filter(n -> n.endsWith(".java"))
          .map(n -> n.substring(0, n.length() - ".java".length()))
          .collect(Collectors.toSet());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static List<Path> subpackageFiles() {
    try (var files = Files.walk(SOURCES)) {
      return files
          .filter(f -> f.toString().endsWith(".java"))
          .filter(f -> SOURCES.relativize(f).getNameCount() > 1)
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String read(Path file) {
    try {
      return Files.readString(file);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String code(String text) {
    return text.replaceAll("(?s)\"\"\".*?\"\"\"", "\"\"")
        .replaceAll("(?s)/\\*.*?\\*/", " ")
        .replaceAll("//[^\\n]*", " ")
        .replaceAll("\"(\\\\.|[^\"\\\\\\n])*\"", "\"\"")
        .replaceAll("'(\\\\.|[^'\\\\\\n])*'", "''");
  }
}
