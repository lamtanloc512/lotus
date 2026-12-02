package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Function;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ResultLawsTest {

    @Provide
    Arbitrary<Result<Integer>> results() {
        return Gen.results();
    }

    @Provide
    Arbitrary<Function<Integer, Integer>> fns() {
        return Gen.intFunctions();
    }

    @Provide
    Arbitrary<Function<Integer, Result<Integer>>> kleisli() {
        return Gen.resultFunctions();
    }

    @Property
    void mapIdentity(@ForAll("results") Result<Integer> r) {
        assertThat(r.map(v -> v)).isEqualTo(r);
    }

    @Property
    void mapComposition(@ForAll("results") Result<Integer> r,
                        @ForAll("fns") Function<Integer, Integer> f, @ForAll("fns") Function<Integer, Integer> g) {
        assertThat(r.map(f.andThen(g))).isEqualTo(r.map(f).map(g));
    }

    @Property
    void flatMapLeftIdentity(@ForAll int x, @ForAll("kleisli") Function<Integer, Result<Integer>> f) {
        assertThat(Result.ok(x).flatMap(f)).isEqualTo(f.apply(x));
    }

    @Property
    void flatMapRightIdentity(@ForAll("results") Result<Integer> r) {
        assertThat(r.flatMap(Result::ok)).isEqualTo(r);
    }

    @Property
    void flatMapAssociativity(@ForAll("results") Result<Integer> r,
                              @ForAll("kleisli") Function<Integer, Result<Integer>> f,
                              @ForAll("kleisli") Function<Integer, Result<Integer>> g) {
        assertThat(r.flatMap(f).flatMap(g)).isEqualTo(r.flatMap(v -> f.apply(v).flatMap(g)));
    }

    @Example
    void foldAndIsOk() {
        String ok = Result.ok(2).fold(v -> "ok " + v, m -> "err " + m);
        String err = Result.<Integer>err("bad").fold(v -> "ok " + v, m -> "err " + m);
        assertThat(ok).isEqualTo("ok 2");
        assertThat(err).isEqualTo("err bad");
        assertThat(Result.ok(1).isOk()).isTrue();
        assertThat(Result.err("x").isOk()).isFalse();
    }
}
