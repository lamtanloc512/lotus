package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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

/** Laws of {@link Notebook}: an edit touches one cell's bytes and reads back as made. */
class NotebookLawsTest {

  /** A notebook's text and how many cells it has. */
  record Nb(String text, int size) {}

  @Provide
  Arbitrary<String> sources() {
    return Arbitraries.strings().withChars("ab \n\"\\/{}[],:é€\t").ofMinLength(0).ofMaxLength(40);
  }

  @Provide
  Arbitrary<Nb> notebooks() {
    var cell =
        Combinators.combine(
                Arbitraries.of(Kind.values()), sources(), Arbitraries.strings().alpha().ofLength(8))
            .as(NotebookLawsTest::cell);
    var units = Arbitraries.of(" ", "  ", "    ", "\t", "-");
    return Combinators.combine(cell.list().ofMaxSize(6), units, Arbitraries.of(4, 5))
        .as((cells, unit, minor) -> {
          var root = JsonNodeFactory.instance.objectNode();
          var array = root.putArray("cells");
          cells.forEach(array::add);
          root.putObject("metadata").putObject("kernelspec").put("name", "python3");
          root.put("nbformat", 4);
          root.put("nbformat_minor", minor);
          var text = Notebook.write(root, unit.equals("-") ? null : unit, "") + "\n";
          return new Nb(text, cells.size());
        });
  }

  private static ObjectNode cell(Kind kind, String source, String id) {
    var c = JsonNodeFactory.instance.objectNode();
    c.put("cell_type", kind.json());
    if (kind == Kind.CODE) {
      c.put("execution_count", 1);
    }
    c.put("id", id);
    c.putObject("metadata").put("collapsed", false);
    if (kind == Kind.CODE) {
      c.putArray("outputs").addObject().put("output_type", "stream").put("text", "out\n");
    }
    var lines = c.putArray("source");
    int from = 0;
    while (from < source.length()) {
      int nl = source.indexOf('\n', from);
      int to = nl < 0 ? source.length() : nl + 1;
      lines.add(source.substring(from, to));
      from = to;
    }
    return c;
  }

  private static String done(Edited e) {
    assertThat(e).isInstanceOf(Edited.Done.class);
    return ((Edited.Done) e).text();
  }

  private static List<String> cellTexts(String text) {
    var layout = Notebook.layout(text).orElseThrow();
    return layout.cells().stream().map(s -> text.substring(s.start(), s.end())).toList();
  }

  /** Law: a replaced cell reads back with its new source, and nothing outside its span changes. */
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
    var after = done(Notebook.replace(nb.text(), new Ref.At(i), type, source));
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
  }

  /** Law: a replace with the source and type a cell already has gives the text back. */
  @Property
  void replacingACellWithItselfChangesNothing(@ForAll("notebooks") Nb nb, @ForAll int pick) {
    if (nb.size() == 0) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var cell = Notebook.cells(nb.text()).orElseThrow().get(i);
    var after =
        done(Notebook.replace(nb.text(), new Ref.At(i), Kind.named(cell.type()), cell.source()));
    assertThat(after).isEqualTo(nb.text());
  }

  /** Law: inserting a cell and deleting it again gives the text back, byte for byte. */
  @Property
  void insertThenDeleteIsTheIdentity(
      @ForAll("notebooks") Nb nb,
      @ForAll("sources") String source,
      @ForAll Kind kind,
      @ForAll int pick,
      @ForAll boolean first) {
    if (nb.size() == 0) {
      return;
    }
    var after =
        first
            ? Optional.<Ref>empty()
            : Optional.<Ref>of(new Ref.At(Math.floorMod(pick, nb.size())));
    var inserted = Notebook.insert(nb.text(), after, kind, source, "newcell1");
    var text = done(inserted);
    int place = ((Edited.Done) inserted).index();
    var cell = Notebook.cells(text).orElseThrow().get(place);
    assertThat(cell.source()).isEqualTo(source);
    assertThat(cell.type()).isEqualTo(kind.json());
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

  /** Law: a delete keeps every other cell's text, in order. */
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
    assertThat(Notebook.cells(after)).isPresent();
  }

  /** A cell id names the same cell its index does. */
  @Property
  void anIdFindsItsCell(@ForAll("notebooks") Nb nb, @ForAll int pick, @ForAll("sources") String s) {
    if (nb.size() == 0) {
      return;
    }
    int i = Math.floorMod(pick, nb.size());
    var id = Notebook.cells(nb.text()).orElseThrow().get(i).id();
    var byId = Notebook.replace(nb.text(), new Ref.Id(id), Optional.empty(), s);
    var byIndex = Notebook.replace(nb.text(), new Ref.At(i), Optional.empty(), s);
    if (Notebook.cells(nb.text()).orElseThrow().stream().filter(c -> c.id().equals(id)).count()
        == 1) {
      assertThat(byId).isEqualTo(byIndex);
    }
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
    var after = done(Notebook.replace(text, new Ref.Id("c9d0e1f2"), Optional.empty(), "df\n"));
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
    assertThat(Notebook.replace(fixture(), new Ref.Id("nope"), Optional.empty(), ""))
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
}
