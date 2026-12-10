package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Json}, the reader of manifests. */
class JsonLawsTest {

  @Provide
  Arbitrary<Map<String, String>> members() {
    var text = Arbitraries.strings().ofMaxLength(8);
    return Arbitraries.maps(text, text).ofMaxSize(6).map(LinkedHashMap::new);
  }

  private static String quoted(String s) {
    var out = new StringBuilder("\"");
    for (char c : s.toCharArray()) {
      if (c == '"' || c == '\\') {
        out.append('\\').append(c);
      } else if (c < 0x20) {
        out.append(String.format("\\u%04x", (int) c));
      } else {
        out.append(c);
      }
    }
    return out.append('"').toString();
  }

  @Property
  void anObjectOfStringsReadsBackInOrder(@ForAll("members") Map<String, String> members) {
    var text = new StringBuilder("{");
    for (var e : members.entrySet()) {
      if (text.length() > 1) {
        text.append(", ");
      }
      text.append(quoted(e.getKey())).append(": ").append(quoted(e.getValue()));
    }
    text.append('}');
    var read = Json.object(text.toString()).orElseThrow();
    assertThat(List.copyOf(read.keySet())).containsExactlyElementsOf(members.keySet());
    assertThat(read).isEqualTo(members);
  }

  @Property
  void anyTextGivesAnAnswer(@ForAll String text) {
    assertThat(Json.parse(text)).isNotNull();
  }

  @Example
  void nestedValuesAndLiteralsRead() {
    var o = Json.object("{\"a\": [1, true, null], \"b\": {\"c\": \"d\"}, \"e\": -2.5e3}");
    assertThat(o).isPresent();
    assertThat(o.get().get("a"))
        .isEqualTo(
            List.of(new Json.Literal("1"), new Json.Literal("true"), new Json.Literal("null")));
    assertThat(o.get().get("b")).isEqualTo(Map.of("c", "d"));
    assertThat(Json.parse("{\"a\": 1} trailing")).isEmpty();
  }
}
