package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Library sources on disk: the place a URI gets is stable, one per URI, always inside the sources
 * folder; copies map back.
 */
class LibraryLawsTest {

  private static final Path SOURCES = Path.of("/home/u/.lotuspad/sources");
  private static final String STRING =
      "jdt://contents/java.base/java.lang/String.class?=app/%5C/opt%5C/jdk%5C/lib%5C/jrt-fs.jar%60java.base=/javadoc_location=/https:%5C/%5C/docs.oracle.com%5C/en%5C/java%5C/javase%5C/25%5C/docs%5C/api%5C/=/%3Cjava.lang(String.class";

  @Provide
  Arbitrary<String> uris() {
    var odd =
        Arbitraries.strings().withChars("abcXYZ019./\\%:?#=`<> ~-_+日é\u0000\n").ofMaxLength(40);
    var scheme =
        Arbitraries.of(
            "jdt://", "file:///", "file://host/", "zip:", "jar:file:///a.jar!/", "x:", "");
    return Arbitraries.oneOf(
        Arbitraries.strings().alpha().ofMaxLength(8).map(n -> "jdt://contents/m/p/" + n + ".class"),
        scheme.flatMap(sc -> odd.map(rest -> sc + rest)),
        odd);
  }

  @Example
  void theJdkClassGetsItsModuleAndItsSourceName() {
    var file = Library.pathOf(SOURCES, "java", STRING);
    assertThat(file.getParent().getParent())
        .isEqualTo(SOURCES.resolve("java").resolve("java.base"));
    assertThat(file.getFileName().toString()).isEqualTo("String.java");
    assertThat(Library.holds(file)).isTrue();
    assertThat(Library.label(file)).isEqualTo("String.java \u2014 java.base");
    assertThat(Library.container(file)).contains("java.base");
  }

  @Example
  void aJarClassIsLabelledByItsJar() {
    var uri = "jdt://contents/guava-33.0.0-jre.jar/com.google.common.base/Joiner.class?=x";
    assertThat(Library.label(Library.pathOf(SOURCES, "java", uri)))
        .isEqualTo("Joiner.java \u2014 guava-33.0.0-jre.jar");
  }

  @Example
  void aFileIsLabelledByItsFolder() {
    var uri = "file:///home/u/.cargo/registry/src/index.crates.io-1/serde-1.0.1/src/lib.rs";
    var file = Library.pathOf(SOURCES, "rust", uri);
    assertThat(file.getFileName().toString()).isEqualTo("lib.rs");
    assertThat(Library.label(file)).isEqualTo("lib.rs \u2014 src");
  }

  @Example
  void anOrdinaryFileIsNotALibraryFile() {
    assertThat(Library.holds(Path.of("/work/project/String.java"))).isFalse();
    assertThat(Library.holds(Path.of("/work/.lotuspad/servers.json"))).isFalse();
    assertThat(Library.label(Path.of("/work/project/String.java"))).isEqualTo("String.java");
  }

  @Example
  void whatIsNotAFileIsForeign() {
    assertThat(Library.foreign(STRING)).isTrue();
    assertThat(Library.foreign("file:///a/b.rs")).isFalse();
    assertThat(Library.foreign("FILE:///a/b.rs")).isFalse();
  }

  /**
   * Law: the same URI gives the same path; the path always lies inside the sources folder, with no
   * way out of it.
   */
  @Property(tries = 400)
  void aPathIsStableAndNeverLeavesTheFolder(@ForAll("uris") String uri) {
    var a = Library.pathOf(SOURCES, "java", uri);
    assertThat(Library.pathOf(SOURCES, "java", uri)).isEqualTo(a);
    assertThat(a.normalize()).isEqualTo(a);
    assertThat(a.startsWith(SOURCES)).isTrue();
    assertThat(SOURCES.relativize(a).getNameCount())
        .as("server, container, hash, name")
        .isEqualTo(4);
    for (var part : SOURCES.relativize(a)) {
      var name = part.toString();
      assertThat(name)
          .isNotEmpty()
          .doesNotContain("/", "\\", "\u0000")
          .isNotEqualTo("..")
          .doesNotStartWith(".");
    }
    assertThat(Library.holds(a)).isTrue();
  }

