package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.api.Indent;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Settings: the file reads back as written, and the dialog changes what it says, at once. */
class SettingsTest {

  @Provide
  Arbitrary<Prefs> prefs() {
    var appearance = Arbitraries.of(Prefs.Appearance.class);
    var size = Arbitraries.integers().between(9, 32);
    var indent =
        Arbitraries.of(
            Indent.TABS, Indent.spaces(2), Indent.spaces(3), Indent.spaces(4), Indent.spaces(8));
    var mode = Arbitraries.of(Session.Mode.class);
    var pattern =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars(' ', '*', '-', '=', '#', '!', ':')
            .ofMinLength(1)
            .ofMaxLength(12)
            .filter(p -> !p.isBlank());
    var agent =
        Combinators.combine(
                Arbitraries.integers().between(1, 500),
                pattern.list().ofMaxSize(4),
                Arbitraries.of(true, false),
                Arbitraries.integers()
                    .between(lotus.agent.CompactAt.MIN, lotus.agent.CompactAt.MAX),
                Arbitraries.integers()
                    .between(lotus.agent.CompactAt.MIN, lotus.agent.CompactAt.MAX))
            .as((steps, rules, read, strong, other) ->
                new AgentOptions(steps, rules, read, new lotus.agent.CompactAt(strong, other)));
    return Combinators.combine(
            appearance,
            size,
            indent,
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            mode,
            agent)
        .as(Prefs::new)
        .flatMap(p ->
            Arbitraries.integers().between(Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).map(p::sidebar))
        .flatMap(p ->
            Combinators.combine(Arbitraries.of(Prefs.UI_SIZES), Arbitraries.of(Prefs.UiFont.class))
                .as((ui, font) -> p.uiSize(ui).uiFont(font)))
        .flatMap(
            p -> Arbitraries.integers().between(Prefs.PANEL_MIN, Prefs.PANEL_MAX).map(p::panel))
        .flatMap(p ->
            Arbitraries.integers()
                .between(Prefs.PANEL_MIN, Prefs.PANEL_MAX)
                .map(w -> p.panel(Harness.View.EDITOR, w)))
        .flatMap(p -> Arbitraries.of(true, false).map(p::predict))
        .flatMap(p -> Arbitraries.of(true, false).map(p::blame))
        .flatMap(p ->
            Combinators.combine(
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false))
                .as(Prefs.Saving::new)
                .map(p::saving))
        .flatMap(p -> Arbitraries.of(true, false).map(p::minimap))
        .flatMap(p ->
            Arbitraries.of("gpt-5", "claude-opus-4-5", "qwen3-coder", "x/y z-1.2", "kimi-k2")
                .list()
                .ofMaxSize(5)
                .map(p::recentModels))
        .flatMap(p -> {
          var keys =
              Arbitraries.of(
                      "openrouter.ai|x/y z-1.2",
                      "api.anthropic.com|claude-opus-4-5",
                      "localhost:9999|m",
                      "opencode.ai|gpt-5",
                      "chatgpt.com|gpt-5.1-codex")
                  .list()
                  .ofMaxSize(6);
          return Combinators.combine(keys, keys).as(ModelPicks::new).map(p::picks);
        })
        .flatMap(p ->
            Arbitraries.oneOf(
                    Arbitraries.just((ThemeChoice) ThemeChoice.AUTO),
                    Arbitraries.of(lotus.kit.Look.bundled())
                        .map(l -> (ThemeChoice) new ThemeChoice.Bundled(l.id())),
                    Arbitraries.of("a.json", "my theme.json", "x/y.json")
                        .map(f ->
                            (ThemeChoice)
                                new ThemeChoice.Imported(java.nio.file.Path.of("/themes", f))))
                .map(p::theme))
        .flatMap(p ->
            Combinators.combine(
                    Arbitraries.integers().between(0, 1_000_000),
                    Arbitraries.of(true, false),
                    Arbitraries.of(true, false))
                .as(TermPrefs::new)
                .map(p::terminal));
  }

  @Property(tries = 300)
  void theSettingsFileReadsBackAsWritten(@ForAll("prefs") Prefs p) {
    assertThat(Prefs.parse(p.print())).isEqualTo(p);
  }

  @Example
  void recentModelsAreBoundedWithoutRepeatsAndStartEmpty() {
    assertThat(Prefs.DEFAULT.recentModels()).isEmpty();
    var p = Prefs.DEFAULT.recentModels(List.of("a", "b", "a", " ", "c", "d", "e", "f"));
    assertThat(p.recentModels()).containsExactly("a", "b", "c", "d", "e");
    assertThat(Prefs.parse(p.print())).isEqualTo(p);
    assertThat(p.sidebar(300).recentModels())
        .containsExactly("a", "b", "c", "d", "e"); // other changes keep them
  }

  @Example
  void starredAndHiddenModelsStartEmptyAndSurviveOtherChanges() {
    assertThat(Prefs.DEFAULT.picks()).isEqualTo(ModelPicks.NONE);
    var picks = ModelPicks.NONE.toggleFavourite("a|x").toggleFavourite("b|y").toggleHidden("a|z");
    var p = Prefs.DEFAULT.picks(picks);
    assertThat(Prefs.parse(p.print()).picks()).isEqualTo(picks);
    assertThat(p.sidebar(300).recentModels(List.of("q")).minimap(false).picks()).isEqualTo(picks);
    assertThat(Prefs.parse("favouriteModels=a|x\\nb|y\n").picks().favourites())
        .containsExactly("a|x", "b|y");
    assertThat(Prefs.parse("appearance=dark\n").picks())
        .isEqualTo(ModelPicks.NONE); // an older file has none
  }

  @Example
  void editPredictionsAreOffUntilTurnedOn() {
    assertThat(Prefs.DEFAULT.predict()).isFalse();
    assertThat(
            Prefs.parse(
                    Prefs.DEFAULT
                        .print()
                        .lines()
                        .filter(l -> !l.startsWith("predict"))
                        .collect(java.util.stream.Collectors.joining("\n")))
                .predict())
        .isFalse();
    assertThat(Prefs.parse(Prefs.DEFAULT.predict(true).print()).predict()).isTrue();
  }

  @Example
  void theMinimapIsShownUntilTurnedOffAndTheCommandTurnsIt() throws java.io.IOException {
    assertThat(Prefs.DEFAULT.minimap()).isTrue();
    assertThat(
            Prefs.parse(
                    Prefs.DEFAULT
                        .print()
                        .lines()
                        .filter(l -> !l.startsWith("minimap"))
                        .collect(java.util.stream.Collectors.joining("\n")))
                .minimap())
        .isTrue();
    assertThat(Prefs.parse(Prefs.DEFAULT.minimap(false).print()).minimap()).isFalse();
    var root = java.nio.file.Files.createTempDirectory("mm");
    java.nio.file.Files.writeString(root.resolve("a.txt"), "alpha\n");
    var app =
        lotus.core.Headless.start(
                Lotuspad.program(root, lotus.kit.Theme.light()),
                lotus.core.Size.of(1200, 800),
                lotus.core.TextMeasurer.monospace(),
                lotus.api.Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle()
            .doubleClick("a.txt")
            .settle();
    assertThat(app.dump()).contains("minimap");
    app.send(new Palette.Show())
        .settle()
        .send(new Palette.Pick(Command.Id.of("view.minimap")))
        .settle();
    assertThat(app.state().prefs().minimap()).isFalse();
    assertThat(app.dump()).doesNotContain("minimap");
    app.send(new Settings.ToggleMinimap()).settle();
    assertThat(app.dump()).contains("minimap");
    java.nio.file.Files.delete(root.resolve("a.txt"));
    java.nio.file.Files.delete(root);
  }

  @Example
  void linesWrapOnlyWhenTurnedOnAndThePaletteTurnsIt() {
    assertThat(Prefs.DEFAULT.wrap()).isFalse();
    assertThat(Prefs.parse(Prefs.DEFAULT.wrap(true).print()).wrap()).isTrue();
    assertThat(Prefs.parse(Prefs.DEFAULT.wrap(true).print())).isEqualTo(Prefs.DEFAULT.wrap(true));
    var app =
        lotus.core.Headless.start(
                Lotuspad.program(java.nio.file.Path.of("."), lotus.kit.Theme.light()),
                lotus.core.Size.of(1200, 800),
                lotus.core.TextMeasurer.monospace(),
                lotus.api.Platform.MAC)
            .settle();
    app.send(new Palette.Show())
        .settle()
        .send(new Palette.Pick(Command.Id.of("view.wrap")))
        .settle();
    assertThat(app.state().prefs().wrap()).isTrue();
  }

  @Example
  void blameIsOnUntilTurnedOff() {
    assertThat(Prefs.DEFAULT.blame()).isTrue();
    assertThat(
            Prefs.parse(
                    Prefs.DEFAULT
                        .print()
                        .lines()
                        .filter(l -> !l.startsWith("blame"))
                        .collect(java.util.stream.Collectors.joining("\n")))
                .blame())
        .isTrue();
    assertThat(Prefs.parse(Prefs.DEFAULT.blame(false).print()).blame()).isFalse();
  }

  @Example
  void aFileWrittenBeforeClosingPairsExistedLoadsWithItOn() {
    var older =
        Prefs.DEFAULT
            .autoClose(false)
            .print()
            .lines()
            .filter(l -> !l.startsWith("autoClose"))
            .toList();
    assertThat(older).noneMatch(l -> l.contains("autoClose"));
    assertThat(Prefs.parse(String.join("\n", older)).autoClose()).isTrue();
    assertThat(Prefs.parse(Prefs.DEFAULT.autoClose(false).print()).autoClose()).isFalse();
  }

  @Example
  void anUnreadableFileGivesTheDefaults() {
    assertThat(Prefs.parse("")).isEqualTo(Prefs.DEFAULT);
    assertThat(Prefs.parse("codeSize=huge\nappearance=purple\nindent=99")).isEqualTo(Prefs.DEFAULT);
    assertThat(Settings.masked("sk-ant-api03-abcdefghijklmnop1234")).isEqualTo("sk-ant-…1234");
  }

  // ---- the dialog
  // ----------------------------------------------------------------------------------

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("settings");
    Files.writeString(root.resolve("A.java"), "class A {}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** An agent port that only remembers how it was configured. */
  static class Recording implements AgentPort {
    AgentSettings settings =
        new AgentSettings(AgentSettings.Provider.ANTHROPIC, "", "claude-sonnet-5-5", "");
    AgentOptions options = AgentOptions.DEFAULT;

    @Override
    public void run(Path f, String s, String r, Session.Mode m, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path f, String s, Map<String, Boolean> a, Session.Mode m, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return settings.ready();
    }

    @Override
    public String model() {
      return settings.model();
    }

    @Override
    public String saveKey(String key) {
      settings = settings.withKey(key);
      return settings.model();
    }

    @Override
    public AgentSettings settings() {
      return settings;
    }

    @Override
    public void configure(AgentSettings s, AgentOptions o) {
      settings = s;
      options = o;
    }
  }

  @Example
  void theDialogChangesTheLookTheEditorAndTheAgentAtOnce() {
    var port = new Recording();
    var saved = new ArrayList<Prefs>();
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port, saved::add);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();

    app.key("mod-comma").settle().send(new Settings.Pick(Settings.Section.MODEL)).settle();
    assertThat(app.dump())
        .contains("text \"Settings\"")
        .contains("text \"Provider\"")
        .contains("No key saved for Anthropic yet.");

    app.press("Appearance").settle().press("Dark Modern").settle();
    var dark = lotus.kit.Look.modern(true);
    var choice = new ThemeChoice.Bundled(dark.id());
    assertThat(app.state().prefs().theme()).isEqualTo(choice);
    assertThat(saved.getLast().theme()).isEqualTo(choice);
    var darkPage = String.format("#%08X", dark.theme().background().argb());
    assertThat(app.dump()).contains("background=" + darkPage);

    app.send(new Settings.Pick(Settings.Section.AGENT)).settle();
    app.send(new Settings.PatternDraft("mvn test")).send(new Settings.AddPattern()).settle();
    assertThat(app.state().prefs().agent().allowedCommands()).containsExactly("mvn test");
    assertThat(port.options.allowedCommands()).containsExactly("mvn test");
    app.send(new Settings.RemovePattern("mvn test")).settle();
    assertThat(port.options.allowedCommands()).isEmpty();

    app.send(new Settings.Pick(Settings.Section.MODEL)).settle();
    assertThat(app.dump()).contains("text \"Saved\"").doesNotContain("text \"Discard\"");
    app.send(new Settings.ModelName("claude-haiku-5-5")).settle();
    assertThat(app.dump()).contains("text \"Unsaved changes\"").contains("text \"Discard\"");
    app.press("Discard").settle();
    assertThat(app.dump()).contains("text \"Saved\"").doesNotContain("text \"Unsaved changes\"");
    app.send(new Settings.KeyDraft("sk-ant-api03-secret-key-9876"))
        .send(new Settings.ModelName("claude-opus-5-5"))
        .send(new Settings.SaveModel())
        .settle();
    assertThat(port.settings.apiKey()).isEqualTo("sk-ant-api03-secret-key-9876");
    assertThat(port.settings.model()).isEqualTo("claude-opus-5-5");
    assertThat(app.state().harness().ready()).isTrue();
    assertThat(app.dump()).contains("sk-ant-…9876").doesNotContain("secret-key");

    app.send(new Settings.Pick(Settings.Section.EDITOR)).settle();
    assertThat(app.dump()).contains("text \"Indent with tabs\"");
    app.send(new Settings.Set("hard_tabs", "true")).settle();
    assertThat(app.state().prefs().indent()).isEqualTo(Indent.TABS);
    app.press("Appearance").settle();
    assertThat(app.dump()).contains("text \"Code size\"");
    app.send(new Settings.Set("buffer_font_size", "16")).settle();
    app.key("escape").settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle().press("A.java").settle();
    assertThat(app.dump()).contains("size=16");
    assertThat(app.state().doc().orElseThrow().indent())
        .isEqualTo(Indent.TABS); // no indented line: the default
  }

  /**
   * A service's models come in a list that typing narrows; a model is used on the API that serves
   * it, and each service keeps its own key.
   */
  @Example
  void servicesListTheirModelsAndKeepTheirKeys() {
    var port =
        new Recording() {
          final List<String> asked = new ArrayList<>();

          @Override
          public List<lotus.agent.scope.Catalog.Entry> models(AgentSettings s) {
            asked.add(s.host() + " " + s.apiKey());
            return s.host().equals("opencode.ai")
                ? List.of(
                    new lotus.agent.scope.Catalog.Entry(
                        "kimi-k3",
                        "Kimi K3",
                        1_048_576,
                        lotus.agent.scope.Catalog.Api.CHAT,
                        "https://opencode.ai/inference/openai/v1"),
                    new lotus.agent.scope.Catalog.Entry(
                        "claude-opus-5-5",
                        "Claude Opus 5.5",
                        1_000_000,
                        lotus.agent.scope.Catalog.Api.MESSAGES,
                        "https://opencode.ai/inference/anthropic"),
                    new lotus.agent.scope.Catalog.Entry(
                        "gpt-5.5", "GPT 5.5", 1_050_000, lotus.agent.scope.Catalog.Api.OTHER, ""))
                : List.of(
                    new lotus.agent.scope.Catalog.Entry(
                        "z-ai/glm-5.4",
                        "Z.ai: GLM 5.4",
                        1_048_576,
                        lotus.agent.scope.Catalog.Api.CHAT,
                        ""),
                    new lotus.agent.scope.Catalog.Entry(
                        "qwen/qwen4", "Qwen 4", 262_144, lotus.agent.scope.Catalog.Api.CHAT, ""));
          }
        };
    port.settings =
        new AgentSettings(
            AgentSettings.Provider.ANTHROPIC, "sk-ant-own-key-1111", "claude-sonnet-5-5", "");
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.key("mod-comma").settle().send(new Settings.Pick(Settings.Section.MODEL)).settle();
    app.send(new Settings.SetService(lotus.agent.scope.Services.OPENROUTER))
        .settle(); // a row of the list
    assertThat(port.asked).endsWith("openrouter.ai "); // the one in use was listed at launch
    assertThat(app.dump())
        .contains("text \"z-ai/glm-5.4\"")
        .contains("text \"2 models.\"")
        .contains("No key saved for OpenRouter yet.");
    app.send(new Settings.ModelName("qwen")).settle();
    assertThat(app.dump()).contains("text \"qwen/qwen4\"").doesNotContain("text \"z-ai/glm-5.4\"");
    app.send(
            new Settings.UseModel(
                new lotus.agent.scope.Catalog.Entry(
                    "qwen/qwen4", "Qwen 4", 262_144, lotus.agent.scope.Catalog.Api.CHAT, "")))
        .settle();
    app.send(new Settings.KeyDraft("sk-or-router-key-2222"))
        .send(new Settings.SaveModel())
        .settle();
    assertThat(port.settings.baseUrl()).isEqualTo("https://openrouter.ai/api/v1");
    assertThat(port.settings.model()).isEqualTo("qwen/qwen4");
    assertThat(port.settings.apiKey()).isEqualTo("sk-or-router-key-2222");
    assertThat(port.settings.keyFor("api.anthropic.com")).isEqualTo("sk-ant-own-key-1111");

    app.send(new Settings.SetService(lotus.agent.scope.Services.ZEN)).settle();
    assertThat(app.dump()).contains("text \"Needs an API Lotuspad does not speak yet\"");
    app.send(
            new Settings.UseModel(
                new lotus.agent.scope.Catalog.Entry(
                    "claude-opus-5-5",
                    "Claude Opus 5.5",
                    1_000_000,
                    lotus.agent.scope.Catalog.Api.MESSAGES,
                    "https://opencode.ai/inference/anthropic")))
        .settle();
    app.send(new Settings.KeyDraft("sk-zen-key-3333")).send(new Settings.SaveModel()).settle();
    assertThat(port.settings.provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
    assertThat(port.settings.baseUrl()).isEqualTo("https://opencode.ai/inference/anthropic");
    assertThat(port.settings.apiKey()).isEqualTo("sk-zen-key-3333");

    app.send(new Settings.SetService(lotus.agent.scope.Services.OPENROUTER)).settle();
    assertThat(app.dump()).contains("Saved for OpenRouter: sk-or-r…2222");
    app.send(new Settings.SetProvider(AgentSettings.Provider.ANTHROPIC))
        .settle()
        .send(new Settings.SaveModel())
        .settle();
    assertThat(port.settings.baseUrl()).isEmpty();
    assertThat(port.settings.apiKey()).isEqualTo("sk-ant-own-key-1111");
    assertThat(port.settings.keyFor("opencode.ai")).isEqualTo("sk-zen-key-3333");
    assertThat(port.settings.keyFor("openrouter.ai")).isEqualTo("sk-or-router-key-2222");
  }

  /** Codex's section says whether it is signed in and lists its models; picking one keeps Codex. */
  @Example
  void codexSaysItsSignInAndListsItsModels() {
    var port =
        new Recording() {
          @Override
          public String codexStatus() {
            return "Signed in with ChatGPT";
          }

          @Override
          public List<lotus.agent.scope.Catalog.Entry> models(AgentSettings s)
              throws java.io.IOException {
            if (s.provider()
                != AgentSettings.Provider.CODEX) { // the provider in use, listed at launch
              throw new java.io.IOException("offline");
            }
            return List.of(
                new lotus.agent.scope.Catalog.Entry(
                    "gpt-6.2-sol", "GPT-6.2-Sol", 0, lotus.agent.scope.Catalog.Api.CHAT, ""));
          }
        };
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.key("mod-comma")
        .settle()
        .send(new Settings.Pick(Settings.Section.MODEL))
        .settle()
        .press("Codex")
        .settle();
    assertThat(app.dump()).contains("Signed in with ChatGPT").contains("text \"Sign in again\"");
    app.send(new Settings.LoadModels()).settle();
    app.press("gpt-6.2-sol").settle().send(new Settings.SaveModel()).settle();
    assertThat(port.settings.provider()).isEqualTo(AgentSettings.Provider.CODEX);
    assertThat(port.settings.model()).isEqualTo("gpt-6.2-sol");
    assertThat(app.state().harness().layout().chat().backend())
        .as("the panel's Runs on")
        .isEqualTo("Codex");
    app.send(new Settings.SetProvider(AgentSettings.Provider.CLAUDE_CODE))
        .settle()
        .send(new Settings.SaveModel())
        .settle();
    assertThat(app.state().harness().layout().chat().backend()).isEqualTo("Claude Code");
  }

  /**
   * Sign out signs the command line out here, and the account line says what it says now, not what
   * it said.
   */
  @Example
  void signOutSignsOutAndTheAccountLineFollows() {
    var signedOut = new java.util.concurrent.atomic.AtomicBoolean();
    var asked = new ArrayList<AgentSettings.Provider>();
    var port =
        new Recording() {
          @Override
          public String claudeCodeStatus() {
            return signedOut.get()
                ? "Not signed in"
                : "Signed in as a@b.c (Org) with a Claude account";
          }

          @Override
          public String signOutOf(AgentSettings.Provider provider) {
            asked.add(provider);
            signedOut.set(true);
            return claudeCodeStatus();
          }

          @Override
          public boolean canUseClaudeCode() {
            return true;
          }
        };
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.key("mod-comma")
        .settle()
        .send(new Settings.Pick(Settings.Section.MODEL))
        .settle()
        .press("Claude Code")
        .settle();
    assertThat(app.dump()).contains("Signed in as a@b.c");
    app.press("Sign out").settle();
    assertThat(asked).containsExactly(AgentSettings.Provider.CLAUDE_CODE);
    assertThat(app.dump())
        .contains("Not signed in")
        .doesNotContain("Signed in as a@b.c")
        .contains("text \"Sign in\"");
    assertThat(app.state().harness().dialog()).as("the dialog stays").isPresent();
  }

  /**
   * OpenCode (ADR 0083): its row says what OpenCode holds, Sign in starts OpenCode's own sign-in,
   * opens its page and waits for it; once signed in the agent runs on OpenCode, whose models are
   * listed as provider/model.
   */
  @Example
  void openCodeSignsInThroughItsOwnServer() {
    var attempt =
        new lotus.agent.opencode.SignIn.Attempt(
            "att_1", "https://opencode.ai/console/device?user_code=AB", "Enter code: AB-CD");
    var waited = new ArrayList<lotus.agent.opencode.SignIn.Attempt>();
    var port =
        new Recording() {
          @Override
          public boolean canUseOpenCode() {
            return true;
          }

          @Override
          public String openCodeStatus() {
            return waited.isEmpty() ? "Not signed in" : "Signed in (Personal)";
          }

          @Override
          public lotus.agent.opencode.SignIn.Attempt startOpenCodeSignIn() {
            return attempt;
          }

          @Override
          public lotus.agent.opencode.SignIn.Status finishOpenCodeSignIn(
              lotus.agent.opencode.SignIn.Attempt a) {
            waited.add(a);
            settings = new AgentSettings(AgentSettings.Provider.OPENCODE, "", "", "");
            return lotus.agent.opencode.SignIn.Status.COMPLETE;
          }

          @Override
          public List<lotus.agent.scope.Catalog.Entry> models(AgentSettings s)
              throws java.io.IOException {
            if (s.provider() != AgentSettings.Provider.OPENCODE) {
              throw new java.io.IOException("offline");
            }
            return List.of(
                new lotus.agent.scope.Catalog.Entry(
                    "opencode/gpt-5", "GPT-5", 400_000, lotus.agent.scope.Catalog.Api.CHAT, ""));
          }
        };
    var browsed = new ArrayList<String>();
    var e = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}

          @Override
          public void browse(String uri) {
            browsed.add(uri);
          }
        };
    var env =
        new Pad.Env(
            e.quit(),
            e.chooseFolder(),
            e.remember(),
            e.agent(),
            e.savePrefs(),
            e.watcher(),
            shell,
            e.chooseFiles(),
            e.languages(),
            e.sessions(),
            e.git(),
            e.terminals(),
            e.backups(),
            e.consoles(),
            e.workspaces(),
            e.extensions(),
            e.gallery());
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.key("mod-comma")
        .settle()
        .send(new Settings.Pick(Settings.Section.MODEL))
        .settle()
        .press("OpenCode")
        .settle();
    assertThat(app.dump()).contains("Not signed in").contains("text \"Sign in to OpenCode\"");
    app.press("Sign in to OpenCode").settle();
    assertThat(browsed).containsExactly(attempt.url());
    assertThat(waited).containsExactly(attempt);
    assertThat(app.dump()).contains("OpenCode is ready");
    assertThat(app.state().harness().layout().chat().backend()).isEqualTo("OpenCode");
    app.send(new Settings.LoadModels()).settle();
    app.press("opencode/gpt-5").settle().send(new Settings.SaveModel()).settle();
    assertThat(port.settings.provider()).isEqualTo(AgentSettings.Provider.OPENCODE);
    assertThat(port.settings.model()).isEqualTo("opencode/gpt-5");
  }

  /** With {@code LOTUS_SHOTS} set to a folder, draws the AI page with OpenCode chosen there. */
  @Example
  void drawsOpenCodesRowWhenAskedTo() throws java.io.IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var port =
        new Recording() {
          @Override
          public boolean canUseOpenCode() {
            return true;
          }

          @Override
          public String openCodeStatus() {
            return "Signed in (Personal)";
          }

          @Override
          public List<lotus.agent.scope.Catalog.Entry> models(AgentSettings s) {
            return List.of(
                new lotus.agent.scope.Catalog.Entry(
                    "opencode/gpt-5", "GPT-5", 400_000, lotus.agent.scope.Catalog.Api.CHAT, ""),
                new lotus.agent.scope.Catalog.Entry(
                    "opencode-go/kimi-k2",
                    "Kimi K2",
                    256_000,
                    lotus.agent.scope.Catalog.Api.CHAT,
                    ""));
          }
        };
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var theme = Theme.light();
    try (var text = lotus.render.SkiaText.of(theme.fonts().sans())) {
      var app =
          Headless.start(
                  Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                  Size.of(1280, 800),
                  text,
                  Platform.MAC,
                  true)
              .settle();
      app.key("mod-comma")
          .settle()
          .send(new Settings.Pick(Settings.Section.MODEL))
          .settle()
          .press("OpenCode")
          .settle();
      var options =
          new lotus.render.RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
      java.nio.file.Files.write(
          java.nio.file.Files.createDirectories(Path.of(dir)).resolve("ai-opencode.png"),
          lotus.render.Snapshot.png(app.overlay(), text, options));
    }
  }

  /**
   * Law: the model page lists every provider once, OpenCode Go among them; the one being set up is
   * the draft's, In use is the saved one's, and a kept key reads Key saved.
   */
  @Property
  void theProviderListHasEachOnceTheChosenAndTheOneInUse(
      @ForAll("savedSettings") AgentSettings saved,
      @ForAll("savedSettings") AgentSettings drafted) {
    var open =
        new Settings.Open(
            Settings.Section.MODEL,
            Settings.ModelDraft.of(drafted),
            "",
            "",
            saved,
            Settings.Models.NONE);
    var choices = SettingsView.choices(open);
    assertThat(choices)
        .extracting(SettingsView.Choice::name)
        .doesNotHaveDuplicates()
        .contains("Claude Code", "Codex", "Anthropic", "OpenCode Zen", "OpenCode Go", "Ollama");
    assertThat(choices.stream().filter(SettingsView.Choice::chosen).count()).isLessThanOrEqualTo(1);
    assertThat(choices.stream().filter(SettingsView.Choice::inUse).count()).isLessThanOrEqualTo(1);
    if (saved.provider() == AgentSettings.Provider.CODEX) {
      assertThat(choices.stream().filter(SettingsView.Choice::inUse))
          .extracting(SettingsView.Choice::name)
          .containsExactly("Codex");
    }
    if (drafted.provider() == AgentSettings.Provider.CLAUDE_CODE) {
      assertThat(choices.stream().filter(SettingsView.Choice::chosen))
          .extracting(SettingsView.Choice::name)
          .containsExactly("Claude Code");
    }
    var router =
        choices.stream().filter(c -> c.name().equals("OpenRouter")).findFirst().orElseThrow();
    assertThat(router.status())
        .isEqualTo(saved.keyFor("openrouter.ai").isBlank() ? "No key" : "Key saved");
  }

  @Provide
  Arbitrary<AgentSettings> savedSettings() {
    var provider = Arbitraries.of(AgentSettings.Provider.class);
    var model = Arbitraries.of("claude-opus-5-5", "gpt-6.2-sol", "", "llama");
    var url = Arbitraries.of("", "https://openrouter.ai/api/v1", "http://localhost:11434/v1");
    return Combinators.combine(provider, model, url)
        .as((p, m, u) -> new AgentSettings(p, "sk-saved", m, u));
  }

  /**
   * Law: the model fields have nothing to save as saved, and again after Discard; any edit has
   * something.
   */
  @Property
  void onlyAnEditLeavesSomethingToSave(
      @ForAll("savedSettings") AgentSettings saved, @ForAll("savedSettings") AgentSettings other) {
    var open =
        new Settings.Open(
            Settings.Section.MODEL,
            Settings.ModelDraft.of(saved),
            "",
            "",
            saved,
            Settings.Models.NONE);
    assertThat(open.changed()).isFalse();
    var edited = open.draft(Settings.ModelDraft.of(other));
    assertThat(edited.changed())
        .isEqualTo(!Settings.ModelDraft.of(other).equals(Settings.ModelDraft.of(saved)));
    var keyed =
        open.draft(
            new Settings.ModelDraft(
                saved.provider(), "sk-new", saved.model(), saved.baseUrl(), saved.auth()));
    assertThat(keyed.changed()).isTrue();
    assertThat(keyed.draft(Settings.ModelDraft.of(keyed.saved())).changed())
        .isFalse(); // what Discard does
  }

  @Example
  void contextSizesReadShort() {
    assertThat(SettingsView.context(1_048_576)).isEqualTo("1M");
    assertThat(SettingsView.context(1_050_000)).isEqualTo("1.1M");
    assertThat(SettingsView.context(200_000)).isEqualTo("200K");
    assertThat(SettingsView.context(0)).isEmpty();
  }

  @Example
  void newFilesAndSessionsTakeTheDefaults() {
    var prefs = Prefs.DEFAULT.indent(Indent.TABS).defaultMode(Session.Mode.PLAN);
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new Recording());
    var app =
        Headless.start(
                Lotuspad.program(
                    root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    assertThat(app.state().harness().session().mode()).isEqualTo(Session.Mode.PLAN);
    app.key("mod-n").settle();
    assertThat(app.state().harness().session().mode()).isEqualTo(Session.Mode.PLAN);
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle().key("mod-n").settle();
    assertThat(app.state().doc().orElseThrow().indent()).isEqualTo(Indent.TABS);
  }

  /**
   * A dragged panel is never narrower than its least width nor wider than its most; well below the
   * least it closes.
   */
  @Property
  void aDraggedPanelFitsOrCloses(
      @ForAll @net.jqwik.api.constraints.FloatRange(min = -500, max = 1500) float wanted) {
    var fit = Prefs.fit(wanted, Prefs.PANEL_MIN, Prefs.PANEL_MAX);
    assertThat(fit.isEmpty()).isEqualTo(wanted < Prefs.PANEL_MIN * Prefs.CLOSE_BELOW);
    fit.ifPresent(w -> assertThat(w).isBetween(Prefs.PANEL_MIN, Prefs.PANEL_MAX));
  }

  /** Asking for more never gives less: a wider drag gives a panel at least as wide. */
  @Property
  void aWiderDragNeverGivesANarrowerPanel(
      @ForAll @net.jqwik.api.constraints.FloatRange(min = 0, max = 1000) float a,
      @ForAll @net.jqwik.api.constraints.FloatRange(min = 0, max = 500) float more) {
    int first = Prefs.fit(a, Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).orElse(0);
    int second = Prefs.fit(a + more, Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).orElse(0);
    assertThat(second).isGreaterThanOrEqualTo(first);
  }

  /** ⌘= and ⌘- step the code size and keep it; ⌘0 puts the default back. */
  @Example
  void theZoomKeysStepTheCodeSize() {
    var saved = new ArrayList<Prefs>();
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, AgentPort.NONE, saved::add);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    int start = app.state().prefs().codeSize();
    app.key("mod-equal").settle().key("mod-equal").settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(start + 2);
    app.key("mod-minus").settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(start + 1);
    assertThat(saved.getLast().codeSize()).isEqualTo(start + 1);
    app.key("mod-0").settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(Prefs.DEFAULT.codeSize());
  }
}
