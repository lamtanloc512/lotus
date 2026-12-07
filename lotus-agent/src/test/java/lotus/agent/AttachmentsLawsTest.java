package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Mentions read back as their paths, and pictures among them are found once each. */
class AttachmentsLawsTest {

  @Provide
  Arbitrary<String> paths() {
    var part =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('-', '_', ' ')
            .ofMinLength(1)
            .ofMaxLength(8)
            .filter(s -> !s.isBlank() && !s.startsWith(" ") && !s.endsWith(" "));
    return part.list()
        .ofMinSize(1)
        .ofMaxSize(3)
        .flatMap(l ->
            Arbitraries.of(".png", ".java", ".jpeg", ".md").map(ext -> String.join("/", l) + ext));
  }

  @Provide
  Arbitrary<List<String>> lists() {
    return paths().list().ofMaxSize(5);
  }

  /** What the composer writes for a path (and lines) reads back as that path. */
  @Property(tries = 400)
  void aComposerMentionReadsBack(
      @ForAll("paths") String path,
      @ForAll @IntRange(min = 1, max = 50) int from,
      @ForAll @IntRange(max = 5) int more,
      @ForAll boolean lines) {
    var written =
        "@"
            + (path.contains(" ") ? "\"" + path + "\"" : path)
            + (lines && !path.contains(" ")
                ? ":" + from + (more > 0 ? "-" + (from + more) : "")
                : "");
    assertThat(Attachments.mentions("Look at " + written + " please")).containsExactly(path);
  }

  @Property(tries = 300)
  void picturesComeOnceInOrder(@ForAll("lists") List<String> paths) {
    var request =
        String.join(
            " and ",
            paths.stream().map(p -> "@" + (p.contains(" ") ? "\"" + p + "\"" : p)).toList());
    var expected =
        paths.stream().distinct().filter(p -> Attachments.mediaType(p).isPresent()).toList();
    assertThat(Attachments.images(request)).isEqualTo(expected);
  }

  @Example
  void mentionsInProse() {
    assertThat(
            Attachments.mentions(
                "Fix the layout like @mock.png, see @src/A.java:3-9. Not email@x.com"))
        .containsExactly("mock.png", "src/A.java");
    assertThat(Attachments.images("@a.PNG @b.txt @c.webp")).containsExactly("a.PNG", "c.webp");
    assertThat(Attachments.mediaType("x.jpg")).contains("image/jpeg");
  }

  /**
   * A picture may go to the model from the project or from the pasted pictures, by a mention
   * relative to the project or absolute; one that leaves both, or that is not a picture, or not a
   * file, may not.
   */
  @Example
  void aPictureGoesFromTheProjectOrThePastedOnesOnly() throws java.io.IOException {
    var base = java.nio.file.Files.createTempDirectory("attachments").toRealPath();
    var root = java.nio.file.Files.createDirectories(base.resolve("project"));
    var pasted = java.nio.file.Files.createDirectories(base.resolve("pasted"));
    var inside = java.nio.file.Files.writeString(root.resolve("shot.png"), "png");
    var kept = java.nio.file.Files.writeString(pasted.resolve("Pasted 1.png"), "png");
    var elsewhere = java.nio.file.Files.writeString(base.resolve("secret.png"), "png");
    java.nio.file.Files.writeString(root.resolve("notes.md"), "md");
    assertThat(Attachments.picture(root, pasted, "shot.png")).contains(inside);
    assertThat(Attachments.picture(root, pasted, inside.toString())).contains(inside);
    assertThat(Attachments.picture(root, pasted, kept.toString())).contains(kept);
    assertThat(Attachments.picture(root, pasted, "../secret.png")).isEmpty();
    assertThat(Attachments.picture(root, pasted, elsewhere.toString())).isEmpty();
    assertThat(Attachments.picture(root, pasted, "notes.md")).isEmpty();
    assertThat(Attachments.picture(root, pasted, "missing.png")).isEmpty();
  }
}
