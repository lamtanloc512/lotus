package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Libraries' archives as names: which files are archives and which type an entry holds. */
class ArchivesLawsTest {

  @Provide
  Arbitrary<List<String>> packages() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(8)
        .list()
        .ofMaxSize(5);
  }

  @Provide
  Arbitrary<String> types() {
    return Arbitraries.strings()
        .withCharRange('A', 'Z')
        .ofLength(1)
        .flatMap(head ->
            Arbitraries.strings().withCharRange('a', 'z').ofMaxLength(10).map(tail -> head + tail));
  }

  private static Path entry(List<String> pkg, String file) {
    var parts = new ArrayList<>(pkg);
    parts.add(file);
    return Path.of("/", parts.toArray(String[]::new));
  }

  @Property
  void aSourceOrAClassIsItsPackageAndType(
      @ForAll("packages") List<String> pkg,
      @ForAll("types") String type,
      @ForAll("types") String inner) {
    var name = pkg.isEmpty() ? type : String.join(".", pkg) + "." + type;
    assertThat(Archives.type(entry(pkg, type + ".java"))).contains(name);
    assertThat(Archives.type(entry(pkg, type + ".class"))).contains(name);
    assertThat(Archives.type(entry(pkg, type + "$" + inner + ".class"))).contains(name);
    assertThat(Archives.type(entry(pkg, type + "$1.class"))).contains(name);
  }

  @Property
  void anotherFileHoldsNoType(
      @ForAll("packages") List<String> pkg,
      @ForAll("types") String type,
      @ForAll("extensions") String ext) {
    assertThat(Archives.type(entry(pkg, type + ext))).isEmpty();
    assertThat(Archives.type(entry(pkg, "package-info.java"))).isEmpty();
    assertThat(Archives.type(entry(pkg, "module-info.class"))).isEmpty();
    assertThat(Archives.type(entry(List.of("META-INF", "versions"), type + ".class"))).isEmpty();
  }

  @Provide
  Arbitrary<String> extensions() {
    return Arbitraries.of(".kt", ".properties", ".MF", ".txt", "", ".javax");
  }

  @Property
  void anArchiveIsNamedByItsFileAloneRegardlessOfCase(
      @ForAll("packages") List<String> folders, @ForAll("types") String name, @ForAll boolean up) {
    var jar = up ? ".JAR" : ".jar";
    var zip = up ? ".Zip" : ".zip";
    var base =
        folders.isEmpty()
            ? Path.of("/")
            : entry(folders.subList(0, folders.size() - 1), folders.getLast());
    assertThat(Archives.named(base.resolve(name + jar))).isTrue();
    assertThat(Archives.named(base.resolve(name + zip))).isTrue();
    assertThat(Archives.named(base.resolve(name + ".java"))).isFalse();
    assertThat(Archives.named(base.resolve(name.toLowerCase(Locale.ROOT)))).isFalse();
  }

  @Example
  void aPathOfTheDiskIsHeldByNoArchive() {
    assertThat(Archives.holds(Path.of("/a/b.jar"))).isFalse();
  }
}
