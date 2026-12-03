package lotus.pad;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.Services;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The composer's model menu: a search field, the models of the backend one line each (recent ones first, then by
 * family), the backend to take them from, and the effort as one row of choices. State, update and view are pure;
 * what the keys do is {@link Typed}, {@link Move}, {@link Confirm} and {@link Close}.
 *
 * <p>Laws: filtering keeps the usable models whose id and name hold every typed word, in the service's order;
 * outside the Recent group every listed model is in exactly one family group, in the service's order; the recent
 * list is bounded by {@link #RECENT}, latest first, without repeats; the chosen row stays in range and in view.
 */
final class ModelMenu {

    private ModelMenu() {
    }

    /** How many models the Recent group keeps. */
    static final int RECENT = 3;

    /** The menu's width, and the most of the window's height it takes (a share of it, and at most {@link #MAX_HEIGHT}). */
    static final float WIDTH = 340, WINDOW_SHARE = 0.6f, MAX_HEIGHT = 420, MIN_HEIGHT = 240;

    // ---- models ------------------------------------------------------------------------------

    /** The families a model list is grouped by, in the order shown, with the names their ids start with. */
    private static final Map<String, Pattern> FAMILIES = new LinkedHashMap<>();

    static {
        FAMILIES.put("Claude", Pattern.compile("^claude.*"));
        FAMILIES.put("GPT", Pattern.compile("^(gpt|chatgpt|codex|o\\d(-.*)?$).*"));
        FAMILIES.put("Gemini", Pattern.compile("^(gemini|gemma).*"));
        FAMILIES.put("Grok", Pattern.compile("^grok.*"));
        FAMILIES.put("DeepSeek", Pattern.compile("^deepseek.*"));
        FAMILIES.put("Qwen", Pattern.compile("^(qwen|qwq).*"));
        FAMILIES.put("GLM", Pattern.compile("^(glm|chatglm).*"));
        FAMILIES.put("Kimi", Pattern.compile("^(kimi|moonshot).*"));
        FAMILIES.put("Mistral", Pattern.compile("^(mistral|mixtral|codestral|devstral|magistral|ministral).*"));
    }

    /** The title of the group of everything else, last. */
    static final String OTHER = "Other";

    /** The title of the group of recently picked models, first. */
    static final String RECENT_TITLE = "Recent";

    /** The family of {@code e}, read from its id (after any {@code vendor/}) and else from its name; {@link #OTHER} if none. */
    static String family(Catalog.Entry e) {
        for (var text : List.of(e.id(), e.name())) {
            var slug = text.toLowerCase(Locale.ROOT).strip();
            slug = slug.substring(slug.lastIndexOf('/') + 1);
            for (var family : FAMILIES.entrySet()) {
                if (family.getValue().matcher(slug).matches()) {
                    return family.getKey();
                }
            }
        }
        return OTHER;
    }

    private static final Pattern FREE = Pattern.compile("(^|[^a-z])free([^a-z]|$)");

    /** Whether the id or the name of {@code e} says it costs nothing. */
    static boolean free(Catalog.Entry e) {
        return FREE.matcher((e.id() + " " + e.name()).toLowerCase(Locale.ROOT)).find();
    }

    /**
     * The models Lotuspad can run whose id and name hold every word of {@code typed}, ignoring case, in the order
     * they came in; all the usable ones for no words.
     */
    static List<Catalog.Entry> filter(List<Catalog.Entry> entries, String typed) {
        var words = typed.strip().toLowerCase(Locale.ROOT).split("\\s+");
        var out = new ArrayList<Catalog.Entry>();
        for (var e : entries) {
            if (!e.usable()) {
                continue;
            }
            var text = (e.id() + " " + e.name()).toLowerCase(Locale.ROOT);
            boolean all = true;
            for (var w : words) {
                all &= w.isEmpty() || text.contains(w);
            }
            if (all) {
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    /**
     * A titled run of models.
     *
     * @param recent whether it is the Recent group, whose models also lie in their families
     */
    record Group(String title, List<Catalog.Entry> entries, boolean recent) {
        Group {
            Objects.requireNonNull(title, "title");
            entries = List.copyOf(entries);
        }
    }

    /**
     * What the menu lists for {@code typed}: with no words, the {@code recent} models that are in the list (at most
     * {@link #RECENT}, in that order) first; then every model that matches in the group of its family, each once,
     * in the service's order, families in a fixed order and {@link #OTHER} last, empty groups left out.
     */
    static List<Group> groups(List<Catalog.Entry> entries, String typed, List<String> recent) {
        var shown = filter(entries, typed);
        var out = new ArrayList<Group>();
        if (typed.isBlank()) {
            var latest = new ArrayList<Catalog.Entry>();
            for (var id : recent) {
                shown.stream().filter(e -> e.id().equals(id)).findFirst().filter(e -> !latest.contains(e))
                        .ifPresent(latest::add);
            }
            if (!latest.isEmpty()) {
                out.add(new Group(RECENT_TITLE, latest.stream().limit(RECENT).toList(), true));
            }
        }
        var byFamily = new LinkedHashMap<String, List<Catalog.Entry>>();
        for (var title : FAMILIES.keySet()) {
            byFamily.put(title, new ArrayList<>());
        }
        byFamily.put(OTHER, new ArrayList<>());
        for (var e : shown) {
            byFamily.get(family(e)).add(e);
        }
        byFamily.forEach((title, list) -> {
            if (!list.isEmpty()) {
                out.add(new Group(title, list, false));
            }
        });
        return List.copyOf(out);
    }

    /** The models of {@code groups} in the order the rows show them: the ones the keys walk through. */
    static List<Catalog.Entry> flat(List<Group> groups) {
        return groups.stream().flatMap(g -> g.entries().stream()).toList();
    }

    /** {@code recent} with {@code id} put first: bounded by {@link #RECENT}, the rest as it was, no repeats. */
    static List<String> remember(List<String> recent, String id) {
        var out = new ArrayList<String>();
        out.add(id);
        recent.stream().filter(r -> !r.equals(id)).limit(RECENT - 1).forEach(out::add);
        return List.copyOf(out);
    }

    /** The row {@code delta} rows from {@code selected} among {@code size}, wrapping round; 0 for none. */
    static int move(int selected, int delta, int size) {
        return size == 0 ? 0 : Math.floorMod(selected + delta, size);
    }

    /** The efforts a model of {@code provider} takes when its list does not say: OpenAI's reasoning has no level above high. */
    static List<AgentSettings.Effort> efforts(AgentSettings.Provider provider) {
        return provider == AgentSettings.Provider.OPENAI
                ? List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH)
                : List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH,
                        AgentSettings.Effort.EXTRA);
    }

    /** The efforts {@code entry} takes: what its list says, else what {@code provider}'s models take. */
    static List<AgentSettings.Effort> efforts(Catalog.Entry entry, AgentSettings.Provider provider) {
        return entry.efforts().isEmpty() ? efforts(provider) : entry.efforts();
    }

    /**
     * The effort to run among {@code supported}: {@code wanted} if the model takes it, else the highest it takes
     * below it, else its lowest, so a change of model never leaves an effort the model refuses.
     */
    static AgentSettings.Effort fit(AgentSettings.Effort wanted, List<AgentSettings.Effort> supported) {
        if (supported.isEmpty() || supported.contains(wanted)) {
            return wanted;
        }
        return supported.stream().filter(e -> e.compareTo(wanted) < 0).max(java.util.Comparator.naturalOrder())
                .orElseGet(() -> supported.stream().min(java.util.Comparator.naturalOrder()).orElse(wanted));
    }

    /** The efforts the running model takes, as the list of its service says. */
    static List<AgentSettings.Effort> efforts(Pad.Model m, Open open) {
        var h = m.harness();
        var listed = h.layout().chat().models();
        return listed.host().equals(open.current().host())
                ? listed.entries().stream().filter(e -> e.id().equals(h.model())).findFirst()
                        .map(e -> efforts(e, open.current().provider())).orElseGet(() -> efforts(open.current().provider()))
                : efforts(open.current().provider());
    }

    /** What the menu calls {@code e}, in a word. */
    static String effortLabel(AgentSettings.Effort e) {
        return e == AgentSettings.Effort.EXTRA ? "X-High" : e.label();
    }

    /**
     * {@code s} set to run {@code e}: a service that picks the API per model (Zen, OpenAI-compatible, Anthropic)
     * goes by {@link Catalog#use}, what runs the model itself (Codex, any other command line) only changes model.
     */
    static AgentSettings use(AgentSettings s, Catalog.Entry e) {
        return s.provider() == AgentSettings.Provider.ANTHROPIC || s.provider() == AgentSettings.Provider.OPENAI
                ? Catalog.use(s, e) : s.withModel(e.id());
    }

    // ---- the list's rows ---------------------------------------------------------------------

    /** A line of the list: a family's title, or a model. */
    sealed interface Line permits Heading, Row {
    }

    record Heading(String title) implements Line {
    }

    record Row(Catalog.Entry entry, boolean recent) implements Line {
    }

    /** {@code groups} as lines: each group's title, then its models. */
    static List<Line> lines(List<Group> groups) {
        var out = new ArrayList<Line>();
        for (var g : groups) {
            out.add(new Heading(g.title()));
            g.entries().forEach(e -> out.add(new Row(e, g.recent())));
        }
        return List.copyOf(out);
    }

    /** The line of the {@code selected}-th model of {@code lines}; 0 when there is none. */
    static int lineOf(List<Line> lines, int selected) {
        int n = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i) instanceof Row && ++n == selected) {
                return i;
            }
        }
        return 0;
    }

    /**
     * The first line the list draws so that line {@code line}, the chosen one, is among the first {@code visible}:
     * the top while it is, else just enough lower, and a title is kept with the first model under it.
     */
    static int from(List<Line> lines, int line, int visible) {
        int first = Math.max(0, line - Math.max(1, visible) + 1);
        return first > 0 && first < lines.size() && lines.get(first - 1) instanceof Heading ? first - 1 : first;
    }

    // ---- backends ----------------------------------------------------------------------------

    /**
     * Where models come from: a service, Anthropic, Codex, or any address. Value type.
     *
     * @param name     what the menu calls it
     * @param provider the protocol it speaks
     * @param address  its address, or {@code ""} for the provider's own
     */
    record Backend(String name, AgentSettings.Provider provider, String address) {
        Backend {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(address, "address");
        }

        /** The host its keys and its list of models are kept by. */
        String host() {
            return AgentSettings.host(provider, address);
        }

        /** {@code s} sending to this backend: as it is when it already does, else with this one's address and key. */
        AgentSettings apply(AgentSettings s) {
            return host().equals(s.host()) ? s : s.withAddress(provider, address);
        }
    }

    /**
     * The backends the menu offers for settings {@code s}: Anthropic and each named service that has a key, Codex
     * when it can run ({@code codex}), Claude Code when it is installed ({@code claude}), and the one running now, if it is none of those. In a fixed order, one per host.
     */
    static List<Backend> backends(AgentSettings s, boolean codex, boolean claude) {
        var out = new LinkedHashMap<String, Backend>();
        var anthropic = new Backend("Anthropic", AgentSettings.Provider.ANTHROPIC, "");
        if (!s.keyFor(anthropic.host()).isBlank() || s.host().equals(anthropic.host())) {
            out.putIfAbsent(anthropic.host(), anthropic);
        }
        for (var service : Services.COMPATIBLE) {
            if (!s.keyFor(service.host()).isBlank() || s.host().equals(service.host())) {
                out.putIfAbsent(service.host(), new Backend(service.name(), service.provider(), service.address()));
            }
        }
        if (codex || s.provider() == AgentSettings.Provider.CODEX) {
            var c = new Backend("Codex", AgentSettings.Provider.CODEX, "");
            out.putIfAbsent(c.host(), c);
        }
        if (claude || s.provider() == AgentSettings.Provider.CLAUDE_CODE) {
            var c = new Backend("Claude Code", AgentSettings.Provider.CLAUDE_CODE, "");
            out.putIfAbsent(c.host(), c);
        }
        out.putIfAbsent(s.host(), new Backend(Harness.backend(s), s.provider(), s.baseUrl()));
        return List.copyOf(out.values());
    }

    /** The backend of {@code all} that {@code s} sends to now. */
    static Backend current(List<Backend> all, AgentSettings s) {
        return all.stream().filter(b -> b.host().equals(s.host())).findFirst()
                .orElseGet(() -> new Backend(Harness.backend(s), s.provider(), s.baseUrl()));
    }

    // ---- state -------------------------------------------------------------------------------

    /**
     * The open menu's own state, the target of {@link Menus.Menu}. Value type.
     *
     * @param typed    the search field's text
     * @param selected the chosen model, among those the rows show
     * @param backends the backends it offers, read when it opened
     * @param current  the backend that runs the model now
     * @param backend  the backend whose models are listed
     */
    record Open(String typed, int selected, List<Backend> backends, Backend current, Backend backend) {
        Open {
            Objects.requireNonNull(typed, "typed");
            backends = List.copyOf(backends);
            Objects.requireNonNull(current, "current");
            Objects.requireNonNull(backend, "backend");
        }

        Open typed(String text) {
            return new Open(text, 0, backends, current, backend);
        }

        Open selected(int index) {
            return new Open(typed, index, backends, current, backend);
        }

        Open backend(Backend b) {
            return new Open("", 0, backends, current, b);
        }
    }

    /** The models the menu lists for {@code open} in {@code m}: what the service says, and for what is running now, what it must show. */
    static List<Catalog.Entry> entries(Pad.Model m, Open open) {
        var h = m.harness();
        var listed = h.layout().chat().models();
        var usable = listed.host().equals(open.backend().host())
                ? listed.entries().stream().filter(Catalog.Entry::usable).toList() : List.<Catalog.Entry>of();
        if (!open.backend().host().equals(open.current().host())) {
            return usable;
        }
        var api = open.current().provider() == AgentSettings.Provider.ANTHROPIC ? Catalog.Api.MESSAGES : Catalog.Api.CHAT;
        if (usable.isEmpty()) {
            var ids = h.model().startsWith("claude") ? AgentSettings.CLAUDE_MODELS : h.model().isEmpty() ? List.<String>of()
                    : List.of(h.model());
            return ids.stream().map(id -> new Catalog.Entry(id, HarnessView.modelName(id),
                    id.startsWith("claude") ? HarnessView.contextWindow(id) : 0, api, "")).toList();
        }
        if (h.model().isEmpty() || usable.stream().anyMatch(e -> e.id().equals(h.model()))) {
            return usable;
        }
        var out = new ArrayList<Catalog.Entry>();
        out.add(new Catalog.Entry(h.model(), HarnessView.modelName(h.model()), 0, api, ""));
        out.addAll(usable);
        return out;
    }

    /** The groups the rows show now. */
    static List<Group> groups(Pad.Model m, Open open) {
        return groups(entries(m, open), open.typed(), m.prefs().recentModels());
    }

    // ---- messages and update -----------------------------------------------------------------

    /** Messages of the model menu. */
    sealed interface Msg extends Pad.Msg permits Typed, Move, Confirm, Close, Pick, Switch, SetEffort {
    }

    /** The search field's text changed. */
    record Typed(String text) implements Msg {
    }

    /** Move the chosen row by {@code delta}, wrapping round. */
    record Move(int delta) implements Msg {
    }

    /** Use the chosen row (Enter). */
    record Confirm() implements Msg {
    }

    /** Close the menu and change nothing (Escape). */
    record Close() implements Msg {
    }

    /** Use {@code entry} of {@code backend} from the next request on. */
    record Pick(Catalog.Entry entry, Backend backend) implements Msg {
        public Pick {
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(backend, "backend");
        }
    }

    /** List the models of {@code backend}; nothing changes for the agent until one is picked. */
    record Switch(Backend backend) implements Msg {
        public Switch {
            Objects.requireNonNull(backend, "backend");
        }
    }

    /** Think at {@code effort} from the next request on, the menu staying open. */
    record SetEffort(AgentSettings.Effort effort) implements Msg {
    }

    /** Whether {@code msg} leaves the menu open: everything but a pick and a close. */
    static boolean background(Msg msg) {
        return !(msg instanceof Close) && !(msg instanceof Pick);
    }

    /** The menu for the composer's chip at {@code at}, asking the service for its models when they are not known. */
    static Next<Pad.Model, Pad.Msg> open(Pad.Model m, lotus.api.Anchor at, Pad.Env env) {
        var port = env.agent();
        var settings = port.settings();
        var all = backends(settings, port.canUseCodex(), port.canUseClaudeCode());
        var current = current(all, settings);
        var shown = Menus.update(m, new Menus.ShowMenu(new Menus.ModelPick(new Open("", 0, all, current, current)), at), env);
        return ensure(shown, port, settings);
    }

    /** {@code next} asking for the models of {@code settings}' host, unless they are known or on their way. */
    private static Next<Pad.Model, Pad.Msg> ensure(Next<Pad.Model, Pad.Msg> next, AgentPort port, AgentSettings settings) {
        var m = next.state();
        var host = settings.host();
        var known = m.harness().layout().chat().models();
        if (known.host().equals(host) && (known.loading() || known.error().isEmpty() && !known.entries().isEmpty())) {
            return next;
        }
        var loading = new Settings.Models(host, true, known.host().equals(host) ? known.entries() : List.of(), "");
        var h = m.harness();
        var state = m.harness(h.layout(h.layout().chat(h.layout().chat().models(loading))));
        return Next.of(state, next.cmd().combine(Cmd.perform(() -> port.models(settings),
                r -> new Harness.ModelsListed(host, r))));
    }

    private static Optional<Open> open(Pad.Model m) {
        return m.menu().map(Menus.Menu::target).filter(Menus.ModelPick.class::isInstance)
                .map(t -> ((Menus.ModelPick) t).open());
    }

    private static Pad.Model with(Pad.Model m, Open open) {
        return m.menu().map(menu -> m.menu(Optional.of(new Menus.Menu(menu.at(), new Menus.ModelPick(open))))).orElse(m);
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var port = env.agent();
        var h = m.harness();
        return switch (msg) {
            case Typed(var raw) -> {
                var text = raw.replace("\n", "").replace("\r", "");
                yield Next.of(open(m).filter(o -> !o.typed().equals(text)).map(o -> with(m, o.typed(text))).orElse(m));
            }
            case Move(var delta) -> Next.of(open(m).map(o -> with(m, o.selected(
                    move(o.selected(), delta, flat(groups(m, o)).size())))).orElse(m));
            case Confirm() -> {
                var o = open(m);
                var rows = o.map(x -> flat(groups(m, x))).orElse(List.of());
                yield o.isPresent() && o.get().selected() < rows.size()
                        ? update(m.menu(Optional.empty()), new Pick(rows.get(o.get().selected()), o.get().backend()), env)
                        : Next.of(m);
            }
            case Close() -> Next.of(m);
            case Pick(var entry, var backend) -> {
                var chosen = backend.apply(port.settings());
                var next = use(chosen, entry).withEffort(fit(h.effort(), efforts(entry, chosen.provider())));
                var recent = remember(m.prefs().recentModels(), entry.id());
                var prefs = m.prefs().recentModels(recent);
                var configured = Harness.configure(m.prefs(prefs), port, next);
                yield Next.of(configured.state(), configured.cmd().combine(Cmd.perform(() -> {
                    env.savePrefs().accept(prefs);
                    return true;
                }, r -> new Harness.Done())));
            }
            case Switch(var backend) -> {
                var o = open(m);
                if (o.isEmpty()) {
                    yield Next.of(m);
                }
                yield ensure(Next.of(with(m, o.get().backend(backend))), port, backend.apply(port.settings()));
            }
            case SetEffort(var effort) -> Harness.configure(m, port, port.settings().withModel(h.model()).withEffort(effort));
        };
    }

    // ---- view --------------------------------------------------------------------------------

    /** The height of a title line, and the room under the last model for a note. */
    private static float headHeight(Kit<Pad.Msg> k) {
        return k.metrics(Kit.Size.XS).height();
    }

    /** The menu as a layer over the window. */
    static Node.Box<Pad.Msg> layer(Pad.Model m, Menus.Menu menu, Open open, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var row = k.metrics(Kit.Size.SM).height();
        var head = headHeight(k);
        float pad = t.space(1.5f);
        float gap = t.space(1.5f);

        var groups = groups(m, open);
        var lines = lines(groups);
        var rows = flat(groups);
        int selected = rows.isEmpty() ? 0 : Math.min(open.selected(), rows.size() - 1);

        var listed = h.layout().chat().models();
        boolean asking = listed.host().equals(open.backend().host()) && listed.loading();
        boolean failed = listed.host().equals(open.backend().host()) && !listed.loading() && !listed.error().isEmpty();
        var notes = new ArrayList<Node.Keyed<Pad.Msg>>();
        float notesHeight = 0;
        if (lines.isEmpty() && !asking && !failed) {
            notes.add(note(k, open.typed().isBlank() ? "No models" : "No model matches", "", row).key("none"));
            notesHeight += row;
        }
        if (asking) {
            notes.add(note(k, "Asking the service for its models…", "", row).key("asking"));
            notesHeight += row;
        }
        if (failed) {
            float noteHeight = row * 13 / 8;
            notes.add(note(k, "Could not list the service's models", listed.error(), noteHeight).key("failed"));
            notesHeight += noteHeight;
        }

        float window = menu.at().height();
        float cap = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, Math.min(window * WINDOW_SHARE, menu.at().room(t.space(2)))));
        boolean several = open.backends().size() > 1;
        var efforts = efforts(m, open);
        boolean stacked = efforts.size() > 4; // too many for one row beside the label: the label goes above
        int children = several ? 5 : 4;
        float footer = row;
        float effortHeight = stacked ? head + t.space(1) + row : row;
        float fixed = 2 * pad + (children - 1) * gap + (several ? row : 0) + row + 1 + effortHeight + footer;
        float room = Math.max(row, cap - fixed);
        int visible = Math.max(2, (int) ((room - notesHeight) / row) - 2);
        int first = from(lines, lineOf(lines, selected), visible);
        float natural = notesHeight;
        for (int i = first; i < lines.size(); i++) {
            natural += lines.get(i) instanceof Heading ? head : row;
        }
        float list = Math.min(natural, room);
        float total = fixed + list;

        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (several) {
            var segments = new ArrayList<Node<Pad.Msg>>();
            for (var b : open.backends()) {
                segments.add(k.segment(b.name(), b.host().equals(open.backend().host()), new Switch(b), Kit.Size.SM));
            }
            parts.add(ui.row(k.segmented(segments)).key("backends"));
        }
        parts.add(Picking.field(k, open.typed(), "Search models…", Typed::new,
                Map.<String, Pad.Msg>of("up", new Move(-1), "down", new Move(1), "enter", new Confirm(),
                        "escape", new Close()), "model-search").key("search"));
        var body = new ArrayList<Node.Keyed<Pad.Msg>>();
        int index = 0;
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line instanceof Row) {
                index++;
            }
            if (i < first) {
                continue;
            }
            switch (line) {
                case Heading(var title) -> body.add(heading(k, title, head).key("head-" + title));
                case Row(var entry, var recent) -> body.add(model(k, entry, open, index - 1 == selected,
                        entry.id().equals(h.model()) && open.backend().host().equals(open.current().host()))
                        .key((recent ? "recent-" : "model-") + entry.id()));
            }
        }
        body.addAll(notes);
        parts.add(ui.column(body).height(list).scrollY().key("list-" + first));
        parts.add(k.separator().key("rule"));
        var segments = new ArrayList<Node<Pad.Msg>>();
        for (var e : efforts) {
            segments.add(k.segment(effortLabel(e), e == h.effort(), new SetEffort(e), Kit.Size.SM));
        }
        var label = k.text("Effort", Type.XS).color(t.mutedForeground()).noWrap();
        parts.add((stacked ? ui.column(ui.row(label).height(head).align(Align.CENTER).padding(Insets.symmetric(0, t.space(1))),
                        ui.row(k.segmented(segments)).padding(Insets.symmetric(0, t.space(1))).gap(t.space(1)))
                .gap(t.space(1))
                : ui.row(label, ui.spacer(), k.segmented(segments)).align(Align.CENTER).padding(Insets.symmetric(0, t.space(1))))
                .key("effort"));
        parts.add(k.item(Kit.Size.SM, false, List.of(k.icon(Icons.SETTINGS, 14).color(t.mutedForeground()),
                        k.text("Other services and keys…", Type.SM).color(t.mutedForeground()).maxLines(1).grow(1),
                        k.icon(Icons.CHEVRON_RIGHT, 12).color(t.mutedForeground())))
                .onPress(new Settings.Show(Settings.Section.MODEL)).key("settings"));

        var panel = ui.column(parts).gap(gap).width(WIDTH).height(total).padding(Insets.all(pad)).radius(t.radiusLg())
                .border(1, t.border()).background(t.card()).shadow(k.shadowLg()).clip();
        // a scrim under the panel closes the menu; a press on the panel's own blank parts is its own and closes nothing
        var place = menu.at().placement(WIDTH, total, t.space(2));
        var close = new Menus.CloseMenu();
        var grow = lotus.kit.Motion.popFrom(place.originX(), place.originY(), place.width(), place.height());
        var card = ui.row(panel.passThrough(false)).width(place.width()).height(place.height()).enter(grow)
                .exit(lotus.kit.Motion.leave(grow));
        var placed = ui.column(card).padding(Insets.of(place.top(), 0, 0, place.left())).passThrough(true);
        return ui.stack(ui.row().onPress(close).onContextMenu(a -> close), placed);
    }

    private static Node.Box<Pad.Msg> heading(Kit<Pad.Msg> k, String title, float height) {
        var t = k.theme();
        return k.ui().row(k.text(title, Type.XS).fontWeight(lotus.api.FontWeight.MEDIUM).color(t.mutedForeground()).maxLines(1))
                .align(Align.END).height(height).padding(Insets.of(0, k.metrics(Kit.Size.SM).padding(), 0, k.metrics(Kit.Size.SM).padding()));
    }

    private static Node.Box<Pad.Msg> note(Kit<Pad.Msg> k, String text, String detail, float height) {
        var t = k.theme();
        var ui = k.ui();
        var line = k.text(text, Type.SM).color(t.mutedForeground()).maxLines(1);
        var more = detail.isEmpty() ? ui.spacer() : k.text(detail, Type.XS).color(t.mutedForeground()).maxLines(1);
        return (detail.isEmpty() ? ui.column(ui.spacer(), line, ui.spacer()) : ui.column(ui.spacer(), line, more, ui.spacer()))
                .height(height).padding(Insets.symmetric(0, k.metrics(Kit.Size.SM).padding()));
    }

    /** One model: its name, a Free tag, how much it reads at once, and a check when it is the one running. */
    private static Node.Box<Pad.Msg> model(Kit<Pad.Msg> k, Catalog.Entry entry, Open open, boolean chosen, boolean running) {
        var t = k.theme();
        var ui = k.ui();
        var name = entry.name().isBlank() ? HarnessView.modelName(entry.id()) : entry.name();
        var parts = new ArrayList<Node<Pad.Msg>>();
        parts.add(k.text(name, Type.SM).fontSize(k.metrics(Kit.Size.SM).text()).color(t.foreground()).maxLines(1).grow(1));
        if (free(entry)) {
            parts.add(k.badge("Free", Kit.Variant.SECONDARY));
        }
        if (entry.context() > 0) {
            parts.add(k.text(HarnessView.tokens(entry.context()), Type.XS).color(t.mutedForeground()).noWrap());
        }
        float icon = k.metrics(Kit.Size.SM).icon();
        parts.add(running ? k.icon(Icons.CHECK, icon).color(t.foreground()) : ui.row().width(icon));
        return k.item(Kit.Size.SM, chosen, parts).onPress(new Pick(entry, open.backend()));
    }
}
