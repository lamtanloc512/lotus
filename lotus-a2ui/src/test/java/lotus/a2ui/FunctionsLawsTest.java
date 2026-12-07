package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;

/** Laws of {@link Functions}. */
class FunctionsLawsTest {

  private static Optional<Json> call(String name, Map<String, Json> args) {
    var obj = new Json.Obj(args);
    Function<String, Optional<Json>> arg = key -> Data.get(obj, key);
    return Functions.call(name, obj, arg, p -> Optional.empty());
  }

  private static boolean bool(Optional<Json> v) {
    return v.orElseThrow() instanceof Json.Bool b && b.value();
  }

  @Property
  void notTwiceIsTheValue(@ForAll boolean b) {
    var once = call("not", Map.of("value", new Json.Bool(b)));
    assertThat(bool(call("not", Map.of("value", once.orElseThrow())))).isEqualTo(b);
  }

  @Property
  void andAndOrOfOneAreIt(@ForAll boolean b) {
    var values = Map.<String, Json>of("values", new Json.Arr(List.of(new Json.Bool(b))));
    assertThat(bool(call("and", values))).isEqualTo(b);
    assertThat(bool(call("or", values))).isEqualTo(b);
  }

  @Property
  void requiredHoldsExactlyForTextThatIsNotBlank(@ForAll String text) {
    assertThat(bool(call("required", Map.of("value", new Json.Str(text)))))
        .isEqualTo(!text.isBlank());
  }

  @Property
  void aTemplateWithoutPlacesIsItself(@ForAll String text) {
    var plain = text.replace("${", "");
    assertThat(Functions.template(plain, p -> Optional.empty())).isEqualTo(plain);
  }

  @Test
  void formats() {
    assertThat(
            call(
                "formatCurrency",
                Map.of("value", new Json.Num("1234.5"), "currency", new Json.Str("USD"))))
        .contains(new Json.Str("$1,234.50"));
    assertThat(
            call(
                "formatNumber",
                Map.of("value", new Json.Num("3.14159"), "decimals", new Json.Num("2"))))
        .contains(new Json.Str("3.14"));
    assertThat(
            call(
                "formatDate",
                Map.of(
                    "value",
                    new Json.Str("2026-12-24T19:30"),
                    "format",
                    new Json.Str("dd/MM/yyyy HH:mm"))))
        .contains(new Json.Str("24/12/2026 19:30"));
    assertThat(Functions.template("Hi ${/name}", p -> Optional.of(new Json.Str("Ann"))))
        .isEqualTo("Hi Ann");
    assertThat(call("nope", Map.of())).isEmpty();
  }
}
