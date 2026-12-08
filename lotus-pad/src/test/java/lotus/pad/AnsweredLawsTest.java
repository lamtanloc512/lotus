package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.a2ui.Surface;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the user's bubble shows for an answer to a surface ({@link GenUi#answered}). */
class AnsweredLawsTest {

  private static final String STAMP = "2026-12-08T10:00:00Z";

  private static final String FORM =
      """
      {"surfaceId":"fixes","components":[
        {"id":"root","component":"Column","children":["pick","other","go"]},
        {"id":"pick","component":"ChoicePicker","label":"Which batches should I run?",
         "variant":"multipleSelection",
         "options":[{"label":"Bot 1: MCP","value":"mcp"},{"label":"Bot 2: Libraries","value":"libs"}],
         "value":{"path":"/pick"}},
        {"id":"other","component":"TextField","label":"Other","value":{"path":"/other"}},
        {"id":"goLabel","component":"Text","text":"Send"},
        {"id":"go","component":"Button","child":"goLabel",
         "action":{"event":{"name":"run","context":{"pick":{"path":"/pick"},"other":{"path":"/other"}}}}}
      ],"data":{"pick":[],"other":""}}
      """;

  @Example
  void anAnswerShowsTheQuestionsAndTheLabelsOfWhatWasChosen() {
    var surface = ((Result.Ok<Surface>) Surface.read(FORM)).value();
    var context = new LinkedHashMap<String, Json>();
    context.put("pick", new Json.Arr(List.of(new Json.Str("mcp"), new Json.Str("libs"))));
    context.put("other", new Json.Str(""));
    var text = GenUi.request(new Signal.Acted("fixes", "go", "run", new Json.Obj(context)), STAMP);
    assertThat(GenUi.answered(text, Map.of("fixes", surface)))
        .contains(
            List.of(
                new GenUi.Given(
                    "Which batches should I run?", List.of("Bot 1: MCP", "Bot 2: Libraries"))));
  }

  @Example
  void withoutItsSurfaceAnAnswerIsAskedByItsKeys() {
    var text =
        GenUi.request(
            new Signal.Acted(
                "gone", "go", "run", new Json.Obj(Map.of("agree", new Json.Bool(true)))),
            STAMP);
    assertThat(GenUi.answered(text, Map.of()))
        .contains(List.of(new GenUi.Given("agree", List.of("Yes"))));
  }

  @Example
  void aMessageOfTheUserIsNoAnswer() {
    assertThat(GenUi.answered("UI action is what I mean", Map.of())).isEmpty();
  }

  @Property
  void everyValueThatIsNotEmptyGivesOneAnswerInOrder(
      @ForAll("contexts") List<Map.Entry<String, Json>> entries) {
    var context = new LinkedHashMap<String, Json>();
    entries.forEach(e -> context.put(e.getKey(), e.getValue()));
    var text = GenUi.request(new Signal.Acted("s", "go", "run", new Json.Obj(context)), STAMP);
    var expected = new ArrayList<String>();
    context.forEach((key, value) -> {
      if (!empty(value)) {
        expected.add(key);
      }
    });
    var given = GenUi.answered(text, Map.of()).orElseThrow();
    assertThat(given).extracting(GenUi.Given::asked).containsExactlyElementsOf(expected);
    assertThat(given)
        .allSatisfy(
            g -> assertThat(g.values()).isNotEmpty().allSatisfy(v -> assertThat(v).isNotBlank()));
  }

  private static boolean empty(Json value) {
    return switch (value) {
      case Json.Str(var v) -> v.isBlank();
      case Json.Arr(var items) -> items.stream().allMatch(AnsweredLawsTest::empty);
      case Json.Null _ -> true;
      case Json.Obj o -> o.fields().isEmpty();
      default -> false;
    };
  }

  @Provide
  Arbitrary<List<Map.Entry<String, Json>>> contexts() {
    Arbitrary<Json> leaf =
        Arbitraries.oneOf(
            Arbitraries.strings().withChars("ab ").ofMaxLength(3).map(Json.Str::new),
            Arbitraries.of(true, false).map(Json.Bool::new),
            Arbitraries.integers().between(0, 99).map(n -> new Json.Num(Integer.toString(n))),
            Arbitraries.just(new Json.Null()));
    Arbitrary<Json> value = Arbitraries.oneOf(leaf, leaf.list().ofMaxSize(3).map(Json.Arr::new));
    return Combinators.combine(Arbitraries.strings().withCharRange('a', 'e').ofLength(2), value)
        .as(Map::entry)
        .list()
        .ofMaxSize(5)
        .uniqueElements(Map.Entry::getKey);
  }
}
