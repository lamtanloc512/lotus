package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Position;
import lotus.api.Result;

/**
 * Autosave and hot exit (task 2.9). With Settings' "Save as you type" a file is written as it is a second after
 * typing rests in it. With "Keep unsaved files on quit" (on by default) ⌘Q does not ask about unsaved files: their
 * text goes to a backup for the folder, through {@link Backups}, and the next launch on that folder opens them again,
 * still unsaved, then forgets the backup.
 *
 * <p>The backup's text is the pure {@link #encode} and {@link #decode} (law: decoding what was encoded gives it
 * back); reading and writing it are effects in commands.
 */
final class HotExit {

    private HotExit() {
    }

    /** How long typing rests before a file is saved as it is. */
    static final java.time.Duration AUTOSAVE = java.time.Duration.ofSeconds(1);

    /** The first line of a backup: its format and version. */
    static final String HEADER = "lotuspad-unsaved 2";

    /**
     * One unsaved document, as kept.
     *
     * @param path  its file, empty for an untitled one
     * @param name  the tab's name
     * @param text  the unsaved text
     * @param eol   the line ends it is written with
     * @param caret where the caret was, an index into {@code text}
     * @param encoding the charset it is written in, a Java charset name without spaces
     */
    record Kept(Optional<Path> path, String name, String text, Disk.Eol eol, int caret, String encoding) {
        Kept {
            caret = Math.clamp(caret, 0, text.length());
            if (encoding.isEmpty() || encoding.contains(" ") || encoding.contains("\n")) {
                throw new IllegalArgumentException("not a charset name: " + encoding);
            }
        }

        /** Kept in UTF-8. */
        Kept(Optional<Path> path, String name, String text, Disk.Eol eol, int caret) {
            this(path, name, text, eol, caret, Disk.UTF_8);
        }

        static Kept of(Pad.Doc d) {
            return new Kept(d.path(), d.name(), d.text().toString(), d.eol(), d.caret().index(), d.encoding());
        }
    }

    /** Where backups are kept between launches, one per folder. Thread-safe; called from commands. */
    interface Backups {

        /** The backup for {@code root}, if there is one. */
        Optional<String> read(Path root) throws IOException;

        /** Keeps {@code text} as {@code root}'s backup, replacing any. */
        void write(Path root, String text) throws IOException;

        /** Forgets {@code root}'s backup. */
        void clear(Path root) throws IOException;

        /** Keeps nothing. */
        Backups NONE = new Backups() {
            @Override
            public Optional<String> read(Path root) {
                return Optional.empty();
            }

            @Override
            public void write(Path root, String text) throws IOException {
                throw new IOException("unsaved files are not kept here");
            }

            @Override
            public void clear(Path root) {
            }
        };
    }

    /**
     * Backups as files in a folder, named by a hash of the project folder's path and ending in {@code suffix}; written
     * whole, then moved in. Kept per folder too: {@link Workspace}s.
     */
    record FileBackups(Path folder, String suffix) implements Backups {

        /** Backups ending in {@code .txt}. */
        FileBackups(Path folder) {
            this(folder, ".txt");
        }

        static FileBackups home() {
            return new FileBackups(Path.of(System.getProperty("user.home"), ".lotuspad", "unsaved"));
        }

        /** The windows kept in {@code ~/.lotuspad/workspaces}, one {@code .workspace} file per folder. */
        static FileBackups workspaces() {
            return new FileBackups(Path.of(System.getProperty("user.home"), ".lotuspad", "workspaces"), ".workspace");
        }

        private Path file(Path root) {
            try {
                var hash = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(root.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
                return folder.resolve(HexFormat.of().formatHex(hash, 0, 12) + suffix);
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e); // every Java has SHA-256
            }
        }

        @Override
        public Optional<String> read(Path root) throws IOException {
            var f = file(root);
            return Files.isRegularFile(f) ? Optional.of(Files.readString(f)) : Optional.empty();
        }

        @Override
        public void write(Path root, String text) throws IOException {
            Files.createDirectories(folder);
            var f = file(root);
            var part = f.resolveSibling(f.getFileName() + ".part");
            Files.writeString(part, text);
            Files.move(part, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }

        @Override
        public void clear(Path root) throws IOException {
            Files.deleteIfExists(file(root));
        }
    }

