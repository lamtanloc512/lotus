package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.McpStatus;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.Origin;
import lotus.api.Insets;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Claude Code's MCP sign-ins as Lotuspad keeps them (ADR 0104): what waits, what a sign-in changes,
 * and the session's card. With {@code LOTUS_SHOTS} set to a folder, the card is drawn there.
 */
class McpSignInsTest {

  static final Path ROOT = Path.of("/work");

  @Provide
  Arbitrary<List<McpStatus>> servers() {
    var one =
        Combinators.combine(
                Arbitraries.of("linear", "figma", "plugin:stripe:stripe", "icm", "claude.ai Gmail"),
                Arbitraries.of(McpStatus.State.class),
                Arbitraries.of("", "refused"))
            .as(McpStatus::new);
    return one.list().ofMaxSize(5).uniqueElements(McpStatus::server);
  }

  @Provide
  Arbitrary<McpStatus> status() {
    return Combinators.combine(
            Arbitraries.of("linear", "figma", "icm"),
            Arbitraries.of(McpStatus.State.class),
            Arbitraries.of("", "refused"))
        .as(McpStatus::new);
  }

  /** Law: what waits in a folder is what Claude Code last said waits there, in its order. */
  @Property
  void whatWaitsIsWhatWasSeen(
      @ForAll("servers") List<McpStatus> before, @ForAll("servers") List<McpStatus> now) {
    var s = McpSignIns.EMPTY.seen(ROOT, before).seen(ROOT, now);
    assertThat(s.waiting(ROOT)).isEqualTo(now.stream().filter(McpStatus::needsSignIn).toList());
    assertThat(s.knows(ROOT)).isTrue();
  }

  /** Law: a sign-in's outcome laid on twice is laid on once, and its server is no longer busy. */
  @Property
  void anOutcomeIsIdempotent(
      @ForAll("servers") List<McpStatus> servers, @ForAll("status") McpStatus now) {
    var s = McpSignIns.EMPTY.seen(ROOT, servers).busy(now.server(), true);
    assertThat(s.stands(now).stands(now)).isEqualTo(s.stands(now));
    assertThat(s.stands(now).busy()).doesNotContain(now.server());
    assertThat(s.stands(now).known().get(ROOT))
        .allMatch(x -> !x.server().equals(now.server()) || x.equals(now));
  }

  /**
   * Law: a card the user closed stays closed while the same servers wait, and comes back when they
   * change.
   */
  @Property
  void aClosedCardStaysClosedUntilWhatWaitsChanges(
      @ForAll("servers") List<McpStatus> servers, @ForAll("servers") List<McpStatus> next) {
    var closed = McpSignIns.EMPTY.seen(ROOT, servers).dismiss(ROOT);
    assertThat(closed.seen(ROOT, servers).dismissed()).contains(ROOT);
    var waitsBefore = closed.waiting(ROOT);
    var after = closed.seen(ROOT, next);
    assertThat(after.dismissed().contains(ROOT)).isEqualTo(waitsBefore.equals(after.waiting(ROOT)));
  }

  static final Effective.Payload NONE = new Effective.Payload.File(Path.of("/none"));

  @Example
  void aPluginsServerIsFoundUnderClaudeCodesName() {
    var servers =
        List.of(
            new McpStatus("plugin:stripe:stripe", McpStatus.State.NEEDS_AUTH, ""),
            new McpStatus("linear", McpStatus.State.CONNECTED, ""));
    var own = new Effective.Entry(Item.mcp("linear"), Origin.CLAUDE_CODE, "", NONE);
    var plugins = new Effective.Entry(Item.mcp("stripe"), Origin.PLUGIN, "stripe@official", NONE);
    assertThat(McpSignIns.of(servers, own)).contains(servers.get(1));
    assertThat(McpSignIns.of(servers, plugins)).contains(servers.getFirst());
    assertThat(McpSignIns.shown("plugin:stripe:stripe")).isEqualTo("stripe");
    assertThat(McpSignIns.shown("claude.ai Gmail")).isEqualTo("claude.ai Gmail");
  }

  @Example
  void theTerminalsLineQuotesTheName() {
    assertThat(McpSignIns.loginLine("claude.ai Gmail"))
        .isEqualTo("claude mcp login 'claude.ai Gmail'");
    assertThat(McpSignIns.loginLine("it's")).isEqualTo("claude mcp login 'it'\\''s'");
  }

  static Session claude(String id) {
    return Session.apply(
        Session.start(id, Session.Mode.ASK), new AgentEvent.Backend(ClaudeCode.NAME, "c-" + id));
  }

  static final List<McpStatus> WAITING =
      List.of(
          new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("plugin:figma:figma", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("icm", McpStatus.State.CONNECTED, ""),
          new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("notion", McpStatus.State.NEEDS_AUTH, ""));

  @Example
  void theCardShowsForAClaudeCodeSessionWithServersThatWait() {
    Kit<Pad.Msg> k = Kit.of(Theme.light());
    var s = McpSignIns.EMPTY.seen(ROOT, WAITING);
    assertThat(McpSignIns.card(claude("a"), ROOT, s, k)).isPresent();
    assertThat(McpSignIns.card(Session.start("b", Session.Mode.ASK), ROOT, s, k)).isEmpty();
    assertThat(McpSignIns.card(claude("a"), ROOT, s.dismiss(ROOT), k)).isEmpty();
    assertThat(McpSignIns.card(claude("a"), Path.of("/other"), s, k)).isEmpty();
  }

  @Example
  void drawsTheCardWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      Kit<Pad.Msg> k = Kit.of(theme);
      var s = McpSignIns.EMPTY.seen(ROOT, WAITING).busy("plugin:figma:figma", true);
      var card = McpSignIns.card(claude("a"), ROOT, s, k).orElseThrow();
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var view =
            k.ui().column(card).padding(Insets.all(16)).background(theme.background()).width(760);
        var measured = Layout.measure(view, new Size(792, 260), text);
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        Files.write(
            out.resolve("mcp-sign-in" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(measured, text, options));
      }
    }
  }
}
