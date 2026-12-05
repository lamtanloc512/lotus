package lotus.pad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Json;

/**
 * Which extensions are installed, kept in {@code extensions.json} beside their folders: each one's id, version,
 * folder, whether it is on, and where it came from. A value; reading and writing are pure.
 *
 * <p>Laws ({@code ExtensionIndexLawsTest}): {@code parse(render(i))} is {@code i}; {@link #with} keeps one entry per
 * id, sorted by id; {@code with(e).without(e.id())} is {@code without(e.id())}.
 *
 * @param entries the installed extensions, one per id, sorted by id
 */
record ExtensionIndex(List<Entry> entries) {

    /** No extension installed. */
    static final ExtensionIndex EMPTY = new ExtensionIndex(List.of());

    /** The file's name, in the extensions folder. */
    static final String FILE = "extensions.json";

    ExtensionIndex {
        var sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(Entry::id));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).id().equals(sorted.get(i - 1).id())) {
                throw new IllegalArgumentException("installed twice: " + sorted.get(i).id());
            }
        }
        entries = List.copyOf(sorted);
    }

    /** Where an extension came from. */
    enum Source {
        /** A file or folder the user chose. */
        FILE("file"),
        /** The Open VSX registry. */
        OPEN_VSX("open-vsx");

        final String word;

        Source(String word) {
            this.word = word;
        }

        static Optional<Source> of(String word) {
            for (var s : values()) {
                if (s.word.equals(word)) {
                    return Optional.of(s);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * An installed extension.
     *
     * @param id      its manifest's id
     * @param version its version
     * @param folder  its folder's name, in the extensions folder
     * @param enabled whether what it contributes is offered
     * @param source  where it came from
     */
    record Entry(String id, Semver version, String folder, boolean enabled, Source source) {
        Entry {
            if (!ExtensionManifest.validId(id)) {
                throw new IllegalArgumentException("not an extension id: " + id);
            }
            Objects.requireNonNull(version, "version");
            if (ExtensionManifest.inside(folder).filter(f -> f.equals(folder) && !f.contains("/")).isEmpty()) {
                throw new IllegalArgumentException("not a folder name: " + folder);
            }
            Objects.requireNonNull(source, "source");
        }

        /** This entry turned on or off. */
        Entry enabled(boolean on) {
            return new Entry(id, version, folder, on, source);
        }
    }

    /** The folder an extension's version is kept in. */
    static String folderOf(String id, Semver version) {
        return id + "-" + version;
    }

    /** The extension {@code id}, if installed. */
    Optional<Entry> get(String id) {
        return entries.stream().filter(e -> e.id().equals(id)).findFirst();
    }

    /** This index with {@code e} in place of any entry of its id. */
    ExtensionIndex with(Entry e) {
        var out = new ArrayList<Entry>(entries.size() + 1);
        for (var x : entries) {
            if (!x.id().equals(e.id())) {
                out.add(x);
            }
        }
        out.add(e);
        return new ExtensionIndex(out);
    }

    /** This index without the extension {@code id}. */
    ExtensionIndex without(String id) {
        return new ExtensionIndex(entries.stream().filter(e -> !e.id().equals(id)).toList());
    }

    /** The file's text, which {@link #parse} reads back. */
    String render() {
        var out = new StringBuilder("{\n  \"extensions\": [");
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.get(i);
            out.append(i == 0 ? "\n" : ",\n").append("    {\"id\": ").append(ExtensionManifest.quote(e.id()))
                    .append(", \"version\": ").append(ExtensionManifest.quote(e.version().toString()))
                    .append(", \"folder\": ").append(ExtensionManifest.quote(e.folder()))
                    .append(", \"enabled\": ").append(e.enabled())
                    .append(", \"source\": ").append(ExtensionManifest.quote(e.source().word)).append('}');
        }
        return out.append(entries.isEmpty() ? "]\n}\n" : "\n  ]\n}\n").toString();
    }

    /** The index {@code text} holds; an entry that cannot be read, or a second one of an id, is left out. */
    static ExtensionIndex parse(String text) {
        var root = text == null ? Optional.<Json.Obj>empty() : Json.object(text);
        var out = new ArrayList<Entry>();
        var seen = new java.util.HashSet<String>();
        for (var item : root.map(o -> o.array("extensions")).orElse(List.of())) {
            if (!(item instanceof Json.Obj o)) {
                continue;
            }
            try {
                var id = o.text("id").orElse("");
                var version = Semver.parse(o.text("version").orElse("")).orElseThrow();
                var source = Source.of(o.text("source").orElse("file")).orElse(Source.FILE);
                var e = new Entry(id, version, o.text("folder").orElse(folderOf(id, version)),
                        !"false".equals(o.text("enabled").orElse("true")), source);
                if (seen.add(id)) {
                    out.add(e);
                }
            } catch (RuntimeException e) {
                continue;
            }
        }
        return new ExtensionIndex(out);
    }
}
