package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.util.List;
import lotus.api.Access;
import lotus.api.Role;
import lotus.api.ScrollAnchor;
import lotus.api.Ui;
import lotus.core.AccessAction;
import lotus.core.Interaction;
import org.junit.jupiter.api.Test;

/**
 * The update written into AccessKit's own library says what {@link AccessUpdate} says, and a
 * request it hands back is read as the action and node it names. Runs where the library is found
 * ({@code -Dlotus.accesskit}, {@code LOTUS_ACCESSKIT}); the platform-independent half of the C API
 * is the same on every system.
 */
class AccessKitNativeTest {

  private static AccessKit kit() {
    var kit = AccessKit.load();
    assumeTrue(kit.isPresent(), () -> AccessKit.why().orElse("no library"));
    return kit.get();
  }

  @Test
  void aFullUpdateCarriesEveryNodeWithItsRoleNameAndPlace() {
    var kit = kit();
    var tree = AccessUpdateLawsTest.app(AccessUpdateLawsTest.page(7)).access();
    var update = AccessUpdate.full(tree, 2, "Lotuspad");
    var written = kit.write(update);
    String said;
    try {
      said = kit.debug(written);
    } finally {
      kit.free(written);
    }
    assertThat(said).contains("Window").contains("Lotuspad").contains("Lotus");
    for (var e : update.nodes()) {
      if (!e.label().isEmpty()) {
        assertThat(said).contains(e.label());
      }
    }
    assertThat(said).contains("Affine([2.0, 0.0, 0.0, 2.0, 0.0, 0.0])").doesNotContain("Unknown");
  }

  @Test
  void statesAndActionsReachTheLibrary() {
    var kit = kit();
    var ui = Ui.<String>of();
    var tree =
        AccessUpdateLawsTest.app(
                ui.column(
                        ui.button("Bold", "bold")
                            .access(Access.empty().checked(true).disabled(true)),
                        ui.column(
                                ui.column(
                                        List.of(
                                            ui.row(ui.text("one")).key("a"),
                                            ui.row(ui.text("two")).key("b")))
                                    .windowed()
                                    .label("files"))
                            .scrollY(ScrollAnchor.START)
                            .height(100))
                    .grow(1))
            .access();
    var written = kit.write(AccessUpdate.full(tree, 1, "w"));
    String said;
    try {
      said = kit.debug(written);
    } finally {
      kit.free(written);
    }
    assertThat(said)
        .contains("Button")
        .contains("List")
        .contains("Click")
        .contains("toggled")
        .contains("disabled")
        .contains("size_of_set");
  }

  @Test
  void aRequestIsReadAsItsActionAndNode() {
    try (var arena = Arena.ofConfined()) {
      var request = arena.allocate(AccessKit.REQUEST_SIZE, 8);
      request.set(ValueLayout.JAVA_BYTE, 0, (byte) 0);
      request.set(ValueLayout.JAVA_LONG, 24, 42L);
      var asked = AccessKit.read(request);
      assertThat(asked.action()).contains(AccessAction.CLICK);
      assertThat(asked.node()).isEqualTo(42L);
      request.set(ValueLayout.JAVA_BYTE, 0, (byte) 21);
      assertThat(AccessKit.read(request).action()).contains(AccessAction.SHOW_CONTEXT_MENU);
      request.set(ValueLayout.JAVA_BYTE, 0, (byte) 7);
      assertThat(AccessKit.read(request).action()).isEmpty();
    }
  }

  @Test
  void textRunsAndTheSelectionReachTheLibrary() {
    var kit = kit();
    var app = AccessTextUpdateLawsTest.editor("héllo wörld\nsecond 👍 line", false);
    var tree = app.access();
    long id =
        tree.nodes().stream()
            .filter(n -> n.role() == Role.TEXT_AREA)
            .findFirst()
            .orElseThrow()
            .id();
    app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(1, 15));
    var update = AccessUpdate.full(app.access(), 2, "w");
    var written = kit.write(update);
    String said;
    try {
      said = kit.debug(written);
    } finally {
      kit.free(written);
    }
    assertThat(said)
        .contains("TextRun")
        .contains("character_lengths")
        .contains("character_positions")
        .contains("character_widths")
        .contains("word_starts")
        .contains("text_selection")
        .contains("héllo wörld\\n")
        .contains("SetTextSelection")
        .contains("ReplaceSelectedText");
  }

  @Test
  void aRequestCarriesTheTextItTypesOrTheSelectionItSets() {
    try (var arena = Arena.ofConfined()) {
      var request = arena.allocate(AccessKit.REQUEST_SIZE, 8);
      request.set(ValueLayout.JAVA_BYTE, 0, (byte) 10);
      request.set(ValueLayout.JAVA_LONG, 24, 5L);
      request.set(ValueLayout.JAVA_BOOLEAN, 32, true);
      request.set(ValueLayout.JAVA_INT, 40, AccessKit.DATA_VALUE);
      request.set(ValueLayout.ADDRESS, 48, arena.allocateFrom("chữ 👍"));
      var typed = AccessKit.read(request);
      assertThat(typed.action()).contains(AccessAction.REPLACE_SELECTED_TEXT);
      assertThat(typed.value()).contains("chữ 👍");
      assertThat(typed.selection()).isEmpty();
      request.set(ValueLayout.JAVA_BYTE, 0, (byte) 18);
      request.set(ValueLayout.JAVA_INT, 40, AccessKit.DATA_SET_TEXT_SELECTION);
      request.set(ValueLayout.JAVA_LONG, 48, 11L);
      request.set(ValueLayout.JAVA_LONG, 56, 2L);
      request.set(ValueLayout.JAVA_LONG, 64, 12L);
      request.set(ValueLayout.JAVA_LONG, 72, 7L);
      var selected = AccessKit.read(request);
      assertThat(selected.action()).contains(AccessAction.SET_TEXT_SELECTION);
      assertThat(selected.selection()).contains(new AccessUpdate.Selection(11, 2, 12, 7));
      assertThat(selected.value()).isEmpty();
      request.set(ValueLayout.JAVA_BOOLEAN, 32, false);
      assertThat(AccessKit.read(request).selection()).isEmpty();
    }
  }

  @Test
  void aLibraryForAnotherSystemHasNoMacAdapterHere() {
    var kit = kit();
    assertThat(kit.mac().isPresent()).isEqualTo(System.getProperty("os.name").startsWith("Mac"));
  }
}