  /**
   * Law: different URIs have different folders (the hash tells them apart even when the names
   * agree).
   */
  @Property(tries = 300)
  void differentUrisGetDifferentFolders(@ForAll("uris") String a, @ForAll("uris") String b) {
    Assume.that(!a.equals(b));
    assertThat(Library.folderOf(SOURCES, "java", a))
        .isNotEqualTo(Library.folderOf(SOURCES, "java", b));
  }

  @Example
  void traversalInAUriStaysInsideTheFolder() {
    for (var uri :
        new String[] {
          "jdt://contents/../../etc/passwd.class",
          "jdt://contents/%2E%2E/%2e%2e/x/..%2F..%2Fa.class",
          "file:///../../../etc/passwd",
          "jdt://contents/m/p/%2F%2F%5C..%5C.class",
          "jdt://",
          "",
          "..",
          "jdt://contents/./."
        }) {
      var file = Library.pathOf(SOURCES, "java", uri);
      assertThat(file.startsWith(SOURCES)).as(uri).isTrue();
      assertThat(file.normalize()).as(uri).isEqualTo(file);
      assertThat(SOURCES.relativize(file).getNameCount()).as(uri).isEqualTo(4);
    }
    assertThat(Library.safe("..")).isEqualTo("source");
    assertThat(Library.safe(".uri")).as("never the origin file's name").isEqualTo("uri");
    assertThat(Library.safe("a/b\\c")).isEqualTo("a_b_c");
  }

  @Example
  void percentEscapesDecodeAsUtf8AndBrokenOnesStay() {
    assertThat(Library.decode("a%20b%C3%A9")).isEqualTo("a b\u00e9");
    assertThat(Library.decode("100%")).isEqualTo("100%");
    assertThat(Library.decode("%zz%4")).isEqualTo("%zz%4");
  }

  @Test
  void aCopyMapsBackToItsUriAlsoInAnotherStoreOnTheSameFolder(@TempDir Path home)
      throws IOException {
    var store = new LibraryStore(home.resolve(".lotus-studio"));
    var file = store.keep("java", STRING, "package java.lang;\nclass String {}\n");
    assertThat(file.startsWith(home.resolve(".lotus-studio").resolve("sources"))).isTrue();
    assertThat(Files.readString(file)).isEqualTo("package java.lang;\nclass String {}\n");
    assertThat(store.originalOf(file)).contains(STRING);
    assertThat(new LibraryStore(home.resolve(".lotus-studio")).originalOf(file))
        .as("after a restart")
        .contains(STRING);
    assertThat(store.keep("java", STRING, "package java.lang;\nclass String {}\n"))
        .as("stable")
        .isEqualTo(file);
    assertThat(store.originalOf(home.resolve("x.java"))).isEmpty();
    assertThat(store.originalOf(file.resolveSibling("Other.java")))
        .as("a file that is not a copy")
        .isEmpty();
  }

  @Test
  void aChangedSourceIsWrittenAgainAndNothingIsLeftHalfWritten(@TempDir Path home)
      throws IOException {
    var store = new LibraryStore(home.resolve(".lotus-studio"));
    var file = store.keep("java", STRING, "one");
    store.keep("java", STRING, "two");
    assertThat(Files.readString(file)).isEqualTo("two");
    try (var list = Files.list(file.getParent())) {
      assertThat(list.map(p -> p.getFileName().toString()))
          .containsExactlyInAnyOrder("String.java", ".uri");
    }
  }

  /** A server that reads places is asked by the original; one that does not, only by a file's. */
  @Property
  void aCopyIsAskedByItsOriginalOnlyWhenTheServerCanReadIt(
      @ForAll("uris") String original, @ForAll boolean reads) {
    var asked = Library.askedAs(original, reads);
    assertThat(asked.isPresent()).isEqualTo(reads || !Library.foreign(original));
    asked.ifPresent(uri -> assertThat(uri).isEqualTo(original));
  }
}
