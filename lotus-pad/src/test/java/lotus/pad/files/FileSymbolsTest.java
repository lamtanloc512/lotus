package lotus.pad.files;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

class FileSymbolsTest {

  @Example
  void aFileGetsItsIconByNameThenByItsLongestExtension() {
    assertThat(FileSymbols.fileIcon("Main.java")).isEqualTo("java");
    assertThat(FileSymbols.fileIcon("Main.kt")).isEqualTo("kotlin");
    assertThat(FileSymbols.fileIcon("pom.xml")).isEqualTo("maven");
    assertThat(FileSymbols.fileIcon("a.test.ts")).isEqualTo("ts-test");
    assertThat(FileSymbols.fileIcon("index.ts")).isEqualTo("ts");
    assertThat(FileSymbols.fileIcon("Dockerfile")).isEqualTo("docker");
    assertThat(FileSymbols.fileIcon("x.unknown-kind")).isEqualTo("document");
    assertThat(FileSymbols.folderIcon("src")).isEqualTo("folder-orange-code");
    assertThat(FileSymbols.folderIcon("anything-else")).isEqualTo("folder");
  }

  /**
   * Whatever a file or folder is called, its icon is one the bundle holds, and the same picture
   * every time.
   */
  @Property
  void everyNameGetsABundledPicture(@ForAll String name) {
    for (var icon : new String[] {FileSymbols.fileIcon(name), FileSymbols.folderIcon(name)}) {
      assertThat(FileSymbols.picture(icon)).isPresent();
      assertThat(FileSymbols.picture(icon).orElseThrow())
          .isSameAs(FileSymbols.picture(icon).orElseThrow());
    }
  }
}
