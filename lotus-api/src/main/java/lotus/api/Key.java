package lotus.api;

import java.util.Objects;

/**
 * The identity of a child among its siblings, so the runtime can match it across rebuilds.
 *
 * <p>The value must have value-based {@code equals} and {@code hashCode}: an id, a string, a record.
 *
 * <p>Value type: immutable and thread-safe if {@code value} is.
 *
 * @param value the identity
 */
public record Key(Object value) {

    public Key {
        Objects.requireNonNull(value, "key value");
    }

    /** A key wrapping {@code value}. */
    public static Key of(Object value) {
        return value instanceof Key key ? key : new Key(value);
    }
}
