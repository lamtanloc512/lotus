package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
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

/** The composer's model menu: its laws, and the menu opened in a headless window over several providers. */
class ModelMenuTest {

    // ---- laws ---------------------------------------------------------------------------------

    private static final ModelMenu.Backend A = new ModelMenu.Backend("Anthropic", AgentSettings.Provider.ANTHROPIC, "");
    private static final ModelMenu.Backend Z = new ModelMenu.Backend("OpenCode Zen", AgentSettings.Provider.OPENAI,
            "https://opencode.ai/zen/v1");
    private static final ModelMenu.Backend X = new ModelMenu.Backend("Codex", AgentSettings.Provider.CODEX, "");
    private static final List<ModelMenu.Backend> PROVIDERS = List.of(A, Z, X);

    @Provide
    Arbitrary<Catalog.Entry> entry() {
        var id = Arbitraries.of("claude-opus", "gpt-5", "o3-mini", "qwen3-coder", "glm-4.6", "kimi-k2", "deepseek-v3",
                "gemini-2.5", "grok-code-free", "big-pickle", "x/claude-sonnet", "free-model")
                .flatMap(base -> Arbitraries.integers().between(0, 5).map(n -> base + "-" + n));
        var name = Arbitraries.of("", "Model", "Qwen Flash", "Big Free One", "GPT 5 Pro");
        return Combinators.combine(id, name, Arbitraries.integers().between(0, 2_000_000),
                Arbitraries.of(Catalog.Api.class)).as((i, n, c, a) -> new Catalog.Entry(i, n, c, a, ""));
    }

    /** Three providers, each with its own models, one of them perhaps still asked or failed. */
    @Provide
    Arbitrary<List<ModelMenu.Listing>> listings() {
        var one = Combinators.combine(entry().list().ofMaxSize(8), Arbitraries.of(0, 0, 0, 1, 2)).as((entries, state) -> {
            var seen = new HashSet<String>();
            return new Object[] {entries.stream().filter(e -> seen.add(e.id())).toList(), state};
        });
        return Combinators.combine(one, one, one).as((a, z, x) -> {
            var all = List.of(a, z, x);
            var out = new ArrayList<ModelMenu.Listing>();
            for (int i = 0; i < 3; i++) {
                @SuppressWarnings("unchecked")
                var entries = (List<Catalog.Entry>) all.get(i)[0];
                int state = (int) all.get(i)[1];
                out.add(new ModelMenu.Listing(PROVIDERS.get(i), entries, state == 1, state == 2 ? "HTTP 401" : ""));
            }
            return List.copyOf(out);
        });
    }

    @Provide
    Arbitrary<List<String>> stored() {
        var ids = Arbitraries.of("claude-opus-1", "gpt-5-2", "kimi-k2-3", "glm-4.6-4", "zzz", "free-model-0", "o3-mini-5");
        var keys = Arbitraries.of(A, Z, X).flatMap(b -> ids.map(id -> ModelMenu.key(b.host(), id)));
        return Arbitraries.oneOf(ids, keys).list().ofMaxSize(8);
    }

    @Provide
    Arbitrary<ModelPicks> picks() {
        return Combinators.combine(stored(), stored()).as(ModelPicks::new);
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.of("", " ", "qwen", "QWEN flash", "free", "claude 1", "nothing at all", "o3", "gpt5", "zen",
                "anthropic opus", "codex 5", "k2-");
    }

    private static List<ModelMenu.Section> sections(List<ModelMenu.Listing> l, String typed, ModelPicks picks,
                                                    List<String> recent, Set<String> folded, boolean managing) {
        return ModelMenu.sections(l, ModelMenu.Query.of(typed), picks, recent, "none|none", folded, managing);
    }

