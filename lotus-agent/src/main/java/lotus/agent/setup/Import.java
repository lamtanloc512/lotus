package lotus.agent.setup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Which of what Claude Code and Codex have Lotuspad should copy in: what its ledger has not seen, under a name it does
 * not have. Pure: the shell ({@code Importer}) finds, copies and writes.
 *
 * <p>Laws ({@code ImportLawsTest}): planning again after a plan was carried out copies nothing (importing twice is
 * importing once); a source in the ledger is never copied, so an item the user deleted never comes back; an item
 * Lotuspad has is never copied; no two copies are the same item; every source found is in the ledger after.
 */
public final class Import {

    private Import() {
    }

    /**
     * Something another agent has.
     *
     * @param source its key: {@code claude:skill:review}, {@code codex:mcp:context7}
     * @param item   what it would be in Lotuspad
     * @param from   which agent has it
     */
    public record Found(String source, Item item, Origin from) {
        public Found {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(item, "item");
            Objects.requireNonNull(from, "from");
        }

        /** The source key of {@code item} found in {@code from}'s settings. */
        public static Found of(Origin from, Item item) {
            return new Found(from.key() + ":" + item.key(), item, from);
        }
    }

    /**
     * What to copy, in the order found, and the ledger once it is copied.
     *
     * @param copy  what to copy in
     * @param after the ledger with every source found recorded
     */
    public record Plan(List<Found> copy, Ledger after) {
        public Plan {
            copy = List.copyOf(copy);
            Objects.requireNonNull(after, "after");
        }
    }

    /**
     * What of {@code found} to copy, given the {@code ledger} and the items Lotuspad {@code has}: the first source of an
     * item neither has seen. Every source found is recorded, copied or not.
     */
    public static Plan plan(Ledger ledger, Set<Item> has, List<Found> found) {
        var copy = new ArrayList<Found>();
        var taken = new HashSet<>(has);
        var after = ledger;
        for (var f : found) {
            if (after.has(f.source())) {
                continue;
            }
            if (taken.add(f.item())) {
                copy.add(f);
                after = after.copied(f.source(), f.item());
            } else {
                after = after.passed(f.source(), f.item());
            }
        }
        return new Plan(copy, after);
    }
}
