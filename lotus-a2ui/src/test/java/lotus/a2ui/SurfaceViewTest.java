package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Theme;
import org.junit.jupiter.api.Test;

/** {@link SurfaceView} draws every catalog component, and what the user does comes back as signals. */
class SurfaceViewTest {

    private static final Kit<Signal> K = Kit.of(Theme.light());

    private static Surface read(String text) {
        return ((Result.Ok<Surface>) Surface.read(text)).value();
    }

    private static List<Signal> presses(Node<Signal> node) {
        var out = new ArrayList<Signal>();
        walk(node, out, new ArrayList<>());
        return out;
    }

    private static List<String> texts(Node<Signal> node) {
        var out = new ArrayList<String>();
        walk(node, new ArrayList<>(), out);
        return out;
    }

    private static void walk(Node<Signal> node, List<Signal> presses, List<String> texts) {
        switch (node) {
            case Node.Box<Signal> b -> {
                for (var h : b.handlers()) {
                    if (h instanceof Handler.OnPress<Signal> p) {
                        presses.add(p.message());
                    }
                }
                b.children().forEach(c -> walk(c, presses, texts));
            }
            case Node.Keyed<Signal> k -> walk(k.node(), presses, texts);
            case Node.Text<Signal> t -> texts.add(t.content());
            default -> {
            }
        }
    }

    private static final String FORM = """
            {"surfaceId":"f","components":[
              {"id":"root","component":"Card","child":"col"},
              {"id":"col","component":"Column","children":["title","name","agree","size","go","table","chart","stat","list","x"]},
              {"id":"title","component":"Text","text":"Order","variant":"h2"},
              {"id":"name","component":"TextField","label":"Name","value":{"path":"/name"}},
              {"id":"agree","component":"CheckBox","label":"Agree","value":{"path":"/agree"}},
              {"id":"size","component":"ChoicePicker","options":[{"label":"S","value":"s"},{"label":"M","value":"m"}],"value":{"path":"/size"}},
              {"id":"go","component":"Button","child":"goLabel","variant":"primary",
               "action":{"event":{"name":"order","context":{"who":{"path":"/name"},"size":{"path":"/size"}}}}},
              {"id":"goLabel","component":"Text","text":"Order now"},
              {"id":"table","component":"Table","title":"T","columns":["a","b"],"rows":[["1","2"]],"source":"made up"},
              {"id":"chart","component":"Chart","kind":"bar","labels":["q1","q2"],"series":[{"name":"r","values":[1,2]}]},
              {"id":"stat","component":"Stat","label":"Users","value":"1.2k","delta":"+4%"},
              {"id":"list","component":"List","children":{"path":"/items","componentId":"item"},"listStyle":"ordered"},
              {"id":"item","component":"Text","text":{"path":"label"}},
              {"id":"x","component":"Nope"}
            ],"data":{"name":"Ann","size":["m"],"items":[{"label":"one"},{"label":"two"}]}}
            """;

    @Test
    void drawsTheCatalogAndTemplates() {
        var texts = texts(SurfaceView.view(read(FORM), K, s -> s));
        assertThat(texts).contains("Order", "Name", "Agree", "Order now", "T", "made up", "Users", "1.2k", "one",
                "two", "Unsupported component Nope");
    }

    @Test
    void aButtonSendsItsActionWithTheModelRead() {
        var acted = presses(SurfaceView.view(read(FORM), K, s -> s)).stream()
                .filter(s -> s instanceof Signal.Acted).map(s -> (Signal.Acted) s).findFirst().orElseThrow();
        assertThat(acted.name()).isEqualTo("order");
        assertThat(acted.source()).isEqualTo("go");
        assertThat(acted.context().get("who")).contains(new Json.Str("Ann"));
        assertThat(acted.message("2026-12-06T00:00:00Z").render()).contains("\"sourceComponentId\": \"go\"");
    }

    @Test
    void inputsWriteTheirPaths() {
        var changed = presses(SurfaceView.view(read(FORM), K, s -> s)).stream()
                .filter(s -> s instanceof Signal.Changed).map(s -> (Signal.Changed) s).toList();
        assertThat(changed).anyMatch(c -> c.path().equals("/agree") && c.value().equals(new Json.Bool(true)));
        assertThat(changed).anyMatch(c -> c.path().equals("/size")
                && c.value().equals(new Json.Arr(List.of(new Json.Str("s")))));
    }

    @Test
    void aSecretIsEditedThroughItsDots() {
        assertThat(SurfaceView.masked("abc")).isEqualTo("\u2022\u2022\u2022");
        assertThat(SurfaceView.unmasked("abc", "\u2022\u2022\u2022d")).isEqualTo("abcd");
        assertThat(SurfaceView.unmasked("abc", "\u2022\u2022")).isEqualTo("ab");
    }

    @Test
    void aButtonWhoseChecksFailSendsNothingButShowsWhy() {
        var form = read("""
                {"components":[{"id":"root","component":"Column","children":["n","go"]},
                 {"id":"n","component":"TextField","label":"Name","value":{"path":"/name"},
                  "checks":[{"condition":{"call":"required","args":{"value":{"path":"/name"}}},"message":"Name, please"}]},
                 {"id":"go","component":"Button","label":"Go","action":{"event":{"name":"go"}}}],"data":{"name":""}}""");
        var presses = presses(SurfaceView.view(form, K, s -> s));
        assertThat(presses).noneMatch(p -> p instanceof Signal.Acted);
        assertThat(presses).anyMatch(p -> p instanceof Signal.Changed c && c.path().equals(SurfaceView.OWN + "/tried"));
        var tried = form.put(SurfaceView.OWN + "/tried", new Json.Bool(true));
        assertThat(texts(SurfaceView.view(tried, K, s -> s))).contains("Name, please");
        var filled = form.put("/name", new Json.Str("Ann"));
        assertThat(presses(SurfaceView.view(filled, K, s -> s))).anyMatch(p -> p instanceof Signal.Acted);
    }

    @Test
    void aModalOpensUnderItsTrigger() {
        var modal = read("""
                {"components":[{"id":"root","component":"Modal","trigger":"open","content":"body"},
                 {"id":"open","component":"Button","label":"Details","action":{"event":{"name":"x"}}},
                 {"id":"body","component":"Text","text":"Inside"}]}""");
        assertThat(texts(SurfaceView.view(modal, K, s -> s))).doesNotContain("Inside");
        var open = presses(SurfaceView.view(modal, K, s -> s)).stream().filter(p -> p instanceof Signal.Changed)
                .map(p -> (Signal.Changed) p).findFirst().orElseThrow();
        assertThat(texts(SurfaceView.view(modal.put(open.path(), open.value()), K, s -> s))).contains("Inside");
    }

    @Test
    void aComponentHoldingItselfStops() {
        var loop = read("{\"components\":[{\"id\":\"root\",\"component\":\"Column\",\"children\":[\"root\"]}]}");
        assertThat(texts(SurfaceView.view(loop, K, s -> s))).anyMatch(t -> t.startsWith("Nested too deep"));
    }
}
