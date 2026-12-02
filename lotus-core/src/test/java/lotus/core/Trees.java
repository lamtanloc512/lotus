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

    private Trees() {
    }

    static final TextMeasurer TEXT = TextMeasurer.monospace();

    static Arbitrary<Node<String>> trees() {
        return Arbitraries.recursive(Trees::leaf, Trees::box, 0, 4);
    }

    static Arbitrary<Size> viewports() {
        var side = Arbitraries.integers().between(0, 800).map(i -> (float) i);
        return Combinators.combine(side, side).as(Size::new);
    }

    private static Arbitrary<Node<String>> leaf() {
        var text = Combinators.combine(
                        Arbitraries.strings().withCharRange('a', 'z').ofMaxLength(12),
                        Arbitraries.of(10f, 14f, 20f, 24f).injectNull(0.5))
                .as((content, size) -> {
                    var style = size == null ? Style.empty() : Style.empty().fontSize(size);
                    return (Node<String>) new Node.Text<String>(content, style);
                });
        var spacer = Arbitraries.integers().between(1, 3).map(g -> (Node<String>) new Node.Spacer<String>(g));
        return Arbitraries.oneOf(text, text, text, spacer); // three texts to one spacer
    }

    private static Arbitrary<Node<String>> box(Arbitrary<Node<String>> child) {
        var style = Combinators.combine(
                Arbitraries.integers().between(0, 20).injectNull(0.5),
                Arbitraries.integers().between(0, 12).injectNull(0.5),
                Arbitraries.of(Align.class).injectNull(0.5)).as((pad, gap, align) -> {
                    var s = Style.empty();
                    if (pad != null) s = s.padding(Insets.all(pad));
                    if (gap != null) s = s.gap(gap);
                    if (align != null) s = s.align(align);
                    return s;
                });
        return Combinators.combine(
                Arbitraries.of(Axis.class),
                child.list().ofMaxSize(4),
                style,
                Arbitraries.integers().between(0, 99).injectNull(0.6),
                Arbitraries.of(true, false)).as((axis, children, s, message, keyed) -> {
                    var kids = new ArrayList<Node<String>>();
                    for (int i = 0; i < children.size(); i++) {
                        kids.add(keyed ? new Node.Keyed<>(Key.of(i), children.get(i)) : children.get(i));
                    }
                    List<Handler<String>> handlers = message == null
                            ? List.of() : List.of(new Handler.OnPress<>("m" + message));
                    return (Node<String>) new Node.Box<>(axis, kids, s, handlers);
                });
    }
}
