package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;

/** What the + menu adds to a draft keeps what was typed and stands apart from it. */
class MentionsTest {

  @Property
  void aMentionKeepsTheDraftAndStandsApartFromIt(@ForAll String draft) {
    var out = Mentions.file(draft, "src/A.java");
    assertThat(out).startsWith(draft).endsWith("@src/A.java ");
    var at = out.substring(draft.length());
    assertThat(draft.isEmpty() || draft.endsWith(" ") || draft.endsWith("\n") || at.startsWith(" "))
        .isTrue();
  }

  @Test
  void aPathWithSpacesIsQuoted() {
    assertThat(Mentions.file("look at", "my docs/a b.md"))
        .isEqualTo("look at @\"my docs/a b.md\" ");
  }

  @Test
  void problemsComeOnLinesOfTheirOwnUnderTheMention() {
    var d =
        new Lsp.Diagnostic(
            new Lsp.Span(new Lsp.Pos(2, 4), new Lsp.Pos(2, 9)),
            Lsp.Severity.ERROR,
            "cannot find\nsymbol",
            "javac");
    assertThat(Mentions.problems("fix", "A.java", List.of(d)))
        .isEqualTo("fix\nProblems in @A.java:\n- 3:5 error: cannot find symbol (javac)\n");
  }

  @Test
  void aPathIsWrittenFromTheFolderWithForwardSlashes() {
    var root = Path.of("/work/shop").toAbsolutePath();
    assertThat(Mentions.relative(root, root.resolve("src/A.java"))).isEqualTo("src/A.java");
  }

  @Test
  void linesAreMentionedFromTheFirstToTheLastAndOneLineAlone() {
    assertThat(Mentions.lines("look at", "src/A.java", 3, 7)).isEqualTo("look at @src/A.java:3-7 ");
    assertThat(Mentions.lines("", "my docs/a.md", 4, 4)).isEqualTo("@\"my docs/a.md\":4 ");
  }
}
