package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Semantic tokens as the protocol sends them. Laws: encoding sorted tokens of the legend and
 * decoding gives them back; decoding data of the legend and encoding gives it back; a type the
 * legend lacks is left out, and so is a short tail.
 */
class LspTokensLawsTest {

  private static final List<String> TYPES = Lsp.TOKEN_TYPES;
  private static final List<String> MODIFIERS = Lsp.TOKEN_MODIFIERS;

  @Property(tries = 500)
  void encodingThenDecodingGivesTheTokensBack(@ForAll("tokens") List<Lsp.Token> tokens) {
    assertThat(Lsp.tokens(Lsp.encodeTokens(tokens, TYPES, MODIFIERS), TYPES, MODIFIERS))
        .isEqualTo(tokens);
  }

  @Property(tries = 500)
  void decodingThenEncodingGivesTheDataBack(@ForAll("data") int[] data) {
    assertThat(Lsp.encodeTokens(Lsp.tokens(data, TYPES, MODIFIERS), TYPES, MODIFIERS))
        .isEqualTo(data);
  }

  @Property(tries = 200)
  void anUnknownTypeAndAShortTailAreLeftOut(@ForAll("data") int[] data) {
    var longer = Arrays.copyOf(data, data.length + 3);
    assertThat(Lsp.tokens(longer, TYPES, MODIFIERS)).isEqualTo(Lsp.tokens(data, TYPES, MODIFIERS));
    if (data.length >= 5) {
      var unknown = data.clone();
      unknown[3] = TYPES.size();
      assertThat(Lsp.tokens(unknown, TYPES, MODIFIERS)).hasSize(data.length / 5 - 1);
    }
  }

  @Provide
  Arbitrary<List<Lsp.Token>> tokens() {
    var step =
        Combinators.combine(
                Arbitraries.integers().between(0, 3),
                Arbitraries.integers().between(0, 20),
                Arbitraries.integers().between(0, 12),
                Arbitraries.of(TYPES),
                Arbitraries.of(MODIFIERS).set().ofMaxSize(3))
            .as((lines, gap, length, type, mods) ->
                new int[] {lines, gap, length, TYPES.indexOf(type), bits(mods)});
    return step.list()
        .ofMaxSize(40)
        .map(steps -> {
          var out = new ArrayList<Lsp.Token>();
          int line = 0;
          int end = 0;
          for (var s : steps) {
            line += s[0];
            int start = s[0] == 0 ? end + s[1] : s[1];
            out.add(new Lsp.Token(line, start, s[2], TYPES.get(s[3]), named(s[4])));
            end = start + s[2];
          }
          return out;
        });
  }

  @Provide
  Arbitrary<int[]> data() {
    return tokens().map(t -> Lsp.encodeTokens(t, TYPES, MODIFIERS));
  }

  private static int bits(Set<String> mods) {
    int b = 0;
    for (var m : mods) {
      b |= 1 << MODIFIERS.indexOf(m);
    }
    return b;
  }

  private static List<String> named(int bits) {
    var out = new ArrayList<String>();
    for (int k = 0; k < MODIFIERS.size(); k++) {
      if ((bits & (1 << k)) != 0) {
        out.add(MODIFIERS.get(k));
      }
    }
    return out;
  }
}
