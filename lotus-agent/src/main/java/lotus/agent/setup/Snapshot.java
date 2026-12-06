package lotus.agent.setup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What Lotuspad has for a project and how it is switched, as read at one moment: the items ({@link Effective.Entry}),
 * the plugins' own on/off, what the import left ({@link Ledger#defaults}), the global layer and the project's.
 * Immutable; {@link SetupStore#read} reads it. The layers are combined and the items indexed once, when it is made, so
 * asking about an item costs the same however many there are: a view asks about every item on every frame.
 */
public final class Snapshot {

    /** Nothing read. */
    public static final Snapshot EMPTY = new Snapshot(List.of(), Switches.EMPTY, Switches.EMPTY, Switches.EMPTY,
            Switches.EMPTY, List.of());

    private final List<Effective.Entry> inventory;
    private final Switches plugins;
    private final Switches imported;
    private final Switches global;
    private final Switches project;
    private final List<String> problems;
    private final Switches globalLayers;
    private final Switches layers;
    private final Map<Item, Effective.Entry> byItem;

    /**
     * @param inventory every item, on or off
     * @param plugins   each installed plugin's own switch ({@code plugins.json}), for every target
     * @param imported  the import's switches: each item imported only for the agents that had it
     * @param global    {@code ~/.lotuspad/setup.json}
     * @param project   the project's {@code .lotuspad/setup.json}
     * @param problems  what could not be read
     */
    public Snapshot(List<Effective.Entry> inventory, Switches plugins, Switches imported, Switches global,
                    Switches project, List<String> problems) {
        this.inventory = List.copyOf(inventory);
        this.plugins = Objects.requireNonNull(plugins, "plugins");
        this.imported = Objects.requireNonNull(imported, "imported");
        this.global = Objects.requireNonNull(global, "global");
        this.project = Objects.requireNonNull(project, "project");
        this.problems = List.copyOf(problems);
        this.globalLayers = plugins.combine(imported).combine(global);
        this.layers = globalLayers.combine(project);
        var index = new HashMap<Item, Effective.Entry>();
        this.inventory.forEach(e -> index.putIfAbsent(e.item(), e));
        this.byItem = Map.copyOf(index);
    }

    /** Every item, on or off. */
    public List<Effective.Entry> inventory() {
        return inventory;
    }

    /** Each installed plugin's own switch. */
    public Switches plugins() {
        return plugins;
    }

    /** The import's switches. */
    public Switches imported() {
        return imported;
    }

    /** {@code ~/.lotuspad/setup.json}. */
    public Switches global() {
        return global;
    }

    /** The project's {@code .lotuspad/setup.json}. */
    public Switches project() {
        return project;
    }

    /** What could not be read. */
    public List<String> problems() {
        return problems;
    }

    /** The layers for every project: the plugins' own switches, then the import's, under the global ones. */
    public Switches globalLayers() {
        return globalLayers;
    }

    /** Every layer, the project's last. */
    public Switches layers() {
        return layers;
    }

    /** The first item of the inventory that is {@code item}. */
    public Optional<Effective.Entry> entry(Item item) {
        return Optional.ofNullable(byItem.get(item));
    }

    /** What {@code target} gets in this project. */
    public List<Effective.Entry> effective(Target target) {
        return Effective.of(inventory, layers, target);
    }

    /** Whether {@code target} gets {@code e} here. */
    public boolean on(Effective.Entry e, Target target) {
        return Effective.on(e, layers, target);
    }
}
