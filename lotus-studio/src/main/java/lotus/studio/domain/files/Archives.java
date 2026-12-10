package lotus.studio.domain.files;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;

/**
 * Libraries' archives read as folders (ADR 0100), as names: which files are archives, which paths
 * are of an archive rather than of the disk, and the type an entry holds. Pure functions of the
 * path; the archives are opened by the infrastructure.
 *
 * <p>Laws ({@code ArchivesLawsTest}): {@link #named} goes by the file's name alone, regardless of
 * case; {@link #type} of {@code a/b/C.java} and {@code a/b/C$D.class} is {@code a.b.C}, and nothing
 * for another file or a package's or module's own file.
 */
public final class Archives {

  private Archives() {}

  /**
   * Whether {@code path} names an archive a library is kept in: a {@code .jar} or a {@code .zip}.
   */
  public static boolean named(Path path) {
    var name = path.getFileName();
    if (name == null) {
      return false;
    }
    var s = name.toString().toLowerCase(Locale.ROOT);
    return s.length() > 4 && (s.endsWith(".jar") || s.endsWith(".zip"));
  }

  /**
   * Whether {@code path} is a path of an archive read as a folder (a JDK's sources, a library's
   * jar), not of the disk. Such a path is read, never changed, watched or told to a server.
   */
  public static boolean holds(Path path) {
    return path.getFileSystem() != FileSystems.getDefault();
  }

  /**
   * The type an entry of a library's archive holds: {@code com.google.gson.Gson} for {@code
   * /com/google/gson/Gson.java} or {@code /com/google/gson/Gson$1.class}. None for any other file,
   * and for {@code package-info} and {@code module-info}.
   */
  public static Optional<String> type(Path entry) {
    var file = entry.getFileName();
    if (file == null) {
      return Optional.empty();
    }
    var name = file.toString();
    int dot = name.lastIndexOf('.');
    if (dot <= 0) {
      return Optional.empty();
    }
    var ext = name.substring(dot);
    if (!ext.equals(".java") && !ext.equals(".class")) {
      return Optional.empty();
    }
    var simple = name.substring(0, dot);
    int inner = simple.indexOf('$');
    if (inner == 0) {
      return Optional.empty();
    }
    if (inner > 0) {
      simple = simple.substring(0, inner);
    }
    if (simple.equals("package-info") || simple.equals("module-info")) {
      return Optional.empty();
    }
    var parts = new ArrayList<String>();
    for (int i = 0; i < entry.getNameCount() - 1; i++) {
      var p = entry.getName(i).toString();
      if (p.equals("META-INF")) {
        return Optional.empty();
      }
      parts.add(p);
    }
    parts.add(simple);
    return Optional.of(String.join(".", parts));
  }

  /**
   * The type a file of a JDK's sources holds: {@code java.lang.String} for {@code
   * /java.base/java/lang/String.java}, the first folder being the module.
   */
  public static Optional<String> jdkType(Path entry) {
    int n = entry.getNameCount();
    if (n < 2) {
      return Optional.empty();
    }
    var name = entry.getFileName().toString();
    if (!name.endsWith(".java")) {
      return Optional.empty();
    }
    var parts = new ArrayList<String>();
    for (int i = 1; i < n - 1; i++) {
      parts.add(entry.getName(i).toString());
    }
    parts.add(name.substring(0, name.length() - ".java".length()));
    return Optional.of(String.join(".", parts));
  }
}
