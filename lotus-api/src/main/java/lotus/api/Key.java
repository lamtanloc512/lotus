package lotus.api;

import java.util.Objects;

/**
 * The identity of a child among its siblings, so the runtime can match it across rebuilds.
 *
 * <p>The value must have value-based {@code equals} and {@code hashCode}: an id, a string, a record.
 *
 * <p>Value type: immutable and thread-safe if {@code value} is. Two keys are equal when their values are, and a
 * key's hash is its value's, worked out once: the runtime hashes a key for every keyed node it walks, every frame,
 * and a record's hash is otherwise worked out again on each call.
 */
public final class Key {

    private final Object value;
    private final int hash;

    /**
     * A key wrapping {@code value}.
     *
     * @param value the identity
     */
    public Key(Object value) {
        this.value = Objects.requireNonNull(value, "key value");
        this.hash = value.hashCode();
    }

    /** A key wrapping {@code value}, or {@code value} itself when it is a key. */
    public static Key of(Object value) {
        return value instanceof Key key ? key : new Key(value);
    }

    /** The identity. */
    public Object value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Key other && other.hash == hash && other.value.equals(value);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return "Key[value=" + value + "]";
    }
}
