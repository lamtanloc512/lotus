package lotus.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What the user added: the marketplaces, and the plugins installed with whether each is on, kept in {@value #FILE} in
 * the plugins folder. A plugin from a marketplace is {@code name@marketplace}; one installed from a folder is its
 * name alone. A value; reading and writing are pure.
 *
 * <p>Laws ({@code PluginIndexLawsTest}): {@code parse(render(i))} is {@code i}; {@link #with(Plugin)} keeps one entry
 * per id, sorted by id, and {@link #with(Market)} one per name; {@code with(p).without(p.id())} is
 * {@code without(p.id())}.
 *
 * @param markets the marketplaces, one per name, sorted by name
 * @param plugins the installed plugins, one per id, sorted by id
 */
public record PluginIndex(List<Market> markets, List<Plugin> plugins) {

    /** Nothing added. */
    public static final PluginIndex EMPTY = new PluginIndex(List.of(), List.of());

    /** The file's name, in the plugins folder. */
    public static final String FILE = "plugins.json";

    public PluginIndex {
        markets = unique(markets, Market::name, "added twice: ");
        plugins = unique(plugins, Plugin::id, "installed twice: ");
    }

    private static <T> List<T> unique(List<T> items, java.util.function.Function<T, String> key, String twice) {
        var sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing(key));
        for (int i = 1; i < sorted.size(); i++) {
            if (key.apply(sorted.get(i)).equals(key.apply(sorted.get(i - 1)))) {
                throw new IllegalArgumentException(twice + key.apply(sorted.get(i)));
            }
        }
        return List.copyOf(sorted);
    }

    /**
     * A marketplace the user added.
     *
     * @param name  its name, from its list
     * @param where where it is, as the user wrote it ({@link Plugins.Where#text})
     */
    public record Market(String name, String where) {
        public Market {
            if (!Plugins.validName(name)) {
                throw new IllegalArgumentException("not a marketplace name: " + name);
            }
            if (Plugins.Where.parse(where).filter(w -> w.text().equals(where)).isEmpty()) {
                throw new IllegalArgumentException("not where a marketplace is: " + where);
            }
        }

        /** Where it is, read. */
        public Plugins.Where place() {
            return Plugins.Where.parse(where).orElseThrow();
        }
    }

    /**
     * An installed plugin.
     *
     * @param name    its name
     * @param market  the marketplace it came from, or {@code ""} for a folder the user chose
     * @param version its version when installed, or {@code ""}
     * @param enabled whether the agent uses it
     */
    public record Plugin(String name, String market, String version, boolean enabled) {
        public Plugin {
            if (!Plugins.validName(name)) {
                throw new IllegalArgumentException("not a plugin name: " + name);
            }
            if (!market.isEmpty() && !Plugins.validName(market)) {
                throw new IllegalArgumentException("not a marketplace name: " + market);
            }
            Objects.requireNonNull(version, "version");
        }

        /** Its id: {@code name@market}, or its name alone. */
        public String id() {
            return market.isEmpty() ? name : name + "@" + market;
        }

        /** Its folder, from the plugins folder. */
        public String folder() {
            return "installed/" + (market.isEmpty() ? "_" : market) + "/" + name;
        }

        /** Its folder for what it keeps, from the plugins folder. */
        public String data() {
            return "data/" + (market.isEmpty() ? "_" : market) + "/" + name;
        }

        /** This plugin turned on or off. */
        public Plugin enabled(boolean on) {
            return new Plugin(name, market, version, on);
        }
    }

    /** The plugin {@code id}, if installed. */
    public Optional<Plugin> plugin(String id) {
        return plugins.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** The marketplace {@code name}, if added. */
    public Optional<Market> market(String name) {
        return markets.stream().filter(m -> m.name().equals(name)).findFirst();
    }

    /** The plugins that are on. */
    public List<Plugin> enabled() {
        return plugins.stream().filter(Plugin::enabled).toList();
    }

    /** This index with {@code p} in place of any plugin of its id. */
    public PluginIndex with(Plugin p) {
        var out = new ArrayList<>(plugins.stream().filter(x -> !x.id().equals(p.id())).toList());
        out.add(p);
        return new PluginIndex(markets, out);
    }

    /** This index with {@code m} in place of any marketplace of its name. */
    public PluginIndex with(Market m) {
        var out = new ArrayList<>(markets.stream().filter(x -> !x.name().equals(m.name())).toList());
        out.add(m);
        return new PluginIndex(out, plugins);
    }

    /** This index without the plugin {@code id}. */
    public PluginIndex without(String id) {
        return new PluginIndex(markets, plugins.stream().filter(p -> !p.id().equals(id)).toList());
    }

    /** This index without the marketplace {@code name}; its plugins stay installed. */
    public PluginIndex withoutMarket(String name) {
        return new PluginIndex(markets.stream().filter(m -> !m.name().equals(name)).toList(), plugins);
    }

    /** The file's text, which {@link #parse} reads back. */
    public String render() {
        var out = new StringBuilder("{\n  \"marketplaces\": [");
        for (int i = 0; i < markets.size(); i++) {
            var m = markets.get(i);
            out.append(i == 0 ? "\n" : ",\n").append("    {\"name\": ").append(McpServers.quote(m.name()))
                    .append(", \"where\": ").append(McpServers.quote(m.where())).append('}');
        }
        out.append(markets.isEmpty() ? "],\n" : "\n  ],\n").append("  \"plugins\": [");
        for (int i = 0; i < plugins.size(); i++) {
            var p = plugins.get(i);
            out.append(i == 0 ? "\n" : ",\n").append("    {\"name\": ").append(McpServers.quote(p.name()))
                    .append(", \"marketplace\": ").append(McpServers.quote(p.market()))
                    .append(", \"version\": ").append(McpServers.quote(p.version()))
                    .append(", \"enabled\": ").append(p.enabled()).append('}');
        }
        return out.append(plugins.isEmpty() ? "]\n}\n" : "\n  ]\n}\n").toString();
    }

    /** The index {@code text} holds; an entry that cannot be read, or a second one of an id, is left out. */
    public static PluginIndex parse(String text) {
        var root = text == null ? Optional.<Json.Obj>empty() : Json.object(text);
        var markets = new ArrayList<Market>();
        var names = new HashSet<String>();
        for (var item : root.map(o -> o.array("marketplaces")).orElse(List.of())) {
            if (item instanceof Json.Obj o) {
                try {
                    var m = new Market(o.text("name").orElse(""), o.text("where").orElse(""));
                    if (names.add(m.name())) {
                        markets.add(m);
                    }
                } catch (RuntimeException e) {
                    continue;
                }
            }
        }
        var plugins = new ArrayList<Plugin>();
        var ids = new HashSet<String>();
        for (var item : root.map(o -> o.array("plugins")).orElse(List.of())) {
            if (item instanceof Json.Obj o) {
                try {
                    var p = new Plugin(o.text("name").orElse(""), o.text("marketplace").orElse(""),
                            o.text("version").orElse(""),
                            !(o.get("enabled").orElse(null) instanceof Json.Bool(var on)) || on);
                    if (ids.add(p.id())) {
                        plugins.add(p);
                    }
                } catch (RuntimeException e) {
                    continue;
                }
            }
        }
        return new PluginIndex(markets, plugins);
    }
}
