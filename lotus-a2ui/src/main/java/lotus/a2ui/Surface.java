package lotus.a2ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;

/**
 * One A2UI surface: its id, its components by id (each the JSON object the agent wrote, {@code id}
 * and {@code component} beside its props), its data model, the colour its {@code createSurface}
 * theme names, and whether its actions carry the model ({@code sendDataModel}). Value type (FP
 * core).
 *
 * <p>Read from A2UI v0.9 messages ({@link #read}): {@code createSurface}, {@code updateComponents},
 * {@code updateDataModel} (without {@code value} it removes the path) and {@code deleteSurface}, as
 * a JSON array, one per line (JSONL) or a single one, with or without {@code "version"}; or,
 * shorter, one object of {@code components} (and {@code data}) as a render call's arguments are
 * written. Messages may continue surfaces written before ({@link #read(String, Map)}), and a text
 * cut short reads as far as it goes ({@link #partial}). Laws ({@code SurfaceLawsTest}): messages
 * fold in order, a later component replaces an earlier one of its id, one message per component
 * reads as the same surface as one message of them all, reading a text after the surfaces of
 * another is reading the two as one, and a whole text read partially is the text read.
 *
 * @param id the surface's id
 * @param components its components by id, in the order first written
 * @param data its data model
 * @param primary the primary colour its theme names ({@code #RRGGBB}), if any
 * @param sendsModel whether an action carries the whole model
 */
