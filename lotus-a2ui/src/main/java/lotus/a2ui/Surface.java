package lotus.a2ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import lotus.api.Result;

/**
 * One A2UI surface: its id, its components by id (each the JSON object the agent wrote, {@code id} and
 * {@code component} beside its props) and its data model. Value type (FP core).
 *
 * <p>Read from A2UI v0.9 messages ({@link #read}): {@code createSurface}, {@code updateComponents},
 * {@code updateDataModel} and {@code deleteSurface}, as a JSON array, one per line (JSONL) or a single one, with or
 * without {@code "version"}; or, shorter, one object of {@code components} (and {@code data}) as a render call's
 * arguments are written. Laws ({@code SurfaceLawsTest}): messages fold in order, a later component replaces an
 * earlier one of its id, and one message per component reads as the same surface as one message of them all.
 *
 * @param id         the surface's id
 * @param components its components by id, in the order first written
 * @param data       its data model
 */
public record Surface(String id, Map<String, Json.Obj> components, Json data) {

    /** The id of the component a surface is drawn from. */
    public static final String ROOT = "root";

    /** The most messages or components a text may hold; more is not a surface but an attack on the frame. */
    static final int MOST = 2_000;

    public Surface {
        Objects.requireNonNull(id, "id");
        components = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(components));
        Objects.requireNonNull(data, "data");
    }

    /** No surface yet: no component and an empty model. */
    public static Surface empty(String id) {
        return new Surface(id, Map.of(), Data.EMPTY);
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
        return new Surface(id, map, data);
    }

    /** This surface with {@code value} at {@code path} in its model ({@link Data#set}). */
    public Surface put(String path, Json value) {
        return new Surface(id, components, Data.set(data, path, value));
    }

    /**
     * The surface the messages in {@code text} make, the last one named when several are; an error naming what does
     * not read when {@code text} is not JSON, holds no surface, or its surface has no {@value #ROOT} component.
     */
    public static Result<Surface> read(String text) {
        var messages = messages(text.strip());
        if (messages.isEmpty()) {
            return new Result.Err<>("The UI block is not JSON.");
        }
        var surfaces = new LinkedHashMap<String, Surface>();
        String last = null;
        for (var m : messages.get()) {
            if (!(m instanceof Json.Obj o)) {
                continue;
            }
            for (var s : steps(o)) {
                last = s.surface();
                var before = surfaces.getOrDefault(s.surface(), empty(s.surface()));
                switch (s) {
                    case Step.Create _ -> surfaces.putIfAbsent(s.surface(), before);
                    case Step.Components c -> surfaces.put(s.surface(), before.update(c.list()));
                    case Step.Model d -> surfaces.put(s.surface(), before.put(d.path(), d.value()));
                    case Step.Delete _ -> surfaces.remove(s.surface());
                }
            }
        }
        if (last == null || !surfaces.containsKey(last)) {
            return new Result.Err<>("The UI block holds no surface.");
        }
        var found = surfaces.get(last);
        return found.component(ROOT).isPresent() ? new Result.Ok<>(found)
                : new Result.Err<>("The surface " + found.id() + " has no component \"root\".");
    }

    /** The messages of {@code text}: an array's items, one value, or one value per line. */
    private static Optional<List<Json>> messages(String text) {
        var whole = Json.parse(text);
        if (whole.isPresent()) {
            return Optional.of(whole.get() instanceof Json.Arr a ? a.items().stream().limit(MOST).toList()
                    : List.of(whole.get()));
        }
        var lines = new ArrayList<Json>();
        for (var line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            var one = Json.parse(line);
            if (one.isEmpty()) {
                return Optional.empty();
            }
            lines.add(one.get());
            if (lines.size() >= MOST) {
                break;
            }
        }
        return lines.isEmpty() ? Optional.empty() : Optional.of(lines);
    }

    /** What one message does to the surfaces. */
    sealed interface Step {
        String surface();

        record Create(String surface) implements Step {
        }

        record Components(String surface, List<Json> list) implements Step {
        }

        record Model(String surface, String path, Json value) implements Step {
        }

        record Delete(String surface) implements Step {
        }
    }

    /**
     * What message {@code o} does; a bare object of {@code components} (and {@code data}, its model) is a render
     * call's arguments.
     */
    private static List<Step> steps(Json.Obj o) {
        if (o.get("createSurface").orElse(null) instanceof Json.Obj c) {
            return List.of(new Step.Create(c.text("surfaceId").orElse("main")));
        }
        if (o.get("updateComponents").orElse(null) instanceof Json.Obj c) {
            return List.of(new Step.Components(c.text("surfaceId").orElse("main"), c.array("components")));
        }
        if (o.get("updateDataModel").orElse(null) instanceof Json.Obj c) {
            return List.of(new Step.Model(c.text("surfaceId").orElse("main"), c.text("path").orElse("/"),
                    c.get("value").orElse(new Json.Null())));
        }
        if (o.get("deleteSurface").orElse(null) instanceof Json.Obj c) {
            return List.of(new Step.Delete(c.text("surfaceId").orElse("main")));
        }
        if (o.get("components").orElse(null) instanceof Json.Arr) {
            var id = o.text("surfaceId").orElse("main");
            var out = new ArrayList<Step>();
            out.add(new Step.Components(id, o.array("components")));
            o.get("data").ifPresent(d -> out.add(new Step.Model(id, "/", d)));
            return out;
        }
        return List.of();
    }
}
