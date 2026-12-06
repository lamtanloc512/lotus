package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Data}: a path reads back what was set there, the last set wins, setting what is there changes nothing. */
class DataLawsTest {

    @Provide
    Arbitrary<String> paths() {
        var key = Arbitraries.oneOf(Arbitraries.strings().withChars("abc/~").ofMinLength(1).ofMaxLength(4),
                Arbitraries.integers().between(0, 3).map(String::valueOf));
        return key.list().ofMinSize(1).ofMaxSize(4).map(Data::path);
    }

    @Provide
    Arbitrary<Json> values() {
        return Arbitraries.oneOf(Arbitraries.strings().ofMaxLength(5).map(Json.Str::new),
                Arbitraries.integers().map(i -> new Json.Num(String.valueOf(i))),
                Arbitraries.of(true, false).map(Json.Bool::new));
    }

    @Provide
    Arbitrary<Json> models() {
        return Arbitraries.of(Data.EMPTY,
                Data.set(Data.EMPTY, "/a", new Json.Arr(List.of(new Json.Str("x")))),
                Data.set(Data.set(Data.EMPTY, "/b/c", new Json.Num("1")), "/0", new Json.Bool(true)));
    }

    @Property
    void readsWhatWasSet(@ForAll("models") Json model, @ForAll("paths") String path, @ForAll("values") Json v) {
        assertThat(Data.get(Data.set(model, path, v), path)).contains(v);
    }

    @Property
    void lastSetWins(@ForAll("models") Json model, @ForAll("paths") String path, @ForAll("values") Json v,
                     @ForAll("values") Json w) {
        assertThat(Data.set(Data.set(model, path, v), path, w)).isEqualTo(Data.set(model, path, w));
    }

    @Property
    void settingWhatIsThereChangesNothing(@ForAll("models") Json model, @ForAll("paths") String path,
                                          @ForAll("values") Json v) {
        var set = Data.set(model, path, v);
        assertThat(Data.set(set, path, Data.get(set, path).orElseThrow())).isEqualTo(set);
    }

    @Property
    void pathsRoundTrip(@ForAll("paths") String path) {
        assertThat(Data.path(Data.keys(path))).isEqualTo(path);
    }

    @Provide
    Arbitrary<String> names() {
        return Arbitraries.strings().withChars("abc").ofMinLength(1).ofMaxLength(3).list().ofMinSize(1).ofMaxSize(3)
                .map(Data::path);
    }

    @Property
    void removingWhatWasSetLeavesNothingThere(@ForAll("models") Json model, @ForAll("names") String path,
                                              @ForAll("values") Json v) {
        assertThat(Data.get(Data.remove(Data.set(model, path, v), path), path)).isEmpty();
    }

    @Property
    void removingWhatIsNotThereChangesNothing(@ForAll("names") String path) {
        assertThat(Data.remove(Data.EMPTY, path)).isEqualTo(Data.EMPTY);
    }

    @Property
    void rootReplacesTheModel(@ForAll("models") Json model, @ForAll("values") Json v) {
        assertThat(Data.set(model, "/", v)).isEqualTo(v);
    }
}
