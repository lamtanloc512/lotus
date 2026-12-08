package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import org.junit.jupiter.api.Test;

/**
 * A surface whose action was sent is locked ({@link SurfaceView.Assets#locked}): pressing its
 * button, then typing, toggling and choosing, changes nothing, and nothing in it takes focus.
 */
class LockedSurfaceTest {

  static final String FORM =
      """
      {"surfaceId":"q","components":[
        {"id":"root","component":"Column","children":["pick","many","agree","name","go","skip"]},
        {"id":"pick","component":"ChoicePicker","variant":"mutuallyExclusive",
         "options":[{"label":"Tabs","value":"tabs"},{"label":"Spaces","value":"spaces"}],
         "value":{"path":"/pick"}},
        {"id":"many","component":"ChoicePicker","variant":"multipleSelection",
         "options":[{"label":"Git","value":"git"},{"label":"Lint","value":"lint"}],
         "value":{"path":"/many"}},
        {"id":"agree","component":"CheckBox","label":"Agree","value":{"path":"/agree"}},
        {"id":"name","component":"TextField","label":"Name","value":{"path":"/name"}},
        {"id":"go","component":"Button","child":"goLabel","variant":"primary",
         "action":{"event":{"name":"choose","context":{"pick":{"path":"/pick"}}}}},
        {"id":"goLabel","component":"Text","text":"Send"},
        {"id":"skip","component":"Button","child":"skipLabel","action":{"event":{"name":"skip"}}},
        {"id":"skipLabel","component":"Text","text":"Skip"}
      ],"data":{"pick":["tabs"],"many":["git"],"agree":false,"name":"Ann"}}
      """;

  /** A point inside the name field, which stays where it is when the surface locks. */
  private static final float NAME_X = 240, NAME_Y = 208;

  private record Form(Surface surface, Optional<String> sent, int actions) {}

  private static final Kit<Signal> K = Kit.of(Theme.light());

  private static Headless<Form, Signal> start() {
    var surface = ((Result.Ok<Surface>) Surface.read(FORM)).value();
    Program<Form, Signal> program =
        Program.of(
            new Form(surface, Optional.empty(), 0),
            (f, ui) -> {
              var assets =
                  f.sent().isPresent()
                      ? SurfaceView.Assets.NONE.locked(f.sent())
                      : SurfaceView.Assets.NONE;
              return ui.column(SurfaceView.view(f.surface(), K, s -> s, assets));
            },
            (f, signal) ->
                Next.of(
                    switch (signal) {
                      case Signal.Changed c ->
                          new Form(f.surface().put(c.path(), c.value()), f.sent(), f.actions());
                      case Signal.Acted a ->
                          new Form(f.surface(), Optional.of(a.name()), f.actions() + 1);
                      case Signal.Opened _ -> f;
                    }));
    return Headless.start(program, new Size(480, 640), TextMeasurer.monospace(), Platform.MAC);
  }

  @Test
  void anOpenSurfaceTakesWhatTheUserDoes() {
    var app = start();
    app.press("Spaces").settle().press("Lint").settle();
    app.click(NAME_X, NAME_Y).key("end").type("e").settle();
    var data = app.state().surface().data();
    assertThat(Data.get(data, "/pick")).contains(new Json.Arr(List.of(new Json.Str("spaces"))));
    assertThat(Data.get(data, "/many"))
        .contains(new Json.Arr(List.of(new Json.Str("git"), new Json.Str("lint"))));
    assertThat(Data.get(data, "/name")).contains(new Json.Str("Anne"));
  }

  @Test
  void afterTheButtonIsPressedNothingChangesTheSurface() {
    var app = start();
    app.click(NAME_X, NAME_Y).press("Send").settle();
    var sent = app.state();
    assertThat(sent.sent()).contains("choose");
    assertThat(sent.actions()).isEqualTo(1);
    assertThat(app.focused()).isEmpty();

    app.clickOn("Spaces").clickOn("Lint").clickOn("Agree").settle();
    app.click(NAME_X, NAME_Y).type("x").key("tab").clickOn("Send").settle();

    assertThat(app.state()).isEqualTo(sent);
    assertThat(app.focused()).isEmpty();
    assertThat(
            handlers(
                SurfaceView.view(
                    sent.surface(), K, x -> x, SurfaceView.Assets.NONE.locked(sent.sent()))))
        .isZero();
  }

  @Test
  void onlyThePressedButtonAndTheChosenOptionsKeepTheirLook() {
    var app = start();
    app.press("Send").settle();
    assertThat(app.dump())
        .contains("text \"Ann\"")
        .doesNotContain("input")
        .doesNotContain("onPress");
    var view =
        SurfaceView.view(
            app.state().surface(), K, x -> x, SurfaceView.Assets.NONE.locked(app.state().sent()));
    for (var shown : List.of("Send", "Tabs", "Git")) {
      assertThat(faded(view, shown)).as(shown).contains(false);
    }
    for (var faded : List.of("Skip", "Spaces", "Lint")) {
      assertThat(faded(view, faded)).as(faded).contains(true);
    }
  }

  @Test
  void aLockedSurfacePaintsNothingInThePrimaryColour() {
    var app = start();
    var primary = K.theme().primary();
    var open = SurfaceView.view(app.state().surface(), K, x -> x, SurfaceView.Assets.NONE);
    assertThat(fills(open)).contains(primary);
    app.press("Send").settle();
    var locked =
        SurfaceView.view(
            app.state().surface(), K, x -> x, SurfaceView.Assets.NONE.locked(app.state().sent()));
    assertThat(fills(locked)).doesNotContain(primary).contains(K.theme().mutedForeground());
  }

  private static List<Color> fills(Node<Signal> node) {
    var out = new ArrayList<Color>();
    fill(node, out);
    return out;
  }

  private static void fill(Node<Signal> node, List<Color> out) {
    switch (node) {
      case Node.Box<Signal> b -> {
        b.style().background().ifPresent(out::add);
        b.children().forEach(c -> fill(c, out));
      }
      case Node.Keyed<Signal> k -> fill(k.node(), out);
      default -> {}
    }
  }

  /** Whether the box holding the text {@code label} as a child is drawn faded, if one does. */
  private static Optional<Boolean> faded(Node<Signal> node, String label) {
    return switch (node) {
      case Node.Box<Signal> b -> {
        for (var c : b.children()) {
          var inner = c instanceof Node.Keyed<Signal> k ? k.node() : c;
          if (inner instanceof Node.Text<Signal> t && t.content().equals(label)) {
            yield Optional.of(b.style().opacity().orElse(1) < 1);
          }
        }
        for (var c : b.children()) {
          var found = faded(c, label);
          if (found.isPresent()) {
            yield found;
          }
        }
        yield Optional.empty();
      }
      case Node.Keyed<Signal> k -> faded(k.node(), label);
      default -> Optional.empty();
    };
  }

  private static int handlers(Node<Signal> node) {
    return switch (node) {
      case Node.Box<Signal> b -> {
        int n = b.handlers().size();
        for (var c : b.children()) {
          n += handlers(c);
        }
        yield n;
      }
      case Node.Keyed<Signal> k -> handlers(k.node());
      case Node.Input<Signal> _ -> 1;
      case Node.Editor<Signal> _ -> 1;
      default -> 0;
    };
  }
}
