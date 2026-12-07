package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class KeyLawsTest {

  record Part(String kind, List<Integer> at) {}

  @Provide
  Arbitrary<Object> values() {
    return Arbitraries.oneOf(
        Arbitraries.strings().ofMaxLength(8).map(s -> (Object) s),
        Arbitraries.integers().map(i -> (Object) i),
        Arbitraries.strings()
            .ofMaxLength(3)
            .flatMap(k ->
                Arbitraries.integers()
                    .between(0, 5)
                    .list()
                    .ofMaxSize(3)
                    .map(at -> (Object) new Part(k, at))));
  }

  @Property
  void keysAreEqualExactlyWhenTheirValuesAre(
      @ForAll("values") Object a, @ForAll("values") Object b) {
    assertThat(new Key(a).equals(new Key(b))).isEqualTo(a.equals(b));
    assertThat(new Key(a)).isEqualTo(new Key(a)).hasSameHashCodeAs(new Key(a));
  }

  @Property
  void aKeysHashIsItsValues(@ForAll("values") Object a) {
    assertThat(new Key(a).hashCode()).isEqualTo(a.hashCode());
    assertThat(new Key(a).value()).isSameAs(a);
  }

  @Property
  void ofIsIdempotent(@ForAll("values") Object a) {
    var k = Key.of(a);
    assertThat(Key.of(k)).isSameAs(k);
    assertThat(k).isEqualTo(new Key(a));
  }

  @Example
  void aKeyIsNeverEqualToItsBareValueOrNull() {
    assertThat(new Key("a")).isNotEqualTo("a").isNotEqualTo(null);
    assertThatThrownBy(() -> new Key(null)).isInstanceOf(NullPointerException.class);
    assertThat(new Key("a")).hasToString("Key[value=a]");
  }
}
