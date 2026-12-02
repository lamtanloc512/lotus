package lotus.api;

import java.util.Objects;
import java.util.function.Function;

/**
 * The outcome of a computation that can fail with a reason: {@link Ok} or {@link Err}.
 *
 * <p>Laws (functor and monad), for all {@code r}, {@code x}, {@code f}, {@code g}:
 * <ul>
 *   <li>{@code r.map(v -> v).equals(r)}</li>
 *   <li>{@code r.map(f.andThen(g)).equals(r.map(f).map(g))}</li>
 *   <li>{@code ok(x).flatMap(f).equals(f.apply(x))}</li>
 *   <li>{@code r.flatMap(Result::ok).equals(r)}</li>
 *   <li>{@code r.flatMap(f).flatMap(g).equals(r.flatMap(v -> f.apply(v).flatMap(g)))}</li>
 * </ul>
 *
 * <p>Value type: immutable and thread-safe if its value is.
 *
 * @param <T> the value type
 */
public sealed interface Result<T> {

    /**
     * Success.
     *
     * @param value the value; may be {@code null} only if the computation legitimately produced none
     * @param <T>   the value type
     */
    record Ok<T>(T value) implements Result<T> {
    }

    /**
     * Failure with a human-readable reason.
     *
     * @param message why it failed
     * @param <T>     the value type it would have had
     */
    record Err<T>(String message) implements Result<T> {
        public Err {
            Objects.requireNonNull(message, "message");
        }
    }

    /** Success with {@code value}. */
    static <T> Result<T> ok(T value) {
        return new Ok<>(value);
    }

    /** Failure with {@code message}. */
    static <T> Result<T> err(String message) {
        return new Err<>(message);
    }

    /** Applies {@code f} to the value of an {@code Ok}; an {@code Err} passes through. */
    default <R> Result<R> map(Function<? super T, ? extends R> f) {
        Objects.requireNonNull(f, "f");
        return switch (this) {
            case Ok<T>(var v) -> ok(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }

    /** Chains a step that depends on the value of an {@code Ok}; an {@code Err} passes through. */
    default <R> Result<R> flatMap(Function<? super T, ? extends Result<? extends R>> f) {
        Objects.requireNonNull(f, "f");
        return switch (this) {
            case Ok<T>(var v) -> narrow(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }

    /** Collapses both cases into one value. */
    default <R> R fold(Function<? super T, ? extends R> onOk, Function<? super String, ? extends R> onErr) {
        return switch (this) {
            case Ok<T>(var v) -> onOk.apply(v);
            case Err<T>(var m) -> onErr.apply(m);
        };
    }

    /** {@code true} for {@code Ok}. */
    default boolean isOk() {
        return this instanceof Ok<T>;
    }

    @SuppressWarnings("unchecked") // Result is immutable and only produces T, so the upcast is safe
    private static <R> Result<R> narrow(Result<? extends R> r) {
        return (Result<R>) Objects.requireNonNull(r, "flatMap function returned null");
    }
}
