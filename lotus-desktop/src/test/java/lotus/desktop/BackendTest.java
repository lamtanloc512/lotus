package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import lotus.api.Color;
import lotus.core.Size;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

class BackendTest {

    @Example
    void eachSystemGetsItsNativeGpuApi() {
        assertThat(Backend.choose("Mac OS X", Optional.empty())).isEqualTo(Backend.METAL);
        assertThat(Backend.choose("Windows 11", Optional.empty())).isEqualTo(Backend.DIRECT3D);
        assertThat(Backend.choose("Linux", Optional.empty())).isEqualTo(Backend.OPENGL);
        assertThat(Backend.choose("FreeBSD", Optional.empty())).isEqualTo(Backend.OPENGL);
    }

    @Property
    void theOverrideWinsOnEverySystem(@ForAll String os, @ForAll Backend wanted) {
        assertThat(Backend.choose(os, Optional.of(" " + wanted.name().toLowerCase() + " "))).isEqualTo(wanted);
        assertThat(Backend.choose(os, Optional.of(""))).isEqualTo(Backend.choose(os, Optional.empty()));
    }

    @Example
    void anUnknownOverrideSaysWhatIsAllowed() {
        assertThatThrownBy(() -> Backend.choose("Linux", Optional.of("vulkan")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("metal, direct3d, opengl or raster");
    }

    @Example
    void aWindowCannotBeEmpty() {
        assertThatThrownBy(() -> WindowOptions.of("x", Size.of(0, 10))).isInstanceOf(IllegalArgumentException.class);
        assertThat(WindowOptions.of("x", Size.of(10, 10)).colors(Color.BLACK, Color.WHITE, Color.WHITE).background())
                .isEqualTo(Color.BLACK);
    }
}
