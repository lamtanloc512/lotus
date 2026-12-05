package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lotus.api.Result;
import lotus.kit.Look;

/**
 * The extensions installed for the user: what each one is ({@link ExtensionManifest}), whether it is on, and its
 * themes. Every method reads or writes the disk, so call them from a command.
 */
interface Extensions {

    /**
     * An installed extension.
     *
     * @param entry    its line in the index
     * @param manifest what its manifest says
     */
    record Installed(ExtensionIndex.Entry entry, ExtensionManifest manifest) {
        public Installed {
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(manifest, "manifest");
        }
    }

    /**
     * What is installed, in id order, and the installed folders that could not be read (each with why).
     *
     * @param installed the extensions that were read
     * @param problems  one line per extension left out
     */
    record Listed(List<Installed> installed, List<String> problems) {

        /** Nothing installed. */
        static final Listed EMPTY = new Listed(List.of(), List.of());

        public Listed {
            installed = List.copyOf(installed);
            problems = List.copyOf(problems);
        }

        /** The extension {@code id}, if installed. */
        Optional<Installed> get(String id) {
            return installed.stream().filter(i -> i.entry().id().equals(id)).findFirst();
        }
    }

    /** The installed extensions. */
    Listed list() throws IOException;

    /**
     * Installs the extension at {@code source}: a VS Code package ({@code .vsix}), a Lotuspad package
     * ({@code .lotusext}, a zip of the extension's folder) or a folder. An extension of the same id is replaced, and
     * the new one is on.
     *
     * @throws IOException when the source cannot be read, is not an extension (the message says why) or cannot be kept
     */
    Installed install(Path source, ExtensionIndex.Source from) throws IOException;

    /** Removes the extension {@code id} and its folder; nothing when it is not installed. */
    void uninstall(String id) throws IOException;

    /** Turns the extension {@code id} on or off. */
    void enable(String id, boolean on) throws IOException;

    /**
     * The look the theme {@code label} of the extension {@code id} gives, named by its label.
     *
     * @throws IOException when the extension or theme is not installed, or its file is not a theme
     */
    Look theme(String id, String label) throws IOException;

    /** No extensions: nothing is listed, and installing fails. */
    Extensions NONE = new Extensions() {
        @Override
        public Listed list() {
            return Listed.EMPTY;
        }

        @Override
        public Installed install(Path source, ExtensionIndex.Source from) throws IOException {
            throw new IOException("extensions are not kept here");
        }

        @Override
        public void uninstall(String id) {
        }

        @Override
        public void enable(String id, boolean on) throws IOException {
            throw new IOException("extensions are not kept here");
        }

        @Override
        public Look theme(String id, String label) throws IOException {
            throw new IOException("no extension " + id);
        }
    };

    /**
     * Extensions kept in a folder ({@code ~/.lotuspad/extensions}): one folder per extension, named
     * {@code id-version}, and {@link ExtensionIndex#FILE} beside them. An install unpacks into a staging folder,
     * reads and checks the manifest there, then moves the folder into place and writes the index, so a failed install
     * leaves what was there. Thread-safe: one change at a time.
     *
     * @param root the extensions folder
     */
    record Folder(Path root) implements Extensions {

        /** What a package may unpack to at most. */
        static final Archive.Limits LIMITS = new Archive.Limits(256L << 20, 20_000);

        private static final Object LOCK = new Object();

        public Folder {
            root = root.toAbsolutePath().normalize();
        }

        /** The user's: {@code ~/.lotuspad/extensions}. */
        static Folder home() {
            return new Folder(Path.of(System.getProperty("user.home"), ".lotuspad", "extensions"));
        }

        @Override
        public Listed list() throws IOException {
            synchronized (LOCK) {
                var installed = new ArrayList<Installed>();
                var problems = new ArrayList<String>();
                for (var e : index().entries()) {
                    var read = manifest(root.resolve(e.folder()));
                    switch (read) {
                        case Result.Ok<ExtensionManifest>(var m) -> installed.add(new Installed(e, m));
                        case Result.Err<ExtensionManifest>(var why) -> problems.add(e.id() + ": " + why);
                    }
                }
                return new Listed(installed, problems);
            }
        }

        @Override
        public Installed install(Path source, ExtensionIndex.Source from) throws IOException {
            synchronized (LOCK) {
                var staging = root.resolve(".staging").resolve(UUID.randomUUID().toString());
                try {
                    var unpacked = unpack(source, staging.resolve("unpacked"));
                    var manifest = switch (manifest(unpacked)) {
                        case Result.Ok<ExtensionManifest>(var m) -> m;
                        case Result.Err<ExtensionManifest>(var why) -> throw new IOException(why);
                    };
                    for (var t : manifest.themes()) {
                        var file = unpacked.resolve(t.path()).normalize();
                        if (!file.startsWith(unpacked) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                            throw new IOException("theme \"" + t.label() + "\" names a file the extension does not have: "
                                    + t.path());
                        }
                    }
                    var folder = ExtensionIndex.folderOf(manifest.id(), manifest.version());
                    var target = root.resolve(folder);
                    var before = index();
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                        Files.move(target, staging.resolve("replaced"), StandardCopyOption.ATOMIC_MOVE);
                    }
                    Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
                    var entry = new ExtensionIndex.Entry(manifest.id(), manifest.version(), folder, true, from);
                    write(before.with(entry));
                    before.get(manifest.id()).filter(old -> !old.folder().equals(folder))
                            .ifPresent(old -> delete(root.resolve(old.folder())));
                    return new Installed(entry, manifest);
                } finally {
                    delete(staging);
                }
            }
        }

