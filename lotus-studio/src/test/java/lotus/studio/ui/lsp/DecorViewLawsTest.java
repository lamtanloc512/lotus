package lotus.studio.ui.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Color;
import lotus.api.Rope;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.settings.Options;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.CharRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;

/**
 * What a server's answers are drawn as ({@link DecorView#drawn}). Laws: with both switches off
 * nothing is drawn; a hint kind switched off is not drawn; the same entry and look give the same
 * instances, also while another file is drawn between.
 */
class DecorViewLawsTest {

  private static final Path A = Path.of("/p/A.java");
  private static final Path B = Path.of("/p/B.java");
  private static final Color INK = Color.rgb(20, 20, 20);
  private static final SyntaxTheme SYNTAX = SyntaxTheme.of(Theme.light());

  private static Decorations.Entry entry() {
    var text = Rope.of("void f(int x) { f(x); }\n");
    return Decorations.placed(
        text,
        new Decorations.Answer(
            List.of(
                new Lsp.Hint(new Lsp.Pos(0, 18), "x:", Lsp.HintKind.PARAMETER, false, true),
                new Lsp.Hint(new Lsp.Pos(0, 12), ": int", Lsp.HintKind.TYPE, false, false)),
            List.of(
                new Lsp.Token(0, 5, 1, "function", List.of()),
                new Lsp.Token(0, 11, 1, "parameter", List.of()))));
  }

  private static Decorations.Flags flags(boolean hints, boolean tokens) {
    return Decorations.Flags.of(
        Options.NONE
            .with("inlay_hints.enabled", String.valueOf(hints))
            .with("semantic_tokens.enabled", String.valueOf(tokens)));
  }

  @Property(tries = 20)
  void bothSwitchesOffDrawNothing(@ForAll boolean other) {
    var drawn = DecorView.drawn(A, entry(), SYNTAX, INK, "source.java", flags(false, false));
    assertThat(drawn.inlays()).isEmpty();
    assertThat(drawn.paints().isEmpty()).isTrue();
  }

  @Example
  void hintsAreDrawnByTheirKind() {
    var e = entry();
    var all = DecorView.drawn(A, e, SYNTAX, INK, "source.java", flags(true, true));
    assertThat(all.inlays()).hasSize(2);
    var noTypes = Decorations.Flags.of(Options.NONE.with("inlay_hints.show_type_hints", "false"));
    var some = DecorView.drawn(A, e, SYNTAX, INK, "source.java", noTypes);
    assertThat(some.inlays()).extracting(i -> i.text()).containsExactly("x:");
  }

  @Provide
  Arbitrary<Decorations.Entry> entries() {
    var line = Arbitraries.strings().withChars("ab xy(").ofMinLength(0).ofMaxLength(14);
    var text = line.list().ofMinSize(1).ofMaxSize(6).map(ls -> Rope.of(String.join("\n", ls)));
    var hint =
        Combinators.combine(
                Arbitraries.integers().between(0, 6),
                Arbitraries.integers().between(0, 14),
                Arbitraries.of("x:", ": int", " "),
                Arbitraries.of(Lsp.HintKind.class))
            .as((l, c, label, kind) -> new Lsp.Hint(new Lsp.Pos(l, c), label, kind, false, true));
    var token =
        Combinators.combine(
                Arbitraries.integers().between(0, 6),
                Arbitraries.integers().between(0, 14),
                Arbitraries.integers().between(0, 4),
                Arbitraries.of("function", "parameter", "property", "keyword"))
            .as((l, c, n, type) -> new Lsp.Token(l, c, n, type, List.of()));
    return Combinators.combine(text, hint.list().ofMaxSize(8), token.list().ofMaxSize(8))
        .as((t, hs, ts) -> {
          var sorted = new java.util.ArrayList<>(ts);
          sorted.sort(
              java.util.Comparator.comparingInt(Lsp.Token::line)
                  .thenComparingInt(Lsp.Token::character));
          return Decorations.placed(t, new Decorations.Answer(hs, sorted));
        });
  }

  @Property
  void aDrawingCarriedThroughAnEditEqualsOneDrawnAnew(
      @ForAll("entries") Decorations.Entry before,
      @ForAll @IntRange(min = 0, max = 90) int at,
      @ForAll @IntRange(min = 0, max = 4) int cut,
      @ForAll @StringLength(max = 3) @CharRange(from = 'a', to = 'c') String typed,
      @ForAll boolean hints,
      @ForAll boolean tokens) {
    var text = before.text();
    int from = Math.min(at, text.length());
    int to = Math.min(from + cut, text.length());
    var after = text.replace(from, to, Rope.of(typed));
    var f = flags(hints, tokens);
    var was = DecorView.fresh(before, SYNTAX, INK, "source.java", f);
    var e = before.moved(after);
    var carried = DecorView.carried(before, was, e);
    if (!after.equals(text)) {
      assertThat(carried).isNotNull();
    }
    if (carried != null) {
      assertThat(carried).isEqualTo(DecorView.fresh(e, SYNTAX, INK, "source.java", f));
    }
  }

  @Example
  void aFreshAnswerIsNotCarried() {
    var e = entry();
    var was = DecorView.fresh(e, SYNTAX, INK, "source.java", flags(true, true));
    var other =
        Decorations.placed(
            e.text().replace(0, 0, Rope.of("x")), new Decorations.Answer(List.of(), List.of()));
    assertThat(DecorView.carried(e, was, other)).isNull();
  }

  @Example
  void theSameEntryAndLookGiveTheSameInstances() {
    var a = entry();
    var b = entry();
    var f = flags(true, true);
    var first = DecorView.drawn(A, a, SYNTAX, INK, "source.java", f);
    DecorView.drawn(B, b, SYNTAX, INK, "source.java", f);
    var again = DecorView.drawn(A, a, SYNTAX, INK, "source.java", f);
    assertThat(again).isSameAs(first);
    assertThat(again.inlays()).isSameAs(first.inlays());
    assertThat(again.paints()).isSameAs(first.paints());
    assertThat(DecorView.drawn(A, a, SYNTAX, INK, "source.java", flags(true, false)))
        .isNotSameAs(first);
  }
}
