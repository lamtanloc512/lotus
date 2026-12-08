package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

/**
 * Laws of {@link Surface#read}: messages fold in order, the last component of an id wins, splitting
 * changes nothing.
 */
class SurfaceLawsTest {

  private static String text(String id, String words) {
    return "{\"id\":\"" + id + "\",\"component\":\"Text\",\"text\":\"" + words + "\"}";
  }

  private static String update(List<String> components) {
    return "{\"version\":\"v0.9\",\"updateComponents\":{\"surfaceId\":\"s\",\"components\":["
        + String.join(",", components)
        + "]}}";
  }

  private static Surface ok(Result<Surface> r) {
    assertThat(r).isInstanceOf(Result.Ok.class);
    return ((Result.Ok<Surface>) r).value();
  }

  @Provide
  Arbitrary<List<String>> components() {
    var id = Arbitraries.of("root", "a", "b", "c");
    var words = Arbitraries.strings().alpha().ofMaxLength(6);
    return Combinators.combine(id, words)
        .as(SurfaceLawsTest::text)
        .list()
        .ofMinSize(1)
        .ofMaxSize(8)
        .map(l -> {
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

  @Property
  void aTextThatReadsNamesTheSurfaceItReadsAs(
      @ForAll("components") List<String> components, @ForAll("ids") List<String> ids) {
    var lines = new ArrayList<String>();
    for (var id : ids) {
      lines.add(update(components).replace("\"surfaceId\":\"s\"", "\"surfaceId\":\"" + id + "\""));
    }
    var text = String.join("\n", lines);
    assertThat(Surface.named(text)).contains(ok(Surface.read(text)).id()).contains(ids.getLast());
  }

  @Provide
  Arbitrary<List<String>> ids() {
    return Arbitraries.of("s", "form", "q-1").list().ofMinSize(1).ofMaxSize(4);
  }

  @Test
  void aTextThatIsNotJsonNamesNoSurface() {
    assertThat(Surface.named("{\"updateComponents\":")).isEmpty();
    assertThat(Surface.named("[]")).isEmpty();
  }

  @Property
  void aWholeTextReadPartiallyIsTheTextRead(@ForAll("components") List<String> components) {
    var text = update(components);
    assertThat(Surface.partial(text, Map.of())).contains(ok(Surface.read(text)));
  }

  @Property
  void aTextCutShortReadsAsFarAsItGoes(
      @ForAll("components") List<String> components,
      @ForAll @IntRange(min = 0, max = 400) int cut) {
    var text = update(components);
    var prefix = text.substring(0, Math.min(cut, text.length()));
    Surface.partial(prefix, Map.of())
        .ifPresent(s ->
            assertThat(ok(Surface.read(text)).components().keySet())
                .containsAll(s.components().keySet()));
  }

  @Property
  void continuingASurfaceIsReadingBothAsOne(
      @ForAll("components") List<String> components, @ForAll("components") List<String> more) {
    var first = update(components);
    var second =
        update(more.subList(1, more.size()).isEmpty() ? more : more.subList(1, more.size()));
    assertThat(ok(Surface.read(second, Surface.all(List.of(first)))))
        .isEqualTo(ok(Surface.read(first + "\n" + second)));
  }

  @Test
  void anUpdateWithoutAValueRemovesIt() {
    var model = "{\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/a\",\"value\":1}}";
    var gone = "{\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/a\"}}";
    var s = ok(Surface.read(update(List.of(text("root", "x"))) + "\n" + model + "\n" + gone));
    assertThat(Data.get(s.data(), "/a")).isEmpty();
  }

  @Test
  void aThemeAndSendingTheModelAreRead() {
    var create =
        "{\"createSurface\":{\"surfaceId\":\"s\",\"catalogId\":\"x\",\"theme\":{\"primaryColor\":\"#00BFFF\"},"
            + "\"sendDataModel\":true}}";
    var s = ok(Surface.read(create + "\n" + update(List.of(text("root", "x")))));
    assertThat(s.primary()).contains("#00BFFF");
    assertThat(s.sendsModel()).isTrue();
  }

  @Test
  void readsEveryShape() {
    var create =
        "{\"version\":\"v0.9\",\"createSurface\":{\"surfaceId\":\"s\",\"catalogId\":\"x\"}}";
    var model =
        "{\"version\":\"v0.9\",\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/name\",\"value\":\"Ann\"}}";
    var s = ok(Surface.read(create + "\n" + update(List.of(text("root", "hi"))) + "\n" + model));
    assertThat(s.id()).isEqualTo("s");
    assertThat(Data.get(s.data(), "/name")).contains(new Json.Str("Ann"));

    var bare =
        ok(
            Surface.read(
                "{\"surfaceId\":\"t\",\"components\":["
                    + text("root", "x")
                    + "],\"data\":{\"n\":1}}"));
    assertThat(bare.id()).isEqualTo("t");
    assertThat(Data.get(bare.data(), "/n")).contains(new Json.Num("1"));
  }

  @Test
  void saysWhatDoesNotRead() {
    assertThat(Surface.read("not json")).isInstanceOf(Result.Err.class);
    assertThat(Surface.read("{\"a\":1}")).isInstanceOf(Result.Err.class);
    assertThat(Surface.read(update(List.of(text("a", "no root"))))).isInstanceOf(Result.Err.class);
    var deleted =
        update(List.of(text("root", "x"))) + "\n{\"deleteSurface\":{\"surfaceId\":\"s\"}}";
    assertThat(Surface.read(deleted)).isInstanceOf(Result.Err.class);
  }
}
