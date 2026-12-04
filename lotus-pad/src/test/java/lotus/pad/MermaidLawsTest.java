package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of reading, laying out and drawing Mermaid diagrams. */
class MermaidLawsTest {

    private static final Mermaid.Palette PALETTE = new Mermaid.Palette(Color.rgb(0, 0, 0), Color.rgb(200, 220, 255),
            Color.rgb(40, 80, 200), Color.rgb(90, 90, 90), Color.rgb(255, 255, 255), Color.rgb(200, 200, 200),
            Color.rgb(240, 240, 240), Color.rgb(255, 240, 200), Color.rgb(200, 150, 0));

    /** A flowchart as written: nodes with a shape each, links between them by index. */
    record Chart(String dir, List<String> shapes, List<int[]> links, List<String> heads) {
        String text() {
            var out = new StringBuilder("flowchart " + dir + "\n");
            for (int i = 0; i < shapes.size(); i++) {
                var s = shapes.get(i);
                int half = s.length() / 2;
                out.append("  n").append(i).append(s, 0, half).append("Node ").append(i).append(s.substring(half)).append('\n');
            }
            for (int i = 0; i < links.size(); i++) {
                out.append("  n").append(links.get(i)[0]).append(' ').append(heads.get(i)).append(" n")
                        .append(links.get(i)[1]).append('\n');
            }
            return out.toString();
        }
    }

    @Provide
    Arbitrary<Chart> charts() {
        var shapes = Arbitraries.of("[]", "()", "([])", "(())", "{}", "{{}}", "[[]]", "[()]", "[//]", "[/\\]");
        var heads = Arbitraries.of("-->", "---", "-.->", "==>", "--o", "--x", "<-->", "-- label -->", "-->|why|");
        return Arbitraries.integers().between(1, 10).flatMap(n -> Combinators.combine(
                Arbitraries.of("TD", "TB", "BT", "LR", "RL"),
                shapes.list().ofSize(n),
                Combinators.combine(Arbitraries.integers().between(0, n - 1), Arbitraries.integers().between(0, n - 1))
                        .as((a, b) -> new int[] {a, b}).list().ofMaxSize(14),
                heads.list().ofSize(14)).as(Chart::new));
    }

    @Property
    void readingNeverThrows(@ForAll String text) {
        assertThat(Mermaid.parse(text)).isNotNull();
        assertThat(Mermaid.drawn(text, PALETTE)).isNotNull();
        assertThat(Mermaid.drawn("flowchart LR\n" + text, PALETTE)).isNotNull();
        assertThat(Mermaid.drawn("sequenceDiagram\n" + text, PALETTE)).isNotNull();
    }

