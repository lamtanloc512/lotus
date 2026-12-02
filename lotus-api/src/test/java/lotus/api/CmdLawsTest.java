package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class CmdLawsTest {

    @Provide
    Arbitrary<Cmd<String>> cmds() {
        return Gen.cmds();
    }

    @Property
    void combineIsAssociative(@ForAll("cmds") Cmd<String> a, @ForAll("cmds") Cmd<String> b,
                              @ForAll("cmds") Cmd<String> c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property
    void noneIsTheIdentity(@ForAll("cmds") Cmd<String> a) {
        assertThat(Cmd.<String>none().combine(a)).isEqualTo(a);
        assertThat(a.combine(Cmd.none())).isEqualTo(a);
    }

    @Property
    void combineConcatenatesLeaves(@ForAll("cmds") Cmd<String> a, @ForAll("cmds") Cmd<String> b) {
        var expected = new ArrayList<>(a.leaves());
        expected.addAll(b.leaves());
        assertThat(a.combine(b).leaves()).isEqualTo(expected);
    }

    @Property
    void batchOfVarargsEqualsLeftFold(@ForAll("cmds") Cmd<String> a, @ForAll("cmds") Cmd<String> b,
                                      @ForAll("cmds") Cmd<String> c) {
        assertThat(Cmd.batch(a, b, c)).isEqualTo(a.combine(b).combine(c));
    }

    @Example
    void batchNeedsTwoOrMore() {
        assertThatThrownBy(() -> new Cmd.Batch<String>(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cmd.Batch<>(List.of(Gen.LEAVES.getFirst())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 1");
    }
}
