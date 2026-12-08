package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.pad.markdown.Markdown;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class PathLinksLawsTest {

  private static final Path ROOT = Path.of("/work/me/app");
  private static final Path HOME = Path.of("/work/me");

  private static Markdown.Text plain(String text) {
    return new Markdown.Text(text, false, false, false, Optional.empty());
  }

  private static Markdown.Text code(String text) {
    return new Markdown.Text(text, false, false, true, Optional.empty());
  }

  private static String shown(List<Markdown.Span> spans) {
    var out = new StringBuilder();
    for (var s : spans) {
      if (s instanceof Markdown.Text t) {
        out.append(t.text());
      }
    }
    return out.toString();
  }

  @Property
  void aBlockThatNamesNoPathIsAsItWas(@ForAll("prose") String text) {
    var block = new Markdown.Paragraph(List.of(plain(text), code(text)));
    assertThat(PathLinks.linked(block, ROOT, HOME)).isEqualTo(block);
  }

  @Property
  void linkingTwiceIsLinkingOnce(@ForAll("mixed") String text, @ForAll("path") String path) {
    var block = new Markdown.Paragraph(List.of(plain(text + " " + path + ". " + text), code(path)));
    var once = PathLinks.linked(block, ROOT, HOME);
    assertThat(PathLinks.linked(once, ROOT, HOME)).isEqualTo(once);
  }

  @Property
  void everyLinkLeadsToThePathWritten(@ForAll("mixed") String text, @ForAll("path") String path) {
    var spans = PathLinks.spans(List.of(plain(text + " " + path + ", " + text)), ROOT, HOME);
    var links =
        spans.stream()
            .map(s -> (Markdown.Text) s)
            .filter(t -> t.link().isPresent())
            .map(t -> t.link().get())
            .toList();
    assertThat(links).containsExactly(path);
    assertThat(Harness.chatLink(ROOT, HOME, links.getFirst()))
        .isEqualTo(Harness.chatLink(Path.of("/elsewhere"), HOME, path));
  }

  @Property
  void theTextShownIsTheTextWrittenWithThePathMadeShort(
      @ForAll("mixed") String text, @ForAll("path") String path) {
    var written = text + " (" + path + ") " + text;
    var spans = PathLinks.spans(List.of(plain(written)), ROOT, HOME);
    assertThat(shown(spans))
        .isEqualTo(text + " (" + PathLinks.shown(path, ROOT, HOME) + ") " + text);
  }

  @Example
  void pathsReadShortInTheFolderAndUnderTheHome() {
    assertThat(PathLinks.shown("/work/me/app/src/A.java:12", ROOT, HOME))
        .isEqualTo("src/A.java:12");
    assertThat(PathLinks.shown("/work/me/app/src/", ROOT, HOME)).isEqualTo("src/");
    assertThat(PathLinks.shown("/work/me/notes/b.md#L3-L9", ROOT, HOME))
        .isEqualTo("~/notes/b.md#L3-L9");
    assertThat(PathLinks.shown("/etc/hosts", ROOT, HOME)).isEqualTo("/etc/hosts");
    assertThat(PathLinks.shown("/work/meadow/x", ROOT, HOME)).isEqualTo("/work/meadow/x");
  }

  @Example
  void aLinksLabelThatIsAPathReadsShortAndKeepsItsTarget() {
    var link =
        new Markdown.Text(
            "/work/me/app/src/A.java", false, false, false, Optional.of("/work/me/app/src/A.java"));
    var out = (Markdown.Text) PathLinks.spans(List.of(link), ROOT, HOME).getFirst();
    assertThat(out.text()).isEqualTo("src/A.java");
    assertThat(out.link()).contains("/work/me/app/src/A.java");
  }

  @Provide
  Arbitrary<String> prose() {
    return Arbitraries.strings().withChars("abcxyz019 .,;:()-_").ofMaxLength(40);
  }

  @Provide
  Arbitrary<String> mixed() {
    return Arbitraries.strings().withChars("abcxyz019 -_").ofMaxLength(20);
  }

  @Provide
  Arbitrary<String> path() {
    var name = Arbitraries.strings().withChars("abcxyz019_-").ofMinLength(1).ofMaxLength(8);
    var line = Arbitraries.integers().between(1, 999);
    return Arbitraries.oneOf(
        name.map(n -> "/work/me/app/src/" + n + ".java"),
        name.map(n -> "/work/me/notes/" + n + ".md"),
        name.map(n -> "~/" + n + "/"),
        Combinators.combine(name, line).as((n, l) -> "/work/me/app/" + n + ".txt:" + l),
        name.map(n -> "/work/me/app/(" + n + ")/page.tsx"),
        name.map(n -> "/work/me/app/[" + n + "]/page.tsx"),
        name.map(n -> "~/" + n + "/[[...all]]/(x)/route.ts"));
  }
}