    private static String compactRef(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    @Property
    void aSearchKeepsExactlyTheModelsWhoseProviderIdAndNameHoldEveryWord(@ForAll("listings") List<ModelMenu.Listing> l,
                                                                         @ForAll("typed") String typed) {
        var words = typed.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        var expected = new ArrayList<String>();
        for (var listing : l) {
            for (var e : listing.entries()) {
                var text = compactRef(listing.backend().name() + " " + e.id() + " " + e.name());
                boolean all = java.util.Arrays.stream(words).allMatch(w -> w.isEmpty() || text.contains(w));
                if (e.usable() && all) {
                    expected.add(ModelMenu.key(listing.backend().host(), e.id()));
                }
            }
        }
        var rows = ModelMenu.rows(sections(l, typed, ModelPicks.NONE, List.of(), Set.of(), false)).stream()
                .map(ModelMenu.Model::key).toList();
        assertThat(rows).containsExactlyInAnyOrderElementsOf(expected);
        // adding a word never adds a model
        var narrower = ModelMenu.rows(sections(l, typed + " pro", ModelPicks.NONE, List.of(), Set.of(), false)).stream()
                .map(ModelMenu.Model::key).toList();
        assertThat(rows).containsAll(narrower);
    }

    @Property
    void everyModelIsInExactlyOneSectionAndProvidersKeepTheirOrder(@ForAll("listings") List<ModelMenu.Listing> l,
                                                                   @ForAll("typed") String typed,
                                                                   @ForAll("picks") ModelPicks picks,
                                                                   @ForAll("stored") List<String> recent) {
        var sections = sections(l, typed, picks, recent, Set.of(), false);
        var rows = ModelMenu.rows(sections).stream().map(ModelMenu.Model::key).toList();
        assertThat(rows).doesNotHaveDuplicates();
        var visible = l.stream().flatMap(x -> x.entries().stream().map(e -> new ModelMenu.Model(x.backend(), e)))
                .filter(ModelMenu.Query.of(typed)::matches).filter(m -> m.entry().usable())
                .filter(m -> !picks.hidden(m.key())).map(ModelMenu.Model::key).toList();
        assertThat(rows).containsExactlyInAnyOrderElementsOf(visible);
        var providers = sections.stream().filter(s -> s.kind() == ModelMenu.Kind.PROVIDER).map(ModelMenu.Section::id).toList();
        if (!providers.isEmpty()) {
            assertThat(PROVIDERS.stream().map(ModelMenu.Backend::host).toList()).containsSubsequence(providers);
        }
        for (var s : sections) {
            if (s.kind() == ModelMenu.Kind.PROVIDER) {
                assertThat(s.models()).allSatisfy(m -> assertThat(m.backend().host()).isEqualTo(s.id()));
            }
            if (s.kind() == ModelMenu.Kind.FREE) {
                assertThat(s.models()).allSatisfy(m -> assertThat(m.free()).isTrue());
            }
        }
        assertThat(sections.stream().map(ModelMenu.Section::id)).doesNotHaveDuplicates();
        if (sections.stream().anyMatch(s -> s.kind() == ModelMenu.Kind.FREE)) {
            assertThat(sections.getLast().kind()).isEqualTo(ModelMenu.Kind.FREE);
        }
    }

    @Property
    void favouritesAndRecentLeadOnlyWhileNothingIsTypedAreBoundedAndDoNotOverlap(@ForAll("listings") List<ModelMenu.Listing> l,
                                                                                  @ForAll("typed") String typed,
                                                                                  @ForAll("picks") ModelPicks picks,
                                                                                  @ForAll("stored") List<String> recent) {
        var sections = sections(l, typed, picks, recent, Set.of(), false);
        var leading = sections.stream().filter(s -> s.kind() == ModelMenu.Kind.FAVOURITES || s.kind() == ModelMenu.Kind.RECENT).toList();
        if (!typed.isBlank()) {
            assertThat(leading).isEmpty();
            return;
        }
        var favourites = sections.stream().filter(s -> s.kind() == ModelMenu.Kind.FAVOURITES).findFirst();
        var latest = sections.stream().filter(s -> s.kind() == ModelMenu.Kind.RECENT).findFirst();
        assertThat(sections.subList(0, leading.size())).isEqualTo(leading); // they come first
        favourites.ifPresent(s -> {
            assertThat(s.models()).hasSizeLessThanOrEqualTo(ModelPicks.FAVOURITES_MAX);
            var keys = s.models().stream().map(ModelMenu.Model::key).toList();
            assertThat(picks.favourites()).containsSubsequence(keys); // in the order they were starred
        });
        latest.ifPresent(s -> {
            assertThat(s.models()).hasSizeLessThanOrEqualTo(ModelMenu.RECENT);
            favourites.ifPresent(f -> assertThat(f.models()).doesNotContainAnyElementsOf(s.models()));
        });
        assertThat(sections.stream().filter(s -> s.kind() == ModelMenu.Kind.FAVOURITES)).hasSizeLessThanOrEqualTo(1);
    }

    @Property
    void foldingAProviderHidesExactlyItsRowsAndNeverWhileSearching(@ForAll("listings") List<ModelMenu.Listing> l,
                                                                    @ForAll("typed") String typed,
                                                                    @ForAll("picks") ModelPicks picks,
                                                                    @ForAll("stored") List<String> recent,
                                                                    @ForAll @IntRange(min = 0, max = 2) int which) {
        var host = PROVIDERS.get(which).host();
        var open = ModelMenu.rows(sections(l, typed, picks, recent, Set.of(), false)).stream().map(ModelMenu.Model::key).toList();
        var shut = ModelMenu.rows(sections(l, typed, picks, recent, Set.of(host), false)).stream().map(ModelMenu.Model::key).toList();
        if (!typed.isBlank()) {
            assertThat(shut).isEqualTo(open);
            return;
        }
        var theirs = sections(l, typed, picks, recent, Set.of(), false).stream()
                .filter(s -> s.kind() == ModelMenu.Kind.PROVIDER && s.id().equals(host)).flatMap(s -> s.models().stream())
                .map(ModelMenu.Model::key).toList();
        assertThat(shut).containsExactlyElementsOf(open.stream().filter(k -> !theirs.contains(k)).toList());
    }

    @Property
    void theRunningModelIsAlwaysListedEvenWhenHidden(@ForAll("listings") List<ModelMenu.Listing> l) {
        var all = l.stream().flatMap(x -> x.entries().stream().filter(Catalog.Entry::usable)
                .map(e -> new ModelMenu.Model(x.backend(), e))).toList();
        if (all.isEmpty()) {
            return;
        }
        var running = all.getFirst();
        var hidden = new ModelPicks(List.of(), all.stream().map(ModelMenu.Model::key).toList());
        var rows = ModelMenu.rows(ModelMenu.sections(l, ModelMenu.Query.of(""), hidden, List.of(), running.key(), Set.of(), false));
        assertThat(rows).contains(running);
        var managed = ModelMenu.rows(ModelMenu.sections(l, ModelMenu.Query.of(""), hidden, List.of(), running.key(), Set.of(), true));
        assertThat(managed).hasSameSizeAs(all); // managing lists the hidden ones too, and no model twice
    }

    @Property
    void marksAreSortedApartInsideTheTextAndCoverTheFirstOccurrenceOfEveryWord(@ForAll("typed") String typed) {
        var text = "Claude Opus 4.5 GPT-5 Codex Qwen Flash";
        var q = ModelMenu.Query.of(typed);
        var marks = ModelMenu.marks(text, q);
        for (int i = 0; i < marks.size(); i++) {
            assertThat(marks.get(i).from()).isBetween(0, text.length() - 1);
            assertThat(marks.get(i).to()).isBetween(marks.get(i).from() + 1, text.length());
            if (i > 0) {
                assertThat(marks.get(i).from()).isGreaterThan(marks.get(i - 1).to());
            }
        }
        for (var w : q.words()) {
            int at = text.toLowerCase(Locale.ROOT).indexOf(w);
            if (at >= 0) {
                assertThat(marks).anySatisfy(s -> assertThat(s.from() <= at && at + w.length() <= s.to()).isTrue());
            }
        }
    }

    @Property
    void rememberingPutsTheModelFirstWithoutRepeatsAndBounded(@ForAll("stored") List<String> recent,
                                                             @ForAll("stored") List<String> then) {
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
    void theChosenRowIsAlwaysOneOfTheRows(@ForAll("listings") List<ModelMenu.Listing> l, @ForAll("stored") List<String> any) {
        var rows = ModelMenu.rows(sections(l, "", ModelPicks.NONE, List.of(), Set.of(), false));
        for (var active : any) {
            int i = ModelMenu.chosen(rows, active);
            assertThat(i).isBetween(0, Math.max(0, rows.size() - 1));
        }
    }

    @Property
    void cyclingTheEffortVisitsEveryEffortTheModelTakesAndComesBack(@ForAll @IntRange(min = 2, max = 6) int count,
                                                                     @ForAll @IntRange(min = 0, max = 5) int from) {
        var supported = List.of(AgentSettings.Effort.values()).subList(0, count);
        var start = supported.get(from % count);
        var seen = new ArrayList<AgentSettings.Effort>();
        var now = start;
        for (int i = 0; i < count; i++) {
            seen.add(now);
            now = ModelMenu.next(now, supported);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(supported);
        assertThat(now).isEqualTo(start);
        assertThat(ModelMenu.next(AgentSettings.Effort.HIGH, List.of(AgentSettings.Effort.HIGH))).isEqualTo(AgentSettings.Effort.HIGH);
        assertThat(ModelMenu.next(AgentSettings.Effort.ULTRA, List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.HIGH)))
                .isEqualTo(AgentSettings.Effort.HIGH); // one it does not take goes to the nearest it does
    }

    @Example
    void aKeyStepsThroughTheEffortsFromTheKeyboard() {
        var port = multi();
        var app = app(port, Theme.light(), 1300, 900);
        assertThat(app.state().harness().effort()).isEqualTo(AgentSettings.Effort.MEDIUM);
        app.key("mod-shift-d").settle();
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH);
        app.key("mod-shift-d").settle(); // Zen's models stop at high: round to the lowest
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.LOW);
        assertThat(shows(app, "Low")).isTrue();
    }

