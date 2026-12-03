package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What the user chose about models in the model menu: the ones starred and the ones hidden from its list, each by
 * {@link ModelMenu#key} ({@code host|id}). Value type; both lists are without repeats and bounded.
 *
 * <p>Laws: toggling a key twice gives the same picks back (while the list is under its bound); a starred key is
 * first among the favourites; no list repeats a key or passes its bound.
 *
 * @param favourites the starred models, the latest first, at most {@link #FAVOURITES_MAX}
 * @param hidden     the models the list leaves out, at most {@link #HIDDEN_MAX}
 */
record ModelPicks(List<String> favourites, List<String> hidden) {

    /** The most favourites and hidden models kept. */
    static final int FAVOURITES_MAX = 50, HIDDEN_MAX = 1000;

    static final ModelPicks NONE = new ModelPicks(List.of(), List.of());

    ModelPicks {
        favourites = clean(favourites, FAVOURITES_MAX);
        hidden = clean(hidden, HIDDEN_MAX);
    }

    private static List<String> clean(List<String> keys, int most) {
        return keys.stream().map(String::strip).filter(k -> !k.isEmpty() && k.indexOf('\n') < 0 && k.indexOf('\r') < 0)
                .distinct().limit(most).toList();
    }

    boolean favourite(String key) {
        return favourites.contains(key);
    }

    boolean hidden(String key) {
        return hidden.contains(key);
    }

    /** These picks with {@code key} starred (first) when it was not, else not. */
    ModelPicks toggleFavourite(String key) {
        Objects.requireNonNull(key, "key");
        var out = new ArrayList<String>();
        if (!favourite(key)) {
            out.add(key);
        }
        favourites.stream().filter(k -> !k.equals(key)).forEach(out::add);
        return new ModelPicks(out, hidden);
    }

    /** These picks with {@code key} hidden when it was shown, else shown. */
    ModelPicks toggleHidden(String key) {
        Objects.requireNonNull(key, "key");
        var out = new ArrayList<String>(hidden);
        if (!out.remove(key)) {
            out.add(key);
        }
        return new ModelPicks(favourites, out);
    }
}
