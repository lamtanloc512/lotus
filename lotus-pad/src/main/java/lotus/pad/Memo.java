package lotus.pad;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * The answers of a pure function for the inputs asked lately, so a view that draws the same values every frame does
 * not work them out again. Bounded in entries and in a weight (characters, say); the least lately used go first. An
 * input heavier than a tenth of the weight is answered and not kept. Thread-safe; it never changes an answer, so the
 * function stays as pure from outside as it was.
 *
 * @param <K> the input, compared by {@code equals}
 * @param <V> the answer
 */
final class Memo<K, V> {

    private final int entries;
    private final long weight;
    private final ToIntFunction<K> weigh;
    private final LinkedHashMap<K, V> kept = new LinkedHashMap<>(64, 0.75f, true);
    private long held;

    Memo(int entries, long weight, ToIntFunction<K> weigh) {
        this.entries = entries;
        this.weight = weight;
        this.weigh = Objects.requireNonNull(weigh, "weigh");
    }

    /** {@code f(key)}, worked out once while {@code key} stays among the lately asked. */
    V get(K key, Function<? super K, ? extends V> f) {
        synchronized (kept) {
            var known = kept.get(key);
            if (known != null) {
                return known;
            }
        }
        V value = f.apply(key);
        int w = weigh.applyAsInt(key);
        if (w > weight / 10) {
            return value;
        }
        synchronized (kept) {
            if (kept.put(key, value) == null) {
                held += w;
            }
            var it = kept.entrySet().iterator();
            while ((kept.size() > entries || held > weight) && it.hasNext()) {
                held -= weigh.applyAsInt(it.next().getKey());
                it.remove();
            }
        }
        return value;
    }
}
