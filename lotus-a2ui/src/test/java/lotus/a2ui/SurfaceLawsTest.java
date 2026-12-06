package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/** Laws of {@link Surface#read}: messages fold in order, the last component of an id wins, splitting changes nothing. */
class SurfaceLawsTest {

    private static String text(String id, String words) {
        return "{\"id\":\"" + id + "\",\"component\":\"Text\",\"text\":\"" + words + "\"}";
    }

    private static String update(List<String> components) {
        return "{\"version\":\"v0.9\",\"updateComponents\":{\"surfaceId\":\"s\",\"components\":["
                + String.join(",", components) + "]}}";
    }

    private static Surface ok(Result<Surface> r) {
        assertThat(r).isInstanceOf(Result.Ok.class);
        return ((Result.Ok<Surface>) r).value();
    }

    @Provide
    Arbitrary<List<String>> components() {
        var id = Arbitraries.of("root", "a", "b", "c");
        var words = Arbitraries.strings().alpha().ofMaxLength(6);
        return net.jqwik.api.Combinators.combine(id, words).as(SurfaceLawsTest::text).list().ofMinSize(1)
                .ofMaxSize(8).map(l -> {
                    var out = new ArrayList<>(l);
                    out.addFirst(text("root", "first"));
                    return out;
                });
    }

    @Property
    void splittingIntoOneMessageEachReadsTheSame(@ForAll("components") List<String> components) {
        var whole = ok(Surface.read(update(components)));
        var lines = components.stream().map(c -> update(List.of(c))).toList();
        assertThat(ok(Surface.read(String.join("\n", lines)))).isEqualTo(whole);
        assertThat(ok(Surface.read("[" + String.join(",", lines) + "]"))).isEqualTo(whole);
    }

    @Property
    void theLastComponentOfAnIdWins(@ForAll("components") List<String> components) {
        var s = ok(Surface.read(update(components)));
        var last = Json.object(components.getLast()).orElseThrow();
        assertThat(s.component(last.text("id").orElseThrow())).contains(last);
    }

    @Test
    void readsEveryShape() {
        var create = "{\"version\":\"v0.9\",\"createSurface\":{\"surfaceId\":\"s\",\"catalogId\":\"x\"}}";
        var model = "{\"version\":\"v0.9\",\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/name\",\"value\":\"Ann\"}}";
        var s = ok(Surface.read(create + "\n" + update(List.of(text("root", "hi"))) + "\n" + model));
        assertThat(s.id()).isEqualTo("s");
        assertThat(Data.get(s.data(), "/name")).contains(new Json.Str("Ann"));

        var bare = ok(Surface.read("{\"surfaceId\":\"t\",\"components\":[" + text("root", "x") + "],\"data\":{\"n\":1}}"));
        assertThat(bare.id()).isEqualTo("t");
        assertThat(Data.get(bare.data(), "/n")).contains(new Json.Num("1"));
    }

    @Test
    void saysWhatDoesNotRead() {
        assertThat(Surface.read("not json")).isInstanceOf(Result.Err.class);
        assertThat(Surface.read("{\"a\":1}")).isInstanceOf(Result.Err.class);
        assertThat(Surface.read(update(List.of(text("a", "no root"))))).isInstanceOf(Result.Err.class);
        var deleted = update(List.of(text("root", "x"))) + "\n{\"deleteSurface\":{\"surfaceId\":\"s\"}}";
        assertThat(Surface.read(deleted)).isInstanceOf(Result.Err.class);
    }
}
