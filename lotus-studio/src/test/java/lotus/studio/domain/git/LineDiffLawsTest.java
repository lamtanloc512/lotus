package lotus.studio.domain.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.git.Patch;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The line diff the gutter and Compare with HEAD read. */
class LineDiffLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab\n").ofMaxLength(16);
  }

  private static List<String> side(List<Patch.Line> script, Patch.Kind left) {
    var out = new ArrayList<String>();
    for (var l : script) {
      if (l.kind() == Patch.Kind.SAME || l.kind() == left) {
        out.add(l.text());
      }
    }
    return out;
  }

  /** Law: the kept and removed lines are the old text; the kept and added lines the new. */
  @Property(tries = 2000)
  void bothSidesComeBack(@ForAll("texts") String a, @ForAll("texts") String b) {
    var script = LineDiff.lines(a, b);
    assertThat(side(script, Patch.Kind.REMOVED)).isEqualTo(LineDiff.split(a));
    assertThat(side(script, Patch.Kind.ADDED)).isEqualTo(LineDiff.split(b));
  }

  /** Law: a text against itself is all kept. */
  @Property
  void aTextAgainstItselfIsAllKept(@ForAll("texts") String a) {
    assertThat(LineDiff.lines(a, a)).allMatch(l -> l.kind() == Patch.Kind.SAME);
  }

  /** Law: the changed lines are the fewest: the sizes less twice the longest common run. */
  @Property(tries = 1000)
  void theScriptIsShortest(@ForAll("texts") String a, @ForAll("texts") String b) {
    var x = LineDiff.split(a);
    var y = LineDiff.split(b);
    long changed = LineDiff.lines(a, b).stream().filter(l -> l.kind() != Patch.Kind.SAME).count();
    assertThat(changed).isEqualTo(x.size() + y.size() - 2L * lcs(x, y));
  }

  private static int lcs(List<String> a, List<String> b) {
    int[][] t = new int[a.size() + 1][b.size() + 1];
    for (int i = a.size() - 1; i >= 0; i--) {
      for (int j = b.size() - 1; j >= 0; j--) {
        t[i][j] =
            a.get(i).equals(b.get(j)) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
      }
    }
    return t[0][0];
  }
}
