package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lotus.api.Access;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * A {@code ChoicePicker} without {@code displayStyle} is the spec's default, {@code checkbox}: one
 * option per row, a radio for {@code mutuallyExclusive} and a check box for {@code
 * multipleSelection}, the whole row pressed. Laws: pressing an option of a mutually exclusive
 * picker chooses it alone; pressing one of a multiple selection flips it and keeps the others.
 */
class ChoiceListTest {

  private static final Kit<Signal> K = Kit.of(Theme.light());

  private record Option(String label, Role role, boolean on, Signal.Changed press) {}

  private static String picker(String variant, String style, List<String> values, Set<String> on) {
    var options = new StringBuilder();
    for (var v : values) {
      options.append(options.isEmpty() ? "" : ",");
      options.append("{\"label\":\"Option %s\",\"value\":\"%s\"}".formatted(v, v));
    }
    var chosen = new StringBuilder();
    for (var v : on) {
      chosen.append(chosen.isEmpty() ? "" : ",").append('"').append(v).append('"');
    }
    return """
    {"surfaceId":"c","components":[
      {"id":"root","component":"ChoicePicker"%s%s,"options":[%s],"value":{"path":"/pick"}}
    ],"data":{"pick":[%s]}}
    """
        .formatted(
            variant.isEmpty() ? "" : ",\"variant\":\"" + variant + "\"",
            style.isEmpty() ? "" : ",\"displayStyle\":\"" + style + "\"",
            options,
            chosen);
  }

  private static Node<Signal> view(String json) {
    return SurfaceView.view(((Result.Ok<Surface>) Surface.read(json)).value(), K, s -> s);
  }

  private static List<Option> options(Node<Signal> node) {
    var out = new ArrayList<Option>();
    walk(node, out);
    return out;
  }

  private static void walk(Node<Signal> node, List<Option> out) {
    switch (node) {
      case Node.Box<Signal> b -> {
        var access = b.style().access();
        var role = access.flatMap(Access::role);
        if (role.filter(r -> r == Role.RADIO || r == Role.CHECKBOX).isPresent()) {
          var press =
              b.handlers().stream()
                  .filter(h -> h instanceof Handler.OnPress<Signal>)
                  .map(h -> (Signal.Changed) ((Handler.OnPress<Signal>) h).message())
                  .findFirst()
                  .orElseThrow();
          out.add(
              new Option(
                  access.flatMap(Access::label).orElse(""),
                  role.orElseThrow(),
                  access.flatMap(Access::checked).filter(Access.Checked.ON::equals).isPresent(),
                  press));
          return;
        }
        b.children().forEach(c -> walk(c, out));
      }
      case Node.Keyed<Signal> k -> walk(k.node(), out);
      default -> {}
    }
  }

  private static List<String> strings(Json value) {
    return ((Json.Arr) value).items().stream().map(j -> ((Json.Str) j).value()).toList();
  }

  @Test
  void withoutADisplayStyleAMutuallyExclusivePickerIsRadios() {
    var options =
        options(view(picker("mutuallyExclusive", "", List.of("a", "b", "c"), Set.of("b"))));
    assertThat(options).extracting(Option::role).containsOnly(Role.RADIO);
    assertThat(options)
        .extracting(Option::label)
        .containsExactly("Option a", "Option b", "Option c");
    assertThat(options).extracting(Option::on).containsExactly(false, true, false);
  }

  @Test
  void theDefaultVariantIsMutuallyExclusive() {
    assertThat(options(view(picker("", "", List.of("a", "b"), Set.of()))))
        .extracting(Option::role)
        .containsOnly(Role.RADIO);
  }

  @Test
  void aMultipleSelectionIsCheckBoxes() {
    var options =
        options(view(picker("multipleSelection", "checkbox", List.of("a", "b"), Set.of("a"))));
    assertThat(options).extracting(Option::role).containsOnly(Role.CHECKBOX);
    assertThat(options).extracting(Option::on).containsExactly(true, false);
  }

  @Test
  void theListPutsOneOptionPerRowAndChipsShareARow() {
    var values = List.of("a", "b", "c");
    var list = tops(picker("mutuallyExclusive", "", values, Set.of()));
    assertThat(new LinkedHashSet<>(list)).hasSize(3);
    var chips = tops(picker("mutuallyExclusive", "chips", values, Set.of()));
    assertThat(new LinkedHashSet<>(chips)).hasSize(1);
  }

  @Test
  void aLongLabelWrapsInsideItsRow() {
    var json =
        picker("mutuallyExclusive", "", List.of("a"), Set.of())
            .replace("Option a", "Other, I'll describe it ".repeat(8).strip());
    var root = Layout.measure(view(json), new Size(320, 2000), TextMeasurer.monospace()).root();
    var rows = new ArrayList<LayoutBox<Signal>>();
    collect(root, rows);
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().bounds().right()).isLessThanOrEqualTo(320);
    assertThat(rows.getFirst().bounds().height()).isGreaterThan(40);
  }

  private static List<Float> tops(String json) {
    var root = Layout.measure(view(json), new Size(800, 2000), TextMeasurer.monospace()).root();
    var rows = new ArrayList<LayoutBox<Signal>>();
    collect(root, rows);
    return rows.stream().map(r -> r.bounds().y()).toList();
  }

  private static void collect(LayoutBox<Signal> box, List<LayoutBox<Signal>> out) {
    if (box.content() instanceof Node.Box<Signal> b
        && b.style().access().flatMap(Access::role).isPresent()
        && b.style().access().flatMap(Access::role).get() != Role.HEADING
        && b.handlers().stream().anyMatch(h -> h instanceof Handler.OnPress<Signal>)) {
      out.add(box);
      return;
    }
    box.children().forEach(c -> collect(c, out));
  }

  @Provide
  Arbitrary<List<String>> values() {
    return Arbitraries.strings()
        .alpha()
        .ofMinLength(1)
        .ofMaxLength(4)
        .list()
        .ofMinSize(1)
        .ofMaxSize(6)
        .uniqueElements();
  }

  @Property
  void pressingAMutuallyExclusiveOptionChoosesItAlone(
      @ForAll("values") List<String> values, @ForAll("values") List<String> chosen) {
    var on = new LinkedHashSet<>(chosen.stream().filter(values::contains).toList());
    var options = options(view(picker("mutuallyExclusive", "", values, on)));
    assertThat(options).hasSize(values.size());
    for (int i = 0; i < values.size(); i++) {
      var press = options.get(i).press();
      assertThat(press.path()).isEqualTo("/pick");
      assertThat(strings(press.value())).containsExactly(values.get(i));
    }
  }

  @Property
  void pressingAMultipleSelectionOptionFlipsItAndKeepsTheOthers(
      @ForAll("values") List<String> values, @ForAll("values") List<String> chosen) {
    var on = new LinkedHashSet<>(chosen.stream().filter(values::contains).toList());
    var options = options(view(picker("multipleSelection", "", values, on)));
    for (int i = 0; i < values.size(); i++) {
      var v = values.get(i);
      var expected = new LinkedHashSet<>(on);
      if (!expected.remove(v)) {
        expected.add(v);
      }
      assertThat(options.get(i).on()).isEqualTo(on.contains(v));
      assertThat(strings(options.get(i).press().value()))
          .containsExactlyInAnyOrderElementsOf(expected);
    }
  }
}
