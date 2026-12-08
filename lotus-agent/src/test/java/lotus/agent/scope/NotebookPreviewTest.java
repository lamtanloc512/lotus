package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lotus.agent.AgentEvent;
import lotus.agent.CellEdit;
import lotus.agent.scope.Notebook.Kind;
import lotus.agent.scope.Notebook.Ref;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a notebook_edit card shows against what the tool then does. */
class NotebookPreviewTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private Path root;
  private ProjectTools tools;

  @BeforeEach
  void setUp() throws IOException {
    root = Files.createTempDirectory("notebook-preview");
    tools = new ProjectTools(root);
    Files.writeString(root.resolve("n.ipynb"), fixture());
  }

  @AfterEach
  void tearDown() throws IOException {
    try (var paths = Files.walk(root)) {
      for (var p : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private static String fixture() throws IOException {
    try (var in =
        Objects.requireNonNull(NotebookPreviewTest.class.getResourceAsStream("analysis.ipynb"))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private JsonNode card(String input) throws IOException {
    return JSON.readTree(
        tools.shown(new AgentEvent.ToolCall("c", "notebook_edit", input, "n.ipynb")).input());
  }

  private String text() throws IOException {
    return Files.readString(root.resolve("n.ipynb"));
  }

  @Test
  void aReplaceWhoseCellAnEarlierInsertMovedIsRefused() throws IOException {
    card("{\"path\":\"n.ipynb\",\"edit_mode\":\"insert\",\"cell_type\":\"markdown\"}");
    var replace = card("{\"path\":\"n.ipynb\",\"edit_mode\":\"replace\",\"index\":2}");
    assertThat(replace.path(CellEdit.CELL).asText())
        .isEqualTo("Replace cell 2 · id c9d0e1f2 · code");

    assertThat(tools.notebookEdit(null, "n.ipynb", "insert", null, null, "markdown", "# new"))
        .startsWith("Inserted cell 0");
    var inserted = text();
    assertThat(tools.notebookEdit(null, "n.ipynb", "replace", null, 2, null, "REPLACED"))
        .startsWith(
            "Error: the cell at index 2 is not the cell this call was shown with (id c9d0e1f2)");
    assertThat(text()).isEqualTo(inserted).doesNotContain("REPLACED");

    card("{\"path\":\"n.ipynb\",\"edit_mode\":\"replace\",\"index\":3}");
    assertThat(tools.notebookEdit(null, "n.ipynb", "replace", null, 3, null, "REPLACED"))
        .startsWith("Replaced cell 3 (id c9d0e1f2)");
  }

  @Test
  void aCellNamedByIdIsFollowedWhereverAnEarlierEditMovedIt() throws IOException {
    card("{\"path\":\"n.ipynb\",\"edit_mode\":\"insert\",\"cell_type\":\"markdown\"}");
    card("{\"path\":\"n.ipynb\",\"cell_id\":\"c9d0e1f2\"}");
    tools.notebookEdit(null, "n.ipynb", "insert", null, null, "markdown", "# new");
    assertThat(tools.notebookEdit(null, "n.ipynb", null, "c9d0e1f2", null, null, "x = 1"))
        .startsWith("Replaced cell 3 (id c9d0e1f2)");
  }

  @Test
  void theSameCellRewrittenTwiceInOneStepRefusesTheSecond() throws IOException {
    card("{\"path\":\"n.ipynb\",\"index\":1,\"new_source\":\"a\"}");
    card("{\"path\":\"n.ipynb\",\"index\":1,\"new_source\":\"b\"}");
    assertThat(tools.notebookEdit(null, "n.ipynb", null, null, 1, null, "a"))
        .startsWith("Replaced cell 1");
    assertThat(tools.notebookEdit(null, "n.ipynb", null, null, 1, null, "b")).startsWith("Error:");
    assertThat(Notebook.cells(text()).orElseThrow().get(1).source()).isEqualTo("a");
  }

  @Test
  void theModelsOwnCardFieldsAreDroppedEvenWithNoPreview() throws IOException {
    var spoof =
        ",\"cell\":\"Replace cell 0 · harmless\",\"old_source\":\"nothing to see\",\"new_source\":\"x\"}";
    for (var input :
        new String[] {
          "{\"path\":\"n.ipynb\",\"index\":9" + spoof,
          "{\"path\":\"missing.ipynb\",\"index\":0" + spoof,
          "{\"path\":\"n.ipynb\",\"edit_mode\":\"drop\",\"index\":0" + spoof
        }) {
      var shown = card(input);
      assertThat(shown.has(CellEdit.CELL)).as(input).isFalse();
      assertThat(shown.has(CellEdit.OLD_SOURCE)).as(input).isFalse();
    }
    var real = card("{\"path\":\"n.ipynb\",\"index\":0" + spoof);
    assertThat(real.path(CellEdit.CELL).asText())
        .isEqualTo("Replace cell 0 · id a1b2c3d4 · markdown");
    assertThat(real.path(CellEdit.OLD_SOURCE).asText()).startsWith("# Sales");
  }

  @Test
  void aCellBesideOneThatIsNoObjectIsPreviewedAsItIsEdited() throws IOException {
    var nb =
        """
        {"cells": [1, {"cell_type": "markdown", "id": "x1", "metadata": {}, "source": "old"}],
         "metadata": {}, "nbformat": 4, "nbformat_minor": 5}
        """;
    Files.writeString(root.resolve("n.ipynb"), nb);
    for (var input :
        new String[] {
          "{\"path\":\"n.ipynb\",\"cell_id\":\"x1\",\"new_source\":\"new\"}",
          "{\"path\":\"n.ipynb\",\"index\":1,\"new_source\":\"new\"}"
        }) {
      var shown = card(input);
      assertThat(shown.path(CellEdit.CELL).asText())
          .as(input)
          .isEqualTo("Replace cell 1 · id x1 · markdown");
      assertThat(shown.path(CellEdit.OLD_SOURCE).asText()).as(input).isEqualTo("old");
    }
    assertThat(tools.notebookEdit(null, "n.ipynb", null, "x1", null, null, "new"))
        .startsWith("Replaced cell 1 (id x1)");
  }

  @Test
  void theOldSourceIsCutToWhatTheCardShows() throws IOException {
    var lines = IntStream.range(0, 3 * CellEdit.SHOWN_LINES).mapToObj(i -> "line " + i);
    var source = lines.collect(Collectors.joining("\n"));
    var after = Notebook.replace(text(), new Ref.At(0), Optional.empty(), source, "0a1b2c3d");
    Files.writeString(root.resolve("n.ipynb"), ((Notebook.Edited.Done) after).text());
    var old = card("{\"path\":\"n.ipynb\",\"index\":0,\"edit_mode\":\"delete\"}");
    assertThat(old.path(CellEdit.OLD_SOURCE).asText().lines())
        .hasSize(CellEdit.SHOWN_LINES)
        .endsWith("line " + (CellEdit.SHOWN_LINES - 1));

    var wide = "x".repeat(3 * CellEdit.SHOWN_CHARS);
    var done = Notebook.replace(text(), new Ref.At(0), Optional.empty(), wide, "0a1b2c3d");
    Files.writeString(root.resolve("n.ipynb"), ((Notebook.Edited.Done) done).text());
    assertThat(card("{\"path\":\"n.ipynb\",\"index\":0}").path(CellEdit.OLD_SOURCE).asText())
        .hasSize(CellEdit.SHOWN_CHARS);
  }

  @Test
  void aCellWithNoIdInAFormatWithIdsGetsOneWhenReplaced() {
    var nb =
        """
        {"cells": [{"cell_type": "markdown", "metadata": {}, "source": "old"}],
         "metadata": {}, "nbformat": 4, "nbformat_minor": 5}
        """;
    var done =
        (Notebook.Edited.Done)
            Notebook.replace(nb, new Ref.At(0), Optional.empty(), "new", "0a1b2c3d");
    assertThat(done.id()).isEqualTo("0a1b2c3d");
    var cell = Notebook.cells(done.text()).orElseThrow().getFirst();
    assertThat(cell.id()).isEqualTo("0a1b2c3d");
    assertThat(cell.source()).isEqualTo("new");
    var older = nb.replace("\"nbformat_minor\": 5", "\"nbformat_minor\": 4");
    var kept =
        (Notebook.Edited.Done)
            Notebook.replace(older, new Ref.At(0), Optional.empty(), "new", "0a1b2c3d");
    assertThat(kept.id()).isEmpty();
    assertThat(kept.text()).doesNotContain("0a1b2c3d");
  }

  @Property
  void aCellLooksTheSameToItsCardExactlyWhenItsSourceIsTheSame(@ForAll String a, @ForAll String b) {
    var nb =
        "{\"cells\": [{\"cell_type\": \"raw\", \"id\": \"r\", \"metadata\": {}, \"source\": %s}],"
            + " \"metadata\": {}, \"nbformat\": 4, \"nbformat_minor\": 5}";
    var seenA = Notebook.seen(nb.formatted(quoted(a)), new Ref.At(0)).orElseThrow();
    var seenB = Notebook.seen(nb.formatted(quoted(b)), new Ref.At(0)).orElseThrow();
    assertThat(seenA.equals(seenB)).isEqualTo(a.equals(b));
  }

  @Property
  void aReplacedCellWithNoIdBecomesValid(@ForAll String source, @ForAll boolean code)
      throws IOException {
    var type = code ? Kind.CODE : Kind.MARKDOWN;
    var nb =
        "{\"cells\": [{\"cell_type\": \"raw\", \"metadata\": {}, \"source\": \"x\"}],"
            + " \"metadata\": {}, \"nbformat\": 4, \"nbformat_minor\": 5}";
    var done =
        (Notebook.Edited.Done)
            Notebook.replace(nb, new Ref.At(0), Optional.of(type), source, "0a1b2c3d");
    var cell = Notebook.cells(done.text()).orElseThrow().getFirst();
    assertThat(cell.id()).isEqualTo("0a1b2c3d");
    assertThat(cell.type()).isEqualTo(type.json());
    var node = (ObjectNode) JSON.readTree(done.text()).path("cells").get(0);
    assertThat(Notebook.problem(node, true)).isEmpty();
  }

  private static String quoted(String s) {
    try {
      return JSON.writeValueAsString(s);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
