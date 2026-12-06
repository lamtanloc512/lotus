package lotus.agent.setup;

import java.util.List;
import java.util.Objects;

/**
 * What Lotuspad has for a project and how it is switched, as read at one moment: the items ({@link Effective.Entry}),
 * the plugins' own on/off, the global layer and the project's. A value; {@link SetupStore#read} reads it.
 *
 * @param inventory every item, on or off
 * @param plugins   each installed plugin's own switch ({@code plugins.json}), for every target
 * @param global    {@code ~/.lotuspad/setup.json}
 * @param project   the project's {@code .lotuspad/setup.json}
 * @param problems  what could not be read
 */
public record Snapshot(List<Effective.Entry> inventory, Switches plugins, Switches global, Switches project,
                       List<String> problems) {

    /** Nothing read. */
    public static final Snapshot EMPTY = new Snapshot(List.of(), Switches.EMPTY, Switches.EMPTY, Switches.EMPTY,
            List.of());

    public Snapshot {
        inventory = List.copyOf(inventory);
        Objects.requireNonNull(plugins, "plugins");
        Objects.requireNonNull(global, "global");
        Objects.requireNonNull(project, "project");
        problems = List.copyOf(problems);
    }

    /** The layers for every project: the plugins' own switches under the global ones. */
    public Switches globalLayers() {
        return plugins.combine(global);
    }

    /** Every layer, the project's last. */
    public Switches layers() {
        return globalLayers().combine(project);
    }

    /** What {@code target} gets in this project. */
    public List<Effective.Entry> effective(Target target) {
        return Effective.of(inventory, layers(), target);
    }

    /** Whether {@code target} gets {@code e} here. */
    public boolean on(Effective.Entry e, Target target) {
        return Effective.on(e, layers(), target);
    }
}
