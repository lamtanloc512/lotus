package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What the watcher follows is what the panel shows, never the tree: a project with tens of thousands of folders
 * (a {@code node_modules}) costs the system one watch for each folder opened, so launch registers one.
 */
class WatchedFoldersTest {

    private static final Path ROOT = Path.of("/proj");

    private static Pad.Model model(int folders, int opened) {
        var listings = new HashMap<Path, List<Disk.Entry>>();
        var entries = new ArrayList<Disk.Entry>();
        var expanded = new HashSet<Path>(List.of(ROOT));
        for (int i = 0; i < folders; i++) {
            var folder = ROOT.resolve("pkg" + i);
            entries.add(new Disk.Entry(folder, true));
            listings.put(folder, List.of(new Disk.Entry(folder.resolve("a.js"), false)));
            if (i < opened) {
                expanded.add(folder);
            }
        }
        listings.put(ROOT, entries);
        return Pad.initial(ROOT).tree(Map.copyOf(listings), expanded);
    }

    @Property
    void theFoldersFollowedAreTheRootAndTheOnesOpened(@ForAll @IntRange(min = 0, max = 400) int folders,
                                                      @ForAll @IntRange(min = 0, max = 40) int opened) {
        int open = Math.min(folders, opened);
        assertThat(Pad.watched(model(folders, open))).hasSize(1 + open);
    }

    @Example
    void aTreeOfThousandsOfFoldersIsOneWatchUntilOpened() {
        assertThat(Pad.watched(model(5_000, 0))).containsExactly(ROOT);
    }
}
