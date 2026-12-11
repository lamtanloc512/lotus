package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.git.Conflicts.Choice;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The conflicts of a merged file: resolving by a side deletes the markers and the other sides; a
 * text without markers has none; any text reads without throwing into ordered, well-formed regions;
 * losing a marker loses its region alone; following an edit gives what reading the edited text
 * gives.
 */
class ConflictsLawsTest {

  /** What a line of a made text is. */
  enum Tag {
    PLAIN,
    START,
    OURS,
    BASE_MARK,
    BASE,
    SEPARATOR,
    THEIRS,
    END
  }

  record Line(Tag tag, String text) {}

  /** A text made of plain runs and conflicts, line by line, with its line ends. */
  record Made(List<Line> lines, String eol, boolean finalBreak) {

    String text() {
      return text(lines);
    }

    String text(List<Line> kept) {
      var out = new StringBuilder();
      for (int i = 0; i < kept.size(); i++) {
        out.append(kept.get(i).text());
        if (i < kept.size() - 1 || finalBreak) {
          out.append(eol);
        }
      }
      return out.toString();
    }

    /** The text with the lines of {@code keep} only, each with the break it had. */
    String keeping(List<Tag> keep) {
      var out = new StringBuilder();
      for (int i = 0; i < lines.size(); i++) {
        if (keep.contains(lines.get(i).tag())) {
          out.append(lines.get(i).text());
          if (i < lines.size() - 1 || finalBreak) {
            out.append(eol);
          }
        }
      }
      return out.toString();
    }

    long conflicts() {
      return lines.stream().filter(l -> l.tag() == Tag.START).count();
    }
  }

  /** Lines that are text, however much they look like markers. */
  private static Arbitrary<String> plain() {
    return Arbitraries.of(
        "",
        "a",
        "b c",
        "<<<<<<",
        "<<<<<<<<",
        "<<<<<<<x",
        "=======x",
        "== =",
        ">>>>>>>>",
        "|||||||x",
        " <<<<<<< indented",
        "x =======",
        "\t>>>>>>> tab");
  }

  private static Arbitrary<String> labels() {
    return Arbitraries.of("", " HEAD", " feature/x", " abc1234 (merged common ancestors)");
  }

  private static Arbitrary<List<Line>> conflict() {
    var side = plain().list().ofMaxSize(3);
    return Combinators.combine(
            side,
            side.optional(),
            side,
            labels(),
            labels(),
            labels(),
            Arbitraries.of("", " ", "  "))
        .as((ours, base, theirs, a, b, c, blank) -> {
          var out = new ArrayList<Line>();
          out.add(new Line(Tag.START, "<<<<<<<" + a));
          ours.forEach(l -> out.add(new Line(Tag.OURS, l)));
          base.ifPresent(lines -> {
            out.add(new Line(Tag.BASE_MARK, "|||||||" + b));
            lines.forEach(l -> out.add(new Line(Tag.BASE, l)));
          });
          out.add(new Line(Tag.SEPARATOR, "=======" + blank));
          theirs.forEach(l -> out.add(new Line(Tag.THEIRS, l)));
          out.add(new Line(Tag.END, ">>>>>>>" + c));
          return List.copyOf(out);
        });
  }

  @Provide
  Arbitrary<Made> made() {
    var run = plain().map(t -> List.of(new Line(Tag.PLAIN, t))).list().ofMaxSize(3);
    var segment =
        Arbitraries.oneOf(
            run.map(rs -> rs.stream().flatMap(List::stream).toList()), conflict(), conflict());
    return Combinators.combine(
            segment.list().ofMaxSize(6), Arbitraries.of("\n", "\r\n"), Arbitraries.of(true, false))
        .as((segments, eol, end) ->
            new Made(segments.stream().flatMap(List::stream).toList(), eol, end));
  }

  /** Any text, heavy in markers and their near misses. */
  @Provide
  Arbitrary<String> texts() {
    var piece =
        Arbitraries.of(
            "<<<<<<< a\n",
            "<<<<<<<\n",
            "|||||||\n",
            "||||||| base\n",
            "=======\n",
            "======= \r\n",
            ">>>>>>> b\n",
            ">>>>>>>",
            "<<<<<<<",
            "x\n",
            "\n",
            "\r\n",
            "<<<<<<<<\n",
            "=======x\n",
            "y");
    return piece.list().ofMaxSize(16).map(l -> String.join("", l));
  }

