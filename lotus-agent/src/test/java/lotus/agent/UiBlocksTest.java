package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What the backends are told about a2ui blocks. */
class UiBlocksTest {

  @Test
  void anOtherAnswerIsATextFieldBesideTheChoicesAndBothGoWithTheButton() {
    assertThat(UiBlocks.INSTRUCTIONS)
        .contains("TextField bound to its own path beside the ChoicePicker")
        .contains("both paths in the Button's context")
        .doesNotContain("\n");
  }

  @Test
  void theTomlStringHoldsTheInstructionsQuoted() {
    var toml = UiBlocks.toml();
    assertThat(toml).startsWith("\"").endsWith("\"");
    assertThat(
            toml.substring(1, toml.length() - 1)
                .replace("\\n", "\n")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\"))
        .isEqualTo(UiBlocks.instructions());
  }

  @Test
  void fileLinksAreAskedForWhetherOrNotTheUiIs() {
    assertThat(UiBlocks.REFERENCES)
        .contains("absolute path")
        .contains("](/home/me/app/src/Harness.java:120)")
        .contains("</home/me/My Docs/Notes.md>")
        .doesNotContain("\n");
    assertThat(UiBlocks.instructions(false)).isEqualTo(UiBlocks.REFERENCES);
    assertThat(UiBlocks.instructions(true))
        .startsWith(UiBlocks.REFERENCES)
        .endsWith(UiBlocks.INSTRUCTIONS);
  }
}
