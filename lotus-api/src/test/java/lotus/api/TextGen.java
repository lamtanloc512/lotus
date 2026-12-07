package lotus.api;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/** Generators for {@link Rope}, {@link Delta} and the cases their laws need. */
final class TextGen {

  private TextGen() {}

  /** Short strings of line breaks, carriage returns, letters, an accent and a surrogate pair. */
  static Arbitrary<String> strings(int maxTokens) {
    return Arbitraries.of("a", "b", "\n", "\n", "\r", "é", "😀")
        .list()
        .ofMaxSize(maxTokens)
        .map(parts -> String.join("", parts));
  }

  /** Ropes built from one string, or by joining slices of several. */
  static Arbitrary<Rope> ropes() {
    var whole = strings(40).map(Rope::of);
    var joined =
        strings(12)
            .list()
            .ofMaxSize(5)
            .map(parts -> {
              var r = Rope.empty();
              for (var p : parts) {
                r = r.concat(Rope.of("<" + p + ">").slice(1, p.length() + 1));
              }
              return r;
            });
    return Arbitraries.oneOf(whole, joined);
  }

  /**
   * Deltas for a text of {@code length}: up to four ranges from sorted cut points, some touching or
   * empty, each replaced by a short string.
   */
  static Arbitrary<Delta> deltas(int length) {
    var cuts =
        Arbitraries.integers()
            .between(0, length)
            .list()
            .ofMaxSize(8)
            .map(l -> l.stream().sorted().toList());
    var texts = strings(4).list().ofSize(4);
    return Combinators.combine(cuts, texts)
        .as((c, t) -> {
          var out = new ArrayList<Delta.Replace>();
          for (int i = 0; i + 1 < c.size(); i += 2) {
            out.add(new Delta.Replace(c.get(i), c.get(i + 1), Rope.of(t.get(i / 2))));
          }
          return new Delta(length, out);
        });
  }

  /** A text and a delta for it. */
  record Edited(Rope text, Delta delta) {}

  /** A text and three deltas, each for the result of the one before. */
  record Chain(Rope text, Delta a, Delta b, Delta c) {}

  static Arbitrary<Edited> edited() {
    return ropes().flatMap(t -> deltas(t.length()).map(d -> new Edited(t, d)));
  }

  static Arbitrary<Chain> chains() {
    return ropes()
        .flatMap(t ->
            deltas(t.length())
                .flatMap(a ->
                    deltas(a.lengthAfter())
                        .flatMap(b -> deltas(b.lengthAfter()).map(c -> new Chain(t, a, b, c)))));
  }

  /** Every offset of {@code text}, from 0 to its length. */
  static List<Integer> offsets(CharSequence text) {
    var out = new ArrayList<Integer>(text.length() + 1);
    for (int i = 0; i <= text.length(); i++) {
      out.add(i);
    }
    return out;
  }
}