  @Provide
  Arbitrary<String> inserts() {
    return Arbitraries.of(
        "", "z", "\n", "zz\n", "<<<<<<< c\n", "=======\n", ">>>>>>> d\n", "|||||||\n", "<", "=");
  }

  /** Law: resolving every region by ours deletes the markers, the base and theirs. */
  @Property
  void resolvingByOursKeepsOursAlone(@ForAll("made") Made m) {
    var text = m.text();
    assertThat(Conflicts.regions(text)).hasSize((int) m.conflicts());
    assertThat(Conflicts.resolve(text, Choice.OURS))
        .isEqualTo(m.keeping(List.of(Tag.PLAIN, Tag.OURS)));
  }

  /** Law: resolving every region by theirs deletes the markers, ours and the base. */
  @Property
  void resolvingByTheirsKeepsTheirsAlone(@ForAll("made") Made m) {
    assertThat(Conflicts.resolve(m.text(), Choice.THEIRS))
        .isEqualTo(m.keeping(List.of(Tag.PLAIN, Tag.THEIRS)));
  }

  /** Law: resolving by both keeps ours then theirs, without markers or base. */
  @Property
  void resolvingByBothKeepsBothSides(@ForAll("made") Made m) {
    assertThat(Conflicts.resolve(m.text(), Choice.BOTH))
        .isEqualTo(m.keeping(List.of(Tag.PLAIN, Tag.OURS, Tag.THEIRS)));
  }

  /** Law: a region's sides are its lines between its markers, and their labels are the markers'. */
  @Property
  void sidesAreTheLinesBetweenTheMarkers(@ForAll("made") Made m) {
    var text = m.text();
    var regions = Conflicts.regions(text);
    var starts = m.lines().stream().filter(l -> l.tag() == Tag.START).toList();
    for (int i = 0; i < regions.size(); i++) {
      var r = regions.get(i);
      assertThat(r.ours().label()).isEqualTo(starts.get(i).text().substring(7).strip());
      assertThat(r.base().isPresent())
          .isEqualTo(text.substring(r.ours().span().end()).startsWith("|||||||"));
    }
  }

  /** Law: a text with no markers has no regions. */
  @Property
  void aTextWithoutMarkersHasNoRegions(@ForAll("made") Made m) {
    var plain = m.keeping(List.of(Tag.PLAIN, Tag.OURS, Tag.BASE, Tag.THEIRS));
    assertThat(Conflicts.regions(plain)).isEmpty();
    assertThat(Conflicts.resolve(plain, Choice.THEIRS)).isEqualTo(plain);
  }

  /** Law: any text reads without throwing into ordered, apart, well-formed regions. */
  @Property
  void anyTextGivesWellFormedRegions(@ForAll("texts") String text) {
    var regions = Conflicts.regions(text);
    int last = 0;
    for (var r : regions) {
      var w = r.whole();
      assertThat(w.start()).isGreaterThanOrEqualTo(last);
      last = w.end();
      assertThat(text.substring(w.start())).startsWith("<<<<<<<");
      assertThat(text.substring(r.ours().span().end()))
          .startsWith(r.base().isPresent() ? "|||||||" : "=======");
      r.base().ifPresent(b -> assertThat(text.substring(b.span().end())).startsWith("======="));
      assertThat(text.substring(r.theirs().span().end())).startsWith(">>>>>>>");
      for (var span :
          List.of(
              w,
              r.ours().span(),
              r.theirs().span(),
              r.base().map(Conflicts.Side::span).orElse(w))) {
        assertThat(lineOf(text, span.start())).isEqualTo(span.from());
        assertThat(span.end()).isLessThanOrEqualTo(text.length());
        assertThat(text.substring(span.start(), span.end()).chars().filter(c -> c == '\n').count())
            .isBetween((long) span.to() - span.from() - 1, (long) span.to() - span.from());
      }
    }
  }

  /** Law: deleting one of a region's three markers loses that region and no other. */
  @Property
  void losingAMarkerLosesItsRegionAlone(
      @ForAll("made") Made m, @ForAll("pick") int which, @ForAll("markers") Tag marker) {
    int n = (int) m.conflicts();
    if (n == 0) {
      return;
    }
    int k = Math.floorMod(which, n);
    var kept = new ArrayList<Line>();
    int seen = -1;
    for (var l : m.lines()) {
      if (l.tag() == Tag.START) {
        seen++;
      }
      if (!(seen == k && l.tag() == marker)) {
        kept.add(l);
      }
    }
    var before = Conflicts.regions(m.text());
    var after = Conflicts.regions(m.text(kept));
    assertThat(after).hasSize(n - 1);
    var oursBefore = new ArrayList<String>();
    for (int i = 0; i < n; i++) {
      if (i != k) {
        oursBefore.add(Conflicts.resolution(m.text(), before.get(i), Choice.BOTH));
      }
    }
    var oursAfter =
        after.stream().map(r -> Conflicts.resolution(m.text(kept), r, Choice.BOTH)).toList();
    assertThat(oursAfter).isEqualTo(oursBefore);
  }

