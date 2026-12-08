package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

class CellEditLawsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Property
  void sentCountsTheInputAsTheModelSentIt(
      @ForAll String path, @ForAll String source, @ForAll String cell, @ForAll String old) {
    var input = JSON.createObjectNode().put("path", path).put("new_source", source).toString();
    var shown = CellEdit.shown(input, cell, old);
    assertThat(CellEdit.sent("notebook_edit", shown)).isEqualTo(input.length());
    var read = Json.object(shown).orElseThrow();
    assertThat(read.text(CellEdit.CELL)).contains(cell);
    assertThat(read.text(CellEdit.OLD_SOURCE)).contains(old);
    assertThat(read.text("new_source")).contains(source);
  }

  @Property
  void anotherToolsInputCountsWhole(@ForAll String input) {
    assertThat(CellEdit.sent("edit_file", input)).isEqualTo(input.length());
  }
}