    // ---- the backup's text ----------------------------------------------------------------------------------

    /**
     * {@code docs} as a backup: the header, then for each a line {@code doc <eol> <caret> <path length or -1>
     * <name length> <text length> <charset>} followed by the path, the name and the text, lengths in chars. Pure.
     */
    static String encode(List<Kept> docs) {
        var out = new StringBuilder(HEADER).append('\n');
        for (var k : docs) {
            var path = k.path().map(Path::toString);
            out.append("doc ").append(k.eol().name()).append(' ').append(k.caret()).append(' ')
                    .append(path.map(String::length).orElse(-1)).append(' ').append(k.name().length()).append(' ')
                    .append(k.text().length()).append(' ').append(k.encoding()).append('\n');
            path.ifPresent(out::append);
            out.append(k.name()).append(k.text());
        }
        return out.toString();
    }

    /** The documents a backup keeps; an error, never an exception, for text that is not one. Pure. */
    static Result<List<Kept>> decode(String text) {
        if (!text.startsWith(HEADER + "\n")) {
            return Result.err("not a backup of unsaved files");
        }
        var out = new ArrayList<Kept>();
        int at = HEADER.length() + 1;
        while (at < text.length()) {
            int end = text.indexOf('\n', at);
            if (end < 0) {
                return Result.err("a document's line has no end");
            }
            var words = text.substring(at, end).split(" ", -1);
            if (words.length != 7 || !words[0].equals("doc")) {
                return Result.err("not a document's line: " + text.substring(at, end));
            }
            try {
                var eol = Disk.Eol.valueOf(words[1]);
                int caret = Integer.parseInt(words[2]);
                int path = Integer.parseInt(words[3]);
                int name = Integer.parseInt(words[4]);
                int length = Integer.parseInt(words[5]);
                int from = end + 1;
                int needed = Math.max(path, 0) + name + length;
                if (path < -1 || name < 0 || length < 0 || needed < 0 || from + (long) needed > text.length()) {
                    return Result.err("a document runs past the end");
                }
                Optional<Path> file = path < 0 ? Optional.empty() : Optional.of(Path.of(text.substring(from, from + path)));
                from += Math.max(path, 0);
                var n = text.substring(from, from + name);
                from += name;
                out.add(new Kept(file, n, text.substring(from, from + length), eol, caret, words[6]));
                at = from + length;
            } catch (IllegalArgumentException e) { // a bad number, line end or path
                return Result.err("not a document's line: " + text.substring(at, end));
            }
        }
        return Result.ok(out);
    }

    // ---- in Lotuspad --------------------------------------------------------------------------------------------

    sealed interface Msg extends Pad.Msg permits Autosave, Restored, Forgotten, KeepFailed {
    }

    /** Typing rested in document {@code id} while it held {@code text}: save it if it still does. */
    record Autosave(int id, lotus.api.Rope text) implements Msg {
    }

    /** What the backup for the folder held at launch, each with the text of its file on disk now. */
    record Restored(Result<List<Found>> found) implements Msg {
        Restored {
            found = found.map(List::copyOf);
        }
    }

    /** A kept document and its file's text on disk now (empty when it has none, or it cannot be read). */
    record Found(Kept kept, Optional<lotus.api.Rope> disk) {
    }

    /** The backup was forgotten once its documents were open again. */
    record Forgotten(Result<Boolean> done) implements Msg {
    }

    /** Quitting could not keep the unsaved files: nothing quit. */
    record KeepFailed(String why) implements Msg {
    }

    static boolean background(Msg msg) {
        return !(msg instanceof KeepFailed);
    }

    /** After an edit: a save of the document as it is, when typing rests, if Settings ask for it. */
    static Cmd<Pad.Msg> typed(Pad.Model m) {
        if (!m.prefs().saving().autosave()) {
            return Cmd.none();
        }
        return m.doc().filter(d -> d.path().isPresent() && d.dirty())
                .<Cmd<Pad.Msg>>map(d -> Cmd.after(AUTOSAVE, new Autosave(d.id(), d.text()))).orElse(Cmd.none());
    }

