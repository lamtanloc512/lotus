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

    /** The colour themes matching {@code query}, most downloaded first; every theme for a blank query. */
    List<Listing> search(String query) throws IOException;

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
     */
    record OpenVsx(URI home, ManagedServers.Transport transport) implements Gallery {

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
        }

        /** Open VSX over the JDK's HTTPS client. */
        static OpenVsx standard() {
            return new OpenVsx(OPEN_VSX, new HttpTransport());
        }

        @Override
        public List<Listing> search(String query) throws IOException {
            return switch (parse(transport.text(searchUri(home, query)))) {
                case Result.Ok<List<Listing>>(var found) -> found;
                case Result.Err<List<Listing>>(var why) -> throw new IOException(why);
            };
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
