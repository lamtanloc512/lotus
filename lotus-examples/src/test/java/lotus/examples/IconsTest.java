package lotus.examples;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.Path;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Icon;
import lotus.kit.Icons;
import net.jqwik.api.Example;

/** Every bundled icon is path data Skia reads, inside its view box. */
class IconsTest {

    static List<Icon> all() throws IllegalAccessException {
        var out = new ArrayList<Icon>();
        for (var f : Icons.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == Icon.class) {
                out.add((Icon) f.get(null));
            }
        }
        return out;
    }

    @Example
    void everyIconParsesAndStaysInItsViewBox() throws IllegalAccessException {
        var icons = all();
        assertThat(icons).hasSizeGreaterThan(30);
        for (var icon : icons) {
            for (var d : icon.paths()) {
                try (var path = Path.makeFromSVGString(d)) {
                    assertThat(path).as("%s: %s", icon.name(), d).isNotNull();
                    var b = path.computeTightBounds(); // the drawn shape, not the curves' control points
                    assertThat(b.getLeft()).as(icon.name()).isGreaterThanOrEqualTo(-0.01f);
                    assertThat(b.getTop()).as(icon.name()).isGreaterThanOrEqualTo(-0.01f);
                    assertThat(b.getRight()).as(icon.name()).isLessThanOrEqualTo(icon.viewBox() + 0.01f);
                    assertThat(b.getBottom()).as(icon.name()).isLessThanOrEqualTo(icon.viewBox() + 0.01f);
                }
            }
        }
    }
}