    /** At launch: the folder's backup, read with the files it names. */
    static Cmd<Pad.Msg> restore(Pad.Env env, Path root) {
        var backups = env.backups();
        return Cmd.<List<Found>, Pad.Msg>perform(() -> {
                    var text = backups.read(root);
                    if (text.isEmpty()) {
                        return List.of();
                    }
                    var kept = decode(text.get());
                    if (kept instanceof Result.Err<List<Kept>> e) {
                        throw new IOException(e.message());
                    }
                    var out = new ArrayList<Found>();
                    for (var k : ((Result.Ok<List<Kept>>) kept).value()) {
                        Optional<lotus.api.Rope> disk = Optional.empty();
                        if (k.path().isPresent() && Files.isRegularFile(k.path().get())) {
                            var read = k.encoding().equals(Disk.UTF_8) ? Disk.read(k.path().get())
                                    : Disk.read(k.path().get(), k.encoding());
                            disk = read instanceof Disk.Text(var t, var eol, var enc)
                                    ? Optional.of(t) : Optional.empty();
                        }
                        out.add(new Found(k, disk));
                    }
                    return out;
                }, Restored::new);
    }

    /** Whether ⌘Q keeps the unsaved files instead of asking. */
    static boolean keeps(Pad.Model m) {
        return m.prefs().saving().hotExit() && m.docs().stream().anyMatch(Pad.Tab::dirty);
    }

    /** The backup of {@code m}'s unsaved documents, in tab order. */
    static String backup(Pad.Model m) {
        return encode(m.texts().stream().filter(Pad.Doc::dirty).map(Kept::of).toList());
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        return switch (msg) {
            case Autosave(var id, var text) -> m.texts().stream()
                    .filter(d -> d.id() == id && d.text().equals(text) && d.dirty() && d.path().isPresent())
                    .findFirst().map(d -> Next.of(m, Pad.write(d, d.path().get()))).orElse(Next.of(m));
            case Restored(var found) -> found.fold(list -> {
                if (list.isEmpty()) {
                    return Next.<Pad.Model, Pad.Msg>of(m);
                }
                var model = m;
                for (var f : list) {
                    model = reopen(model, f);
                }
                var backups = env.backups();
                var root = m.root();
                int n = list.size();
                var shown = Toasts.show(model, lotus.kit.Kit.Tone.INFO, n == 1 ? "1 unsaved file is open again"
                        : n + " unsaved files are open again", "They were kept when Lotuspad quit.");
                return Next.of(shown.state(), shown.cmd().combine(Cmd.perform(() -> {
                    backups.clear(root);
                    return true;
                }, Forgotten::new)));
            }, err -> Toasts.show(m, lotus.kit.Kit.Tone.ERROR, "Could not open the unsaved files kept at quit", err));
            case Forgotten(var done) -> Next.of(m);
            case KeepFailed(var why) -> Toasts.show(m.quit(true), lotus.kit.Kit.Tone.ERROR,
                    "Could not keep the unsaved files", why + ". ⌘Q again quits without them.");
        };
    }

    /** {@code m} with a kept document open again: in its own tab if its file is open, else in a new one. */
    static Pad.Model reopen(Pad.Model m, Found f) {
        var k = f.kept();
        var caret = at(k.text(), k.caret());
        var open = k.path().flatMap(p -> m.texts().stream().filter(d -> d.path().equals(Optional.of(p))).findFirst());
        if (open.isPresent()) {
            return m.replaced(open.get().text(k.text()).caret(caret));
        }
        var doc = new Pad.Doc(m.nextId(), k.path(), k.name(), lotus.api.Rope.of(k.text()), f.disk().orElse(lotus.api.Rope.empty()), k.eol(), caret,
                lotus.api.Indent.detect(k.text(), m.prefs().indent()), false, false, k.encoding());
        return m.added(doc);
    }

    /** The caret at {@code index} of {@code text}: its line and column counted from 1. */
    static Position at(CharSequence text, int index) {
        int i = Math.clamp(index, 0, text.length());
        int line = 1;
        int start = 0;
        for (int j = 0; j < i; j++) {
            if (text.charAt(j) == '\n') {
                line++;
                start = j + 1;
            }
        }
        return new Position(line, i - start + 1, i, 0);
    }
}
