package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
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
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The composer's model menu: its laws, and the menu opened in a headless window with many models. */
class ModelMenuTest {

    // ---- laws ---------------------------------------------------------------------------------

    @Provide
    Arbitrary<Catalog.Entry> entry() {
        var id = Arbitraries.of("claude-opus", "gpt-5", "o3-mini", "qwen3-coder", "qwen-flash", "glm-4.6", "kimi-k2",
                "deepseek-v3", "mistral-large", "gemini-2.5", "grok-code", "big-pickle", "x/claude-sonnet", "free-model")
                .flatMap(base -> Arbitraries.integers().between(0, 9).map(n -> base + "-" + n));
        var name = Arbitraries.of("", "Model", "Qwen Flash", "Big Free One");
        return Combinators.combine(id, name, Arbitraries.integers().between(0, 2_000_000),
                Arbitraries.of(Catalog.Api.class)).as((i, n, c, a) -> new Catalog.Entry(i, n, c, a, ""));
    }

    @Provide
    Arbitrary<List<Catalog.Entry>> entries() {
        return entry().list().ofMaxSize(30).map(list -> {
            var seen = new HashSet<String>();
            return list.stream().filter(e -> seen.add(e.id())).toList();
        });
    }

    @Provide
    Arbitrary<List<String>> ids() {
        return Arbitraries.of("claude-opus-1", "gpt-5-2", "qwen-flash-3", "kimi-k2-4", "zzz").list().ofMaxSize(6);
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.of("", " ", "qwen", "QWEN flash", "free", "claude 1", "nothing at all", "o3");
    }

    @Property
    void filteringKeepsTheUsableModelsThatHoldEveryWordInTheirOrder(@ForAll("entries") List<Catalog.Entry> entries,
                                                                   @ForAll("typed") String typed) {
        var out = ModelMenu.filter(entries, typed);
        var words = typed.strip().toLowerCase().split("\\s+");
        assertThat(out).allSatisfy(e -> {
            assertThat(e.usable()).isTrue();
            for (var w : words) {
                assertThat((e.id() + " " + e.name()).toLowerCase()).contains(w);
            }
        });
        var expected = entries.stream().filter(Catalog.Entry::usable).filter(out::contains).toList();
        assertThat(out).containsExactlyElementsOf(expected); // a subsequence of the service's order
        assertThat(ModelMenu.filter(out, typed)).isEqualTo(out); // filtering again changes nothing
    }

    @Property
    void noWordsKeepsEveryUsableModel(@ForAll("entries") List<Catalog.Entry> entries) {
        assertThat(ModelMenu.filter(entries, "  ")).containsExactlyElementsOf(
                entries.stream().filter(Catalog.Entry::usable).toList());
    }

    @Property
    void everyModelIsInOneFamilyGroupOutsideRecentInTheServicesOrder(@ForAll("entries") List<Catalog.Entry> entries,
                                                                    @ForAll("typed") String typed,
                                                                    @ForAll("ids") List<String> recent) {
        var groups = ModelMenu.groups(entries, typed, recent);
        var family = groups.stream().filter(g -> !g.recent()).toList();
        var all = family.stream().flatMap(g -> g.entries().stream()).toList();
        assertThat(all).containsExactlyInAnyOrderElementsOf(ModelMenu.filter(entries, typed));
        for (var g : family) {
            assertThat(g.entries()).isNotEmpty().allSatisfy(e -> assertThat(ModelMenu.family(e)).isEqualTo(g.title()));
            var inOrder = ModelMenu.filter(entries, typed).stream().filter(g.entries()::contains).toList();
            assertThat(g.entries()).containsExactlyElementsOf(inOrder);
        }
        assertThat(family.stream().map(ModelMenu.Group::title)).doesNotHaveDuplicates();
        if (!family.isEmpty() && family.getLast().title().equals(ModelMenu.OTHER)) {
            assertThat(family.stream().filter(g -> g.title().equals(ModelMenu.OTHER))).hasSize(1);
        }
    }

