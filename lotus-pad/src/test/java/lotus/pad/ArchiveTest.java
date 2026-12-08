package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import lotus.pad.lsp.Archive;
import lotus.pad.lsp.ManagedServers;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Unpacking never writes outside its folder: the rules are laws over any entry name, and hostile
 * archives are refused whole with nothing outside the folder touched.
 */
class ArchiveTest {

  private Path work;
  private Path dir;

  @BeforeTry
  void folder() throws IOException {
    work = Files.createTempDirectory("archive").toRealPath();
    dir = work.resolve("out");
  }

  @AfterTry
  void clean() {
    ManagedServers.delete(work);
  }

  @Provide
  Arbitrary<String> names() {
    var part =
        Arbitraries.of("a", "b", "..", ".", "", "lib", "x.jar", "C:", "~", "..\\", "a\\b", "\0");
    return part.list()
        .ofMinSize(0)
        .ofMaxSize(5)
        .map(l -> String.join("/", l))
        .flatMap(n -> Arbitraries.of(n, "/" + n, "\\" + n, "C:" + n));
  }

  @Property
  void aNameThatIsWrittenStaysBelowTheFolder(@ForAll("names") String name) {
    var root =
        Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize().resolve("out");
    Archive.within(root, name)
        .ifPresent(p -> {
          assertThat(p.startsWith(root)).isTrue();
          assertThat(p).isNotEqualTo(root);
        });
  }

  @Property
  void aNameWithAParentPartIsNeverWritten(@ForAll("names") String name) {
    var root =
        Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize().resolve("out");
    if (Arrays.asList(name.replace('\\', '/').split("/")).contains("..")) {
      assertThat(Archive.within(root, name)).isEmpty();
    }
  }

  @Property
  void anAbsoluteNameIsNeverWritten(@ForAll("names") String name) {
    var root =
        Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize().resolve("out");
    if (name.startsWith("/") || name.startsWith("\\") || name.matches("(?s)^[A-Za-z]:.*")) {
      assertThat(Archive.within(root, name)).isEmpty();
    }
  }

  @Property
  void aLinkIsKeptOnlyWhenItsTargetStaysInside(@ForAll("names") String target) {
    var root =
        Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize().resolve("out");
    var link = root.resolve("a").resolve("l");
    if (Archive.linkWithin(root, link, target)) {
      assertThat(link.getParent().resolve(target.replace('\\', '/')).normalize().startsWith(root))
          .isTrue();
      assertThat(target).doesNotStartWith("/");
    }
  }

  @Example
  void ordinaryNamesAreWrittenWhereTheySay() {
    var root = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
    assertThat(Archive.within(root, "plugins/a.jar")).contains(root.resolve("plugins/a.jar"));
    assertThat(Archive.within(root, "./plugins/a.jar")).contains(root.resolve("plugins/a.jar"));
    assertThat(Archive.within(root, "a/./b")).contains(root.resolve("a/b"));
    assertThat(Archive.isRoot("./")).isTrue();
    assertThat(Archive.isRoot("a")).isFalse();
  }