    @Example
    void aModelIsFreeWhenItsIdOrNameSaysSo() {
        assertThat(ModelMenu.free(entry("grok-code-free"))).isTrue();
        assertThat(ModelMenu.free(new Catalog.Entry("x", "Big Free One", 0, Catalog.Api.CHAT, ""))).isTrue();
        assertThat(ModelMenu.free(entry("freedom-1"))).isFalse();
        assertThat(ModelMenu.free(entry("gpt-5"))).isFalse();
    }

    @Example
    void searchReadsSeparatorsLoosely() {
        assertThat(ModelMenu.Query.of("gpt5").matches("GPT-5 Codex")).isTrue();
        assertThat(ModelMenu.Query.of("openrouter claude").matches("OpenRouter anthropic/claude-sonnet-4")).isTrue();
        assertThat(ModelMenu.Query.of("claude zzz").matches("claude-opus")).isFalse();
        assertThat(ModelMenu.Query.of("  ").blank()).isTrue();
    }

    @Example
    void effortsAreTheLevelsTheProviderHas() {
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
        var zen = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://opencode.ai/zen/v1");
        var claude = new Catalog.Entry("claude-x", "Claude X", 0, Catalog.Api.MESSAGES, "https://opencode.ai/zen");
        assertThat(ModelMenu.use(zen, claude).provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
        var codex = new AgentSettings(AgentSettings.Provider.CODEX, "", "gpt-5-codex", "");
        var used = ModelMenu.use(codex, new Catalog.Entry("gpt-5-codex", "", 0, Catalog.Api.CHAT, ""));
        assertThat(used.provider()).isEqualTo(AgentSettings.Provider.CODEX);
        assertThat(used.model()).isEqualTo("gpt-5-codex");
    }

    @Example
    void providersAreTheOnesSetUpInAFixedOrderOnePerHost() {
        var s = new AgentSettings(AgentSettings.Provider.OPENAI, "zen-key", "gpt-a", "https://opencode.ai/zen/v1")
                .withAddress(AgentSettings.Provider.OPENAI, "https://openrouter.ai/api/v1").withKey("or-key")
                .withAddress(AgentSettings.Provider.OPENAI, "https://opencode.ai/zen/v1");
        var all = ModelMenu.backends(s, false, false);
        assertThat(all).extracting(ModelMenu.Backend::name).containsExactly("OpenRouter", "OpenCode Zen");
        assertThat(ModelMenu.backends(s, true, true)).extracting(ModelMenu.Backend::name)
                .containsExactly("OpenRouter", "OpenCode Zen", "Codex", "Claude Code");
        assertThat(all.stream().map(ModelMenu.Backend::host)).doesNotHaveDuplicates();
        assertThat(ModelMenu.current(all, s).name()).isEqualTo("OpenCode Zen");
        var custom = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "m", "http://localhost:9999/v1");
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

    static final class Fake implements AgentPort {
        List<Catalog.Entry> catalog = List.of();
        final List<AgentSettings> configured = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        boolean codex, claude;
        final java.util.Set<String> failing = new java.util.HashSet<>();
        final Map<String, List<Catalog.Entry>> hosts = new java.util.HashMap<>();
        AgentSettings settings = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://opencode.ai/zen/v1");
        Map<String, List<Catalog.Entry>> kept = Map.of();
        Map<String, List<Catalog.Entry>> keptNow = Map.of();

        @Override public Map<String, List<Catalog.Entry>> keptModels() { return kept; }
        @Override public void keepModels(Map<String, List<Catalog.Entry>> lists) { keptNow = lists; }

        @Override public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) { emit.accept(new AgentEvent.Finished("", false)); }
        @Override public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode, Consumer<AgentEvent> emit) { }
        @Override public void stop(String session) { }
        @Override public boolean ready() { return true; }
        @Override public String model() { return settings.model(); }
        @Override public AgentSettings settings() { return settings; }
        @Override public void configure(AgentSettings s, lotus.agent.scope.AgentOptions o) { configured.add(s); settings = s; }
        @Override public boolean canUseCodex() { return codex; }
        @Override public boolean canUseClaudeCode() { return claude; }
        @Override public String saveKey(String key) { return settings.model(); }
        @Override public List<Catalog.Entry> models(AgentSettings s) throws IOException {
            asked.add(s.host());
            if (failing.contains(s.host())) { throw new IOException("HTTP 401 from " + s.host()); }
            var own = hosts.getOrDefault(s.host(), catalog);
            if (own.isEmpty()) { throw new IOException("offline"); }
            return own;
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

    /** Models as each provider of {@link #multi} lists them. */
    private static void provide(Fake port) {
        var four = List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH,
                AgentSettings.Effort.EXTRA);
        port.catalog = zen();
        port.hosts.put("api.anthropic.com", List.of(
                new Catalog.Entry("claude-opus-4-5", "Claude Opus 4.5", 200_000, Catalog.Api.MESSAGES, ""),
                new Catalog.Entry("claude-sonnet-4-5", "Claude Sonnet 4.5", 1_000_000, Catalog.Api.MESSAGES, ""),
                new Catalog.Entry("claude-haiku-4-5", "Claude Haiku 4.5", 200_000, Catalog.Api.MESSAGES, "")));
        port.hosts.put("openrouter.ai", List.of(
                new Catalog.Entry("cohere/command-r", "Command R", 128_000, Catalog.Api.CHAT, ""),
                new Catalog.Entry("meta/llama-4", "Llama 4 Free", 1_000_000, Catalog.Api.CHAT, "")));
        port.hosts.put("chatgpt.com", List.of(
                new Catalog.Entry("gpt-5.1-codex", "GPT-5.1 Codex", 272_000, Catalog.Api.CHAT, "", four),
                new Catalog.Entry("gpt-5.1", "GPT-5.1", 272_000, Catalog.Api.CHAT, "", four)));
        port.hosts.put("claude.ai", List.of(
                new Catalog.Entry("default", "Default (recommended)", 200_000, Catalog.Api.MESSAGES, ""),
                new Catalog.Entry("opus", "Opus", 200_000, Catalog.Api.MESSAGES, "")));
    }

