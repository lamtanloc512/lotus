package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import org.junit.jupiter.api.Test;

/** What the chat's turn heads, tool rows and stats line say (ADR 0114). */
class ChatLookTest {

  @Test
  void aTurnHeadSaysItWorksThenHowLongItTook() {
    assertThat(HarnessView.turnLabel(true, Optional.of(4))).isEqualTo("Working…");
    assertThat(HarnessView.turnLabel(false, Optional.of(12))).isEqualTo("Completed in 12s");
    assertThat(HarnessView.turnLabel(false, Optional.of(65))).isEqualTo("Completed in 1m 05s");
    assertThat(HarnessView.turnLabel(false, Optional.empty())).isEqualTo("Completed");
  }

  @Test
  void aCallsRowNamesItsToolAndWhatItDid() {
    var read =
        new Session.Tool(
            "c1",
            "read_file",
            "{\"path\":\"src/A.java\"}",
            "src/A.java",
            Session.ToolState.DONE,
            "");
    assertThat(Steps.title(read)).isEqualTo("Read");
    assertThat(HarnessView.did(read)).isEqualTo("src/A.java");
    var run =
        new Session.Tool(
            "c2", "execute", "{\"command\":\"echo alpha\"}", "", Session.ToolState.DONE, "");
    assertThat(Steps.title(run)).isEqualTo("Shell");
    assertThat(HarnessView.did(run)).isEqualTo("echo alpha");
    var described =
        new Session.Tool(
            "c3",
            "execute",
            "{\"command\":\"echo alpha\",\"description\":\"Print alpha to stdout\"}",
            "",
            Session.ToolState.DONE,
            "");
    assertThat(HarnessView.did(described)).isEqualTo("Print alpha to stdout");
    var own = new Session.Tool("c4", "mcp_lookup", "{}", "", Session.ToolState.DONE, "");
    assertThat(Steps.title(own)).isEqualTo("mcp_lookup");
    assertThat(HarnessView.did(own)).isEmpty();
  }

  @Test
  void theStatsLineCountsTurnsTokensAndTheCache() {
    var s = Session.start("s1", Session.Mode.ASK);
    assertThat(HarnessView.sessionStats(s)).isEmpty();
    s = s.ask("Fix the build");
    assertThat(HarnessView.sessionStats(s)).isEqualTo("1 turn");
    s = Session.apply(s, new AgentEvent.Usage(15_800, 7_900, 1_200, 200_000));
    assertThat(HarnessView.sessionStats(s)).isEqualTo("1 turn · 15.8K tok · Cache hit 50%");
  }
}
