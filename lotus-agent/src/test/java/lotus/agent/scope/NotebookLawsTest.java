package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.CellEdit;
import lotus.agent.scope.Notebook.Edited;
import lotus.agent.scope.Notebook.Kind;
import lotus.agent.scope.Notebook.Ref;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Laws of {@link Notebook}: an edit touches one cell's bytes and reads back as made. */
class NotebookLawsTest {

  private static final ObjectMapper LENIENT =
      JsonMapper.builder().enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS).build();

  /** A number as its text is written, which a writer must not change. */
  record Num(String text) {}

  /**
   * A notebook's text, how many cells it has, whether its format has cell ids and whether its lines
   * end in CRLF.
   */
  record Nb(String text, int size, boolean ids, boolean crlf) {}

  /** Text with what makes a writer slip: quotes, escapes, control characters, wide characters. */
  @Provide
  Arbitrary<String> sources() {
    return Arbitraries.oneOf(
        Arbitraries.strings().withChars("ab \n\"\\/{}[],:é€\t").ofMaxLength(40),
        Arbitraries.strings()
            .withChars("a\n\r\t\u0000\u0001\u001b\u007f \"\\é中")
            .withChars("😀")
            .ofMaxLength(30),
        Arbitraries.strings().all().ofMaxLength(20).filter(NotebookLawsTest::wellFormed));
  }

  private static boolean wellFormed(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
          return false;
        }
        i++;
      } else if (Character.isLowSurrogate(c)) {
        return false;
      }
    }
    return true;
  }

  @Provide
  Arbitrary<Num> numbers() {
    return Arbitraries.oneOf(
        Arbitraries.of("NaN", "Infinity", "-Infinity", "1e-05", "-0.0", "1E+300", "0.1", "2.50")
            .map(Num::new),
        Arbitraries.integers().map(i -> new Num(Integer.toString(i))),
        Arbitraries.longs().map(l -> new Num(l + ".5")));
  }

  private Arbitrary<Object> source() {
    return Combinators.combine(sources(), Arbitraries.of(true, false))
        .as((src, asText) -> asText ? (Object) src : lines(src));
  }

  private static List<Object> lines(String source) {
    var out = new ArrayList<Object>();
    int from = 0;
    while (from < source.length()) {
      int nl = source.indexOf('\n', from);
      int to = nl < 0 ? source.length() : nl + 1;
      out.add(source.substring(from, to));
      from = to;
    }
    return out;
  }

  private Arbitrary<Map<String, Object>> metadata() {
    return Combinators.combine(numbers(), numbers(), Arbitraries.of(0, 1, 2))
        .as((a, b, shape) -> {
          var m = new LinkedHashMap<String, Object>();
          if (shape > 0) {
            m.put("collapsed", false);
            m.put("jupyter", Map.of("x", a));
            m.put("scores", List.of(a, b));
          }
          if (shape > 1) {
            m.put("tags", List.of("t\u0001", "ü"));
          }
          return m;
        });
  }

  private Arbitrary<Map<String, Object>> cell(boolean ids) {
    return Combinators.combine(
            Arbitraries.of(Kind.values()),
            source(),
            metadata(),
            numbers(),
            Arbitraries.strings().withChars("abcdef0123456789-_").ofMinLength(1).ofMaxLength(12),
            Arbitraries.of(true, false))
        .as((kind, source, meta, n, id, extra) -> {
          var c = new TreeMap<String, Object>();
          c.put("cell_type", kind.json());
          if (ids) {
            c.put("id", id);
          }
          c.put("metadata", meta);
          c.put("source", source);
          if (kind == Kind.CODE) {
            c.put("execution_count", extra ? 3 : null);
            var outputs = new ArrayList<Object>();
            if (extra) {
              outputs.add(
                  new TreeMap<>(
                      Map.of(
                          "name",
                          "stdout",
                          "output_type",
                          "stream",
                          "text",
                          List.of("out\n", "è\u0007"))));
              outputs.add(
                  new TreeMap<>(
                      Map.of(
                          "data",
                          Map.of("text/plain", List.of("1e-05")),
                          "execution_count",
                          3,
                          "metadata",
                          Map.of("v", n),
                          "output_type",
                          "execute_result")));
            }
            c.put("outputs", outputs);
          } else if (kind == Kind.MARKDOWN && extra) {
            c.put("attachments", Map.of("a.png", Map.of("image/png", "iVBORw0KGgo=")));
          }
          return (Map<String, Object>) c;
        });
  }

  /**
   * Notebooks as other writers leave them: Python's layout at several indentations or on one line,
   * ASCII-only or not, LF or CRLF, formats 4.0 to 4.5 (ids only from 4.5), numbers JSON has no name
   * for, and cells of every type with outputs and attachments.
   */
  @Provide
  Arbitrary<Nb> notebooks() {
    var format =
        Combinators.combine(
            Arbitraries.integers().between(0, 5),
            Arbitraries.of(" ", "  ", "    ", "\t", ""),
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            numbers());
    return format.flatAs((minor, unit, crlf, ascii, n) ->
        cell(minor >= 5)
            .list()
            .ofMaxSize(6)
            .map(cells -> {
              var root = new TreeMap<String, Object>();
              root.put("cells", cells);
              var meta = new TreeMap<String, Object>();
              meta.put("kernelspec", Map.of("language", "python", "name", "python3"));
              meta.put("language_info", Map.of("name", "python", "version", "3.12"));
              meta.put("nan", n);
              root.put("metadata", meta);
              root.put("nbformat", 4);
              root.put("nbformat_minor", minor);
              var out = new StringBuilder();
              py(root, unit.isEmpty() ? null : unit, "", ascii, out);
              var text = out.append('\n').toString();
              return new Nb(
                  crlf ? text.replace("\n", "\r\n") : text, cells.size(), minor >= 5, crlf);
            }));
  }

  /** {@code value} as Python's {@code json.dumps} writes it, with sorted keys when it is a map. */
  private static void py(
      Object value, String unit, String indent, boolean ascii, StringBuilder out) {
    var inner = unit == null ? "" : indent + unit;
    var open = unit == null ? "" : "\n" + inner;
    var sep = unit == null ? ", " : ",\n" + inner;
    var close = unit == null ? "" : "\n" + indent;
    switch (value) {
      case null -> out.append("null");
      case Num(var text) -> out.append(text);
      case Boolean b -> out.append(b);
      case Integer i -> out.append(i);
      case String str -> pyString(str, ascii, out);
      case Map<?, ?> m when m.isEmpty() -> out.append("{}");
      case Map<?, ?> m -> {
        out.append('{').append(open);
        var first = true;
        for (var e : new TreeMap<>(m).entrySet()) {
          out.append(first ? "" : sep);
          first = false;
          pyString((String) e.getKey(), ascii, out);
          out.append(": ");
          py(e.getValue(), unit, inner, ascii, out);
        }
        out.append(close).append('}');
      }
      case List<?> l when l.isEmpty() -> out.append("[]");
      case List<?> l -> {
        out.append('[').append(open);
        for (int i = 0; i < l.size(); i++) {
          out.append(i == 0 ? "" : sep);
          py(l.get(i), unit, inner, ascii, out);
        }
        out.append(close).append(']');
      }
      default -> throw new IllegalArgumentException(value.toString());
    }
  }

  private static void pyString(String s, boolean ascii, StringBuilder out) {
    out.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        default -> {
          if (c < 0x20 || ascii && c > 0x7e) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  private static Edited replace(String text, Ref ref, Optional<Kind> type, String source) {
    return Notebook.replace(text, ref, type, source, "0a1b2c3d");
  }

  private static String done(Edited e) {
    assertThat(e).isInstanceOf(Edited.Done.class);
    return ((Edited.Done) e).text();
  }

  private static List<String> cellTexts(String text) {
    var layout = Notebook.layout(text).orElseThrow();
    return layout.cells().stream().map(s -> text.substring(s.start(), s.end())).toList();
  }

  /**
   * That {@code text} is a valid notebook of the given kind: it reads as JSON, every cell is a
   * valid cell (with an id when the format has ids), and its line breaks are all {@code crlf}'s.
   */
  private static void valid(String text, boolean ids, boolean crlf) {
    JsonNode root;
    try {
      root = LENIENT.readTree(text);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
    assertThat(root.path("nbformat").isInt()).isTrue();
    assertThat(root.path("metadata").isObject()).isTrue();
    for (var cell : root.path("cells")) {
      assertThat(Notebook.problem((ObjectNode) cell, ids)).as(cell.toString()).isEmpty();
    }
    if (crlf) {
      assertThat(text.replace("\r\n", "")).doesNotContain("\n").doesNotContain("\r");
    } else {
      assertThat(text).doesNotContain("\r");
    }
  }

  /** The members of cell {@code i} of {@code text}, each as its text, by key. */
  private static Map<String, String> memberTexts(String text, int i) {
    var span = Notebook.layout(text).orElseThrow().cells().get(i);
    var out = new LinkedHashMap<String, String>();
    for (var m : Notebook.members(text, span).orElseThrow()) {
      out.put(m.key(), text.substring(m.valueStart(), m.valueEnd()));
    }
    return out;
  }

  /** Law: every generated notebook is itself valid, so the laws below start from valid ones. */
  @Property
  void theGeneratedNotebooksAreValid(@ForAll("notebooks") Nb nb) {
    valid(nb.text(), nb.ids(), nb.crlf());
    assertThat(Notebook.cells(nb.text()).orElseThrow()).hasSize(nb.size());
  }

  /**
   * Law: a replaced cell reads back with its new source and type, nothing outside its span changes,
   * the members it need not touch keep their text, and the notebook stays valid.
   */
  @Property
  void aReplaceTouchesOnlyItsCell(
      @ForAll("notebooks") Nb nb,
      @ForAll("sources") String source,
      @ForAll int pick,
      @ForAll Optional<Kind> type) {
    if (nb.size() == 0) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var span = Notebook.layout(nb.text()).orElseThrow().cells().get(i);
    var after = done(replace(nb.text(), new Ref.At(i), type, source));
    var cell = Notebook.cells(after).orElseThrow().get(i);
    assertThat(cell.source()).isEqualTo(source);
    type.ifPresent(k -> assertThat(cell.type()).isEqualTo(k.json()));
    assertThat(after).startsWith(nb.text().substring(0, span.start()));
    assertThat(after).endsWith(nb.text().substring(span.end()));
    var before = cellTexts(nb.text());
    var now = cellTexts(after);
    for (int j = 0; j < nb.size(); j++) {
      if (j != i) {
        assertThat(now.get(j)).isEqualTo(before.get(j));
      }
    }
    var kept = memberTexts(nb.text(), i);
    kept.keySet()
        .removeAll(Set.of("source", "cell_type", "attachments", "outputs", "execution_count"));
    assertThat(memberTexts(after, i)).containsAllEntriesOf(kept);
    valid(after, nb.ids(), nb.crlf());
  }

  /** Law: a replace with the source and type a cell already has gives the text back. */
  @Property
  void replacingACellWithItselfChangesNothing(@ForAll("notebooks") Nb nb, @ForAll int pick) {
    if (nb.size() == 0) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var cell = Notebook.cells(nb.text()).orElseThrow().get(i);
    var after = done(replace(nb.text(), new Ref.At(i), Kind.named(cell.type()), cell.source()));
    assertThat(after).isEqualTo(nb.text());
  }

  /**
   * Law: inserting a cell gives a valid notebook (the new cell with an id exactly when the format
   * has ids), and deleting it again gives the text back, byte for byte.
   */
  @Property
  void insertThenDeleteIsTheIdentity(
      @ForAll("notebooks") Nb nb,
      @ForAll("sources") String source,
      @ForAll Kind kind,
      @ForAll int pick,
      @ForAll boolean first) {
    var after =
        first || nb.size() == 0
            ? Optional.<Ref>empty()
            : Optional.<Ref>of(new Ref.At(Math.floorMod(pick, nb.size())));
    var inserted = Notebook.insert(nb.text(), after, kind, source, "newcell1");
    var text = done(inserted);
    int place = ((Edited.Done) inserted).index();
    var cell = Notebook.cells(text).orElseThrow().get(place);
    assertThat(cell.source()).isEqualTo(source);
    assertThat(cell.type()).isEqualTo(kind.json());
    assertThat(cell.id()).isEqualTo(nb.ids() ? "newcell1" : "");
    valid(text, nb.ids(), nb.crlf());
    assertThat(done(Notebook.delete(text, new Ref.At(place)))).isEqualTo(nb.text());
  }

  /** Law: an insert keeps every other cell's text, in order. */
  @Property
  void anInsertKeepsTheOtherCells(
      @ForAll("notebooks") Nb nb, @ForAll("sources") String source, @ForAll Kind kind) {
    var inserted = Notebook.insert(nb.text(), Optional.empty(), kind, source, "newcell1");
    var now = cellTexts(done(inserted));
    assertThat(now.subList(1, now.size())).isEqualTo(cellTexts(nb.text()));
    assertThat(Notebook.cells(done(inserted)).orElseThrow()).hasSize(nb.size() + 1);
  }

  /** Law: a delete keeps every other cell's text, in order, and the notebook valid. */
  @Property
  void aDeleteKeepsTheOtherCells(@ForAll("notebooks") Nb nb, @ForAll int pick) {
    if (nb.size() == 0) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var before = new ArrayList<>(cellTexts(nb.text()));
    before.remove(i);
    var after = done(Notebook.delete(nb.text(), new Ref.At(i)));
    assertThat(cellTexts(after)).isEqualTo(before);
    valid(after, nb.ids(), nb.crlf());
  }

  /** A cell id names the same cell its index does. */
  @Property
  void anIdFindsItsCell(@ForAll("notebooks") Nb nb, @ForAll int pick, @ForAll("sources") String s) {
    if (nb.size() == 0 || !nb.ids()) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var id = Notebook.cells(nb.text()).orElseThrow().get(i).id();
    var byId = replace(nb.text(), new Ref.Id(id), Optional.empty(), s);
    var byIndex = replace(nb.text(), new Ref.At(i), Optional.empty(), s);
    if (Notebook.cells(nb.text()).orElseThrow().stream().filter(c -> c.id().equals(id)).count()
        == 1) {
      assertThat(byId).isEqualTo(byIndex);
    }
  }

  /** Law: what read_file shows of a notebook is never longer than the characters it is given. */
  @Property
  void aRenderIsBounded(
      @ForAll("notebooks") Nb nb,
      @ForAll @IntRange(min = 1_000, max = 60_000) int max,
      @ForAll @IntRange(min = 0, max = 4) int from,
      @ForAll @IntRange(min = 0, max = 50_000) int big) {
    var text = done(Notebook.insert(nb.text(), Optional.empty(), Kind.CODE, "x".repeat(big), "b"));
    var shown = Notebook.render(text, from, Integer.MAX_VALUE, max).orElseThrow();
    assertThat(shown.length()).isLessThanOrEqualTo(max);
  }

  private static String fixture() throws IOException {
    try (var in =
        Objects.requireNonNull(NotebookLawsTest.class.getResourceAsStream("analysis.ipynb"))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Example
  void aSavedNotebookReadsAsItsCells() throws IOException {
    var shown = Notebook.render(fixture(), 0, 100, 50_000).orElseThrow();
    assertThat(shown)
        .startsWith("Notebook with 3 cells, language python.")
        .contains("## Cell 0 · id a1b2c3d4 · markdown\n# Sales\nMonthly totals, in **€**.\n")
        .contains("## Cell 1 · id e5f6a7b8 · code · [3]\nimport pandas as pd\n")
        .contains("### Outputs\nloaded 12 rows\n\n   month  total\n0    jan    120\n")
        .contains("[image/png, text/html output]")
        .contains("KeyError: 'price'\nKeyError: 'price'")
        .doesNotContain("\u001b");
  }

  @Example
  void readingOnFromAnOffsetSaysWhereTheRestIs() throws IOException {
    var shown = Notebook.render(fixture(), 1, 1, 50_000).orElseThrow();
    assertThat(shown)
        .contains("## Cell 1")
        .doesNotContain("## Cell 0")
        .doesNotContain("## Cell 2")
        .endsWith("[Cells 1-1 of 0-2 shown. Read on with offset 2.]\n");
  }

  @Example
  void anEditOfASavedNotebookChangesOnlyThatCell() throws IOException {
    var text = fixture();
    var after = done(replace(text, new Ref.Id("c9d0e1f2"), Optional.empty(), "df\n"));
    var old = "    \"df.plot()\\n\",\n    \"df[\\\"price\\\"]\"";
    assertThat(text).containsOnlyOnce(old);
    assertThat(after).isEqualTo(text.replace(old, "    \"df\\n\""));
  }

  @Example
  void aNewCellInANotebookWithIdsGetsOneAndJupytersLayout() throws IOException {
    var after =
        done(
            Notebook.insert(
                fixture(), Optional.of(new Ref.At(0)), Kind.CODE, "x = 1\nx", "f00dcafe"));
    assertThat(after)
        .contains(
            "  },\n  {\n   \"cell_type\": \"code\",\n   \"execution_count\": null,\n"
                + "   \"id\": \"f00dcafe\",\n   \"metadata\": {},\n   \"outputs\": [],\n"
                + "   \"source\": [\n    \"x = 1\\n\",\n    \"x\"\n   ]\n  },\n  {\n");
  }

  @Example
  void whatIsNotThereIsNamed() throws IOException {
    assertThat(Notebook.delete(fixture(), new Ref.At(3)))
        .isEqualTo(new Edited.Failed("no cell at index 3; the notebook has 3 (from 0)"));
    assertThat(replace(fixture(), new Ref.Id("nope"), Optional.empty(), ""))
        .isEqualTo(new Edited.Failed("no cell has id nope"));
    assertThat(Notebook.cells("not json")).isEmpty();
  }

  @Example
  void theOnlyCellCanBeDeletedAndANewOneAdded() throws IOException {
    var one =
        "{\n \"cells\": [\n  {\"cell_type\": \"raw\", \"metadata\": {}, \"source\": \"x\"}\n"
            + " ],\n \"nbformat\": 4,\n \"nbformat_minor\": 4\n}\n";
    var empty = done(Notebook.delete(one, new Ref.At(0)));
    assertThat(empty)
        .isEqualTo("{\n \"cells\": [],\n \"nbformat\": 4,\n \"nbformat_minor\": 4\n}\n");
    var added = done(Notebook.insert(empty, Optional.empty(), Kind.MARKDOWN, "hi", "unused"));
    assertThat(Notebook.cells(added).orElseThrow())
        .singleElement()
        .satisfies(c -> {
          assertThat(c.source()).isEqualTo("hi");
          assertThat(c.id()).isEmpty();
        });
    assertThat(added).contains(" \"cells\": [\n  {\n   \"cell_type\": \"markdown\",");
  }

  @Example
  void theApprovalNamesTheCellAndWhatItReplaces() throws IOException {
    var text = fixture();
    var source = Notebook.cells(text).orElseThrow().get(2).source();
    assertThat(
            Notebook.preview(text, CellEdit.REPLACE, Optional.of(new Ref.At(2)), Optional.empty()))
        .contains(new Notebook.Preview("Replace cell 2 · id c9d0e1f2 · code", source));
    assertThat(
            Notebook.preview(
                text, CellEdit.REPLACE, Optional.of(new Ref.Id("c9d0e1f2")), Optional.of(Kind.RAW)))
        .contains(new Notebook.Preview("Replace cell 2 · id c9d0e1f2 · code, as raw", source));
    assertThat(
            Notebook.preview(text, CellEdit.DELETE, Optional.of(new Ref.At(0)), Optional.empty()))
        .contains(
            new Notebook.Preview(
                "Delete cell 0 · id a1b2c3d4 · markdown", "# Sales\nMonthly totals, in **€**."));
    assertThat(
            Notebook.preview(
                text, CellEdit.INSERT, Optional.of(new Ref.At(0)), Optional.of(Kind.CODE)))
        .contains(
            new Notebook.Preview("Insert a code cell after cell 0 · id a1b2c3d4 · markdown", ""));
    assertThat(Notebook.preview(text, CellEdit.INSERT, Optional.empty(), Optional.of(Kind.CODE)))
        .contains(new Notebook.Preview("Insert a code cell first", ""));
    assertThat(
            Notebook.preview(text, CellEdit.DELETE, Optional.of(new Ref.At(9)), Optional.empty()))
        .isEmpty();
  }

  @Example
  void theToolAndTheCardReadTheModeByOneRule() {
    assertThat(CellEdit.named(" Delete ")).contains(CellEdit.DELETE);
    assertThat(CellEdit.named("INSERT")).contains(CellEdit.INSERT);
    assertThat(CellEdit.named(null)).contains(CellEdit.REPLACE);
    assertThat(CellEdit.named("  ")).contains(CellEdit.REPLACE);
    assertThat(CellEdit.named("drop")).isEmpty();
  }

  @Example
  void oneHugeCellIsCutToTheBound() {
    var text =
        "{\"cells\": [{\"cell_type\": \"code\", \"execution_count\": null, \"metadata\": {},"
            + " \"outputs\": [{\"name\": \"stdout\", \"output_type\": \"stream\", \"text\": \""
            + "o".repeat(10_000)
            + "\"}], \"source\": \""
            + "x".repeat(200_000)
            + "\"}], \"metadata\": {}, \"nbformat\": 4, \"nbformat_minor\": 4}";
    var shown = Notebook.render(text, 0, 10, 50_000).orElseThrow();
    assertThat(shown.length()).isLessThanOrEqualTo(50_000);
    assertThat(shown)
        .contains("[Source cut at")
        .contains("of 200000 characters.]")
        .contains("[Outputs cut at");
  }

  @Example
  void aCrlfNotebookKeepsItsLineEndings() throws IOException {
    var text = fixture().replace("\n", "\r\n");
    var replaced = done(replace(text, new Ref.At(1), Optional.empty(), "a\nb\nc"));
    var inserted = done(Notebook.insert(text, Optional.of(new Ref.At(0)), Kind.CODE, "x\ny", "ab"));
    var retyped = done(replace(text, new Ref.At(0), Optional.of(Kind.CODE), "y = 2\n"));
    for (var t : List.of(replaced, inserted, retyped)) {
      assertThat(t.replace("\r\n", "")).doesNotContain("\n");
    }
  }

  @Example
  void aNotebookWithNaNStillReadsAndANewCellGetsAnId() throws IOException {
    var text =
        fixture()
            .replace(
                "\"metadata\": {\n  \"kernelspec\"",
                "\"metadata\": {\n  \"loss\": NaN,\n  \"kernelspec\"");
    assertThat(text).contains("NaN");
    assertThat(Notebook.cells(text).orElseThrow()).hasSize(3);
    var after = done(Notebook.insert(text, Optional.empty(), Kind.CODE, "x", "f00dcafe"));
    assertThat(Notebook.cells(after).orElseThrow().getFirst().id()).isEqualTo("f00dcafe");
    assertThat(after).contains("\"loss\": NaN");
  }

  @Example
  void whatDoesNotReadAsJsonIsLeftAlone() throws IOException {
    var text = fixture().replaceFirst("\"nbformat\": 4", "\"nbformat\": 4,,");
    assertThat(Notebook.insert(text, Optional.empty(), Kind.CODE, "x", "f00dcafe"))
        .isInstanceOf(Edited.Failed.class);
    assertThat(replace(text, new Ref.At(0), Optional.empty(), "x"))
        .isEqualTo(
            new Edited.Failed(
                "the notebook is not valid JSON, so it was left as it is; fix it with edit_file"));
  }

  @Example
  void aCellTakesTheKeysOfItsNewType() {
    var md =
        "{\n \"cells\": [\n  {\n   \"attachments\": {\n    \"a.png\": {\"image/png\": \"iVBO\"}\n"
            + "   },\n   \"cell_type\": \"markdown\",\n   \"id\": \"m1\",\n   \"metadata\": {},\n"
            + "   \"source\": [\n    \"![a](attachment:a.png)\"\n   ]\n  }\n ],\n"
            + " \"metadata\": {},\n \"nbformat\": 4,\n \"nbformat_minor\": 5\n}\n";
    var code = done(replace(md, new Ref.At(0), Optional.of(Kind.CODE), "print(1)\n"));
    assertThat(code)
        .isEqualTo(
            "{\n \"cells\": [\n  {\n   \"cell_type\": \"code\",\n   \"execution_count\": null,\n"
                + "   \"id\": \"m1\",\n   \"metadata\": {},\n   \"outputs\": [],\n"
                + "   \"source\": [\n    \"print(1)\\n\"\n   ]\n  }\n ],\n"
                + " \"metadata\": {},\n \"nbformat\": 4,\n \"nbformat_minor\": 5\n}\n");
    var back = done(replace(code, new Ref.At(0), Optional.of(Kind.MARKDOWN), "# hi"));
    assertThat(back)
        .contains(
            "   \"cell_type\": \"markdown\",\n   \"id\": \"m1\",\n   \"metadata\": {},\n"
                + "   \"source\": [\n    \"# hi\"\n   ]\n  }")
        .doesNotContain("outputs")
        .doesNotContain("execution_count");
  }

  @Example
  void numbersInAReplacedCellKeepTheirText() throws IOException {
    var text =
        fixture()
            .replace(
                "    \"tags\": [", "    \"lr\": 1e-05,\n    \"big\": 1E+300,\n    \"tags\": [");
    assertThat(text).contains("1e-05");
    var after = done(replace(text, new Ref.At(1), Optional.of(Kind.MARKDOWN), "x = 1\n"));
    assertThat(after).contains("\"lr\": 1e-05,\n    \"big\": 1E+300,").doesNotContain("1.0E");
  }
}