        @Override
        public void uninstall(String id) throws IOException {
            synchronized (LOCK) {
                var before = index();
                var entry = before.get(id);
                if (entry.isEmpty()) {
                    return;
                }
                write(before.without(id));
                delete(root.resolve(entry.get().folder()));
            }
        }

        @Override
        public void enable(String id, boolean on) throws IOException {
            synchronized (LOCK) {
                var before = index();
                var entry = before.get(id).orElseThrow(() -> new IOException("no extension " + id));
                write(before.with(entry.enabled(on)));
            }
        }

        @Override
        public Look theme(String id, String label) throws IOException {
            ExtensionIndex.Entry entry;
            synchronized (LOCK) {
                entry = index().get(id).orElseThrow(() -> new IOException("the extension " + id + " is not installed"));
            }
            var folder = root.resolve(entry.folder());
            var manifest = switch (manifest(folder)) {
                case Result.Ok<ExtensionManifest>(var m) -> m;
                case Result.Err<ExtensionManifest>(var why) -> throw new IOException(id + ": " + why);
            };
            var theme = manifest.themes().stream().filter(t -> t.label().equals(label)).findFirst()
                    .orElseThrow(() -> new IOException(manifest.name() + " has no theme " + label));
            var look = Themes.read(folder.resolve(theme.path()), folder);
            return new Look(id + ":" + label, label, look.theme(), look.syntax(), look.terminal());
        }

        /** The manifest of the extension in {@code folder}: Lotuspad's when it has one, else VS Code's. */
        static Result<ExtensionManifest> manifest(Path folder) {
            for (var format : List.of(ExtensionManifest.Format.LOTUS, ExtensionManifest.Format.VSCODE)) {
                var file = folder.resolve(format.file);
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    try {
                        if (Files.size(file) > ExtensionManifest.LIMIT) {
                            return Result.err(format.file + " is too large");
                        }
                        return ExtensionManifest.read(format, Files.readString(file));
                    } catch (IOException e) {
                        return Result.err("cannot read " + format.file + ": " + e.getMessage());
                    }
                }
            }
            return Result.err("no " + ExtensionManifest.Format.LOTUS.file + " or " + ExtensionManifest.Format.VSCODE.file);
        }

        private ExtensionIndex index() throws IOException {
            var file = root.resolve(ExtensionIndex.FILE);
            return Files.isRegularFile(file) ? ExtensionIndex.parse(Files.readString(file)) : ExtensionIndex.EMPTY;
        }

        private void write(ExtensionIndex index) throws IOException {
            Files.createDirectories(root);
            var tmp = root.resolve(ExtensionIndex.FILE + "." + UUID.randomUUID() + ".tmp");
            Files.writeString(tmp, index.render());
            Files.move(tmp, root.resolve(ExtensionIndex.FILE), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }

        /**
         * The extension's folder after unpacking {@code source} below {@code into}: a {@code .vsix}'s
         * {@code extension} folder, a package's root or its one top folder, or a copy of a folder.
         */
        private static Path unpack(Path source, Path into) throws IOException {
            Files.createDirectories(into);
            var name = source.getFileName() == null ? "" : source.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
            if (Files.isDirectory(source)) {
                var copy = into.resolve("folder");
                copyTree(source.toRealPath(), copy);
                return copy;
            }
            if (!name.endsWith(".vsix") && !name.endsWith(".lotusext") && !name.endsWith(".zip")) {
                throw new IOException(source.getFileName() + " is not a .vsix or .lotusext package or a folder");
            }
            var out = into.resolve("zip");
            Archive.extract(source, Archive.Format.ZIP, out, "", LIMITS, Archive.Progress.NONE);
            if (name.endsWith(".vsix")) {
                var extension = out.resolve("extension");
                if (!Files.isDirectory(extension, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException(source.getFileName() + " has no extension folder: not a VS Code package");
                }
                return extension;
            }
            if (manifest(out) instanceof Result.Ok<ExtensionManifest>) {
                return out;
            }
            try (var top = Files.list(out)) {
                var dirs = top.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).toList();
                return dirs.size() == 1 ? dirs.getFirst() : out;
            }
        }

        private static void copyTree(Path from, Path to) throws IOException {
            long[] budget = {LIMITS.bytes(), LIMITS.entries()};
            try (var walk = Files.walk(from)) {
                for (var p : walk.toList()) {
                    if (Files.isSymbolicLink(p)) {
                        continue;
                    }
                    var target = to.resolve(from.relativize(p).toString());
                    if (--budget[1] < 0) {
                        throw new IOException("the folder holds too many files to be an extension");
                    }
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(target);
                    } else {
                        budget[0] -= Files.size(p);
                        if (budget[0] < 0) {
                            throw new IOException("the folder is too large to be an extension");
                        }
                        Files.createDirectories(target.getParent());
                        Files.copy(p, target);
                    }
                }
            }
        }

        private static void delete(Path p) {
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            try (var walk = Files.walk(p)) {
                for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(f);
                }
            } catch (IOException e) {
                System.err.println("lotuspad: could not remove " + p + ": " + e.getMessage());
            }
        }
    }
}
