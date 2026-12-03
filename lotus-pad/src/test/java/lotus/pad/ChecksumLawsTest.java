package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** A published sum reads in every format publishers use, and matches the bytes it is of and no others. */
class ChecksumLawsTest {

    @Property
    void aSumMatchesItsBytes(@ForAll byte[] bytes) {
        assertThat(Checksum.of(bytes).matches(bytes)).isTrue();
    }

    @Property
    void aSumMatchesNoOtherBytes(@ForAll byte[] a, @ForAll byte[] b) {
        if (!java.util.Arrays.equals(a, b)) {
            assertThat(Checksum.of(a).matches(b)).isFalse();
        }
    }

    @Property
    void whatIsRenderedReadsBack(@ForAll byte[] bytes) {
        var sum = Checksum.of(bytes);
        assertThat(Checksum.parse(sum.toString())).contains(sum);
    }

    @Property
    void everyFormatReadsAsTheSameSum(@ForAll byte[] bytes, @ForAll("names") String name) {
        var sum = Checksum.of(bytes);
        var hex = sum.hex();
        assertThat(Checksum.parse(hex)).contains(sum);
        assertThat(Checksum.parse(hex + "  " + name + "\n")).contains(sum);
        assertThat(Checksum.parse(hex + " *" + name)).contains(sum);
        assertThat(Checksum.parse(hex.toUpperCase(java.util.Locale.ROOT) + "\r\n")).contains(sum);
        assertThat(Checksum.parse("sha256:" + hex)).contains(sum);
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> names() {
        return net.jqwik.api.Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(12);
    }

    @Example
    void whatIsNotASumIsNone() {
        assertThat(Checksum.parse("")).isEmpty();
        assertThat(Checksum.parse("<html>not found</html>")).isEmpty();
        assertThat(Checksum.parse("abc123")).isEmpty();
    }

    @Example
    void knownSum() {
        assertThat(Checksum.of("abc".getBytes(StandardCharsets.UTF_8)).hex())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