  @Provide
  Arbitrary<Integer> pick() {
    return Arbitraries.integers().between(0, 10);
  }

  @Provide
  Arbitrary<Tag> markers() {
    return Arbitraries.of(Tag.START, Tag.SEPARATOR, Tag.END);
  }

  /** Law: following an edit gives the regions of the edited text. */
  @Property(tries = 2000)
  void followingAnEditReadsAsTheEditedText(
      @ForAll("texts") String text,
      @ForAll("pick") int a,
      @ForAll("pick") int b,
      @ForAll("inserts") String insert) {
    int from = Math.min(a, text.length());
    int to = Math.min(from + b / 3, text.length());
    var after = text.substring(0, from) + insert + text.substring(to);
    var followed =
        Conflicts.follow(Conflicts.regions(text), text, after, from, to, from + insert.length());
    assertThat(followed).isEqualTo(Conflicts.regions(after));
  }

  /** Law: following an edit of a made text gives the regions of the edited text. */
  @Property(tries = 2000)
  void followingAnEditOfConflictsReadsAsTheEditedText(
      @ForAll("made") Made m,
      @ForAll("pick") int a,
      @ForAll("pick") int b,
      @ForAll("inserts") String insert) {
    var text = m.text();
    int from = Math.min(a * Math.max(1, text.length() / 10), text.length());
    int to = Math.min(from + b, text.length());
    var after = text.substring(0, from) + insert + text.substring(to);
    var followed =
        Conflicts.follow(Conflicts.regions(text), text, after, from, to, from + insert.length());
    assertThat(followed).isEqualTo(Conflicts.regions(after));
  }

  @Example
  void readsATwoWayAndADiff3Conflict() {
    var text =
        "keep\n<<<<<<< HEAD\nmine\n=======\nyours\n>>>>>>> topic\nmid\n"
            + "<<<<<<< HEAD\na\n||||||| base\no\n=======\nb\nb2\n>>>>>>> topic\n";
    var regions = Conflicts.regions(text);
    assertThat(regions).hasSize(2);
    var first = regions.getFirst();
    assertThat(first.whole()).isEqualTo(new Conflicts.Span(1, 6, 5, 51));
    assertThat(first.ours())
        .isEqualTo(new Conflicts.Side("HEAD", new Conflicts.Span(2, 3, 18, 23)));
    assertThat(first.base()).isEmpty();
    assertThat(first.theirs().label()).isEqualTo("topic");
    var second = regions.getLast();
    assertThat(second.base().map(Conflicts.Side::label)).isEqualTo(Optional.of("base"));
    assertThat(Conflicts.resolution(text, second, Choice.THEIRS)).isEqualTo("b\nb2\n");
    assertThat(Conflicts.resolve(text, Choice.OURS)).isEqualTo("keep\nmine\nmid\na\n");
    assertThat(Conflicts.resolve(text, Choice.BOTH))
        .isEqualTo("keep\nmine\nyours\nmid\na\nb\nb2\n");
  }

  @Example
  void anUnterminatedOrMisorderedRegionIsText() {
    assertThat(Conflicts.regions("<<<<<<< a\nx\n=======\ny\n")).isEmpty();
    assertThat(Conflicts.regions("<<<<<<< a\nx\n>>>>>>> b\n")).isEmpty();
    assertThat(Conflicts.regions("<<<<<<< a\n=======\n|||||||\n>>>>>>> b\n")).isEmpty();
    assertThat(Conflicts.regions("<<<<<<< a\n=======\n=======\n>>>>>>> b\n")).isEmpty();
    assertThat(Conflicts.regions("=======\n>>>>>>> b\n<<<<<<< a\n")).isEmpty();
    assertThat(Conflicts.regions("<<<<<<< a\n<<<<<<< c\nx\n=======\n>>>>>>> b"))
        .singleElement()
        .satisfies(r -> assertThat(r.ours().label()).isEqualTo("c"));
  }

  private static int lineOf(String text, int at) {
    int n = 0;
    for (int i = 0; i < at; i++) {
      if (text.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }
}