    @Property
    void theRecentGroupIsFirstBoundedAndInTheRecentOrder(@ForAll("entries") List<Catalog.Entry> entries,
                                                        @ForAll("ids") List<String> recent) {
        var groups = ModelMenu.groups(entries, "", recent);
        var first = groups.stream().findFirst().filter(ModelMenu.Group::recent);
        assertThat(groups.stream().filter(ModelMenu.Group::recent)).hasSizeLessThanOrEqualTo(1);
        first.ifPresent(g -> {
            assertThat(g.title()).isEqualTo(ModelMenu.RECENT_TITLE);
            assertThat(g.entries()).hasSizeLessThanOrEqualTo(ModelMenu.RECENT).doesNotHaveDuplicates();
            var ids = g.entries().stream().map(Catalog.Entry::id).toList();
            assertThat(recent).containsSubsequence(ids);
            assertThat(ModelMenu.filter(entries, "")).containsAll(g.entries());
        });
        assertThat(ModelMenu.groups(entries, "x", recent).stream().filter(ModelMenu.Group::recent)).isEmpty();
    }

    @Property
    void rememberingPutsTheModelFirstWithoutRepeatsAndBounded(@ForAll("ids") List<String> recent,
                                                             @ForAll("ids") List<String> then) {
        var list = List.<String>of();
        for (var id : recent) {
            list = ModelMenu.remember(list, id);
        }
        for (var id : then) {
            var next = ModelMenu.remember(list, id);
            assertThat(next).startsWith(id).doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(ModelMenu.RECENT);
            assertThat(list.stream().filter(x -> !x.equals(id)).toList()).containsSubsequence(
                    next.stream().skip(1).toList());
            list = next;
        }
    }

    @Property
    void theChosenRowStaysInRangeAndMovingBackUndoes(@ForAll @IntRange(min = 1, max = 40) int size,
                                                   @ForAll @IntRange(min = 0, max = 39) int at,
                                                   @ForAll @IntRange(min = -50, max = 50) int delta) {
        int from = at % size;
        int to = ModelMenu.move(from, delta, size);
        assertThat(to).isBetween(0, size - 1);
        assertThat(ModelMenu.move(to, -delta, size)).isEqualTo(from);
        assertThat(ModelMenu.move(0, delta, 0)).isZero();
    }

    @Property
    void theChosenLineIsAlwaysDrawnInTheFirstOnesOfTheWindow(@ForAll("entries") List<Catalog.Entry> entries,
                                                            @ForAll @IntRange(min = 2, max = 12) int visible,
                                                            @ForAll @IntRange(min = 0, max = 40) int pick) {
        var lines = ModelMenu.lines(ModelMenu.groups(entries, "", List.of()));
        long models = lines.stream().filter(l -> l instanceof ModelMenu.Row).count();
        if (models == 0) {
            return;
        }
        int selected = (int) (pick % models);
        int line = ModelMenu.lineOf(lines, selected);
        assertThat(lines.get(line)).isInstanceOf(ModelMenu.Row.class);
        int first = ModelMenu.from(lines, line, visible);
        assertThat(first).isBetween(0, line);
        assertThat(line - first).isLessThan(visible + 1);
        if (line < visible) {
            assertThat(first).isZero(); // the list opens at its top
        }
    }

    @Example
    void familiesAreReadFromTheIdAfterAnyVendorSlash() {
        assertThat(ModelMenu.family(entry("claude-opus-4"))).isEqualTo("Claude");
        assertThat(ModelMenu.family(entry("anthropic/claude-sonnet-4"))).isEqualTo("Claude");
        assertThat(ModelMenu.family(entry("gpt-5-codex"))).isEqualTo("GPT");
        assertThat(ModelMenu.family(entry("o3-mini"))).isEqualTo("GPT");
        assertThat(ModelMenu.family(entry("deepseek-v3.2"))).isEqualTo("DeepSeek");
        assertThat(ModelMenu.family(entry("qwen3-coder"))).isEqualTo("Qwen");
        assertThat(ModelMenu.family(entry("glm-4.6"))).isEqualTo("GLM");
        assertThat(ModelMenu.family(entry("kimi-k2"))).isEqualTo("Kimi");
        assertThat(ModelMenu.family(entry("mistral-large"))).isEqualTo("Mistral");
        assertThat(ModelMenu.family(entry("big-pickle"))).isEqualTo("Other");
        assertThat(ModelMenu.family(entry("o3x"))).isEqualTo("Other");
    }

    @Example
    void aModelIsFreeWhenItsIdOrNameSaysSo() {
        assertThat(ModelMenu.free(entry("grok-code-free"))).isTrue();
        assertThat(ModelMenu.free(new Catalog.Entry("x", "Big Free One", 0, Catalog.Api.CHAT, ""))).isTrue();
        assertThat(ModelMenu.free(entry("freedom-1"))).isFalse();
        assertThat(ModelMenu.free(entry("gpt-5"))).isFalse();
    }

