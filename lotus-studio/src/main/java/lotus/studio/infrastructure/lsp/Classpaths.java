package lotus.studio.infrastructure.lsp;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * A Java project's resolved class path as its Java server tells it (ADR 0100): the answers of
 * {@code java.project.getAll} (the address of each project the server imported, one per Maven or
 * Gradle module) and {@code java.project.getClasspaths} (each project's entries: jars and the
 * output folders of the modules it uses, for the {@code test} scope, which holds the others). Pure:
 * the shell, {@link LspClients#classpath}, asks.
 *
 * <p>Laws ({@code ClasspathsLawsTest}): {@link #projects} keeps exactly the projects inside the
 * folder, in their order; {@link #entries} keeps each string of {@code classpaths} and {@code
 * modulepaths} once, in order; {@link #union} keeps each entry once, the first project's first;
 * every text gives an answer.
 */
public final class Classpaths {

  private Classpaths() {}

  /** What {@code java.project.getAll} is called. */
  public static final String ALL = "java.project.getAll";

  /** What {@code java.project.getClasspaths} is called. */
  public static final String CLASSPATHS = "java.project.getClasspaths";

  /** The options {@link #CLASSPATHS} is asked with: the test scope, which holds the runtime one. */
  public static final String SCOPE = "{\"scope\":\"test\"}";

  /**
   * The addresses of the projects of {@code getAll}, a JSON array of {@code file:} addresses, that
   * are {@code folder} or inside it.
   */
  public static List<String> projects(String getAll, Path folder) {
    var out = new ArrayList<String>();
    var array = parse(getAll).filter(JsonElement::isJsonArray).map(JsonElement::getAsJsonArray);
    if (array.isEmpty()) {
      return List.of();
    }
    for (var e : array.get()) {
      if (!e.isJsonPrimitive()) {
        continue;
      }
      var uri = e.getAsString();
      if (path(uri).filter(p -> p.startsWith(folder)).isPresent()) {
        out.add(uri);
      }
    }
    return List.copyOf(out);
  }

  /**
   * The entries of one project's {@code getClasspaths} answer, a JSON object with {@code
   * classpaths} and {@code modulepaths} arrays of paths.
   */
  public static List<String> entries(String getClasspaths) {
    var object =
        parse(getClasspaths).filter(JsonElement::isJsonObject).map(JsonElement::getAsJsonObject);
    if (object.isEmpty()) {
      return List.of();
    }
    var out = new LinkedHashSet<String>();
    for (var key : List.of("classpaths", "modulepaths")) {
      var a = object.get().get(key);
      if (a == null || !a.isJsonArray()) {
        continue;
      }
      for (var e : a.getAsJsonArray()) {
        if (e.isJsonPrimitive()) {
          out.add(e.getAsString());
        }
      }
    }
    return List.copyOf(out);
  }

  /** Each entry of {@code each} once, in the order first named. */
  public static List<String> union(List<List<String>> each) {
    var out = new LinkedHashSet<String>();
    each.forEach(out::addAll);
    return List.copyOf(out);
  }

  /** The folder a {@code file:} address names; none for another address. */
  static Optional<Path> path(String uri) {
    try {
      var u = URI.create(uri);
      return "file".equals(u.getScheme()) ? Optional.of(Path.of(u).normalize()) : Optional.empty();
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private static Optional<JsonElement> parse(String json) {
    try {
      return Optional.ofNullable(JsonParser.parseString(json));
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }
}