public record Surface(
    String id,
    Map<String, Json.Obj> components,
    Json data,
    Optional<String> primary,
    boolean sendsModel) {

  /** The id of the component a surface is drawn from. */
  public static final String ROOT = "root";

  /**
   * The most messages or components a text may hold; more is not a surface but an attack on the
   * frame.
   */
  static final int MOST = 2_000;

  public Surface {
    Objects.requireNonNull(id, "id");
    components = Collections.unmodifiableMap(new LinkedHashMap<>(components));
    Objects.requireNonNull(data, "data");
    Objects.requireNonNull(primary, "primary");
  }

  /** No surface yet: no component and an empty model. */
  public static Surface empty(String id) {
    return new Surface(id, Map.of(), Data.EMPTY, Optional.empty(), false);
  }

  /** The component {@code id}, if written. */
  public Optional<Json.Obj> component(String id) {
    return Optional.ofNullable(components.get(id));
  }

  /** This surface with {@code list} written over the components of the same ids. */
  public Surface update(List<Json> list) {
    var map = new LinkedHashMap<>(components);
    for (var c : list) {
      if (c instanceof Json.Obj o && o.text("id").isPresent() && map.size() < MOST) {
        map.put(o.text("id").orElseThrow(), o);
      }
    }
    return new Surface(id, map, data, primary, sendsModel);
  }

  /** This surface with {@code value} at {@code path} in its model ({@link Data#set}). */
  public Surface put(String path, Json value) {
    return withData(Data.set(data, path, value));
  }

  /** This surface with {@code model} as its data model. */
  public Surface withData(Json model) {
    return new Surface(id, components, model, primary, sendsModel);
  }

  /** {@link #read(String, Map)} with no surface written before. */
  public static Result<Surface> read(String text) {
    return read(text, Map.of());
  }

  /**
   * The surface the messages in {@code text} make on top of {@code before} (the surfaces earlier
   * texts made, by id), the last one named when several are; an error naming what does not read
   * when {@code text} is not JSON, holds no surface, or its surface has no {@value #ROOT}
   * component.
   */
  public static Result<Surface> read(String text, Map<String, Surface> before) {
    return messages(text.strip())
        .map(m -> fold(m, before, false))
        .orElseGet(() -> new Result.Err<>("The UI block is not JSON."));
  }

  /**
   * What {@code text}, perhaps cut short while it is written, holds so far ({@link Json#partial}):
   * the surface of the messages and components that are whole, on top of {@code before}; empty when
   * not even that reads.
   */
  public static Optional<Surface> partial(String text, Map<String, Surface> before) {
    var whole = read(text, before);
    if (whole instanceof Result.Ok<Surface>(var s)) {
      return Optional.of(s);
    }
    var messages = new ArrayList<Json>();
    var rest = text.strip();
    while (!rest.isEmpty() && messages.size() < MOST) {
      int end = Json.end(rest);
      if (end < 0) {
        Json.partial(rest)
            .ifPresent(v -> messages.addAll(v instanceof Json.Arr a ? a.items() : List.of(v)));
        break;
      }
      Json.parse(rest.substring(0, end))
          .ifPresent(v -> messages.addAll(v instanceof Json.Arr a ? a.items() : List.of(v)));
      rest = rest.substring(end).strip();
    }
    return fold(messages, before, true) instanceof Result.Ok<Surface>(var s)
        ? Optional.of(s)
        : Optional.empty();
  }

  /**
   * The id of the surface {@code text} draws: the last one its messages name, which {@link #read}
   * gives when it reads; empty when the text is not whole JSON or names none. Law ({@code
   * SurfaceLawsTest}): a text that reads names the id of the surface it reads as.
   */
  public static Optional<String> named(String text) {
    var messages = messages(text.strip());
    if (messages.isEmpty()) {
      return Optional.empty();
    }
    String last = null;
    for (var m : messages.get()) {
      if (m instanceof Json.Obj o) {
        for (var s : steps(o)) {
          last = s.surface();
        }
      }
    }
    return Optional.ofNullable(last);
  }

  /**
   * Every surface {@code texts} make, read in order, each on top of the ones before: what later
   * texts continue.
   */
  public static Map<String, Surface> all(List<String> texts) {
    var out = new LinkedHashMap<String, Surface>();
    for (var t : texts) {
      messages(t.strip()).ifPresent(m -> steps(m, out));
    }
    return out;
  }

  private static Result<Surface> fold(
      List<Json> messages, Map<String, Surface> before, boolean partial) {
    var surfaces = new LinkedHashMap<>(before);
    var last = steps(messages, surfaces);
    if (last == null || !surfaces.containsKey(last)) {
      return new Result.Err<>("The UI block holds no surface.");
    }
    var found = surfaces.get(last);
    return found.component(ROOT).isPresent() || partial && !found.components().isEmpty()
        ? new Result.Ok<>(found)
        : new Result.Err<>("The surface " + found.id() + " has no component \"root\".");
  }

  /**
   * {@code surfaces} after {@code messages}; the id of the last surface they name, null when none.
   */
  private static String steps(List<Json> messages, Map<String, Surface> surfaces) {
    String last = null;
    for (var m : messages) {
      if (!(m instanceof Json.Obj o)) {
        continue;
      }
      for (var s : steps(o)) {
        last = s.surface();
        var before = surfaces.getOrDefault(s.surface(), empty(s.surface()));
        switch (s) {
          case Step.Create c ->
              surfaces.put(
                  s.surface(),
                  new Surface(
                      before.id(),
                      before.components(),
                      before.data(),
                      c.primary().or(before::primary),
                      c.sendsModel() || before.sendsModel()));
          case Step.Components c -> surfaces.put(s.surface(), before.update(c.list()));
          case Step.Model d ->
              surfaces.put(
                  s.surface(),
                  d.value()
                      .map(v -> before.put(d.path(), v))
                      .orElseGet(() -> before.withData(Data.remove(before.data(), d.path()))));
          case Step.Delete _ -> surfaces.remove(s.surface());
        }
      }
    }
    return last;
  }

  /** The messages of {@code text}: an array's items, one value, or values one after another. */
  private static Optional<List<Json>> messages(String text) {
    var whole = Json.parse(text);
    if (whole.isPresent()) {
      return Optional.of(
          whole.get() instanceof Json.Arr a
              ? a.items().stream().limit(MOST).toList()
              : List.of(whole.get()));
    }
    return Json.sequence(text, MOST);
  }

  /** What one message does to the surfaces. */
  sealed interface Step {
    String surface();

    record Create(String surface, Optional<String> primary, boolean sendsModel) implements Step {}

    record Components(String surface, List<Json> list) implements Step {}

    /** {@code value} at {@code path}; none removes what is there. */
    record Model(String surface, String path, Optional<Json> value) implements Step {}

    record Delete(String surface) implements Step {}
  }

  /**
   * What message {@code o} does; a bare object of {@code components} (and {@code data}, its model)
   * is a render call's arguments.
   */
  private static List<Step> steps(Json.Obj o) {
    if (o.get("createSurface").orElse(null) instanceof Json.Obj c) {
      var theme = c.get("theme").filter(t -> t instanceof Json.Obj).map(t -> (Json.Obj) t);
      return List.of(
          new Step.Create(
              c.text("surfaceId").orElse("main"),
              theme.flatMap(t -> t.text("primaryColor")),
              c.text("sendDataModel").map("true"::equals).orElse(false)));
    }
    if (o.get("updateComponents").orElse(null) instanceof Json.Obj c) {
      return List.of(
          new Step.Components(c.text("surfaceId").orElse("main"), c.array("components")));
    }
    if (o.get("updateDataModel").orElse(null) instanceof Json.Obj c) {
      return List.of(
          new Step.Model(
              c.text("surfaceId").orElse("main"), c.text("path").orElse("/"), c.get("value")));
    }
    if (o.get("deleteSurface").orElse(null) instanceof Json.Obj c) {
      return List.of(new Step.Delete(c.text("surfaceId").orElse("main")));
    }
    if (o.get("components").orElse(null) instanceof Json.Arr) {
      var id = o.text("surfaceId").orElse("main");
      var out = new ArrayList<Step>();
      out.add(new Step.Components(id, o.array("components")));
      o.get("data").ifPresent(d -> out.add(new Step.Model(id, "/", Optional.of(d))));
      return out;
    }
    return List.of();
  }
}