    @Example
    void effortsAreTheLevelsTheBackendHas() {
        assertThat(ModelMenu.efforts(AgentSettings.Provider.OPENAI)).containsExactly(AgentSettings.Effort.LOW,
                AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH);
        var four = new AgentSettings.Effort[] {AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM,
                AgentSettings.Effort.HIGH, AgentSettings.Effort.EXTRA};
        assertThat(ModelMenu.efforts(AgentSettings.Provider.ANTHROPIC)).containsExactly(four);
        assertThat(ModelMenu.efforts(AgentSettings.Provider.CODEX)).containsExactly(four);
        assertThat(ModelMenu.effortLabel(AgentSettings.Effort.EXTRA)).isEqualTo("X-High");
        assertThat(ModelMenu.effortLabel(AgentSettings.Effort.MAX)).isEqualTo("Max");
    }

    @Example
    void aServiceThatPicksTheApiPerModelGoesByTheCatalogAndTheRestOnlyChangeModel() {
        var zen = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "gpt-5", "https://opencode.ai/zen/v1");
        var claude = new Catalog.Entry("claude-x", "Claude X", 0, Catalog.Api.MESSAGES, "https://opencode.ai/zen");
        assertThat(ModelMenu.use(zen, claude).provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
        var codex = new AgentSettings(AgentSettings.Provider.CODEX, "", "", "");
        var used = ModelMenu.use(codex, new Catalog.Entry("gpt-5-codex", "", 0, Catalog.Api.CHAT, ""));
        assertThat(used.provider()).isEqualTo(AgentSettings.Provider.CODEX);
        assertThat(used.model()).isEqualTo("gpt-5-codex");
    }

    @Example
    void backendsAreTheOnesWithAKeyThenTheCurrentOneOncePerHost() {
        var s = new AgentSettings(AgentSettings.Provider.OPENAI, "zen-key", "gpt-5", "https://opencode.ai/zen/v1")
                .withAddress(AgentSettings.Provider.OPENAI, "https://openrouter.ai/api/v1").withKey("or-key")
                .withAddress(AgentSettings.Provider.OPENAI, "https://opencode.ai/zen/v1");
        var all = ModelMenu.backends(s, false, false);
        assertThat(all).extracting(ModelMenu.Backend::name).containsExactly("OpenRouter", "OpenCode Zen");
        assertThat(ModelMenu.backends(s, true, true)).extracting(ModelMenu.Backend::name)
                .containsExactly("OpenRouter", "OpenCode Zen", "Codex", "Claude Code");
        assertThat(all.stream().map(ModelMenu.Backend::host)).doesNotHaveDuplicates();
        assertThat(ModelMenu.current(all, s).name()).isEqualTo("OpenCode Zen");
        var custom = new AgentSettings(AgentSettings.Provider.OPENAI, "", "m", "http://localhost:9999/v1");
        assertThat(ModelMenu.backends(custom, false, false)).extracting(ModelMenu.Backend::host).contains("localhost:9999");
    }

    private static Catalog.Entry entry(String id) {
        return new Catalog.Entry(id, "", 0, Catalog.Api.CHAT, "");
    }

