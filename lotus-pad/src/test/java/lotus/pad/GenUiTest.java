package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Theme;
import org.junit.jupiter.api.Test;

/** A reply's {@code ```a2ui} block in the conversation ({@link GenUi}). */
class GenUiTest {

  private static final Kit<Pad.Msg> K = Kit.of(Theme.light());

  private static final String BLOCK =
      """
      {"surfaceId":"s","components":[{"id":"root","component":"Column","children":["n"]},
       {"id":"n","component":"TextField","label":"Name","value":{"path":"/name"}}],"data":{"name":"Ann"}}\
      """;

  private static boolean has(Node<Pad.Msg> node, String text) {
    return switch (node) {
      case Node.Text<Pad.Msg> t -> t.content().equals(text);
      case Node.Input<Pad.Msg> i -> i.value().equals(text);
      case Node.Box<Pad.Msg> b -> b.children().stream().anyMatch(c -> has(c, text));
      case Node.Keyed<Pad.Msg> k -> has(k.node(), text);
      default -> false;
    };
  }

  @Test
  void aBlockIsDrawnWithWhatTheUserEntered() {
    var fence = new Markdown.Fence("a2ui", BLOCK);
    assertThat(GenUi.is(fence)).isTrue();
    assertThat(
            has(
                GenUi.block(
                    fence,
                    "k",
                    Optional.empty(),
                    GenUi.Shows.NONE,
                    K,
                    () -> K.text("code", lotus.kit.Type.XS)),
                "Ann"))
        .isTrue();
    var entered = lotus.a2ui.Data.set(lotus.a2ui.Data.EMPTY, "/name", new Json.Str("Bo"));
    assertThat(
            has(
                GenUi.block(
                    fence,
                    "k",
                    Optional.of(entered),
                    GenUi.Shows.NONE,
                    K,
                    () -> K.text("code", lotus.kit.Type.XS)),
                "Bo"))
        .isTrue();
  }

  @Test
  void aBlockThatDoesNotReadShowsItsCode() {
    var fence = new Markdown.Fence("a2ui", "{\"surfaceId\":");
    assertThat(
            has(
                GenUi.block(
                    fence,
                    "k",
                    Optional.empty(),
                    GenUi.Shows.NONE,
                    K,
                    () -> K.text("code", lotus.kit.Type.XS)),
                "code"))
        .isTrue();
  }

  @Test
  void aBlockContinuesTheSurfaceAnEarlierReplyMade() {
    var before = lotus.a2ui.Surface.all(java.util.List.of(BLOCK));
    var update =
        new Markdown.Fence(
            "a2ui",
            "{\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/name\",\"value\":\"Cy\"}}");
    var shows = new GenUi.Shows(before, Map.of(), java.nio.file.Path.of("."));
    assertThat(
            has(
                GenUi.block(
                    update,
                    "k",
                    Optional.empty(),
                    shows,
                    K,
                    () -> K.text("code", lotus.kit.Type.XS)),
                "Cy"))
        .isTrue();
  }

  @Test
  void aBlockStillBeingWrittenIsDrawnAsFarAsItGoes() {
    var cut = new Markdown.Fence("a2ui", BLOCK.substring(0, BLOCK.indexOf("\"value\"")));
    var drawn =
        GenUi.block(
            cut,
            "k",
            Optional.empty(),
            GenUi.Shows.NONE,
            K,
            () -> K.text("code", lotus.kit.Type.XS));
    assertThat(has(drawn, "Still being written, or cut short")).isTrue();
    assertThat(has(drawn, "code")).isFalse();
  }

  @Test
  void aReplySeesOnlyItsOwnForms() {
    var forms =
        Map.<String, Json>of(
            GenUi.prefix("a", 3) + "0",
            lotus.a2ui.Data.EMPTY,
            GenUi.prefix("a", 30) + "0",
            lotus.a2ui.Data.EMPTY,
            GenUi.prefix("b", 3) + "0",
            lotus.a2ui.Data.EMPTY);
    assertThat(GenUi.of(forms, GenUi.prefix("a", 3))).containsOnlyKeys(GenUi.prefix("a", 3) + "0");
  }

  @Test
  void aPartSeesTheFormsOfItsOwnItems() {
    var e = lotus.a2ui.Data.EMPTY;
    var forms =
        Map.<String, Json>of(
            GenUi.prefix("a", 2) + "0",
            e,
            GenUi.prefix("a", 5) + "1",
            e,
            GenUi.prefix("a", 9) + "0",
            e);
    assertThat(GenUi.within(forms, "a", 2, 5))
        .containsOnlyKeys(GenUi.prefix("a", 2) + "0", GenUi.prefix("a", 5) + "1");
    assertThat(GenUi.within(Map.of(), "a", 0, 100)).isEmpty();
  }

  @Test
  void anActionIsSentAsItsClientMessage() {
    var acted =
        new Signal.Acted("s", "go", "order", new Json.Obj(Map.of("size", new Json.Str("m"))));
    var request = GenUi.request(acted, "2026-12-06T00:00:00Z");
    assertThat(request)
        .startsWith("UI action \"order\" on surface s")
        .contains("\"sourceComponentId\": \"go\"")
        .contains("\"size\": \"m\"");
  }
}
