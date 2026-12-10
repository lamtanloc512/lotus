package lotus.studio.infrastructure.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.jqwik.api.Example;

/** Libraries' archives opened as folders: reopening a closed one, and how many stay open. */
class OpenArchivesTest {

  @Example
  void aClosedArchivesPathComesBackAsTheSameEntryOpenedAgain() throws IOException {
    var dir = Files.createTempDirectory("archives");
    var jar = dir.resolve("lib-1.0.jar");
    try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
      zip.putNextEntry(new ZipEntry("com/x/A.java"));
      zip.write("package com.x; class A {}\n".getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    var root = OpenArchives.listed(jar);
    assertThat(root).isEqualTo(OpenArchives.root(jar));
    var a = root.resolve("com/x/A.java");
    assertThat(Files.readString(a)).contains("class A");
    root.getFileSystem().close();
    var again = OpenArchives.live(a);
    assertThat(again.toString()).isEqualTo(a.toString());
    assertThat(again.getFileSystem().isOpen()).isTrue();
    assertThat(Files.readString(again)).contains("class A");
    assertThat(OpenArchives.listed(dir)).isEqualTo(dir);
  }

  @Example
  void atMostKeptArchivesStayOpen() throws IOException {
    var dir = Files.createTempDirectory("archives-kept");
    var roots = new ArrayList<Path>();
    for (int i = 0; i < OpenArchives.KEPT + 3; i++) {
      var jar = dir.resolve("lib-" + i + ".jar");
      try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
        zip.putNextEntry(new ZipEntry("a.txt"));
        zip.closeEntry();
      }
      roots.add(OpenArchives.root(jar));
    }
    assertThat(OpenArchives.open()).hasSizeLessThanOrEqualTo(OpenArchives.KEPT);
    assertThat(roots.getFirst().getFileSystem().isOpen()).isFalse();
    assertThat(roots.getLast().getFileSystem().isOpen()).isTrue();
  }
}
