package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Layers of switches form a monoid in which the right layer wins, and read back as written. */
class SwitchesLawsTest {

    @Provide
    Arbitrary<Switches> layer() {
        return Gen.switches();
    }

    @Provide
    Arbitrary<Item> item() {
        return Gen.item();
    }

    @Property(tries = 300)
    void combineIsAssociative(@ForAll("layer") Switches a, @ForAll("layer") Switches b, @ForAll("layer") Switches c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property(tries = 300)
    void emptyIsTheIdentity(@ForAll("layer") Switches a) {
        assertThat(Switches.EMPTY.combine(a)).isEqualTo(a);
        assertThat(a.combine(Switches.EMPTY)).isEqualTo(a);
    }

    @Property(tries = 300)
    void theRightLayerWinsPerItemAndTarget(@ForAll("layer") Switches a, @ForAll("layer") Switches b,
                                           @ForAll("item") Item i, @ForAll Target t) {
        var both = a.combine(b);
        assertThat(both.get(i, t)).isEqualTo(b.get(i, t).or(() -> a.get(i, t)));
    }

    @Property(tries = 300)
    void parseOfRenderIsTheLayer(@ForAll("layer") Switches a) {
        assertThat(Switches.parse(a.render())).isEqualTo(a);
    }

    @Property(tries = 200)
    void setThenReadGivesIt(@ForAll("layer") Switches a, @ForAll("item") Item i, @ForAll Target t,
                            @ForAll boolean on) {
        assertThat(a.set(i, Optional.of(t), on).on(i, t)).isEqualTo(on);
        assertThat(a.set(i, Optional.empty(), on).on(i, t)).isEqualTo(on);
        assertThat(a.set(i, Optional.of(t), on).clear(i, Optional.of(t)).get(i, t)).isEmpty();
    }

    @Property(tries = 200)
    void anItemsKeyReadsBack(@ForAll("item") Item i) {
        assertThat(Item.parse(i.key())).contains(i);
    }

    @Example
    void allSetsEveryTargetBeforeTheOthers() {
        var s = Switches.parse("{\"switches\": {\"skill:x\": {\"all\": false, \"codex\": true}}}");
        assertThat(s.on(Item.skill("x"), Target.LOTUS)).isFalse();
        assertThat(s.on(Item.skill("x"), Target.CLAUDE_CODE)).isFalse();
        assertThat(s.on(Item.skill("x"), Target.CODEX)).isTrue();
        assertThat(Switches.parse("not json")).isEqualTo(Switches.EMPTY);
    }
}
