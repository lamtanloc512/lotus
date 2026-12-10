package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Incremental sync (task 5.5): what a server is sent when a document changes. Laws: the one edit,
 * applied to the text before as the protocol applies it, gives the text after; positions read from
 * the rope's line index are the ones counted character by character.
 */
class LspSyncLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings()
        .withChars("ab\n﻿😀")
        .ofMaxLength(50)
        .filter(s -> s.indexOf('﻿', 1) < 0); // a mark only ever stands first
  }

  @Property
  void theEditTurnsTheTextBeforeIntoTheTextAfter(
      @ForAll("texts") String a, @ForAll("texts") String b) {
    var before = Rope.of(a);
    var after = Rope.of(b);
    var edit = Lsp.sync(before, after);
    boolean markChanged = a.startsWith("﻿") != b.startsWith("﻿");
    assertThat(edit.isEmpty()).isEqualTo(markChanged);
    edit.ifPresent(e -> assertThat(Lsp.apply(a, List.of(e))).isEqualTo(b));
  }

  @Property
  void anEditInTheMiddleOfAnUnmarkedRopeIsSentAsJustThatEdit(
      @ForAll("texts") String a, @ForAll("texts") String put) {
    var before = Rope.of(a.replace("\uFEFF", "").repeat(50));
    int at = before.length() / 2;
    var after = before.replace(at, at, Rope.of(put.replace("\uFEFF", "")));
    var edit = Lsp.sync(before, after).orElseThrow();
    assertThat(edit.text().length()).isLessThanOrEqualTo(put.length());
    assertThat(Lsp.apply(before.toString(), List.of(edit))).isEqualTo(after.toString());
  }

  @Property
  void positionsFromTheLineIndexAreTheCountedOnes(@ForAll("texts") String a) {
    var rope = Rope.of(a);
    for (int i = 0; i <= a.length(); i++) {
      assertThat(Lsp.posInLines(rope, i)).isEqualTo(Lsp.pos(a, i));
    }
  }

  @Property
  void aRopeAnswersWhatCountingTheTextAnswers(@ForAll("texts") String a, @ForAll int where) {
    CharSequence text = Rope.of(a);
    int at = Math.floorMod(where, a.length() + 1);
    assertThat(Lsp.pos(text, at)).isEqualTo(Lsp.pos(a, at));
    var p = Lsp.pos(a, at);
    assertThat(Lsp.index(text, p)).isEqualTo(Lsp.index(a, p));
  }

  @Example
  void aMarkThatComesOrGoesSendsTheWholeText() {
    assertThat(Lsp.sync(Rope.of("x\n"), Rope.of("﻿x\n"))).isEmpty();
    assertThat(Lsp.sync(Rope.of("﻿x\n"), Rope.of("x\n"))).isEmpty();
    assertThat(Lsp.sync(Rope.of("﻿x\n"), Rope.of("﻿y\n")))
        .hasValueSatisfying(e -> {
          assertThat(e.span().start()).isEqualTo(new Lsp.Pos(0, 0));
          assertThat(e.text()).isEqualTo("y");
        });
  }
}