    /** A port set up for Anthropic, OpenRouter, OpenCode Zen (running gpt-a), Codex and Claude Code. */
    static Fake multi() {
        var port = new Fake();
        provide(port);
        port.settings = port.settings.withAddress(AgentSettings.Provider.ANTHROPIC, "").withKey("a-key")
                .withAddress(AgentSettings.Provider.OPENAI, "https://openrouter.ai/api/v1").withKey("or-key")
                .withAddress(AgentSettings.Provider.OPENAI, "https://opencode.ai/zen/v1").withKey("zen-key")
                .withModel("gpt-a");
        port.codex = true;
        port.claude = true;
        return port;
    }

    final List<Prefs> saved = new ArrayList<>();

    Headless<Pad.Model, Pad.Msg> app(Fake port, Theme theme, int width, int height) {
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
                Size.of(width, height), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private Headless<Pad.Model, Pad.Msg> opened(Fake port) {
        var app = app(port, Theme.light(), 1300, 900);
        app.clickOn(chip(app)).settle();
        return app;
    }

    /** What the composer's model chip says: the model's name, once its provider's list is known. */
    private static String chip(Headless<Pad.Model, Pad.Msg> app) {
        return HarnessView.shownModel(app.state().harness());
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

    /** The box keyed {@code key} and the box that holds it. */
    private static Optional<LayoutBox<?>[]> keyed(LayoutBox<?> box, Object key) {
        for (var c : box.children()) {
            if (c.node() instanceof lotus.api.Node.Keyed<?> k && k.key().value().equals(key)) {
                return Optional.of(new LayoutBox<?>[] {c, box});
            }
            var inner = keyed(c, key);
            if (inner.isPresent()) {
                return inner;
            }
        }
        return Optional.empty();
    }

    /** The row of model {@code key}, chosen or not. */
    private static Rect rowOf(Headless<Pad.Model, Pad.Msg> app, String key) {
        return rowOf(app.measured().root(), key).orElseThrow(() -> new AssertionError("no row " + key + "\n" + app.dump()));
    }

    private static Optional<Rect> rowOf(LayoutBox<?> box, String key) {
        for (var c : box.children()) {
            if (c.node() instanceof lotus.api.Node.Keyed<?> k) {
                var name = k.key().value().toString();
                if ((name.startsWith("model-") || name.startsWith("active-")) && name.endsWith("-" + key)
                        || name.equals("model-" + key)) {
                    return Optional.of(c.bounds());
                }
            }
            var inner = rowOf(c, key);
            if (inner.isPresent()) {
                return inner;
            }
        }
        return Optional.empty();
    }

    private static void clickRow(Headless<Pad.Model, Pad.Msg> app, String key) {
        var r = rowOf(app, key);
        app.click(r.x() + 12, r.y() + r.height() / 2).settle();
    }

    /** The chosen row: the one keyed {@code active-…}. */
    private static Optional<Rect> activeRow(LayoutBox<?> box) {
        for (var c : box.children()) {
            if (c.node() instanceof lotus.api.Node.Keyed<?> k && k.key().value().toString().startsWith("active-")) {
                return Optional.of(c.bounds());
            }
            var inner = activeRow(c);
            if (inner.isPresent()) {
                return inner;
            }
        }
        return Optional.empty();
    }

    private static Rect panelOf(Headless<Pad.Model, Pad.Msg> app) {
        return keyed(app.measured().root(), "settings").orElseThrow(() -> new AssertionError(app.dump()))[1].bounds();
    }

    /** The lists are asked for once, at launch; the menu reads them, and opening it again asks for nothing. */
    @Example
    void theMenuReadsTheListsAndAsksForNothing() {
        var port = multi();
        var app = opened(port);
        int asked = port.asked.size();
        app.key("escape").settle();
        app.send(new Harness.ShowModels(new lotus.api.Anchor(0, 0, 10, 10)))
                .settle();
        assertThat(port.asked).hasSize(asked);
        assertThat(shows(app, "Opus")).isTrue();
    }

    /** Lists kept from an earlier launch show at once; only the providers never listed are asked. */
    @Example
    void keptListsShowAndOnlyTheOthersAreAsked() {
        var port = multi();
        port.kept = Map.of("claude.ai", List.of(new Catalog.Entry("claude-fable-5-2", "Fable 5.2", 200_000,
                Catalog.Api.MESSAGES, "")));
        var app = opened(port);
        assertThat(port.asked).doesNotContain("claude.ai");
        assertThat(shows(app, "Fable 5.2")).isTrue();
        assertThat(port.keptNow).containsKey("claude.ai").containsKey("openrouter.ai");
    }

    @Example
    void everyProviderIsListedAtOnceUnderItsOwnHeader() {
        var port = multi();
        var app = opened(port);
        for (var provider : List.of("Anthropic", "OpenRouter", "OpenCode Zen", "Codex", "Claude Code")) {
            assertThat(shows(app, provider)).as(provider).isTrue();
        }
        assertThat(port.asked).containsExactlyInAnyOrder("api.anthropic.com", "openrouter.ai", "opencode.ai", "chatgpt.com",
                "claude.ai");
        assertThat(shows(app, "Command R")).isTrue(); // OpenRouter's, with nothing to click first
        assertThat(shows(app, "Opus")).isTrue(); // Claude Code's
        assertThat(shows(app, "GPT-5.1 Codex")).isTrue();
        assertThat(app.state().menu()).isPresent();
    }

    @Example
    void aMenuThatJustOpenedStartsAtItsTopWithTheRunningModelChosenUnderRecent() {
        var app = opened(multi());
        var panel = panelOf(app);
        var search = where(app, "Search models…");
        var recent = where(app, "Recent");
        assertThat(recent.y()).isGreaterThan(search.bottom());
        var running = rowOf(app, "opencode.ai|gpt-a");
        assertThat(running.y()).isGreaterThan(recent.y()).isLessThan(panel.bottom());
        assertThat(running.bottom()).isLessThanOrEqualTo(panel.bottom());
        assertThat(ModelMenu.chosen(app.state(), ((Menus.ModelPick) app.state().menu().orElseThrow().target()).open())
                .orElseThrow().key()).isEqualTo("opencode.ai|gpt-a");
    }

    @Example
    void theKeysCarryTheChosenRowIntoViewAndTheListFollowsIt() {
        var app = opened(multi());
        var panel = panelOf(app);
        for (int i = 0; i < 25; i++) {
            app.send(new ModelMenu.Move(1)).settle().idle();
        }
        var active = activeRow(app.measured().root()).orElseThrow(() -> new AssertionError(app.dump()));
        assertThat(active.y()).isGreaterThan(panel.y()).isLessThan(panel.bottom());
        assertThat(active.bottom()).isLessThanOrEqualTo(panel.bottom());
    }

    @Example
    void everyHeightKeepsTheMenuInsideItsCapAndTheWindowWithRoomUnderTheLastRow() {
        for (int height : new int[] {900, 600, 400}) {
            var port = multi();
            var app = app(port, Theme.light(), 1300, height);
            app.clickOn(chip(app)).settle();
            var panel = panelOf(app);
            var t = Theme.light();
            float cap = Math.max(ModelMenu.MIN_HEIGHT, Math.min(ModelMenu.MAX_HEIGHT, height * ModelMenu.WINDOW_SHARE));
            assertThat(panel.height()).as("height " + height).isLessThanOrEqualTo(cap + 0.5f);
            assertThat(panel.bottom()).isLessThanOrEqualTo(height);
            assertThat(panel.y()).isGreaterThanOrEqualTo(0);
            assertThat(panel.x()).isGreaterThanOrEqualTo(0);
            assertThat(panel.right()).isLessThanOrEqualTo(1300);
            var footer = keyed(app.measured().root(), "settings").orElseThrow()[0].bounds();
            assertThat(panel.bottom() - footer.bottom()).as("room under the last row at " + height)
                    .isGreaterThanOrEqualTo(t.space(2) - 0.5f);
            var search = where(app, "Search models…");
            assertThat(search.y() - panel.y()).isGreaterThan(0);
        }
    }

    @Example
    void typingFindsAcrossProvidersAndEnterSwitchesTheProviderAndTheModelInOneStep() {
        var port = multi();
        var app = opened(port);
        app.type("gpt-5.1 codex").settle();
        assertThat(shows(app, "GPT-5.1 Codex")).isTrue();
        assertThat(shows(app, "Command R")).isFalse();
        assertThat(shows(app, "Claude Opus 4.5")).isFalse();
        app.key("enter").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(port.configured).hasSize(1);
        var set = port.configured.getLast();
        assertThat(set.provider()).isEqualTo(AgentSettings.Provider.CODEX);
        assertThat(set.model()).isEqualTo("gpt-5.1-codex");
        assertThat(app.state().harness().model()).isEqualTo("gpt-5.1-codex");
        assertThat(app.state().harness().layout().chat().backend()).isEqualTo("Codex");
        assertThat(app.state().prefs().recentModels()).containsExactly(ModelMenu.key("chatgpt.com", "gpt-5.1-codex"));
    }

    @Example
    void pickingAnotherProvidersModelMovesTheEffortToTheNearestOneItTakes() {
        var port = multi();
        port.settings = port.settings.withEffort(AgentSettings.Effort.EXTRA);
        var app = opened(port);
        app.type("gpt a").settle();
        app.key("enter").settle();
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH); // Zen's models stop at high
        var again = opened(port);
        again.type("sonnet").settle();
        again.key("enter").settle();
        assertThat(port.configured.getLast().provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
        assertThat(port.configured.getLast().host()).isEqualTo("api.anthropic.com");
    }

    @Example
    void theArrowsMoveTheChosenRowAndEnterTakesIt() {
        var port = multi();
        var app = opened(port);
        app.type("claude").settle();
        app.key("down").key("down").settle();
        app.key("enter").settle();
        assertThat(port.configured.getLast().model()).isEqualTo("claude-haiku-4-5");
        assertThat(port.configured.getLast().host()).isEqualTo("api.anthropic.com");
        var other = multi();
        var again = opened(other);
        again.type("claude 4").settle();
        again.key("up").key("enter").settle(); // wraps to the last: Zen's Haiku
        assertThat(other.configured.getLast().model()).isEqualTo("claude-haiku-4-5");
        assertThat(again.state().prefs().recentModels().getFirst()).isEqualTo(ModelMenu.key("opencode.ai", "claude-haiku-4-5"));
    }

    @Example
    void escapeClosesAndChangesNothingAndAPressOutsideCloses() {
        var port = multi();
        var app = opened(port);
        app.type("qwen").key("escape").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(port.configured).isEmpty();
        app.type("hello").settle();
        assertThat(app.state().harness().draft()).isEqualTo("hello"); // the composer has the keys again
        var second = opened(multi());
        second.click(30, 300).settle();
        assertThat(second.state().menu()).isEmpty();
    }

    @Example
    void aClickOnARowPicksAndAClickOnThePanelsBlankPartsDoesNot() {
        var port = multi();
        var app = opened(port);
        var panel = panelOf(app);
        app.click(panel.x() + 2, panel.y() + 2).settle();
        assertThat(app.state().menu()).isPresent();
        app.type("command r").settle();
        clickRow(app, ModelMenu.key("openrouter.ai", "cohere/command-r"));
        assertThat(port.configured.getLast().model()).isEqualTo("cohere/command-r");
        assertThat(port.configured.getLast().host()).isEqualTo("openrouter.ai");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void aStarOnTheChosenRowAndCommandFAddFavouritesThatLeadTheListAndAreSaved() {
        var port = multi();
        var app = opened(port);
        app.type("command r").settle();
        var star = starIn(app.dump());
        app.click(star[0], star[1]).settle();
        var key = ModelMenu.key("openrouter.ai", "cohere/command-r");
        assertThat(app.state().prefs().picks().favourites()).containsExactly(key);
        assertThat(saved.getLast().picks().favourites()).containsExactly(key);
        assertThat(app.state().menu()).isPresent();
        app.send(new ModelMenu.Typed("opus")).settle();
        app.key("mod-f").settle(); // the chosen row: Anthropic's Opus
        assertThat(app.state().prefs().picks().favourites()).containsExactly(
                ModelMenu.key("api.anthropic.com", "claude-opus-4-5"), key);
        app.send(new ModelMenu.Typed("")).settle();
        assertThat(shows(app, "Favourites")).isTrue();
        var favourites = where(app, "Favourites");
        assertThat(favourites.y()).isLessThan(where(app, "Anthropic").y());
        app.key("mod-f").settle(); // the first row is Anthropic's Opus: starred, so this removes it
        assertThat(app.state().prefs().picks().favourites()).containsExactly(key);
    }

    /** Where the star icon of the row the cursor is on is, read from a tree dump. */
    private static float[] starIn(String dump) {
        var m = java.util.regex.Pattern.compile("icon star(?:-filled)? \\[([-0-9.]+),([-0-9.]+) ([0-9.]+)x([0-9.]+)\\]")
                .matcher(dump);
        if (!m.find()) {
            throw new AssertionError("no star\n" + dump);
        }
        return new float[] {Float.parseFloat(m.group(1)) + Float.parseFloat(m.group(3)) / 2,
                Float.parseFloat(m.group(2)) + Float.parseFloat(m.group(4)) / 2};
    }

    @Example
    void aProviderFoldsToItsHeaderAndSearchingUnfoldsIt() {
        var port = multi();
        var app = opened(port);
        assertThat(shows(app, "Command R")).isTrue();
        app.clickOn("OpenRouter").settle();
        assertThat(shows(app, "OpenRouter")).isTrue();
        assertThat(shows(app, "Command R")).isFalse();
        assertThat(shows(app, "Claude Opus 4.5")).isTrue(); // the others are as they were
        app.type("command r").settle();
        assertThat(shows(app, "Command R")).isTrue();
        app.send(new ModelMenu.Typed("")).settle();
        assertThat(shows(app, "Command R")).isFalse();
        app.clickOn("OpenRouter").settle();
        assertThat(shows(app, "Command R")).isTrue();
    }

    @Example
    void aProviderThatFailsShowsWhyUnderItsHeaderAndTheOthersStayListed() {
        var port = multi();
        port.failing.add("openrouter.ai");
        var app = opened(port);
        assertThat(app.dump()).contains("Could not list its models").contains("HTTP 401 from openrouter.ai");
        assertThat(shows(app, "OpenRouter")).isTrue();
        assertThat(shows(app, "Claude Opus 4.5")).isTrue();
        assertThat(shows(app, "GPT A")).isTrue();
        app.clickOn("GPT 5").settle(); // and a model can still be picked
        assertThat(port.configured.getLast().model()).isEqualTo("gpt-5");
    }

    @Example
    void aProviderStillBeingAskedHasItsHeaderANoteAndANoModelsYetMessage() {
        var asking = new ModelMenu.Listing(Z, List.of(), true, "");
        var failed = new ModelMenu.Listing(A, List.of(), false, "offline");
        var ready = new ModelMenu.Listing(X, List.of(entry("gpt-5")), false, "");
        var sections = ModelMenu.sections(List.of(asking, failed, ready), ModelMenu.Query.of(""), ModelPicks.NONE, List.of(),
                "", Set.of(), false);
        assertThat(sections).extracting(ModelMenu.Section::id).containsExactly(Z.host(), A.host(), X.host());
        assertThat(sections.get(0).note().orElseThrow().failed()).isFalse();
        assertThat(sections.get(1).note().orElseThrow().detail()).isEqualTo("offline");
        assertThat(sections.get(2).note()).isEmpty();
        assertThat(ModelMenu.rows(sections)).hasSize(1);
        assertThat(ModelMenu.sections(List.of(asking, failed), ModelMenu.Query.of("x"), ModelPicks.NONE, List.of(), "",
                Set.of(), false)).isEmpty(); // while searching their notes stay out of the way
    }

    @Example
    void freeModelsLeaveTheirProviderForAGroupOfTheirOwnThatComesLast() {
        var app = opened(multi());
        var free = where(app, "Free");
        assertThat(free.y()).isGreaterThan(where(app, "Claude Code").y());
        assertThat(shows(app, "Llama 4 Free")).isTrue();
        assertThat(shows(app, "Grok Code Fast 1 Free")).isTrue();
        var dump = app.dump();
        assertThat(dump.lines().filter(l -> l.contains("text \"Free\" [")).count()).isEqualTo(1); // the header says it, no row repeats it
    }

    @Example
    void theRowTheKeysOrThePointerAreOnShowsItsDetailsBesideTheMenu() {
        var app = opened(multi());
        assertThat(shows(app, "400,000 tokens")).isTrue();
        assertThat(shows(app, "Running now")).isTrue();
        var card = where(app, "400,000 tokens");
        assertThat(card.right()).isLessThan(panelOf(app).x()); // beside the menu, not over it
        app.type("sonnet").settle();
        assertThat(shows(app, "1,000,000 tokens")).isTrue();
        assertThat(shows(app, "Anthropic messages API")).isTrue();
        assertThat(shows(app, "Running now")).isFalse();
        app.key("down").settle();
        assertThat(shows(app, "OpenCode Zen, messages API")).isTrue();
        var row = rowOf(app, ModelMenu.key("api.anthropic.com", "claude-sonnet-4-5"));
        app.hover(row.x() + 40, row.y() + 8).settle(); // the pointer takes the choice
        assertThat(shows(app, "Anthropic messages API")).isTrue();
        assertThat(shows(app, "OpenCode Zen, messages API")).isFalse();
    }

    @Example
    void noRoomBesideTheMenuMeansNoDetails() {
        var port = multi();
        var app = app(port, Theme.light(), 560, 900);
        app.clickOn(chip(app)).settle();
        assertThat(shows(app, "400,000 tokens")).isFalse();
        assertThat(app.state().menu()).isPresent();
    }

    @Example
    void theEffortHasItsOwnChipThatOpensAMenuOfTheEffortsTheModelTakes() {
        var port = multi();
        var app = app(port, Theme.light(), 1300, 900);
        assertThat(shows(app, "Medium")).isTrue(); // beside the model's chip, not in the list
        app.clickOn(chip(app)).settle();
        assertThat(shows(app, "Low")).isFalse();
        app.send(new ModelMenu.Close()).send(new Menus.CloseMenu()).settle();
        app.clickOn("Medium").settle();
        assertThat(app.state().menu()).isPresent();
        assertThat(shows(app, "Low")).isTrue();
        assertThat(shows(app, "High")).isTrue();
        assertThat(shows(app, "X-High")).isFalse(); // OpenAI-compatible reasoning has no level above high
        app.clickOn("High").settle();
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH);
        assertThat(app.state().harness().effort()).isEqualTo(AgentSettings.Effort.HIGH);
        assertThat(app.state().menu()).isEmpty();
        assertThat(shows(app, "Medium")).isFalse();
    }

    @Example
    void theEffortChipIsMissingForAModelThatTakesOneEffort() {
        var port = multi();
        port.catalog = List.of(new Catalog.Entry("gpt-a", "GPT A", 0, Catalog.Api.CHAT, "", List.of(AgentSettings.Effort.HIGH)));
        var app = opened(port);
        app.send(new ModelMenu.Close()).send(new Menus.CloseMenu()).settle();
        assertThat(shows(app, "Medium")).isFalse();
        assertThat(ModelMenu.efforts(app.state())).containsExactly(AgentSettings.Effort.HIGH);
    }

    @Example
    void theEffortsAModelListsAreAllInItsMenuAndFitTheNextModel() {
        var all = List.of(AgentSettings.Effort.values());
        var port = multi();
        port.hosts.put("opencode.ai", List.of(new Catalog.Entry("gpt-a", "GPT A", 0, Catalog.Api.CHAT, "", all),
                new Catalog.Entry("gpt-b", "GPT B", 0, Catalog.Api.CHAT, "",
                        List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH))));
        port.settings = port.settings.withEffort(AgentSettings.Effort.ULTRA);
        var app = opened(port);
        app.send(new Menus.CloseMenu()).settle();
        app.clickOn("Ultra").settle();
        for (var label : List.of("Low", "Medium", "High", "X-High", "Max", "Ultra")) {
            assertThat(shows(app, label)).as(label).isTrue();
        }
        app.send(new Menus.CloseMenu()).settle();
        app.clickOn("GPT A").settle();
        app.type("gpt b").settle();
        app.key("enter").settle();
        assertThat(port.configured.getLast().model()).isEqualTo("gpt-b");
        assertThat(port.configured.getLast().effort()).isEqualTo(AgentSettings.Effort.HIGH);
    }

    @Example
    void theLastFivePickedModelsComeFirstWithoutRepeatingInTheirProviderAndAreKept() {
        var port = multi();
        var app = opened(port);
        for (var name : List.of("deepseek", "kimi", "glm", "big pickle", "qwen3 coder", "command")) {
            if (app.state().menu().isEmpty()) {
                app.clickOn(app.state().harness().layout().chat().models().entries().stream()
                        .filter(e -> e.id().equals(port.settings.model())).map(Catalog.Entry::name).findFirst()
                        .orElse(port.settings.model())).settle();
            }
            app.type(name).key("enter").settle();
        }
        assertThat(app.state().prefs().recentModels()).hasSize(ModelMenu.RECENT);
        assertThat(app.state().prefs().recentModels().getFirst()).isEqualTo(ModelMenu.key("openrouter.ai", "cohere/command-r"));
        assertThat(saved.getLast().recentModels()).isEqualTo(app.state().prefs().recentModels());
        app.clickOn("Command R").settle(); // the chip names the running model
        assertThat(shows(app, "Recent")).isTrue();
        assertThat(app.dump().lines().filter(l -> l.contains("key=model-openrouter.ai|cohere/command-r")
                || l.contains("key=active-") && l.contains("|cohere/command-r")).count()).isEqualTo(1); // it left its provider
    }

    @Example
    void theCurrentModelHasACheck() {
        var app = opened(multi());
        assertThat(app.dump().lines().filter(l -> l.contains("icon check")).count()).isEqualTo(1);
    }

    @Example
    void managingHidesModelsFromTheListButNeverTheRunningOne() {
        var port = multi();
        var app = opened(port);
        app.send(new ModelMenu.Manage()).settle();
        assertThat(shows(app, "Click a model to show or hide it in the list")).isTrue();
        assertThat(shows(app, "Done")).isTrue();
        var mistral = ModelMenu.key("openrouter.ai", "cohere/command-r");
        var running = ModelMenu.key("opencode.ai", "gpt-a");
        app.send(new ModelMenu.ToggleHidden(mistral)).send(new ModelMenu.ToggleHidden(running)).settle();
        assertThat(shows(app, "Command R")).isTrue(); // still listed while managing, switched off
        assertThat(saved.getLast().picks().hidden()).containsExactly(mistral, running);
        app.send(new ModelMenu.Manage()).settle();
        assertThat(shows(app, "Command R")).isFalse();
        assertThat(shows(app, "GPT A")).isTrue();
        assertThat(app.state().menu()).isPresent();
    }

    /**
     * The sliders go to managing and turn into Done, which comes back; Escape comes back too; the menu stays. While
     * managing the pointer reaches the panel: a press on a model shows or hides it.
     */
    @Example
    void doneOrEscapeLeavesManagingAndKeepsTheMenu() {
        var app = opened(multi());
        var sliders = managers(app.measured().root(), new ArrayList<>()).getFirst();
        app.click(sliders.x() + sliders.width() / 2, sliders.y() + sliders.height() / 2).settle();
        assertThat(shows(app, "Click a model to show or hide it in the list")).isTrue();
        app.clickOn("Command R").settle();
        assertThat(saved.getLast().picks().hidden()).containsExactly(ModelMenu.key("openrouter.ai", "cohere/command-r"));
        var done = managers(app.measured().root(), new ArrayList<>()).getFirst();
        float x = done.x() + done.width() / 2;
        float y = done.y() + done.height() / 2;
        app.click(x, y).settle();
        assertThat(app.state().menu()).isPresent();
        assertThat(shows(app, "Click a model to show or hide it in the list")).isFalse();
        app.send(new ModelMenu.Manage()).settle();
        app.key("escape").settle();
        assertThat(app.state().menu()).isPresent();
        assertThat(shows(app, "Click a model to show or hide it in the list")).isFalse();
        app.key("escape").settle();
        assertThat(app.state().menu()).isEmpty();
    }

    private static List<Rect> managers(LayoutBox<?> box, List<Rect> out) {
        if (box.content() instanceof lotus.api.Node.Box<?> b && b.handlers().stream()
                .anyMatch(h -> h instanceof lotus.api.Handler.OnPress<?> p && p.message() instanceof ModelMenu.Manage)) {
            out.add(box.bounds());
        }
        for (var c : box.children()) {
            managers(c, out);
        }
        return out;
    }

    @Example
    void theMenuStaysOpenWhileBackgroundMessagesArrive() {
        var app = opened(multi());
        app.send(new Harness.Second("", 0)).send(new Harness.ModelsListed("chatgpt.com",
                lotus.api.Result.ok(List.of(entry("gpt-9"))))).settle();
        assertThat(app.state().menu()).isPresent();
        assertThat(shows(app, "gpt-9") || app.dump().contains("gpt-9")).isTrue();
    }

    @Example
    void theFooterOpensTheModelPageOfSettings() {
        var app = opened(multi());
        app.clickOn("Manage providers and keys…").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(app.state().harness().dialog()).isPresent();
    }

    @Example
    void theSearchFieldKeepsItsWidthWhileTyping() {
        var app = opened(multi());
        float empty = widthOf(app.dump(), "model-search");
        app.type("qwen flash").settle();
        assertThat(widthOf(app.dump(), "model-search")).isGreaterThan(100).isGreaterThanOrEqualTo(empty);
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
    void aLongListOfAProviderScrollsInsideTheMenuAndTheWheelMovesIt() {
        var port = multi();
        var many = new ArrayList<Catalog.Entry>();
        for (int i = 0; i < 300; i++) {
            many.add(new Catalog.Entry("m-" + i, "Model " + i, 100_000, Catalog.Api.CHAT, ""));
        }
        port.hosts.put("openrouter.ai", many);
        var app = opened(port);
        var panel = panelOf(app);
        assertThat(panel.height()).isLessThanOrEqualTo(ModelMenu.MAX_HEIGHT + 0.5f);
        var at = where(app, "Search models…");
        var before = where(app, "Model 0").y();
        app.scroll(panel.x() + 100, panel.y() + 150, 120).idle();
        assertThat(where(app, "Model 0").y()).isLessThan(before - 50);
        assertThat(app.state().menu()).isPresent();
        assertThat(where(app, "Search models…").y()).isEqualTo(at.y());
    }
}
