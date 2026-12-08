package lotus.pad.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Libraries' archives: which files are archives, which type an entry holds, and reopening. */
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
  void aClosedArchivesPathComesBackAsTheSameEntryOpenedAgain() throws IOException {
    var dir = Files.createTempDirectory("archives");
    var jar = dir.resolve("lib-1.0.jar");
    try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
      zip.putNextEntry(new ZipEntry("com/x/A.java"));
      zip.write("package com.x; class A {}\n".getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    var root = Archives.listed(jar);
    assertThat(root).isEqualTo(Archives.root(jar));
    var a = root.resolve("com/x/A.java");
    assertThat(Files.readString(a)).contains("class A");
    root.getFileSystem().close();
    var again = Archives.live(a);
    assertThat(again.toString()).isEqualTo(a.toString());
    assertThat(again.getFileSystem().isOpen()).isTrue();
    assertThat(Files.readString(again)).contains("class A");
    assertThat(Archives.listed(dir)).isEqualTo(dir);
  }

  @Example
  void atMostKeptArchivesStayOpen() throws IOException {
    var dir = Files.createTempDirectory("archives-kept");
    var roots = new ArrayList<Path>();
    for (int i = 0; i < Archives.KEPT + 3; i++) {
      var jar = dir.resolve("lib-" + i + ".jar");
      try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
        zip.putNextEntry(new ZipEntry("a.txt"));
        zip.closeEntry();
      }
      roots.add(Archives.root(jar));
    }
    assertThat(Archives.open()).hasSizeLessThanOrEqualTo(Archives.KEPT);
    assertThat(roots.getFirst().getFileSystem().isOpen()).isFalse();
    assertThat(roots.getLast().getFileSystem().isOpen()).isTrue();
  }
}