    @Property
    void aWrittenFlowchartReadsBackItsNodesAndLinks(@ForAll("charts") Chart c) {
        var flow = (Mermaid.Flow) Mermaid.parse(c.text());
        assertThat(flow.nodes()).extracting(Mermaid.FlowNode::id)
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, c.shapes().size()).mapToObj(i -> "n" + i).toList());
        assertThat(flow.nodes()).allMatch(n -> n.label().equals("Node " + n.id().substring(1)));
        assertThat(flow.edges()).hasSize(c.links().size());
        for (int i = 0; i < c.links().size(); i++) {
            assertThat(flow.edges().get(i).from()).isEqualTo("n" + c.links().get(i)[0]);
            assertThat(flow.edges().get(i).to()).isEqualTo("n" + c.links().get(i)[1]);
        }
    }

    @Property
    void everyNodeIsPlacedOnceInsideTheDrawingAndNoneOverlap(@ForAll("charts") Chart c) {
        var flow = (Mermaid.Flow) Mermaid.parse(c.text());
        var laid = Mermaid.layout(flow);
        assertThat(laid.boxes().keySet()).containsExactlyElementsOf(flow.nodes().stream().map(Mermaid.FlowNode::id).toList());
        var boxes = new ArrayList<>(laid.boxes().values());
        for (var b : boxes) {
            assertThat(b.x()).isGreaterThanOrEqualTo(0);
            assertThat(b.y()).isGreaterThanOrEqualTo(0);
            assertThat(b.x() + b.w()).isLessThanOrEqualTo(laid.width() + 0.01f);
            assertThat(b.y() + b.h()).isLessThanOrEqualTo(laid.height() + 0.01f);
        }
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                assertThat(boxes.get(i).overlaps(boxes.get(j))).as("%s and %s", boxes.get(i), boxes.get(j)).isFalse();
            }
        }
    }

    @Property
    void aLinkRunsFromItsSourceToItsTargetAlongTheRanks(@ForAll("charts") Chart c) {
        var flow = (Mermaid.Flow) Mermaid.parse(c.text());
        var laid = Mermaid.layout(flow);
        for (int i = 0; i < flow.edges().size(); i++) {
            var e = flow.edges().get(i);
            var route = laid.routes().get(i);
            var a = laid.boxes().get(e.from());
            var b = laid.boxes().get(e.to());
            if (e.from().equals(e.to())) {
                continue;
            }
            assertThat(route.size()).isGreaterThanOrEqualTo(2);
            assertThat(route.getFirst().x()).isCloseTo(a.cx(), within(0.01f));
            assertThat(route.getFirst().y()).isCloseTo(a.cy(), within(0.01f));
            assertThat(route.getLast().x()).isCloseTo(b.cx(), within(0.01f));
            assertThat(route.getLast().y()).isCloseTo(b.cy(), within(0.01f));
        }
    }

    @Property
    void aClippedEndIsOnTheLineFromTheCentreAndInsideTheBox(@ForAll("charts") Chart c) {
        var flow = (Mermaid.Flow) Mermaid.parse(c.text());
        var laid = Mermaid.layout(flow);
        for (var node : flow.nodes()) {
            var b = laid.boxes().get(node.id());
            for (var q : List.of(new Mermaid.Point(b.cx() + 500, b.cy() + 3), new Mermaid.Point(b.cx() - 7, b.cy() - 400))) {
                var p = Mermaid.clip(b, node.shape(), q);
                assertThat(p.x()).isBetween(b.x() - 0.01f, b.x() + b.w() + 0.01f);
                assertThat(p.y()).isBetween(b.y() - 0.01f, b.y() + b.h() + 0.01f);
                float cross = (p.x() - b.cx()) * (q.y() - b.cy()) - (p.y() - b.cy()) * (q.x() - b.cx());
                assertThat(Math.abs(cross)).isLessThan(0.5f * (float) Math.hypot(q.x() - b.cx(), q.y() - b.cy()));
            }
        }
    }

    /** A sequence as written: messages between participants by index, with text. */
    record Talk(int people, List<int[]> messages, List<String> texts) {
        String text() {
            var out = new StringBuilder("sequenceDiagram\n");
            for (int i = 0; i < people; i++) {
                out.append("  participant p").append(i).append(" as Person ").append(i).append('\n');
            }
            for (int i = 0; i < messages.size(); i++) {
                out.append("  p").append(messages.get(i)[0]).append("->>p").append(messages.get(i)[1]).append(": ")
                        .append(texts.get(i)).append('\n');
            }
            return out.toString();
        }
    }

    @Provide
    Arbitrary<Talk> talks() {
        return Arbitraries.integers().between(1, 6).flatMap(n -> Combinators.combine(
                Arbitraries.just(n),
                Combinators.combine(Arbitraries.integers().between(0, n - 1), Arbitraries.integers().between(0, n - 1))
                        .as((a, b) -> new int[] {a, b}).list().ofMaxSize(12),
                Arbitraries.strings().alpha().numeric().withChars(' ').ofMinLength(1).ofMaxLength(40)
                        .map(s -> s.isBlank() ? "x" : s.strip()).list().ofSize(12)).as(Talk::new));
    }

    @Property
    void messagesAreDrawnInOrderAndEachTextFitsBetweenItsParticipants(@ForAll("talks") Talk t) {
        var seq = (Mermaid.Sequence) Mermaid.parse(t.text());
        assertThat(seq.actors()).hasSize(t.people());
        assertThat(seq.steps()).hasSize(t.messages().size());
        var rows = Mermaid.rows(seq);
        for (int i = 0; i < seq.steps().size(); i++) {
            assertThat(rows.tops()[i + 1]).isGreaterThan(rows.tops()[i]);
        }
        for (int i = 1; i < rows.centres().length; i++) {
            assertThat(rows.centres()[i]).isGreaterThan(rows.centres()[i - 1]);
        }
        for (var step : seq.steps()) {
            var m = (Mermaid.Message) step;
            int a = Integer.parseInt(m.from().substring(1));
            int b = Integer.parseInt(m.to().substring(1));
            if (a != b) {
                assertThat(Math.abs(rows.centres()[b] - rows.centres()[a]))
                        .isGreaterThanOrEqualTo(Mermaid.width(m.text(), Mermaid.SEQ_TEXT));
            }
        }
        assertThat(rows.centres()[rows.centres().length - 1]).isLessThan(rows.width());
    }

    @Example
    void otherKindsAreShownAsWrittenWithAReason() {
        assertThat(Mermaid.drawn("pie title Pets\n  \"Dogs\" : 3", PALETTE))
                .isInstanceOfSatisfying(Mermaid.Failed.class, f -> assertThat(f.why()).contains("pie"));
        assertThat(Mermaid.drawn("", PALETTE)).isInstanceOf(Mermaid.Failed.class);
    }

    @Example
    void labelsShapesAndBlocksAreRead() {
        var flow = (Mermaid.Flow) Mermaid.parse("""
                graph LR
                  %% a comment
                  A["Quoted <br> two"] -- yes --> B{Choose}
                  B -->|no| C[(Store)] & D>Flag]
                  classDef red fill:#f00
                  subgraph S [The group]
                    E((Round))
                  end
                """);
        assertThat(flow.dir()).isEqualTo(Mermaid.Dir.LR);
        assertThat(flow.nodes()).extracting(Mermaid.FlowNode::shape).containsExactly(Mermaid.Shape.RECT,
                Mermaid.Shape.DIAMOND, Mermaid.Shape.CYLINDER, Mermaid.Shape.ASYMMETRIC, Mermaid.Shape.CIRCLE);
        assertThat(flow.nodes().getFirst().label()).isEqualTo("Quoted\ntwo");
        assertThat(flow.edges()).extracting(Mermaid.Edge::label).containsExactly("yes", "no", "no");
        assertThat(flow.groups()).singleElement().satisfies(g -> {
            assertThat(g.title()).isEqualTo("The group");
            assertThat(g.members()).containsExactly("E");
        });
        var seq = (Mermaid.Sequence) Mermaid.parse("""
                sequenceDiagram
                  actor A as Alice
                  A->>+B: Hi
                  alt fine
                    B-->>-A: Good
                  else not
                    B--xA: Bad
                  end
                  Note over A,B: done
                """);
        assertThat(seq.actors()).extracting(Mermaid.Actor::person).containsExactly(true, false);
        assertThat(seq.steps()).hasSize(7);
        assertThat(seq.steps().get(0)).isEqualTo(new Mermaid.Message("A", "B", "Hi", false, Mermaid.Tip.ARROW, 1));
        assertThat(seq.steps().get(3)).isEqualTo(new Mermaid.Else("not"));
    }
}
