package lotus.a2ui;

import java.util.LinkedHashMap;
import java.util.Objects;

/**
 * What the user does on a surface, as data: an input's new value, an action for the agent, or a link to open. The
 * host folds {@link Changed} into the surface's model and sends {@link Acted} to the agent. Value type (FP core).
 */
public sealed interface Signal {

    /** The surface it happened on. */
    String surface();

    /**
     * An input bound to {@code path} now holds {@code value}.
     *
     * @param surface the surface
     * @param path    the model path the input writes
     * @param value   its new value
     */
    record Changed(String surface, String path, Json value) implements Signal {
        public Changed {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * Component {@code source} fired the action {@code name}, its context read from the model at that moment.
     *
     * @param surface the surface
     * @param source  the id of the component pressed
     * @param name    the action's name
     * @param context the action's context, every bound value read
     * @param model   the surface's whole model, when it asks to send it ({@code sendDataModel})
     */
    record Acted(String surface, String source, String name, Json.Obj context, java.util.Optional<Json> model)
            implements Signal {
        public Acted {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(model, "model");
        }

        /** An action that does not carry the model. */
        public Acted(String surface, String source, String name, Json.Obj context) {
            this(surface, source, name, context, java.util.Optional.empty());
        }

        /**
         * The A2UI v0.9 client message of this action ({@code {"version":"v0.9","action":{…}}}), stamped
         * {@code timestamp} (ISO 8601).
         */
        public Json.Obj message(String timestamp) {
            var action = new LinkedHashMap<String, Json>();
            action.put("name", new Json.Str(name));
            action.put("surfaceId", new Json.Str(surface));
            action.put("sourceComponentId", new Json.Str(source));
            action.put("timestamp", new Json.Str(timestamp));
            action.put("context", context);
            var message = new LinkedHashMap<String, Json>();
            message.put("version", new Json.Str("v0.9"));
            message.put("action", new Json.Obj(action));
            model.ifPresent(m -> message.put("metadata", new Json.Obj(java.util.Map.of("a2uiClientDataModel", m))));
            return new Json.Obj(message);
        }
    }

    /**
     * A button asked to open {@code url} ({@code functionCall} {@code openUrl}).
     *
     * @param surface the surface
     * @param url     the address
     */
    record Opened(String surface, String url) implements Signal {
        public Opened {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(url, "url");
        }
    }
}
