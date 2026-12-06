package lotus.agent.setup;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lotus.agent.Json;

/**
 * What was imported from Claude Code and Codex, kept in {@value #FILE}: each source key ({@code claude:skill:review},
 * {@code codex:mcp:context7}) with the item it became, and each source passed over because Lotuspad had its name
 * already. A source in the ledger is never imported again, so an item the user deleted stays deleted. A value;
 * reading and writing are pure.
 *
 * <p>Law ({@code LedgerLawsTest}): {@code parse(render(l))} is {@code l}.
 *
 * @param imported the sources copied in, each with its item
 * @param passed   the sources passed over, each with the item Lotuspad had
 */
public record Ledger(Map<String, Item> imported, Map<String, Item> passed) {

    /** Nothing imported. */
    public static final Ledger EMPTY = new Ledger(Map.of(), Map.of());

    /** The file, in {@code ~/.lotuspad}. */
    public static final String FILE = "imported.json";

    public Ledger {
        imported = Map.copyOf(imported);
        passed = Map.copyOf(passed);
    }

    /** Whether {@code source} was seen: copied in or passed over. */
    public boolean has(String source) {
        return imported.containsKey(source) || passed.containsKey(source);
    }

    /** This with {@code source} copied in as {@code item}. */
    public Ledger copied(String source, Item item) {
        var out = new LinkedHashMap<>(imported);
        out.put(source, item);
        return new Ledger(out, passed);
    }

    /** This with {@code source} passed over, Lotuspad having {@code item}. */
    public Ledger passed(String source, Item item) {
        var out = new LinkedHashMap<>(passed);
        out.put(source, item);
        return new Ledger(imported, out);
    }

    /** Where {@code item} was imported from, if it was: the agent of the first source copied in as it, by key. */
    public Optional<Origin> origin(Item item) {
        return new TreeMap<>(imported).entrySet().stream().filter(e -> e.getValue().equals(item)).map(Map.Entry::getKey)
                .findFirst().flatMap(source -> {
                    for (var o : Origin.values()) {
                        if (source.startsWith(o.key() + ":")) {
                            return Optional.of(o);
                        }
                    }
                    return Optional.empty();
                });
    }

    /** The file's text, sources in order; {@link #parse} reads it back. */
    public String render() {
        return new Json.Obj(Map.of("imported", json(imported), "passed", json(passed))).render() + "\n";
    }

    private static Json json(Map<String, Item> map) {
        var fields = new TreeMap<String, Json>();
        map.forEach((source, item) -> fields.put(source, new Json.Str(item.key())));
        return new Json.Obj(fields);
    }

    /** The ledger {@code text} holds; an entry that cannot be read is left out. */
    public static Ledger parse(String text) {
        var root = text == null ? Optional.<Json.Obj>empty() : Json.object(text);
        return new Ledger(read(root, "imported"), read(root, "passed"));
    }

    private static Map<String, Item> read(Optional<Json.Obj> root, String key) {
        var out = new LinkedHashMap<String, Item>();
        if (root.flatMap(o -> o.get(key)).orElse(null) instanceof Json.Obj o) {
            o.fields().forEach((source, item) -> {
                if (item instanceof Json.Str(var k)) {
                    Item.parse(k).ifPresent(i -> out.put(source, i));
                }
            });
        }
        return out;
    }
}
