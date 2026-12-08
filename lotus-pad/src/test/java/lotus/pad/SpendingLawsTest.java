package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import lotus.agent.AgentEvent;
import lotus.agent.RateLimits;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.AgentSettings;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.Spending;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The composer's line of usage limits and cost, and the line itself in a headless window. */
class SpendingLawsTest {

  @Provide
  Arbitrary<RateLimits> limits() {
    var window =
        Combinators.combine(
                Arbitraries.of("five_hour", "seven_day", "primary"),
                Arbitraries.of("", "5h", "Week"),
                Arbitraries.doubles().between(0, 1),
                Arbitraries.just(0L))
            .as(RateLimits.Window::new);
    return window.list().ofMaxSize(3).map(RateLimits::new).map(l -> l.merge(RateLimits.NONE));
  }

  @Property
  void theLineNamesEveryWindowOnceThenTheCost(
      @ForAll("limits") RateLimits limits, @ForAll @DoubleRange(min = 0, max = 500) double spent) {
    var line = Spending.line(limits, spent);
    var parts = line.isEmpty() ? List.<String>of() : List.of(line.split("  ·  "));
    assertThat(parts).hasSize(limits.windows().size() + (spent > 0 ? 1 : 0));
    for (int i = 0; i < limits.windows().size(); i++) {
      var w = limits.windows().get(i);
      assertThat(parts.get(i))
          .startsWith(w.label().isEmpty() ? w.key() : w.label())
          .endsWith("% left");
    }
    assertThat(line.isEmpty()).isEqualTo(limits.isEmpty() && spent <= 0);
  }

  @Property
  void theLevelIsTheHighestWindows(@ForAll("limits") RateLimits limits) {
    double most = limits.windows().stream().mapToDouble(RateLimits.Window::used).max().orElse(0);
    assertThat(Spending.level(limits))
        .isEqualTo(
            most >= Spending.FULL
                ? Spending.Level.CRITICAL
                : most >= Spending.WARN ? Spending.Level.WARNING : Spending.Level.NORMAL);
  }

  @Property
  void aShareIsNeverShownFullBeforeItIsNorEmptyOnceUsed(
      @ForAll @DoubleRange(min = 0, max = 1) double used) {
    int shown = Integer.parseInt(Spending.percent(used).replace("%", ""));
    assertThat(shown == 100).isEqualTo(used >= 1);
    assertThat(shown == 0).isEqualTo(used == 0);
  }

  @Example
  void moneyAndResetsReadAsAPersonSaysThem() {
    assertThat(Spending.money(148.73)).isEqualTo("$148.73");
    assertThat(Spending.money(1234.5)).isEqualTo("$1,234.50");
    assertThat(Spending.money(0.001)).isEqualTo("<$0.01");
    assertThat(
            Spending.resets(new RateLimits.Window("k", "5h", 0.4, 1_796_900_000L), ZoneOffset.UTC))
        .contains("Thu 10:53");
    assertThat(Spending.resets(new RateLimits.Window("k", "5h", 0.4, 0), ZoneOffset.UTC)).isEmpty();
  }

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("spending");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Example
  void theComposerShowsTheLimitsOfItsBackendAndWhatTheSessionCost() {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new WorkingStatusTest.IdleAgent());
    var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var layout = h.layout();
    var claude = new ModelMenu.Backend("Claude Code", AgentSettings.Provider.CLAUDE_CODE, "");
    var shown =
        start.harness(
            h.put(h.session().ask("hi")).layout(layout.chat(layout.chat().running(claude))));
    var app =
        Headless.start(
                new Program<>(shown, base.initCmd(), base.view(), base.update()),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC,
                true)
            .settle();
    var id = app.state().harness().session().id();
    assertThat(app.dump()).doesNotContain("5h ");
    app.send(
            new Harness.Event(
                id,
                new AgentEvent.Limits(
                    ClaudeCode.NAME,
                    new RateLimits(
                        List.of(
                            new RateLimits.Window("five_hour", "5h", 0.42, 0),
                            new RateLimits.Window("seven_day", "Week", 0.36, 0))))))
        .settle();
    app.send(new Harness.Event(id, new AgentEvent.Spent(148.73))).settle();
    assertThat(app.dump()).contains("5h 58% left  ·  Week 64% left  ·  $148.73");
    app.send(
            new Harness.Event(
                id,
                new AgentEvent.Limits(
                    "CODEX",
                    new RateLimits(List.of(new RateLimits.Window("primary", "5h", 0.9, 0))))))
        .settle();
    assertThat(app.dump()).as("another backend's limits are its own").contains("5h 58% left");
    app.send(
            new Harness.Event(
                id,
                new AgentEvent.Within(
                    "reviewer",
                    new AgentEvent.Limits(
                        ClaudeCode.NAME,
                        new RateLimits(
                            List.of(new RateLimits.Window("five_hour", "5h", 0.5, 0)))))))
        .settle();
    assertThat(app.dump()).as("a subagent's limits are its backend's").contains("5h 50% left");
  }

  /** A port that kept Claude Code's limits from the last run and reads Codex's when asked. */
  static final class Remembering extends WorkingStatusTest.IdleAgent {
    final List<String> asked = new CopyOnWriteArrayList<>();
    final List<Map<String, RateLimits>> saved = new CopyOnWriteArrayList<>();

    @Override
    public Map<String, RateLimits> savedLimits() {
      return Map.of(
          ClaudeCode.NAME,
          new RateLimits(List.of(new RateLimits.Window("five_hour", "5h", 0.3, 0))));
    }

    @Override
    public RateLimits readLimits(String backend) {
      asked.add(backend);
      return RateLimits.NONE;
    }

    @Override
    public void saveLimits(Map<String, RateLimits> limits) {
      saved.add(limits);
    }
  }

  @Example
  void theLimitsKeptShowAtLaunchAndANewReportIsKept() {
    var agent = new Remembering();
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var claude = new ModelMenu.Backend("Claude Code", AgentSettings.Provider.CLAUDE_CODE, "");
    var shown = start.harness(h.layout(h.layout().chat(h.layout().chat().running(claude))));
    var app =
        Headless.start(
                new Program<>(shown, base.initCmd(), base.view(), base.update()),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC,
                true)
            .settle();
    assertThat(app.dump()).as("before any turn").contains("5h 70% left");
    assertThat(agent.asked)
        .as("the configured backend is asked at launch")
        .containsExactly(agent.backend());
    assertThat(agent.saved).as("nothing new to keep").isEmpty();
    var id = app.state().harness().session().id();
    app.send(
            new Harness.Event(
                id,
                new AgentEvent.Limits(
                    ClaudeCode.NAME,
                    new RateLimits(List.of(new RateLimits.Window("five_hour", "5h", 0.5, 0))))))
        .settle();
    assertThat(app.dump()).contains("5h 50% left");
    assertThat(agent.saved)
        .last()
        .isEqualTo(
            Map.of(
                ClaudeCode.NAME,
                new RateLimits(List.of(new RateLimits.Window("five_hour", "5h", 0.5, 0)))));
  }
}
