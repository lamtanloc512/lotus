package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import lotus.agent.Json;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What Claude Code's sandbox may write, read from and added to its {@code settings.json}. */
class ClaudeSandboxLawsTest {

  @Provide
  Arbitrary<String> paths() {
    return Arbitraries.strings()
        .withCharRange(' ', '~')
        .withChars('é', '\t')
        .ofMaxLength(24)
        .map(s -> "/" + s);
  }

  @Provide
  Arbitrary<String> files() {
    var allowed = paths().list().ofMaxSize(3).uniqueElements();
    var shape = Arbitraries.integers().between(0, 3);
    return Combinators.combine(allowed, shape)
        .as((list, s) -> {
          var arr = new Json.Arr(list.stream().<Json>map(Json.Str::new).toList());
          var fs =
              new Json.Obj(
                  Map.of(
                      "allowWrite", arr, "denyWrite", new Json.Arr(List.of(new Json.Str("/x")))));
          var sandbox = new Json.Obj(Map.of("enabled", new Json.Bool(true), "filesystem", fs));
          var model = new Json.Str("opus");
          return switch (s) {
            case 0 -> "";
            case 1 -> new Json.Obj(Map.of("model", model)).render();
            case 2 ->
                new Json.Obj(
                        Map.of(
                            "model",
                            model,
                            "sandbox",
                            new Json.Obj(Map.of("enabled", new Json.Bool(true)))))
                    .render();
            default -> new Json.Obj(Map.of("model", model, "sandbox", sandbox)).render();
          };
        });
  }

  @Property
  void allowAddsThePathAtTheEnd(@ForAll("files") String file, @ForAll("paths") String path) {
    var after = ClaudeSandbox.allow(file, path).orElseThrow();
    var expected = new LinkedHashSet<>(ClaudeSandbox.paths(file));
    expected.add(path);
    assertThat(ClaudeSandbox.paths(after)).containsExactlyElementsOf(expected);
  }

  @Property
  void allowIsIdempotent(@ForAll("files") String file, @ForAll("paths") String path) {
    var once = ClaudeSandbox.allow(file, path).orElseThrow();
    assertThat(ClaudeSandbox.allow(once, path)).contains(once);
  }

  @Property
  void everyOtherMemberKeepsItsValue(@ForAll("files") String file, @ForAll("paths") String path) {
    var before = file.isBlank() ? new Json.Obj(Map.of()) : Json.object(file).orElseThrow();
    var after = Json.object(ClaudeSandbox.allow(file, path).orElseThrow()).orElseThrow();
    assertThat(without(after)).isEqualTo(without(before));
  }

  @Example
  void aFileItCannotReadIsNeverRewritten() {
    assertThat(ClaudeSandbox.allow("{\"sandbox\": true}", "/r/.git")).isEmpty();
    assertThat(
            ClaudeSandbox.allow(
                "{\"sandbox\": {\"filesystem\": {\"allowWrite\": \"/a\"}}}", "/r/.git"))
        .isEmpty();
    assertThat(ClaudeSandbox.allow("not json", "/r/.git")).isEmpty();
  }

  /**
   * {@code o} without {@code sandbox.filesystem.allowWrite}, and without the objects that held only
   * it.
   */
  private static Json without(Json.Obj o) {
    var fields = new LinkedHashMap<>(o.fields());
    if (fields.get("sandbox") instanceof Json.Obj s) {
      var sf = new LinkedHashMap<>(s.fields());
      if (sf.get("filesystem") instanceof Json.Obj fs) {
        var ff = new LinkedHashMap<>(fs.fields());
        ff.remove("allowWrite");
        if (ff.isEmpty()) {
          sf.remove("filesystem");
        } else {
          sf.put("filesystem", new Json.Obj(ff));
        }
      }
      if (sf.isEmpty()) {
        fields.remove("sandbox");
      } else {
        fields.put("sandbox", new Json.Obj(sf));
      }
    }
    return new Json.Obj(fields);
  }
}
