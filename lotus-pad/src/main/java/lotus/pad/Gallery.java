package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.api.Result;

/**
 * Where themes are found to install: a registry of VS Code extensions. {@link OpenVsx} reads Open VSX
 * ({@code open-vsx.org}). Searching and fetching go over the network, so call them from a command.
 */
interface Gallery {

    /**
     * An extension the registry offers.
     *
     * @param namespace   its publisher, as the registry spells it
     * @param name        its name, as the registry spells it
     * @param title       its name for people
     * @param description one line about it, or {@code ""}
     * @param version     its newest version
     * @param downloads   how many times it was downloaded
     */
    record Listing(String namespace, String name, String title, String description, Semver version, long downloads) {
        public Listing {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(version, "version");
            if (!ExtensionManifest.validId(namespace.toLowerCase(Locale.ROOT) + "." + name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("not an extension: " + namespace + "." + name);
            }
        }

        /** Its id once installed: {@code namespace.name} in lower case. */
        String id() {
            return (namespace + "." + name).toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What the registry says of an extension beyond its listing.
     *
     * @param listing    the listing it is about
     * @param themes     the colour themes its manifest names, in order
     * @param license    its licence as its manifest names it, or {@code ""}
     * @param repository where its source is, or {@code ""}
     * @param published  when this version was published, as the registry wrote it ({@code 2025-01-01T03:32:58Z}),
     *                   or {@code ""}
     * @param size       the package's size in bytes, or 0 when not said
     * @param verified   whether the registry verified its publisher
     * @param tags       its tags, without the registry's own ({@code __web_extension})
     * @param readme     the start of its README, read; empty when it has none
     */
    record Details(Listing listing, List<ExtensionManifest.Theme> themes, String license, String repository,
                   String published, long size, boolean verified, List<String> tags, List<Markdown.Block> readme) {
        public Details {
            Objects.requireNonNull(listing, "listing");
            themes = List.copyOf(themes);
            Objects.requireNonNull(license, "license");
            Objects.requireNonNull(repository, "repository");
            Objects.requireNonNull(published, "published");
            tags = List.copyOf(tags);
            readme = List.copyOf(readme);
        }
    }

    /**
     * A colour theme of an extension that is not installed, read to be looked at.
     *
     * @param theme what the manifest says of it
     * @param look  how it looks
     */
    record Preview(ExtensionManifest.Theme theme, lotus.kit.Look look) {
        public Preview {
            Objects.requireNonNull(theme, "theme");
            Objects.requireNonNull(look, "look");
        }
    }

    /**
     * The extensions giving a colour theme that match {@code query}, most downloaded first; every one for a blank query.
     * Icon themes and other extensions without a colour theme are left out.
     */
    List<Listing> search(String query) throws IOException;

    /** What the registry says of {@code listing}: its themes, licence, source, tags and README. */
    Details details(Listing listing) throws IOException;

    /**
     * Each colour theme of {@code listing} as it looks, read from its package in a folder that is removed after,
     * without installing it.
     */
    default List<Preview> preview(Listing listing) throws IOException {
        var dir = Files.createTempDirectory("lotuspad-preview");
        try {
            var store = new Extensions.Folder(dir.resolve("extensions"));
            var installed = store.install(fetch(listing, Files.createDirectory(dir.resolve("download"))),
                    ExtensionIndex.Source.OPEN_VSX);
            var out = new ArrayList<Preview>();
            for (var t : installed.manifest().themes()) {
                out.add(new Preview(t, store.theme(installed.entry().id(), t.label())));
            }
            return out;
        } finally {
            try (var walk = Files.walk(dir)) {
                for (var f : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }

    /**
     * Downloads {@code listing} into the empty folder {@code dir} as a {@code .vsix}, after checking that it gives a
     * colour theme, and checks its SHA-256 against the registry's.
     *
     * @return the downloaded package
     * @throws IOException when it cannot be fetched, gives no colour theme, or its digest is not the registry's
     */
    Path fetch(Listing listing, Path dir) throws IOException;

    /** No registry: nothing is found. */
    Gallery NONE = new Gallery() {
        @Override
        public List<Listing> search(String query) {
            return List.of();
        }

        @Override
        public Details details(Listing listing) throws IOException {
            throw new IOException("no registry to ask");
        }

        @Override
        public Path fetch(Listing listing, Path dir) throws IOException {
            throw new IOException("no registry to fetch from");
        }
    };

    /**
     * Open VSX's API. Its pure parts, {@link #searchUri}, {@link #parse}, {@link #digest} and the file addresses, are
     * tested apart from the network.
     *
     * @param home      the registry, {@code https://open-vsx.org}
     * @param transport fetches over HTTPS
     * @param known     whether each version found before gives a colour theme
     */
    record OpenVsx(URI home, ManagedServers.Transport transport, Known known) implements Gallery {

        /** The registry at {@code home} over {@code transport}, nothing known yet. */
        OpenVsx(URI home, ManagedServers.Transport transport) {
            this(home, transport, new Known(KNOWN));
        }

        /** How many versions {@link Known} remembers. */
        static final int KNOWN = 512;

        /**
         * Whether each extension version found before gives a colour theme, the least recently asked forgotten past a
         * bound. A version's package never changes, so an answer stays true. Thread-safe.
         */
        static final class Known {
            private final java.util.LinkedHashMap<String, Boolean> answers;

            Known(int bound) {
                this.answers = new java.util.LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> eldest) {
                        return size() > bound;
                    }
                };
            }

            synchronized Optional<Boolean> get(String key) {
                return Optional.ofNullable(answers.get(key));
            }

            synchronized void put(String key, boolean gives) {
                answers.put(key, gives);
            }

            synchronized int size() {
                return answers.size();
            }
        }

        /** Open VSX itself. */
        static final URI OPEN_VSX = URI.create("https://open-vsx.org");

        /** How many results one search shows. */
        static final int PAGE = 30;

        /** The largest package downloaded. */
        static final long LIMIT = 64L << 20;

        private static final Pattern HEX = Pattern.compile("(?i)\\b([0-9a-f]{64})\\b");

        public OpenVsx {
            if (!"https".equalsIgnoreCase(home.getScheme())) {
                throw new IllegalArgumentException("not an https registry: " + home);
            }
            Objects.requireNonNull(transport, "transport");
            Objects.requireNonNull(known, "known");
        }

        /** Open VSX over the JDK's HTTPS client. */
        static OpenVsx standard() {
            return new OpenVsx(OPEN_VSX, new HttpTransport());
        }

        @Override
        public List<Listing> search(String query) throws IOException {
            return switch (parse(transport.text(searchUri(home, query)))) {
                case Result.Ok<List<Listing>>(var found) -> colourThemes(found);
                case Result.Err<List<Listing>>(var why) -> throw new IOException(why);
            };
        }

        /**
         * The listings of {@code found} that give a colour theme, in order: each manifest is read at once on its own
         * virtual thread, unless {@link #known} remembers its version. One that cannot be fetched is kept, so a slow
         * answer hides nothing, and its install says what is wrong.
         */
        List<Listing> colourThemes(List<Listing> found) throws IOException {
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var asked = found.stream().map(l -> pool.submit(() -> givesColourTheme(l))).toList();
                var out = new java.util.ArrayList<Listing>();
                for (int i = 0; i < found.size(); i++) {
                    if (asked.get(i).get()) {
                        out.add(found.get(i));
                    }
                }
                return List.copyOf(out);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("the search was stopped", e);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException(e.getCause());
            }
        }

        private boolean givesColourTheme(Listing listing) {
            var key = listing.id() + "@" + listing.version();
            var remembered = known.get(key);
            if (remembered.isPresent()) {
                return remembered.get();
            }
            try {
                boolean gives = ExtensionManifest.vscode(transport.text(file(home, listing, "package.json")))
                        .fold(m -> !m.themes().isEmpty(), e -> false);
                known.put(key, gives);
                return gives;
            } catch (IOException | RuntimeException e) {
                return true;
            }
        }

        @Override
        public Details details(Listing listing) throws IOException {
            var about = transport.text(home.resolve("/api/" + segment(listing.namespace()) + "/"
                    + segment(listing.name()) + "/" + segment(listing.version().toString())));
            var themes = ExtensionManifest.vscode(transport.text(file(home, listing, "package.json")))
                    .fold(ExtensionManifest::themes, e -> List.<ExtensionManifest.Theme>of());
            var readme = readme(home, about).map(uri -> {
                try {
                    return transport.text(uri);
                } catch (IOException e) {
                    return "";
                }
            }).orElse("");
            return details(listing, themes, about, readme);
        }

        @Override
        public Path fetch(Listing listing, Path dir) throws IOException {
            var manifest = ExtensionManifest.vscode(transport.text(file(home, listing, "package.json")));
            switch (manifest) {
                case Result.Err<ExtensionManifest>(var why) -> throw new IOException(listing.title() + ": " + why);
                case Result.Ok<ExtensionManifest>(var m) -> {
                    if (m.themes().isEmpty()) {
                        throw new IOException(listing.title() + " gives no colour theme (icon themes and other "
                                + "extensions are not used yet)");
                    }
                }
            }
            var expected = digest(transport.text(file(home, listing, listing.namespace() + "." + listing.name() + "-"
                    + listing.version() + ".sha256")))
                    .orElseThrow(() -> new IOException("the registry gives no SHA-256 for " + listing.title()));
            var vsix = dir.resolve(listing.id() + "-" + listing.version() + ".vsix");
            var tooLarge = listing.title() + " is larger than a theme should be";
            try {
                transport.download(file(home, listing, listing.namespace() + "." + listing.name() + "-"
                        + listing.version() + ".vsix"), vsix, (done, total) -> {
                            if (done > LIMIT || total > LIMIT) {
                                throw new java.io.UncheckedIOException(new IOException(tooLarge));
                            }
                        });
            } catch (java.io.UncheckedIOException e) {
                throw e.getCause();
            }
            if (Files.size(vsix) > LIMIT) {
                throw new IOException(tooLarge);
            }
            var actual = sha256(vsix);
            if (!actual.equalsIgnoreCase(expected)) {
                throw new IOException("the download of " + listing.title() + " is not what the registry published"
                        + " (SHA-256 " + actual + ", expected " + expected + ")");
            }
            return vsix;
        }

        /** The search for colour themes matching {@code query}, most downloaded first. */
        static URI searchUri(URI home, String query) {
            var q = URLEncoder.encode(query == null ? "" : query.strip(), StandardCharsets.UTF_8);
            return home.resolve("/api/-/search?category=Themes&sortBy=downloadCount&sortOrder=desc&size=" + PAGE
                    + "&query=" + q);
        }

        /** The address of {@code name}, one of the files of {@code listing}'s version. */
        static URI file(URI home, Listing listing, String name) {
            return home.resolve("/api/" + segment(listing.namespace()) + "/" + segment(listing.name()) + "/"
                    + segment(listing.version().toString()) + "/file/" + segment(name));
        }

        private static String segment(String s) {
            return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
        }

        /**
         * The listings a search answered, in its order; an entry without a valid namespace, name or version, or a
         * deprecated one, is left out.
         */
        static Result<List<Listing>> parse(String json) {
            var root = json == null ? Optional.<Json.Obj>empty() : Json.object(json);
            if (root.isEmpty()) {
                return Result.err("Open VSX did not answer with a list of extensions");
            }
            var out = new ArrayList<Listing>();
            for (var item : root.get().array("extensions")) {
                if (!(item instanceof Json.Obj o) || "true".equals(o.text("deprecated").orElse("false"))) {
                    continue;
                }
                try {
                    var version = Semver.parse(o.text("version").orElse("")).orElseThrow();
                    var name = o.text("name").orElse("");
                    long downloads;
                    try {
                        downloads = Long.parseLong(o.text("downloadCount").orElse("0"));
                    } catch (NumberFormatException e) {
                        downloads = 0;
                    }
                    out.add(new Listing(o.text("namespace").orElse(""), name,
                            o.text("displayName").filter(s -> !s.isBlank()).orElse(name).strip(),
                            o.text("description").orElse("").strip(), version, downloads));
                } catch (RuntimeException e) {
                    continue;
                }
            }
            return Result.ok(List.copyOf(out));
        }

        /** The most of a README read: the rest is cut. */
        static final int README_LINES = 400;

        /**
         * The details of {@code listing} from the registry's answer {@code about} about it and its {@code readme}:
         * what cannot be read is left empty.
         */
        static Details details(Listing listing, List<ExtensionManifest.Theme> themes, String about, String readme) {
            var o = Json.object(about == null ? "" : about);
            var license = o.flatMap(j -> j.text("license")).orElse("").strip();
            var repository = o.flatMap(j -> j.text("repository")).orElse("").strip();
            var published = o.flatMap(j -> j.text("timestamp")).orElse("").strip();
            long size = o.flatMap(j -> j.get("downloadSizes")).filter(j -> j instanceof Json.Obj)
                    .flatMap(j -> ((Json.Obj) j).text("universal")).map(OpenVsx::number).orElse(0L);
            var verified = o.flatMap(j -> j.text("verified")).map("true"::equals).orElse(false);
            var tags = o.map(j -> j.array("tags")).orElse(List.of()).stream()
                    .flatMap(j -> j.scalarText().stream()).map(String::strip)
                    .filter(tag -> !tag.isEmpty() && !tag.startsWith("__")).distinct().limit(12).toList();
            var lines = (readme == null ? "" : readme).lines().limit(README_LINES).toList();
            return new Details(listing, themes, license, https(repository).orElse(""), published, size, verified, tags,
                    Markdown.read(String.join("\n", lines)));
        }

        /** The README's address in {@code about}, when it is on {@code home}'s host over HTTPS. */
        static Optional<URI> readme(URI home, String about) {
            return Json.object(about == null ? "" : about).flatMap(j -> j.get("files"))
                    .filter(j -> j instanceof Json.Obj).flatMap(j -> ((Json.Obj) j).text("readme"))
                    .flatMap(text -> {
                        try {
                            var uri = URI.create(text.strip());
                            return "https".equalsIgnoreCase(uri.getScheme())
                                    && home.getHost().equalsIgnoreCase(uri.getHost()) ? Optional.of(uri)
                                    : Optional.<URI>empty();
                        } catch (IllegalArgumentException e) {
                            return Optional.empty();
                        }
                    });
        }

        /** {@code address} as a web page to open: an https address, without git's {@code git+} and {@code .git}. */
        static Optional<String> https(String address) {
            var a = address.strip();
            if (a.startsWith("git+")) {
                a = a.substring(4);
            }
            if (a.endsWith(".git")) {
                a = a.substring(0, a.length() - 4);
            }
            try {
                var uri = URI.create(a);
                return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? Optional.of(a)
                        : Optional.empty();
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        private static long number(String text) {
            try {
                return Math.max(0, Long.parseLong(text.strip()));
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        /** The SHA-256 a {@code .sha256} file names: its first run of 64 hexadecimal digits, in lower case. */
        static Optional<String> digest(String text) {
            if (text == null) {
                return Optional.empty();
            }
            var m = HEX.matcher(text);
            return m.find() ? Optional.of(m.group(1).toLowerCase(Locale.ROOT)) : Optional.empty();
        }

        static String sha256(Path file) throws IOException {
            try {
                var md = MessageDigest.getInstance("SHA-256");
                try (var in = Files.newInputStream(file)) {
                    var buffer = new byte[1 << 16];
                    for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                        md.update(buffer, 0, n);
                    }
                }
                return HexFormat.of().formatHex(md.digest());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