  @Example
  void aTarGzUnpacksWithFoldersAndModes() throws IOException {
    var tar =
        new Archives.Tar()
            .dir("plugins/")
            .file("plugins/a.jar", "jar")
            .file("bin/run", "#!/bin/sh\n", 0755)
            .file("config/x.ini", "x", 0644)
            .write(work.resolve("a.tar.gz"));
    Archive.extract(
        tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(dir.resolve("plugins/a.jar")).hasContent("jar");
    assertThat(dir.resolve("config/x.ini")).hasContent("x");
    assertThat(Files.isExecutable(dir.resolve("bin/run"))).isTrue();
    assertThat(Files.isExecutable(dir.resolve("config/x.ini"))).isFalse();
  }

  @Example
  void aPaxPathNamesTheNextEntry() throws IOException {
    var tar =
        new Archives.Tar()
            .paxFile("very/long/name/file.txt", "hello")
            .write(work.resolve("p.tar.gz"));
    Archive.extract(
        tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(dir.resolve("very/long/name/file.txt")).hasContent("hello");
  }

  @Example
  void aTarEntryThatEscapesIsRefusedAndNothingOutsideIsWritten() throws IOException {
    var tar =
        new Archives.Tar()
            .file("ok.txt", "fine")
            .file("../evil.txt", "bad")
            .write(work.resolve("e.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class)
        .hasMessageContaining("../evil.txt");
    assertThat(work.resolve("evil.txt")).doesNotExist();
  }

  @Example
  void anAbsoluteTarEntryIsRefused() throws IOException {
    var target = work.resolve("abs.txt");
    var tar = new Archives.Tar().file(target.toString(), "bad").write(work.resolve("a.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
    assertThat(target).doesNotExist();
  }

  @Example
  void aZipSlipEntryIsRefused() throws IOException {
    var zip = work.resolve("s.zip");
    Files.write(zip, Archives.zip("ok.txt", "fine", "../../evil.txt", "bad"));
    assertThatThrownBy(() ->
            Archive.extract(
                zip, Archive.Format.ZIP, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
    assertThat(work.resolve("evil.txt")).doesNotExist();
    assertThat(work.getParent().resolve("evil.txt")).doesNotExist();
  }

  @Example
  void aBackslashZipSlipIsRefused() throws IOException {
    var zip = work.resolve("s.zip");
    Files.write(zip, Archives.zip("..\\evil.txt", "bad"));
    assertThatThrownBy(() ->
            Archive.extract(
                zip, Archive.Format.ZIP, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
  }

  @Example
  void aLinkThatLeavesTheFolderIsRefused() throws IOException {
    var tar = new Archives.Tar().symlink("link", "../outside").write(work.resolve("l.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
    var absolute = new Archives.Tar().symlink("link", "/etc").write(work.resolve("l2.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                absolute,
                Archive.Format.TAR_GZ,
                dir,
                "",
                Archive.Limits.DEFAULT,
                Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
  }

  @Example
  void aFileIsNeverWrittenThroughALinkTheArchiveMade() throws IOException {
    Files.createDirectories(work.resolve("outside"));
    var tar =
        new Archives.Tar()
            .dir("real/")
            .symlink("alias", "real")
            .file("alias/x.txt", "bad")
            .write(work.resolve("t.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
    assertThat(dir.resolve("real/x.txt")).doesNotExist();
  }

  @Example
  void aLinkInsideTheFolderIsKept() throws IOException {
    var tar =
        new Archives.Tar()
            .file("lib/a.so.1", "x")
            .symlink("lib/a.so", "a.so.1")
            .write(work.resolve("k.tar.gz"));
    Archive.extract(
        tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(Files.isSymbolicLink(dir.resolve("lib/a.so"))).isTrue();
    assertThat(dir.resolve("lib/a.so")).hasContent("x");
  }

  @Example
  void aHardLinkIsRefused() throws IOException {
    var tar =
        new Archives.Tar()
            .file("a", "x")
            .hardlink("b", "/etc/passwd")
            .write(work.resolve("h.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class)
        .hasMessageContaining("hard link");
  }

  @Example
  void aTruncatedArchiveFailsInsteadOfLeavingAShortFile() throws IOException {
    var whole = new Archives.Tar().file("big.bin", "x".repeat(5000)).gz();
    var cut = work.resolve("cut.tar.gz");
    Files.write(cut, Arrays.copyOf(whole, whole.length / 2));
    assertThatThrownBy(() ->
            Archive.extract(
                cut, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE))
        .isInstanceOf(IOException.class);
  }

  @Example
  void aCorruptHeaderFails() throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var gz = new GZIPOutputStream(bytes)) {
      var block = new byte[512];
      Arrays.fill(block, (byte) 'x');
      gz.write(block);
    }
    var file = work.resolve("bad.tar.gz");
    Files.write(file, bytes.toByteArray());
    assertThatThrownBy(() ->
            Archive.extract(
                file,
                Archive.Format.TAR_GZ,
                dir,
                "",
                Archive.Limits.DEFAULT,
                Archive.Progress.NONE))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("corrupt");
  }

  @Example
  void anArchiveThatExpandsPastTheLimitStops() throws IOException {
    var tar =
        new Archives.Tar()
            .file("a", "x".repeat(3000))
            .file("b", "x".repeat(3000))
            .write(work.resolve("b.tar.gz"));
    assertThatThrownBy(() ->
            Archive.extract(
                tar,
                Archive.Format.TAR_GZ,
                dir,
                "",
                new Archive.Limits(4000, 10),
                Archive.Progress.NONE))
        .hasMessageContaining("expands past");
    assertThatThrownBy(() ->
            Archive.extract(
                tar,
                Archive.Format.TAR_GZ,
                work.resolve("o2"),
                "",
                new Archive.Limits(1 << 20, 1),
                Archive.Progress.NONE))
        .hasMessageContaining("more than 1 entries");
  }

  @Example
  void aZipUnpacksAndKeepsTheModesItsDirectoryHolds() throws IOException {
    var bytes =
        Archives.withMode(
            Archives.zip("server/", "", "server/bin/run", "#!/bin/sh\n", "server/lib/a.jar", "j"),
            "server/bin/run",
            0100755);
    var zip = work.resolve("z.zip");
    Files.write(zip, bytes);
    Archive.extract(
        zip, Archive.Format.ZIP, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(dir.resolve("server/lib/a.jar")).hasContent("j");
    assertThat(Files.isExecutable(dir.resolve("server/bin/run"))).isTrue();
    assertThat(Files.isExecutable(dir.resolve("server/lib/a.jar"))).isFalse();
    assertThat(Archive.zipModes(zip)).containsEntry("server/bin/run", 0100755);
  }

  @Example
  void aSingleGzFileIsUnpackedAsExecutable() throws IOException {
    var file = work.resolve("tool.gz");
    var out = new ByteArrayOutputStream();
    try (var gz = new GZIPOutputStream(out)) {
      gz.write("binary".getBytes(StandardCharsets.UTF_8));
    }
    Files.write(file, out.toByteArray());
    Archive.extract(
        file, Archive.Format.GZ, dir, "tool", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(dir.resolve("tool")).hasContent("binary");
    assertThat(Files.getPosixFilePermissions(dir.resolve("tool")))
        .contains(PosixFilePermission.OWNER_EXECUTE);
    assertThatThrownBy(() ->
            Archive.extract(
                file,
                Archive.Format.GZ,
                work.resolve("o3"),
                "../tool",
                Archive.Limits.DEFAULT,
                Archive.Progress.NONE))
        .isInstanceOf(Archive.Unsafe.class);
  }

  @Example
  void formatsAreReadFromNames() {
    assertThat(Archive.Format.of("a.tar.gz")).contains(Archive.Format.TAR_GZ);
    assertThat(Archive.Format.of("A.VSIX")).contains(Archive.Format.ZIP);
    assertThat(Archive.Format.of("rust-analyzer-aarch64-apple-darwin.gz"))
        .contains(Archive.Format.GZ);
    assertThat(Archive.Format.of("a.sit")).isEqualTo(Optional.empty());
  }

  @Example
  void anEmptyTarIsNotAnError() throws IOException {
    var tar = new Archives.Tar().write(work.resolve("empty.tar.gz"));
    Archive.extract(
        tar, Archive.Format.TAR_GZ, dir, "", Archive.Limits.DEFAULT, Archive.Progress.NONE);
    assertThat(dir).isEmptyDirectory();
    assertThat(EOFException.class).isNotNull();
  }
}
