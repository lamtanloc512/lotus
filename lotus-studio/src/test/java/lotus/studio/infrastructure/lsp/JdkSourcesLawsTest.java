package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Which package a line names at a column, which type a source holds, and where a jdtls address's
 * JDK is.
 */
class JdkSourcesLawsTest {

  @Provide
  Arbitrary<List<String>> packages() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMinSize(1)
        .ofMaxSize(4);
  }

  @Provide
  Arbitrary<String> types() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .map(s -> Character.toUpperCase(s.charAt(0)) + s.substring(1));
  }

  /** The column of each character of segment {@code i} of {@code name} placed at {@code from}. */
  private static List<Integer> columns(List<String> segments, int i, int from) {
    int start = from;
    for (int j = 0; j < i; j++) {
      start += segments.get(j).length() + 1;
    }
    int s = start;
    return IntStream.range(s, s + segments.get(i).length()).boxed().toList();
  }

  @Property(tries = 300)
  void aDeclaredPackageIsNamedUpToTheSegmentClicked(@ForAll("packages") List<String> segments) {
    var line = "package " + String.join(".", segments) + ";";
    for (int i = 0; i < segments.size(); i++) {
      for (int column : columns(segments, i, "package ".length())) {
        assertThat(JdkSources.packageAt(line, column))
            .contains(String.join(".", segments.subList(0, i + 1)));
      }
    }
    assertThat(JdkSources.packageAt(line, 2)).isEmpty();
    assertThat(JdkSources.packageAt(line, line.length() - 1)).isEmpty();
  }

  @Property(tries = 300)
  void anImportNamesItsPackagesAndLeavesItsTypeToTheDefinition(
      @ForAll("packages") List<String> segments,
      @ForAll("types") String type,
      @ForAll boolean statics) {
    var head = "import " + (statics ? "static " : "");
    var all = new ArrayList<>(segments);
    all.add(type);
    if (statics) {
      all.add("member");
    }
    var line = head + String.join(".", all) + ";";
    for (int i = 0; i < segments.size(); i++) {
      for (int column : columns(all, i, head.length())) {
        assertThat(JdkSources.packageAt(line, column))
            .contains(String.join(".", segments.subList(0, i + 1)));
      }
    }
    for (int i = segments.size(); i < all.size(); i++) {
      for (int column : columns(all, i, head.length())) {
        assertThat(JdkSources.packageAt(line, column)).isEmpty();
      }
    }
  }

  @Property(tries = 200)
  void aLineOfAnotherKindNamesNoPackage(
      @ForAll("packages") List<String> segments, @ForAll int column) {
    var line = "var x = " + String.join(".", segments) + ";";
    assertThat(JdkSources.packageAt(line, Math.floorMod(column, line.length() + 1))).isEmpty();
  }

  @Property(tries = 200)
  void aSourcesFileIsItsPackageAndType(
      @ForAll("packages") List<String> segments, @ForAll("types") String type) {
    var entry = Path.of("/java.base", segments.toArray(String[]::new)).resolve(type + ".java");
    assertThat(JdkSources.type(entry)).contains(String.join(".", segments) + "." + type);
  }

  @Property(tries = 200)
  void aJdtlsAddressReadsBackItsJdk(@ForAll("packages") List<String> folders) {
    var home = FileSystems.getDefault().getPath(FileSystems.getDefault().getSeparator());
    for (var folder : folders) {
      home = home.resolve(folder);
    }
    var uri =
        "jdt://contents/java.base/java.lang/Object.java?=app-app/"
            + home.toString().replace("/", "%5C/")
            + "%5C/lib%5C/jrt-fs.jar%60java.base=/javadoc_location=/https:%5C/%5C/docs.oracle.com%5C/";
    assertThat(JdkSources.home(uri)).contains(home);
  }

  @Example
  void examples() {
    assertThat(JdkSources.packageAt("import java.util.*;", "import java.u".length()))
        .contains("java.util");
    assertThat(JdkSources.packageAt("import java.util.*;", "import java.util.".length())).isEmpty();
    assertThat(JdkSources.packageAt("    import  java.lang.String;", "    import  ja".length()))
        .contains("java");
    assertThat(JdkSources.home("file:///a/b.java")).isEmpty();
    assertThat(
            JdkSources.home("jdt://contents/x.jar/a/B.class?=app/%5C/Users%5C/me%5C/.m2%5C/x.jar"))
        .isEmpty();
    assertThat(JdkSources.label("JAVA_VERSION=\"25.0.4\"\n")).isEqualTo("JDK 25.0.4");
    assertThat(JdkSources.projectFolder(List.of(Path.of("/w/src/main/java/a/b/C.java")), "a.b"))
        .contains(Path.of("/w/src/main/java/a/b"));
    assertThat(
            JdkSources.projectFolder(
                List.of(
                    Path.of("/w/src/main/java/a/b/C.java"), Path.of("/w/src/main/java/b/D.java")),
                "b"))
        .contains(Path.of("/w/src/main/java/b"));
    assertThat(
            JdkSources.home("jdt://contents/x.jar/a/B.class?=app/%5C/Users%5C/me%5C/lib%5C/x.jar"))
        .isEmpty();
    // a Windows jdtls names the JDK with backslashes and a drive: C:\Users\me\jdk\lib\jrt-fs.jar
    assertThat(
            JdkSources.home(
                "jdt://contents/java.base/java.lang/Object.java?=app/C%3A%5CUsers%5Cme%5Cjdk%5C/lib%5C/jrt-fs.jar%60java.base="))
        .contains(Path.of("C:/Users/me/jdk"));
  }
}
