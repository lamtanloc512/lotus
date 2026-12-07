package lotus.agent.claude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Json;

/**
 * What Claude Code's sandbox may write besides the folder, read from and written to the text of its
 * {@code settings.json}: the {@code sandbox.filesystem.allowWrite} paths. Pure functions on text.
 *
 * <p>Laws ({@code ClaudeSandboxLawsTest}): {@code paths(allow(j, p))} is {@code paths(j)} with
 * {@code p} added at the end when it was not there; {@code allow} is idempotent; every other member
 * of the file keeps its value.
 */
public final class ClaudeSandbox {

  private ClaudeSandbox() {}

  /**
   * The paths {@code json} lets the sandbox write, in order; none when it says none or is not a
   * settings file.
   */
  public static List<String> paths(String json) {
    return Json.object(json)
        .flatMap(f -> member(f, "sandbox"))
        .flatMap(s -> member(s, "filesystem"))
        .map(fs ->
            fs.fields().get("allowWrite") instanceof Json.Arr(var items)
                ? items.stream()
                    .<String>mapMulti((i, out) -> {
                      if (i instanceof Json.Str(var v)) {
                        out.accept(v);
                      }
                    })
                    .toList()
                : List.<String>of())
        .orElse(List.of());
  }

  /**
   * The settings file {@code json} letting the sandbox write {@code path} too; a blank text is an
   * empty file. Empty when {@code json} is not a JSON object, or {@code sandbox}, its {@code
   * filesystem} or that one's {@code allowWrite} is there but of another kind, so a file it cannot
   * read is never overwritten.
   */
  public static Optional<String> allow(String json, String path) {
    Objects.requireNonNull(path, "path");
    var file = json.isBlank() ? Optional.of(new Json.Obj(Map.of())) : Json.object(json);
    return file.flatMap(f -> {
      var sandbox = f.fields().getOrDefault("sandbox", new Json.Obj(Map.of()));
      if (!(sandbox instanceof Json.Obj s)) {
        return Optional.empty();
      }
      var fs = s.fields().getOrDefault("filesystem", new Json.Obj(Map.of()));
      if (!(fs instanceof Json.Obj o)) {
        return Optional.empty();
      }
      var allowed = o.fields().getOrDefault("allowWrite", new Json.Arr(List.of()));
      if (!(allowed instanceof Json.Arr(var items))) {
        return Optional.empty();
      }
      if (items.contains(new Json.Str(path))) {
        return Optional.of(json);
      }
      var list = new ArrayList<>(items);
      list.add(new Json.Str(path));
      return Optional.of(
          new Json.Obj(
                      with(
                          f,
                          "sandbox",
                          new Json.Obj(
                              with(
                                  s,
                                  "filesystem",
                                  new Json.Obj(with(o, "allowWrite", new Json.Arr(list)))))))
                  .render()
              + "\n");
    });
  }

  private static Optional<Json.Obj> member(Json.Obj o, String key) {
    return o.fields().get(key) instanceof Json.Obj m ? Optional.of(m) : Optional.empty();
  }

  private static Map<String, Json> with(Json.Obj o, String key, Json value) {
    var fields = new LinkedHashMap<>(o.fields());
    fields.put(key, value);
    return fields;
  }
}
