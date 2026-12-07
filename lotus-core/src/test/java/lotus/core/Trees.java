package lotus.core;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Handler;
import lotus.api.Insets;
import lotus.api.Key;
import lotus.api.Node;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/** Random, depth-bounded node trees for layout and hit-test properties. */
final class Trees {

  private Trees() {}

  static final TextMeasurer TEXT = TextMeasurer.monospace();

  static Arbitrary<Node<String>> trees() {
    return Arbitraries.recursive(Trees::leaf, Trees::box, 0, 4);
  }

  static Arbitrary<Size> viewports() {
    var side = Arbitraries.integers().between(0, 800).map(i -> (float) i);
    return Combinators.combine(side, side).as(Size::new);
  }

  private static Arbitrary<Node<String>> leaf() {
    var words =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .ofMinLength(1)
            .ofMaxLength(8)
            .list()
            .ofMaxSize(6)
            .map(ws -> String.join(" ", ws));
    var text =
        Combinators.combine(
                words,
                Arbitraries.of(10f, 14f, 20f, 24f).injectNull(0.5),
                Arbitraries.of(1.2f, 1.5f).injectNull(0.7),
                Arbitraries.integers().between(1, 3).injectNull(0.7))
            .as((content, size, lineHeight, maxLines) -> {
              var style = size == null ? Style.empty() : Style.empty().fontSize(size);
              if (lineHeight != null) style = style.lineHeight(lineHeight);
              if (maxLines != null) style = style.maxLines(maxLines);
              return new Node.Text<String>(content, style);
            })
            .flatMap(t -> sizing().map(extra -> (Node<String>) t.style(extra)));
    var spacer =
        Arbitraries.integers().between(1, 3).map(g -> (Node<String>) new Node.Spacer<String>(g));
    var input =
        Combinators.combine(words, words, Arbitraries.of(10f, 14f, 20f), sizing())
            .as((value, placeholder, size, extra) ->
                (Node<String>)
                    new Node.Input<String>(
                        value,
                        placeholder,
                        Style.empty().fontSize(size).combine(extra),
                        Style.empty(),
                        v -> "change:" + v,
                        false));
    var side = Arbitraries.integers().between(1, 400);
    var picture =
        Combinators.combine(side, side, sizing())
            .as((w, h, extra) ->
                (Node<String>)
                    new Node.Picture<String>(
                        PictureLayoutLawsTest.picture(w, h), Node.Picture.Fit.CONTAIN, extra));
    return Arbitraries.frequencyOf(
        net.jqwik.api.Tuple.of(6, text),
        net.jqwik.api.Tuple.of(2, spacer),
        net.jqwik.api.Tuple.of(1, input),
        net.jqwik.api.Tuple.of(1, picture));
  }

  /** Sometimes a fixed width, height or grow; mostly nothing. */
  private static Arbitrary<Style> sizing() {
    var side = Arbitraries.integers().between(0, 300).map(i -> (float) i).injectNull(0.8);
    var grow = Arbitraries.integers().between(1, 3).map(i -> (float) i).injectNull(0.8);
    var maxWidth = Arbitraries.integers().between(0, 400).map(i -> (float) i).injectNull(0.85);
    return Combinators.combine(side, side, grow, maxWidth)
        .as((w, h, g, mw) -> {
          var s = Style.empty();
          if (w != null) s = s.width(w);
          if (h != null) s = s.height(h);
          if (g != null) s = s.grow(g);
          if (mw != null) s = s.maxWidth(mw);
          return s;
        });
  }

  private static Arbitrary<Node<String>> box(Arbitrary<Node<String>> child) {
    var style =
        Combinators.combine(
                Arbitraries.integers().between(0, 20).injectNull(0.5),
                Arbitraries.integers().between(0, 12).injectNull(0.5),
                Arbitraries.of(Align.class).injectNull(0.5),
                sizing(),
                Arbitraries.of(lotus.api.ScrollAnchor.class).injectNull(0.8))
            .as((pad, gap, align, sizing, scroll) -> {
              var s = sizing;
              if (scroll != null) s = s.scrollY(scroll);
              if (pad != null) s = s.padding(Insets.all(pad));
              if (gap != null) s = s.gap(gap);
              if (align != null) s = s.align(align);
              return s;
            });
    return Combinators.combine(
            Arbitraries.of(
                Axis.ROW, Axis.COLUMN), // flex laws; stacks have their own (StreamAndStackTest)
            child.list().ofMaxSize(4),
            style,
            Arbitraries.integers().between(0, 99).injectNull(0.6),
            Arbitraries.of(true, false))
        .as((axis, children, s, message, keyed) -> {
          var kids = new ArrayList<Node<String>>();
          for (int i = 0; i < children.size(); i++) {
            kids.add(keyed ? new Node.Keyed<>(Key.of(i), children.get(i)) : children.get(i));
          }
          List<Handler<String>> handlers =
              message == null ? List.of() : List.of(new Handler.OnPress<>("m" + message));
          return (Node<String>) new Node.Box<>(axis, kids, s, handlers);
        });
  }
}
