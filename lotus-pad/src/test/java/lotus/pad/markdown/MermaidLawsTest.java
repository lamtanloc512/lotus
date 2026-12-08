package lotus.pad.markdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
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

  private static final Mermaid.Palette PALETTE =
      new Mermaid.Palette(
          Color.rgb(0, 0, 0),
          Color.rgb(200, 220, 255),
          Color.rgb(40, 80, 200),
          Color.rgb(90, 90, 90),
          Color.rgb(255, 255, 255),
          Color.rgb(200, 200, 200),
          Color.rgb(240, 240, 240),
          Color.rgb(255, 240, 200),
          Color.rgb(200, 150, 0),
          Color.rgb(200, 30, 30),
          List.of(Color.rgb(40, 80, 200), Color.rgb(30, 160, 60), Color.rgb(200, 160, 0)));

  /** A flowchart as written: nodes with a shape each, links between them by index. */
  record Chart(String dir, List<String> shapes, List<int[]> links, List<String> heads) {
    String text() {
      var out = new StringBuilder("flowchart " + dir + "\n");
      for (int i = 0; i < shapes.size(); i++) {
        var s = shapes.get(i);
        int half = s.length() / 2;
        out.append("  n")
            .append(i)
            .append(s, 0, half)
            .append("Node ")
            .append(i)
            .append(s.substring(half))
            .append('\n');
      }
      for (int i = 0; i < links.size(); i++) {
        out.append("  n")
            .append(links.get(i)[0])
            .append(' ')
            .append(heads.get(i))
            .append(" n")
            .append(links.get(i)[1])
            .append('\n');
      }
      return out.toString();
    }
  }

  @Provide
  Arbitrary<Chart> charts() {
    var shapes =
        Arbitraries.of("[]", "()", "([])", "(())", "{}", "{{}}", "[[]]", "[()]", "[//]", "[/\\]");
    var heads =
        Arbitraries.of(
            "-->", "---", "-.->", "==>", "--o", "--x", "<-->", "-- label -->", "-->|why|");
    return Arbitraries.integers()
        .between(1, 10)
        .flatMap(n ->
            Combinators.combine(
                    Arbitraries.of("TD", "TB", "BT", "LR", "RL"),
                    shapes.list().ofSize(n),
                    Combinators.combine(
                            Arbitraries.integers().between(0, n - 1),
                            Arbitraries.integers().between(0, n - 1))
                        .as((a, b) -> new int[] {a, b})
                        .list()
                        .ofMaxSize(14),
                    heads.list().ofSize(14))
                .as(Chart::new));
  }

  @Property
  void readingNeverThrows(@ForAll String text) {
    assertThat(Mermaid.parse(text)).isNotNull();
    assertThat(Mermaid.drawn(text, PALETTE)).isNotNull();
    assertThat(Mermaid.drawn("flowchart LR\n" + text, PALETTE)).isNotNull();
    assertThat(Mermaid.drawn("sequenceDiagram\n" + text, PALETTE)).isNotNull();
    assertThat(Mermaid.drawn("classDiagram\n" + text, PALETTE)).isNotNull();
    assertThat(Mermaid.drawn("stateDiagram-v2\n" + text, PALETTE)).isNotNull();
  }

  @Property
  void aWrittenFlowchartReadsBackItsNodesAndLinks(@ForAll("charts") Chart c) {
    var flow = (Mermaid.Flow) Mermaid.parse(c.text());
    assertThat(flow.nodes())
        .extracting(Mermaid.FlowNode::id)
        .containsExactlyElementsOf(
            IntStream.range(0, c.shapes().size()).mapToObj(i -> "n" + i).toList());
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
    assertThat(laid.boxes().keySet())
        .containsExactlyElementsOf(flow.nodes().stream().map(Mermaid.FlowNode::id).toList());
    var boxes = new ArrayList<>(laid.boxes().values());
    for (var b : boxes) {
      assertThat(b.x()).isGreaterThanOrEqualTo(0);
      assertThat(b.y()).isGreaterThanOrEqualTo(0);
      assertThat(b.x() + b.w()).isLessThanOrEqualTo(laid.width() + 0.01f);
      assertThat(b.y() + b.h()).isLessThanOrEqualTo(laid.height() + 0.01f);
    }
    for (int i = 0; i < boxes.size(); i++) {
      for (int j = i + 1; j < boxes.size(); j++) {
        assertThat(boxes.get(i).overlaps(boxes.get(j)))
            .as("%s and %s", boxes.get(i), boxes.get(j))
            .isFalse();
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
      for (var q :
          List.of(
              new Mermaid.Point(b.cx() + 500, b.cy() + 3),
              new Mermaid.Point(b.cx() - 7, b.cy() - 400))) {
        var p = Mermaid.clip(b, node.shape(), q);
        assertThat(p.x()).isBetween(b.x() - 0.01f, b.x() + b.w() + 0.01f);
        assertThat(p.y()).isBetween(b.y() - 0.01f, b.y() + b.h() + 0.01f);
        float cross = (p.x() - b.cx()) * (q.y() - b.cy()) - (p.y() - b.cy()) * (q.x() - b.cx());
        assertThat(Math.abs(cross))
            .isLessThan(0.5f * (float) Math.hypot(q.x() - b.cx(), q.y() - b.cy()));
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
        out.append("  p")
            .append(messages.get(i)[0])
            .append("->>p")
            .append(messages.get(i)[1])
            .append(": ")
            .append(texts.get(i))
            .append('\n');
      }
      return out.toString();
    }
  }

  @Provide
  Arbitrary<Talk> talks() {
    return Arbitraries.integers()
        .between(1, 6)
        .flatMap(n ->
            Combinators.combine(
                    Arbitraries.just(n),
                    Combinators.combine(
                            Arbitraries.integers().between(0, n - 1),
                            Arbitraries.integers().between(0, n - 1))
                        .as((a, b) -> new int[] {a, b})
                        .list()
                        .ofMaxSize(12),
                    Arbitraries.strings()
                        .alpha()
                        .numeric()
                        .withChars(' ')
                        .ofMinLength(1)
                        .ofMaxLength(40)
                        .map(s -> s.isBlank() ? "x" : s.strip())
                        .list()
                        .ofSize(12))
                .as(Talk::new));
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

  /**
   * A graph to lay out: nodes, groups nested by parent, links between any of them, notes kept
   * beside.
   */
  @Provide
  Arbitrary<Mermaid.Graph> graphs() {
    return Arbitraries.integers()
        .between(1, 12)
        .flatMap(n ->
            Arbitraries.integers()
                .between(0, 5)
                .flatMap(g ->
                    Combinators.combine(
                            Arbitraries.of(Mermaid.Dir.values()),
                            Combinators.combine(
                                    Arbitraries.integers().between(16, 160),
                                    Arbitraries.integers().between(14, 80))
                                .as((w, h) -> new Mermaid.Box(0, 0, w, h))
                                .list()
                                .ofSize(n),
                            Arbitraries.integers().between(-1, g - 1).list().ofSize(n),
                            Combinators.combine(
                                    Arbitraries.integers().between(-1, 4),
                                    Arbitraries.of("", "Group", "A wide group title"),
                                    Arbitraries.of(Mermaid.Dir.values()).optional())
                                .as((parent, title, dir) -> new Object[] {parent, title, dir})
                                .list()
                                .ofSize(g),
                            Combinators.combine(
                                    Arbitraries.integers().between(0, n + g - 1),
                                    Arbitraries.integers().between(0, n + g - 1),
                                    Arbitraries.of("", "go", "two\nlines"))
                                .as((a, b, l) -> new Object[] {a, b, l})
                                .list()
                                .ofMaxSize(16),
                            Combinators.combine(
                                    Arbitraries.integers().between(0, n - 1),
                                    Arbitraries.integers().between(0, n + g - 1),
                                    Arbitraries.of(true, false))
                                .as((a, b, left) -> new Object[] {a, b, left})
                                .list()
                                .ofMaxSize(3))
                        .as((dir, sizes, member, groupSpecs, links, besides) -> {
                          var ids = new ArrayList<String>();
                          var sizeMap = new LinkedHashMap<String, Mermaid.Box>();
                          for (int i = 0; i < n; i++) {
                            sizeMap.put("n" + i, sizes.get(i));
                            ids.add("n" + i);
                          }
                          var groups = new ArrayList<Mermaid.Group>();
                          for (int i = 0; i < g; i++) {
                            int parent = (Integer) groupSpecs.get(i)[0];
                            var members = new ArrayList<String>();
                            for (int k = 0; k < n; k++) {
                              if (member.get(k) == i) {
                                members.add("n" + k);
                              }
                            }
                            @SuppressWarnings("unchecked")
                            var d = (Optional<Mermaid.Dir>) groupSpecs.get(i)[2];
                            groups.add(
                                new Mermaid.Group(
                                    "g" + i,
                                    (String) groupSpecs.get(i)[1],
                                    parent >= 0 && parent < i ? "g" + parent : "",
                                    d,
                                    members));
                            ids.add("g" + i);
                          }
                          var ls =
                              links.stream()
                                  .map(l ->
                                      new Mermaid.Link(
                                          ids.get((Integer) l[0]),
                                          ids.get((Integer) l[1]),
                                          (String) l[2]))
                                  .toList();
                          var bs =
                              besides.stream()
                                  .map(b ->
                                      new Mermaid.Beside(
                                          "n" + b[0], ids.get((Integer) b[1]), (Boolean) b[2]))
                                  .toList();
                          return new Mermaid.Graph(dir, sizeMap, ls, groups, bs);
                        })));
  }

  /** The group directly holding each node and each group ({@code ""} at the top). */
  private static Map<String, String> parents(Mermaid.Graph g) {
    var out = new HashMap<String, String>();
    g.sizes().keySet().forEach(id -> out.put(id, ""));
    for (var c : g.groups()) {
      out.put(c.id(), c.parent());
      c.members().forEach(m -> out.put(m, c.id()));
    }
    return out;
  }

  private static boolean holds(String group, String id, Map<String, String> parents) {
    for (var x = parents.get(id); x != null && !x.isEmpty(); x = parents.get(x)) {
      if (x.equals(group)) {
        return true;
      }
    }
    return false;
  }

  private static boolean inside(Mermaid.Box in, Mermaid.Box out) {
    return in.x() >= out.x() - 0.01f
        && in.y() >= out.y() - 0.01f
        && in.x() + in.w() <= out.x() + out.w() + 0.01f
        && in.y() + in.h() <= out.y() + out.h() + 0.01f;
  }

  @Property
  void aGroupsFrameHoldsItsMembersAndNothingElse(@ForAll("graphs") Mermaid.Graph g) {
    var laid = Mermaid.layout(g);
    var parents = parents(g);
    assertThat(laid.boxes().keySet()).containsExactlyElementsOf(g.sizes().keySet());
    var boxes = new ArrayList<>(laid.boxes().entrySet());
    for (var e : boxes) {
      var b = e.getValue();
      assertThat(b.w()).isEqualTo(g.sizes().get(e.getKey()).w());
      assertThat(b.x()).isGreaterThanOrEqualTo(-0.01f);
      assertThat(b.y()).isGreaterThanOrEqualTo(-0.01f);
      assertThat(b.x() + b.w()).isLessThanOrEqualTo(laid.width() + 0.01f);
      assertThat(b.y() + b.h()).isLessThanOrEqualTo(laid.height() + 0.01f);
    }
    for (int i = 0; i < boxes.size(); i++) {
      for (int j = i + 1; j < boxes.size(); j++) {
        assertThat(boxes.get(i).getValue().overlaps(boxes.get(j).getValue()))
            .as("%s and %s", boxes.get(i), boxes.get(j))
            .isFalse();
      }
    }
    assertThat(laid.frames().keySet())
        .containsExactlyInAnyOrderElementsOf(g.groups().stream().map(Mermaid.Group::id).toList());
    laid.frames()
        .forEach((group, frame) -> {
          for (var e : boxes) {
            if (holds(group, e.getKey(), parents)) {
              assertThat(inside(e.getValue(), frame)).as("%s in %s", e.getKey(), group).isTrue();
            } else {
              assertThat(e.getValue().overlaps(frame))
                  .as("%s apart from %s", e.getKey(), group)
                  .isFalse();
            }
          }
          laid.frames()
              .forEach((other, f2) -> {
                if (other.equals(group)) {
                  return;
                }
                if (holds(group, other, parents)) {
                  assertThat(inside(f2, frame)).as("%s in %s", other, group).isTrue();
                } else if (!holds(other, group, parents)) {
                  assertThat(f2.overlaps(frame)).as("%s apart from %s", other, group).isFalse();
                }
              });
        });
  }

  @Property
  void aLinkRunsFromTheCentreOfOneEndToTheCentreOfTheOther(@ForAll("graphs") Mermaid.Graph g) {
    var laid = Mermaid.layout(g);
    for (int i = 0; i < g.links().size(); i++) {
      var link = g.links().get(i);
      var route = laid.routes().get(i);
      var a = laid.at(link.from()).orElseThrow();
      var b = laid.at(link.to()).orElseThrow();
      if (link.from().equals(link.to())) {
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
  void aNoteKeptBesideANodeStandsLevelWithItOnItsSide(@ForAll("graphs") Mermaid.Graph g) {
    var laid = Mermaid.layout(g);
    var parents = parents(g);
    var linked = new HashSet<String>();
    g.links()
        .forEach(l -> {
          linked.add(l.from());
          linked.add(l.to());
        });
    var notes = g.besides().stream().map(Mermaid.Beside::node).collect(Collectors.toSet());
    var seen = new HashSet<String>();
    for (var b : g.besides()) {
      boolean first = seen.add(b.node());
      if (!first
          || linked.contains(b.node())
          || notes.contains(b.target())
          || b.node().equals(b.target())
          || !g.sizes().containsKey(b.target())
          || !parents.get(b.node()).equals(parents.get(b.target()))) {
        continue;
      }
      var note = laid.boxes().get(b.node());
      var target = laid.boxes().get(b.target());
      var dir =
          g.groups().stream()
              .filter(c -> c.id().equals(parents.get(b.node())))
              .findFirst()
              .map(c -> along(g, c))
              .orElse(g.dir());
      boolean vertical = dir == Mermaid.Dir.TB || dir == Mermaid.Dir.BT;
      float level = vertical ? note.cy() - target.cy() : note.cx() - target.cx();
      float cross = vertical ? note.cx() - target.cx() : note.cy() - target.cy();
      assertThat(level).isCloseTo(0, within(0.01f));
      assertThat(b.left() ? cross < 0 : cross > 0).as("%s beside %s", b, target).isTrue();
    }
  }

  private static Mermaid.Dir along(Mermaid.Graph g, Mermaid.Group c) {
    var byId = new HashMap<String, Mermaid.Group>();
    g.groups().forEach(x -> byId.put(x.id(), x));
    for (var x = c; x != null; x = byId.get(x.parent())) {
      if (x.dir().isPresent()) {
        return x.dir().get();
      }
    }
    return g.dir();
  }

  /**
   * A class diagram as written: classes with members, relations between them by index with a marker
   * pair.
   */
  record Model(
      List<List<String>> attributes,
      List<List<String>> methods,
      List<int[]> relations,
      List<String> arrows) {
    String text() {
      var out = new StringBuilder("classDiagram\n");
      for (int i = 0; i < attributes.size(); i++) {
        out.append("  class C").append(i).append(" {\n");
        for (var a : attributes.get(i)) {
          out.append("    ").append(a).append('\n');
        }
        for (var m : methods.get(i)) {
          out.append("    ").append(m).append('\n');
        }
        out.append("  }\n");
      }
      for (int i = 0; i < relations.size(); i++) {
        out.append("  C")
            .append(relations.get(i)[0])
            .append(' ')
            .append(arrows.get(i))
            .append(" C")
            .append(relations.get(i)[1])
            .append(" : r")
            .append(i)
            .append('\n');
      }
      return out.toString();
    }
  }

  @Provide
  Arbitrary<Model> models() {
    var attribute =
        Combinators.combine(
                Arbitraries.of("+", "-", "#", "~", ""),
                Arbitraries.of("int", "String", "List~Long~"),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10))
            .as((v, t, name) -> v + t + " " + name);
    var method =
        Combinators.combine(
                Arbitraries.of("+", "-", ""),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10),
                Arbitraries.of("", " int", " bool"))
            .as((v, name, ret) -> v + name + "()" + ret);
    var arrows =
        Arbitraries.of(
            "<|--", "*--", "o--", "-->", "--", "..>", "..|>", "..", "<|--|>", "()--", "--*");
    return Arbitraries.integers()
        .between(1, 7)
        .flatMap(n ->
            Combinators.combine(
                    attribute.list().ofMaxSize(4).list().ofSize(n),
                    method.list().ofMaxSize(4).list().ofSize(n),
                    Combinators.combine(
                            Arbitraries.integers().between(0, n - 1),
                            Arbitraries.integers().between(0, n - 1))
                        .as((a, b) -> new int[] {a, b})
                        .list()
                        .ofMaxSize(10),
                    arrows.list().ofSize(10))
                .as(Model::new));
  }

  @Property
  void aWrittenClassDiagramReadsBackItsClassesMembersAndRelations(@ForAll("models") Model model) {
    var c = (MermaidClass.Classes) Mermaid.parse(model.text());
    assertThat(c.classes())
        .extracting(MermaidClass.ClassNode::id)
        .containsExactlyElementsOf(
            IntStream.range(0, model.attributes().size()).mapToObj(i -> "C" + i).toList());
    for (int i = 0; i < model.attributes().size(); i++) {
      var k = c.classes().get(i);
      assertThat(k.attributes())
          .containsExactlyElementsOf(
              model.attributes().get(i).stream().map(MermaidClass::generic).toList());
      assertThat(k.methods()).containsExactlyElementsOf(model.methods().get(i));
    }
    assertThat(c.relations()).hasSize(model.relations().size());
    for (int i = 0; i < model.relations().size(); i++) {
      var r = c.relations().get(i);
      var arrow = model.arrows().get(i);
      assertThat(r.from()).isEqualTo("C" + model.relations().get(i)[0]);
      assertThat(r.to()).isEqualTo("C" + model.relations().get(i)[1]);
      assertThat(r.label()).isEqualTo("r" + i);
      assertThat(r.dashed()).isEqualTo(arrow.contains(".."));
      assertThat(r.fromEnd())
          .isEqualTo(
              arrow.startsWith("<|")
                  ? Mermaid.Head.TRIANGLE
                  : arrow.startsWith("*")
                      ? Mermaid.Head.DIAMOND_FILLED
                      : arrow.startsWith("o")
                          ? Mermaid.Head.DIAMOND
                          : arrow.startsWith("()") ? Mermaid.Head.LOLLIPOP : Mermaid.Head.NONE);
      assertThat(r.toEnd())
          .isEqualTo(
              arrow.endsWith("|>")
                  ? Mermaid.Head.TRIANGLE
                  : arrow.endsWith("*")
                      ? Mermaid.Head.DIAMOND_FILLED
                      : arrow.endsWith(">") ? Mermaid.Head.OPEN : Mermaid.Head.NONE);
    }
  }

  @Property
  void aClassBoxHoldsEveryLineOfIt(@ForAll("models") Model model) {
    var c = (MermaidClass.Classes) Mermaid.parse(model.text());
    for (var k : c.classes()) {
      var box = MermaidClass.size(k);
      for (var line : Stream.concat(k.attributes().stream(), k.methods().stream()).toList()) {
        assertThat(Mermaid.width(line, MermaidClass.MEMBER_TEXT) + 24)
            .isLessThanOrEqualTo(box.w() + 0.01f);
      }
      float lines =
          (k.attributes().size() + k.methods().size()) * MermaidClass.MEMBER_TEXT * Mermaid.LINE;
      assertThat(box.h()).isGreaterThan(lines + MermaidClass.NAME * Mermaid.LINE);
    }
    assertThat(Mermaid.drawn(model.text(), PALETTE)).isInstanceOf(Mermaid.Drew.class);
  }

  /** A state diagram as written: transitions between states by index, some inside a composite. */
  record Machine(int states, List<int[]> moves, int inner) {
    String text() {
      var out = new StringBuilder("stateDiagram-v2\n  [*] --> S0\n");
      out.append("  state Box {\n    [*] --> I0\n");
      for (int i = 1; i < inner; i++) {
        out.append("    I")
            .append(i - 1)
            .append(" --> I")
            .append(i)
            .append(" : step ")
            .append(i)
            .append('\n');
      }
      out.append("    I").append(inner - 1).append(" --> [*]\n  }\n");
      for (var m : moves) {
        out.append("  S")
            .append(m[0])
            .append(" --> ")
            .append(m[1] < 0 ? "Box" : "S" + m[1])
            .append('\n');
      }
      return out.toString();
    }
  }

  @Provide
  Arbitrary<Machine> machines() {
    return Arbitraries.integers()
        .between(1, 8)
        .flatMap(n ->
            Combinators.combine(
                    Arbitraries.just(n),
                    Combinators.combine(
                            Arbitraries.integers().between(0, n - 1),
                            Arbitraries.integers().between(-1, n - 1))
                        .as((a, b) -> new int[] {a, b})
                        .list()
                        .ofMaxSize(12),
                    Arbitraries.integers().between(1, 5))
                .as(Machine::new));
  }

  @Property
  void aWrittenStateDiagramReadsBackItsStatesAndTransitionsWithAStartAndEndInEachComposite(
      @ForAll("machines") Machine m) {
    var s = (MermaidState.States) Mermaid.parse(m.text());
    int starts = 1 + 1;
    assertThat(s.transitions()).hasSize(1 + 1 + (m.inner() - 1) + 1 + m.moves().size());
    assertThat(s.states().stream().filter(x -> x.kind() == MermaidState.Kind.START).count())
        .isEqualTo(starts);
    assertThat(s.states().stream().filter(x -> x.kind() == MermaidState.Kind.END).count())
        .isEqualTo(1);
    var box = s.composites().stream().filter(g -> g.id().equals("Box")).findFirst().orElseThrow();
    assertThat(box.members()).filteredOn(id -> id.startsWith("I")).hasSize(m.inner());
    assertThat(box.members()).anyMatch(id -> id.startsWith("[*] start"));
    assertThat(s.states()).noneMatch(x -> x.id().equals("Box"));
    for (int i = 0; i < m.moves().size(); i++) {
      var t = s.transitions().get(s.transitions().size() - m.moves().size() + i);
      assertThat(t.from()).isEqualTo("S" + m.moves().get(i)[0]);
      assertThat(t.to()).isEqualTo(m.moves().get(i)[1] < 0 ? "Box" : "S" + m.moves().get(i)[1]);
    }
    var laid = MermaidState.layout(s);
    var frame = laid.frames().get("Box");
    for (var id : box.members()) {
      assertThat(inside(laid.boxes().get(id), frame)).isTrue();
    }
    assertThat(Mermaid.drawn(m.text(), PALETTE)).isInstanceOf(Mermaid.Drew.class);
  }

  @Example
  void otherKindsAreShownAsWrittenWithAReason() {
    assertThat(Mermaid.drawn("erDiagram\n  A ||--o{ B : has", PALETTE))
        .isInstanceOfSatisfying(
            Mermaid.Failed.class, f -> assertThat(f.why()).contains("erDiagram"));
    assertThat(Mermaid.drawn("", PALETTE)).isInstanceOf(Mermaid.Failed.class);
  }

  @Example
  void labelsShapesAndBlocksAreRead() {
    var flow =
        (Mermaid.Flow)
            Mermaid.parse(
                """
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
    assertThat(flow.nodes())
        .extracting(Mermaid.FlowNode::shape)
        .containsExactly(
            Mermaid.Shape.RECT,
            Mermaid.Shape.DIAMOND,
            Mermaid.Shape.CYLINDER,
            Mermaid.Shape.ASYMMETRIC,
            Mermaid.Shape.CIRCLE);
    assertThat(flow.nodes().getFirst().label()).isEqualTo("Quoted\ntwo");
    assertThat(flow.edges()).extracting(Mermaid.Edge::label).containsExactly("yes", "no", "no");
    assertThat(flow.groups())
        .singleElement()
        .satisfies(g -> {
          assertThat(g.title()).isEqualTo("The group");
          assertThat(g.members()).containsExactly("E");
        });
    var seq =
        (Mermaid.Sequence)
            Mermaid.parse(
                """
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
    assertThat(seq.steps().get(0))
        .isEqualTo(new Mermaid.Message("A", "B", "Hi", false, Mermaid.Tip.ARROW, 1));
    assertThat(seq.steps().get(3)).isEqualTo(new Mermaid.Else("not"));
  }

  @Example
  void classDiagramsReadEveryPartMermaidWrites() {
    var c =
        (MermaidClass.Classes)
            Mermaid.parse(
                """
                classDiagram
                  direction LR
                  class Animal {
                    <<interface>>
                    +String name
                    +makeSound()$ void
                  }
                  class Duck~T~
                  Animal <|-- Duck : is a
                  Zoo "1" *-- "many" Animal : holds
                  Duck : +swim()
                  Duck : +int feathers
                  <<abstract>> Zoo
                  note for Duck "can fly"
                  note "all animals"
                  namespace Birds {
                    class Goose
                  }
                  classDef hot fill:#f00
                """);
    assertThat(c.dir()).isEqualTo(Mermaid.Dir.LR);
    assertThat(c.classes())
        .extracting(MermaidClass.ClassNode::id)
        .containsExactly("Animal", "Duck", "Zoo", "Goose");
    var animal = c.classes().getFirst();
    assertThat(animal.annotations()).containsExactly("interface");
    assertThat(animal.attributes()).containsExactly("+String name");
    assertThat(animal.methods()).containsExactly("+makeSound()$ void");
    assertThat(c.classes().get(1).label()).isEqualTo("Duck<T>");
    assertThat(c.classes().get(1).methods()).containsExactly("+swim()");
    assertThat(c.classes().get(1).attributes()).containsExactly("+int feathers");
    assertThat(c.classes().get(2).annotations()).containsExactly("abstract");
    assertThat(c.relations())
        .containsExactly(
            new MermaidClass.Relation(
                "Animal", "Duck", Mermaid.Head.TRIANGLE, Mermaid.Head.NONE, false, "", "", "is a"),
            new MermaidClass.Relation(
                "Zoo",
                "Animal",
                Mermaid.Head.DIAMOND_FILLED,
                Mermaid.Head.NONE,
                false,
                "1",
                "many",
                "holds"));
    assertThat(c.notes()).extracting(MermaidClass.ClassNote::target).containsExactly("Duck", "");
    assertThat(c.namespaces())
        .singleElement()
        .satisfies(g -> assertThat(g.members()).containsExactly("Goose"));
  }

  @Example
  void stateDiagramsReadEveryPartMermaidWrites() {
    var s =
        (MermaidState.States)
            Mermaid.parse(
                """
                stateDiagram-v2
                  direction LR
                  state "Waiting for input" as Wait
                  Wait : the prompt shows
                  [*] --> Wait
                  Wait --> Check : typed
                  state Check <<choice>>
                  Check --> Run : valid
                  Check --> Wait : invalid
                  state Run {
                    direction TB
                    [*] --> Fork
                    state Fork <<fork>>
                    Fork --> A
                    --
                    [*] --> B
                  }
                  note right of Wait : waits here
                  note left of Run
                    two lines
                    of note
                  end note
                  Run --> [*]
                """);
    assertThat(s.dir()).isEqualTo(Mermaid.Dir.LR);
    var wait = s.states().stream().filter(x -> x.id().equals("Wait")).findFirst().orElseThrow();
    assertThat(wait.label()).isEqualTo("Waiting for input");
    assertThat(wait.description()).containsExactly("the prompt shows");
    assertThat(s.states())
        .filteredOn(x -> x.id().equals("Check"))
        .singleElement()
        .satisfies(x -> assertThat(x.kind()).isEqualTo(MermaidState.Kind.CHOICE));
    assertThat(s.states())
        .filteredOn(x -> x.id().equals("Fork"))
        .singleElement()
        .satisfies(x -> assertThat(x.kind()).isEqualTo(MermaidState.Kind.FORK));
    var run = s.composites().stream().filter(g -> g.id().equals("Run")).findFirst().orElseThrow();
    assertThat(run.dir()).contains(Mermaid.Dir.TB);
    var regions = s.composites().stream().filter(g -> g.parent().equals("Run")).toList();
    assertThat(regions).hasSize(2).allMatch(g -> g.title().isEmpty());
    assertThat(regions.get(0).members()).contains("Fork", "A");
    assertThat(regions.get(1).members()).contains("B");
    assertThat(s.states()).filteredOn(x -> x.kind() == MermaidState.Kind.START).hasSize(3);
    assertThat(s.states())
        .filteredOn(x -> x.kind() == MermaidState.Kind.NOTE)
        .extracting(MermaidState.State::label)
        .containsExactly("waits here", "two lines\nof note");
    assertThat(s.asides()).extracting(Mermaid.Beside::left).containsExactly(false, true);
    assertThat(s.transitions()).contains(new MermaidState.Transition("Run", "[*] end in ", ""));
  }
}