    // ---- the menu in a window ------------------------------------------------------------------

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("model-menu");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** An agent that lists {@link #catalog} for any service, keeping the settings it is given. */
    static final class Fake implements AgentPort {
        List<Catalog.Entry> catalog = List.of();
        final List<AgentSettings> configured = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        boolean codex;
        AgentSettings settings = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://opencode.ai/zen/v1");

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
        }

        @Override
        public void stop(String session) {
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public String model() {
            return settings.model();
        }

        @Override
        public AgentSettings settings() {
            return settings;
        }

        @Override
        public void configure(AgentSettings s, lotus.agent.scope.AgentOptions o) {
            configured.add(s);
            settings = s;
        }

        @Override
        public boolean canUseCodex() {
            return codex;
        }

        @Override
        public String saveKey(String key) {
            return settings.model();
        }

        @Override
        public List<Catalog.Entry> models(AgentSettings s) throws IOException {
            asked.add(s.host());
            if (catalog.isEmpty()) {
                throw new IOException("offline");
            }
            return catalog;
        }
    }

    /** Thirty models as OpenCode Zen lists them: several families, some free, contexts from 128K to 1M. */
    static List<Catalog.Entry> zen() {
        var out = new ArrayList<Catalog.Entry>();
        out.add(new Catalog.Entry("gpt-a", "GPT A", 400_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("claude-opus-4-5", "Claude Opus 4.5", 200_000, Catalog.Api.MESSAGES, ""));
        out.add(new Catalog.Entry("claude-sonnet-4-5", "Claude Sonnet 4.5", 1_000_000, Catalog.Api.MESSAGES, ""));
        out.add(new Catalog.Entry("claude-haiku-4-5", "Claude Haiku 4.5", 200_000, Catalog.Api.MESSAGES, ""));
        out.add(new Catalog.Entry("gpt-5", "GPT 5", 400_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("gpt-5-codex", "GPT 5 Codex", 400_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("gpt-5-nano", "GPT 5 Nano", 400_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("gemini-3-pro", "Gemini 3 Pro", 1_000_000, Catalog.Api.OTHER, ""));
        out.add(new Catalog.Entry("grok-code", "Grok Code Fast 1", 256_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("grok-code-free", "Grok Code Fast 1 Free", 256_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("deepseek-v3-2", "DeepSeek V3.2", 128_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("deepseek-r1", "DeepSeek R1", 128_000, Catalog.Api.CHAT, ""));
        for (var q : List.of("qwen3-coder", "qwen3-max", "qwen3-flash", "qwen3-plus", "qwen3-vl", "qwen3-next",
                "qwen-flash-free")) {
            out.add(new Catalog.Entry(q, q.replace("qwen3-", "Qwen3 ").replace("-free", " Free"), 262_000,
                    Catalog.Api.CHAT, ""));
        }
        out.add(new Catalog.Entry("glm-4-6", "GLM 4.6", 200_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("glm-4-5-air", "GLM 4.5 Air", 128_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("kimi-k2", "Kimi K2", 256_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("kimi-k2-thinking", "Kimi K2 Thinking", 256_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("mistral-large", "Mistral Large", 128_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("devstral", "Devstral", 128_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("big-pickle", "Big Pickle", 200_000, Catalog.Api.CHAT, ""));
        out.add(new Catalog.Entry("minimax-m2", "MiniMax M2", 200_000, Catalog.Api.CHAT, ""));
        return out;
    }

    final List<Prefs> saved = new ArrayList<>();

    Headless<Pad.Model, Pad.Msg> app(Fake port, Theme theme, int height) {
        var shell = new Pad.Shell() {
            @Override
            public void reveal(Path file) {
            }

            @Override
            public void trash(Path file) {
            }

            @Override
            public void copy(String text) {
            }
        };
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, port, saved::add, Pad.Watcher.NONE, shell, List::of);
        return Headless.start(Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, height), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private Headless<Pad.Model, Pad.Msg> opened(Fake port) {
        var app = app(port, Theme.light(), 900);
        app.clickOn("gpt-a").settle();
        return app;
    }

    private static List<Rect> find(LayoutBox<?> box, String label, List<Rect> found) {
        if (box.content() instanceof lotus.api.Node.Text<?> t && t.content().equals(label)) {
            found.add(box.bounds());
        }
        for (var c : box.children()) {
            find(c, label, found);
        }
        return found;
    }

    private static Rect where(Headless<Pad.Model, Pad.Msg> app, String label) {
        var found = find(app.measured().root(), label, new ArrayList<>());
        if (found.isEmpty()) {
            throw new AssertionError("no text " + label + "\n" + app.dump());
        }
        return found.getFirst();
    }

    private static boolean shows(Headless<Pad.Model, Pad.Msg> app, String label) {
        return !find(app.measured().root(), label, new ArrayList<>()).isEmpty();
    }

    @Example
    void thirtyModelsMakeAMenuNoTallerThanItsCapAndInsideTheWindow() {
        for (int height : new int[] {900, 600, 400}) {
            var port = new Fake();
            port.catalog = zen();
            var app = app(port, Theme.light(), height);
            app.clickOn("gpt-a").settle();
            var top = where(app, "Search models…").y();
            var bottom = where(app, "Other services and keys…").bottom();
            float cap = Math.max(ModelMenu.MIN_HEIGHT, Math.min(ModelMenu.MAX_HEIGHT, height * ModelMenu.WINDOW_SHARE));
            assertThat(bottom - top).as("height " + height).isLessThanOrEqualTo(cap);
            assertThat(bottom).isLessThanOrEqualTo(height);
            assertThat(top).isGreaterThanOrEqualTo(0);
        }
    }

    @Example
    void everyModelHasOneLineWithItsContextAndFamiliesHaveHeadings() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        assertThat(shows(app, "Claude")).isTrue();
        assertThat(shows(app, "Claude Opus 4.5")).isTrue();
        assertThat(shows(app, "200K")).isTrue();
        assertThat(shows(app, "Free")).isTrue(); // the tag of the models whose name says so
        var first = where(app, "GPT A");
        var second = where(app, "Claude Opus 4.5");
        assertThat(Math.abs(where(app, "Claude Sonnet 4.5").y() - second.y())).isLessThan(40); // lines, not two-line rows
        assertThat(app.dump()).doesNotContain("K context");
    }

    @Example
    void theWheelScrollsTheListInsideTheMenu() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        var at = where(app, "Claude Opus 4.5");
        var before = where(app, "DeepSeek R1").y();
        app.scroll(at.x(), at.y(), 120).idle();
        assertThat(where(app, "DeepSeek R1").y()).isLessThan(before - 50);
        assertThat(app.state().menu()).isPresent();
    }

    @Example
    void typingNarrowsTheRowsToTheModelsWithEveryWordAndEnterPicks() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        app.type("qwen flash").settle();
        assertThat(shows(app, "Qwen3 flash")).isTrue();
        assertThat(shows(app, "Qwen3 flash Free") || shows(app, "qwen-flash-free") || shows(app, "Qwen3 flash")).isTrue();
        assertThat(shows(app, "Claude Opus 4.5")).isFalse();
        assertThat(shows(app, "Qwen3 coder")).isFalse();
        assertThat(app.state().menu()).isPresent();
        app.key("enter").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(port.configured).hasSize(1);
        assertThat(port.configured.getLast().model()).isEqualTo("qwen3-flash");
        assertThat(app.state().harness().model()).isEqualTo("qwen3-flash");
    }

    @Example
    void theArrowsMoveTheChosenRowAndEnterTakesIt() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        app.type("claude").settle();
        app.key("down").settle();
        app.key("enter").settle();
        assertThat(port.configured.getLast().model()).isEqualTo("claude-sonnet-4-5");
        assertThat(port.configured.getLast().provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
        var other = new Fake();
        other.catalog = zen();
        var again = opened(other);
        again.type("claude").settle();
        again.key("up").key("enter").settle(); // wraps to the last
        assertThat(other.configured.getLast().model()).isEqualTo("claude-haiku-4-5");
    }

    @Example
    void escapeClosesAndChangesNothing() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        app.type("qwen").key("escape").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(port.configured).isEmpty();
        app.type("hello").settle();
        assertThat(app.state().harness().draft()).isEqualTo("hello"); // the composer has the keys again
    }

    @Example
    void aClickOnARowPicksAndAClickOnThePanelsEdgeDoesNot() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        var title = where(app, "Effort");
        app.click(title.x() + 2, title.y() + 2).settle(); // the effort label is no button
        assertThat(app.state().menu()).isPresent();
        app.clickOn("Claude Opus 4.5").settle();
        assertThat(port.configured.getLast().model()).isEqualTo("claude-opus-4-5");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void theSearchFieldKeepsItsWidthWhileTyping() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        float empty = widthOf(app.dump(), "model-search");
        app.type("qwen flash").settle();
        assertThat(widthOf(app.dump(), "model-search")).isGreaterThan(100).isGreaterThanOrEqualTo(empty);
        var palette = app(new Fake(), Theme.light(), 900);
        palette.send(new Palette.Show()).type("some command").settle();
        assertThat(widthOf(palette.dump(), "palette-text")).isGreaterThan(100);
    }

    /** The width of the editor keyed {@code key} in a tree dump. */
    private static float widthOf(String dump, String key) {
        var m = java.util.regex.Pattern.compile("key=" + key + " editor [^\\[]*\\[[-0-9.]+,[-0-9.]+ ([0-9.]+)x").matcher(dump);
        if (!m.find()) {
            throw new AssertionError("no editor " + key);
        }
        return Float.parseFloat(m.group(1));
    }

    @Example
    void theEffortIsOneRowOfChoicesThatChangesItAndKeepsTheMenuOpen() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        assertThat(shows(app, "Low")).isTrue();
        assertThat(shows(app, "Medium")).isTrue();
        assertThat(shows(app, "High")).isTrue();
        assertThat(shows(app, "X-High")).isFalse(); // OpenAI-compatible reasoning has no level above high
        app.clickOn("High").settle();
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH);
        assertThat(app.state().harness().effort()).isEqualTo(AgentSettings.Effort.HIGH);
        assertThat(app.state().menu()).isPresent();
        port.settings = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "k", "claude-sonnet-5-5", "");
        var claude = app(port, Theme.light(), 900);
        claude.clickOn("Sonnet 5.5").settle();
        assertThat(shows(claude, "X-High")).isTrue();
        claude.clickOn("X-High").settle();
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.EXTRA);
    }

    /**
     * A model that lists six efforts shows all six, each inside the menu and none cut; the one the model refuses
     * is replaced by the highest it takes below when another model is picked.
     */
    @Example
    void theEffortsAModelListsAreAllShownInsideTheMenuAndFitTheNextModel() {
        var all = List.of(AgentSettings.Effort.values());
        var port = new Fake();
        port.catalog = List.of(new Catalog.Entry("gpt-a", "GPT A", 0, Catalog.Api.CHAT, "", all),
                new Catalog.Entry("gpt-b", "GPT B", 0, Catalog.Api.CHAT, "",
                        List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH)));
        port.settings = port.settings.withEffort(AgentSettings.Effort.ULTRA);
        var app = app(port, Theme.light(), 900);
        app.clickOn("gpt-a").settle();
        float edge = where(app, "Search models…").x() + ModelMenu.WIDTH;
        for (var label : List.of("Low", "Medium", "High", "X-High", "Max", "Ultra")) {
            assertThat(where(app, label).right()).as(label).isLessThan(edge - 4);
        }
        app.clickOn("GPT B").settle();
        assertThat(port.configured.getLast().model()).isEqualTo("gpt-b");
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH);
    }

    @Example
    void theLastThreePickedModelsComeFirstAndAreKept() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        for (var name : List.of("deepseek r1", "kimi k2", "glm 4.6", "mistral large")) {
            if (app.state().menu().isEmpty()) {
                app.clickOn(shownModel(port)).settle();
            }
            app.type(name).key("enter").settle();
        }
        assertThat(app.state().prefs().recentModels()).containsExactly("mistral-large", "glm-4-6", "kimi-k2");
        assertThat(saved.getLast().recentModels()).containsExactly("mistral-large", "glm-4-6", "kimi-k2");
        app.clickOn(shownModel(port)).settle();
        assertThat(shows(app, "Recent")).isTrue();
        assertThat(find(app.measured().root(), "GLM 4.6", new ArrayList<>())).hasSize(2); // recent and in its family
    }

    private static String shownModel(Fake port) {
        return zen().stream().filter(e -> e.id().equals(port.settings.model())).map(Catalog.Entry::name).findFirst()
                .orElse(port.settings.model());
    }

    @Example
    void theCurrentModelHasACheck() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        var dump = app.dump();
        assertThat(dump).contains("GPT A");
        assertThat(dump.lines().filter(l -> l.contains("check")).count()).isGreaterThanOrEqualTo(1);
    }

    @Example
    void backendsAreSwitchedAtTheTopAndNothingChangesUntilAModelIsPicked() {
        var port = new Fake();
        port.catalog = zen();
        port.settings = port.settings.withAddress(AgentSettings.Provider.OPENAI, "https://openrouter.ai/api/v1")
                .withKey("or-key").withAddress(AgentSettings.Provider.OPENAI, "https://opencode.ai/zen/v1");
        var app = opened(port);
        assertThat(shows(app, "OpenRouter")).isTrue();
        assertThat(shows(app, "OpenCode Zen")).isTrue();
        app.clickOn("OpenRouter").settle();
        assertThat(port.asked).contains("openrouter.ai");
        assertThat(port.configured).isEmpty();
        assertThat(app.state().menu()).isPresent();
        app.type("deepseek r1").key("enter").settle();
        assertThat(port.configured.getLast().host()).isEqualTo("openrouter.ai");
        assertThat(port.configured.getLast().apiKey()).isEqualTo("or-key");
        assertThat(port.configured.getLast().model()).isEqualTo("deepseek-r1");
        assertThat(app.state().harness().layout().chat().backend()).isEqualTo("OpenRouter");
    }

    @Example
    void whenTheServiceCannotListTheMenuSaysSoAndKeepsTheCurrentModel() {
        var app = opened(new Fake());
        assertThat(app.dump()).contains("Could not list the service's models").contains("offline");
        assertThat(shows(app, "gpt-a")).isTrue();
        assertThat(shows(app, "Other services and keys…")).isTrue();
    }

    @Example
    void theFooterOpensSettings() {
        var port = new Fake();
        port.catalog = zen();
        var app = opened(port);
        app.clickOn("Other services and keys…").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(app.state().harness().dialog()).isPresent();
    }
}
