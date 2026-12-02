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
        var indent = Arbitraries.of(Indent.TABS, Indent.spaces(2), Indent.spaces(3), Indent.spaces(4), Indent.spaces(8));
        var mode = Arbitraries.of(Session.Mode.class);
        var pattern = Arbitraries.strings().withCharRange('a', 'z').withChars(' ', '*', '-', '=', '#', '!', ':').ofMinLength(1)
                .ofMaxLength(12).filter(p -> !p.isBlank());
        var agent = Combinators.combine(Arbitraries.integers().between(1, 500), pattern.list().ofMaxSize(4),
                Arbitraries.of(true, false)).as(AgentOptions::new);
        return Combinators.combine(appearance, size, indent, Arbitraries.of(true, false), Arbitraries.of(true, false),
                Arbitraries.of(true, false), mode, agent).as(Prefs::new)
                .flatMap(p -> Arbitraries.integers().between(Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).map(p::sidebar))
                .flatMap(p -> Combinators.combine(Arbitraries.of(Prefs.UI_SIZES), Arbitraries.of(Prefs.UiFont.class))
                        .as((ui, font) -> p.uiSize(ui).uiFont(font)))
                .flatMap(p -> Arbitraries.integers().between(Prefs.PANEL_MIN, Prefs.PANEL_MAX).map(p::panel));
    }

    @Property(tries = 300)
    void theSettingsFileReadsBackAsWritten(@ForAll("prefs") Prefs p) {
        assertThat(Prefs.parse(p.print())).isEqualTo(p);
    }

    @Example
    void aFileWrittenBeforeClosingPairsExistedLoadsWithItOn() {
        var older = Prefs.DEFAULT.autoClose(false).print().lines().filter(l -> !l.startsWith("autoClose")).toList();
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

    // ---- the dialog ----------------------------------------------------------------------------------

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
    static final class Recording implements AgentPort {
        AgentSettings settings = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "", "claude-sonnet-5-5", "");
        AgentOptions options = AgentOptions.DEFAULT;

        @Override
        public void run(Path f, String s, String r, Session.Mode m, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void answer(Path f, String s, Map<String, Boolean> a, Session.Mode m, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void stop(String session) {
        }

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
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, port, saved::add);
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();

        app.key("mod-comma").settle();
        assertThat(app.dump()).contains("text \"Settings\"").contains("text \"Provider\"").contains("No key saved yet.");

        app.press("Appearance").settle().press("Dark").settle();
        assertThat(app.state().prefs().appearance()).isEqualTo(Prefs.Appearance.DARK);
        assertThat(saved.getLast().appearance()).isEqualTo(Prefs.Appearance.DARK);
        var darkPage = String.format("#%08X", Theme.dark().background().argb());
        assertThat(app.dump()).contains("background=" + darkPage);

        app.send(new Settings.Pick(Settings.Section.AGENT)).settle();
        app.send(new Settings.PatternDraft("mvn test")).send(new Settings.AddPattern()).settle();
        assertThat(app.state().prefs().agent().allowedCommands()).containsExactly("mvn test");
        assertThat(port.options.allowedCommands()).containsExactly("mvn test");
        app.send(new Settings.RemovePattern("mvn test")).settle();
        assertThat(port.options.allowedCommands()).isEmpty();

        app.send(new Settings.Pick(Settings.Section.MODEL)).settle();
        app.send(new Settings.KeyDraft("sk-ant-api03-secret-key-9876")).send(new Settings.ModelName("claude-opus-5-5"))
                .send(new Settings.SaveModel()).settle();
        assertThat(port.settings.apiKey()).isEqualTo("sk-ant-api03-secret-key-9876");
        assertThat(port.settings.model()).isEqualTo("claude-opus-5-5");
        assertThat(app.state().harness().ready()).isTrue();
        assertThat(app.dump()).contains("sk-ant-…9876").doesNotContain("secret-key");

        app.send(new Settings.Pick(Settings.Section.EDITOR)).settle().press("Tabs").settle();
        assertThat(app.state().prefs().indent()).isEqualTo(Indent.TABS);
        app.press("Appearance").settle().press("16").settle();
        app.key("escape").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle().press("A.java").settle();
        assertThat(app.dump()).contains("size=16");
        assertThat(app.state().doc().orElseThrow().indent()).isEqualTo(Indent.TABS); // no indented line: the default
    }

    @Example
    void newFilesAndSessionsTakeTheDefaults() {
        var prefs = Prefs.DEFAULT.indent(Indent.TABS).defaultMode(Session.Mode.PLAN);
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new Recording());
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();
        assertThat(app.state().harness().session().mode()).isEqualTo(Session.Mode.PLAN);
        app.key("mod-n").settle();
        assertThat(app.state().harness().session().mode()).isEqualTo(Session.Mode.PLAN);
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle().key("mod-n").settle();
        assertThat(app.state().doc().orElseThrow().indent()).isEqualTo(Indent.TABS);
    }

    /** A dragged panel is never narrower than its least width nor wider than its most; well below the least it closes. */
    @Property
    void aDraggedPanelFitsOrCloses(@ForAll @net.jqwik.api.constraints.FloatRange(min = -500, max = 1500) float wanted) {
        var fit = Prefs.fit(wanted, Prefs.PANEL_MIN, Prefs.PANEL_MAX);
        assertThat(fit.isEmpty()).isEqualTo(wanted < Prefs.PANEL_MIN * Prefs.CLOSE_BELOW);
        fit.ifPresent(w -> assertThat(w).isBetween(Prefs.PANEL_MIN, Prefs.PANEL_MAX));
    }

    /** Asking for more never gives less: a wider drag gives a panel at least as wide. */
    @Property
    void aWiderDragNeverGivesANarrowerPanel(@ForAll @net.jqwik.api.constraints.FloatRange(min = 0, max = 1000) float a,
                                             @ForAll @net.jqwik.api.constraints.FloatRange(min = 0, max = 500) float more) {
        int first = Prefs.fit(a, Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).orElse(0);
        int second = Prefs.fit(a + more, Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX).orElse(0);
        assertThat(second).isGreaterThanOrEqualTo(first);
    }
}
