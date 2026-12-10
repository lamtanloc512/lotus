package lotus.studio.domain.markdown;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Where a link in a preview leads, and which tabs can be previewed. */
class PreviewRulesTest {

  private static final Path FOLDER = Path.of("/work/docs").toAbsolutePath();

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(10);
  }

  @Property
  void aWebLinkLeadsToTheWebUnchanged(
      @ForAll("words") String host, @ForAll("words") String path, @ForAll boolean secure) {
    var address = (secure ? "https" : "http") + "://" + host + ".org/" + path;
    assertThat(PreviewRules.link(FOLDER, address)).isEqualTo(new PreviewRules.Link.Web(address));
  }

  @Property
  void anotherSchemeOrAPlaceInThePageLeadsNowhere(@ForAll("words") String rest) {
    for (var target : new String[] {"mailto:" + rest, "javascript:" + rest, "#" + rest}) {
      assertThat(PreviewRules.link(FOLDER, target)).isEqualTo(new PreviewRules.Link.Nowhere());
    }
  }

  @Property
  void aRelativeLinkIsAFileBesideThePreviewedOne(
      @ForAll("words") String dir, @ForAll("words") String name, @ForAll("words") String anchor) {
    var target = dir + "/" + name + ".md#" + anchor;
    assertThat(PreviewRules.link(FOLDER, target))
        .isEqualTo(new PreviewRules.Link.File(FOLDER.resolve(dir).resolve(name + ".md")));
  }

  @Example
  void escapesAreReadAndParentsFollowed() {
    assertThat(PreviewRules.link(FOLDER, "../My%20Notes.md?x=1"))
        .isEqualTo(new PreviewRules.Link.File(FOLDER.getParent().resolve("My Notes.md")));
    assertThat(PreviewRules.decoded("bad%zz")).isEqualTo("bad%zz");
    assertThat(PreviewRules.decoded("caf%C3%A9")).isEqualTo("café");
  }

  @Example
  void onlyAMarkdownTabOpensAPreviewAndClosingClosesIt() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var text = new Contents.Text(Rope.of("# Hi\n"), "\n", "UTF-8");
    var md = Path.of("/p/README.md");
    var txt = Path.of("/p/notes.txt");
    var withText = s.editors(EditorRules.opened(s.editors(), txt, text));
    assertThat(PreviewRules.open(withText).preview().open()).isFalse();
    var withMd = withText.editors(EditorRules.opened(withText.editors(), md, text));
    var open = PreviewRules.open(withMd);
    assertThat(open.preview().source()).contains(md);
    assertThat(PreviewRules.close(open).preview()).isEqualTo(Preview.NONE);
  }
}
