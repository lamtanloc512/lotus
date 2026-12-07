package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What the composer's popup offers while a request is typed: after {@code /}, the commands; after {@code @}, the
 * project's files and folders that match what follows it. Value types and pure functions; the files are matched
 * against the project's index ({@link Workbench#index}), never the disk.
 *
 * <p>Matching ({@link #find}), ignoring case, keeps the paths that hold the query's characters in order, as Go to
 * File does, and ranks first a path that starts with the query (what drilling into a folder asks), then a name that
 * starts with it, contains it or has its characters in order, then the shorter path. A folder is not offered for
 * itself once its {@code /} is typed. It scans at most {@link #SCAN} candidates and keeps the best
 * {@link #LIMIT}, so a keystroke costs the same however long the session; a project of more than {@link #INLINE}
 * candidates is matched on a virtual thread and a stale answer is dropped ({@link State#asked}).
 */
final class Suggestions {

    private Suggestions() {
    }

    /** The most rows the popup shows. */
    static final int LIMIT = 10;

    /** The most candidates matched in the update itself; a larger project is matched on a virtual thread. */
    static final int INLINE = 5_000;

    /** The most candidates one query scans: the index's own limit, and the folders over it. */
    static final int SCAN = 2 * Pad.INDEX_LIMIT;

    /**
     * A file or a folder the popup offers.
     *
     * @param path   its path in the project, with {@code /} between names and none at the end
     * @param folder it is a folder
     */
    record Pick(String path, boolean folder) {

        /** Its last name, with a {@code /} after a folder's. */
        String label() {
            var name = path.substring(path.lastIndexOf('/') + 1);
            return folder ? name + "/" : name;
        }

        /** The folder it is in, empty at the project's top. */
        String parent() {
            int slash = path.lastIndexOf('/');
            return slash < 0 ? "" : path.substring(0, slash);
        }
    }

    /**
     * The composer's caret and the popup over it.
     *
     * @param caret    where the composer's caret was told to be when the text or what is typed last changed; the
     *                 composer tells it after each edit, so an edit read at this caret is read again at the new one
     * @param draft    the draft {@code typing} was read from; the popup shows only over that draft
     * @param typing   the mention being typed at the caret
     * @param picks    the files and folders found for {@code searched}
     * @param searched the query {@code picks} answer, none before the first
     * @param chosen   the chosen row, of the commands or of the picks
     * @param closed   where the {@code @} (or the {@code /}, at 0) is whose popup Escape closed, -1 for none
     * @param asked    the searches asked so far; an answer to an older one is dropped
     * @param placed   the carets placed so far, naming each one the editor applies once
     * @param at       where the composer's caret is to go after a pick, -1 once it is there
     */
    record State(int caret, String draft, Optional<Mentions.Typing> typing, List<Pick> picks,
                 Optional<String> searched, int chosen, int closed, int asked, int placed, int at) {

        static final State NONE = new State(0, "", Optional.empty(), List.of(), Optional.empty(), 0, -1, 0, 0, -1);

        State {
            java.util.Objects.requireNonNull(draft, "draft");
            java.util.Objects.requireNonNull(typing, "typing");
            java.util.Objects.requireNonNull(searched, "searched");
            picks = List.copyOf(picks);
        }

        /**
         * Read again over {@code text} with the caret at {@code index} (clamped to the text): the mention typed there,
         * Escape forgotten once the caret leaves what it closed, the first command chosen when the text changed. The
         * same instance when nothing differs, and when only the caret moved where nothing is typed, so moving it
         * through a request draws nothing new.
         */
        State read(String text, int index) {
            int c = Math.clamp(index, 0, text.length());
            var t = Mentions.typing(text, c);
            int start = start(text, t);
            int shut = closed == start ? closed : -1;
            boolean same = text.equals(draft);
            int choose = same ? chosen : slashing(text) ? 0 : chosen;
            if (same && t.equals(typing) && shut == closed && choose == chosen && (c == caret || t.isEmpty())) {
                return this;
            }
            return new State(c, text, t, picks, searched, choose, shut, asked, placed, at);
        }

        /** The query a search should answer now, if the one typed is not answered yet. */
        Optional<String> unanswered() {
            return typing.map(Mentions.Typing::query).filter(q -> !searched.equals(Optional.of(q)));
        }

        /** With {@code found} as the answer to {@code query}, the first row chosen. */
        State found(String query, List<Pick> found) {
            return new State(caret, draft, typing, found, Optional.of(query), 0, closed, asked, placed, at);
        }

        /**
         * With a search of {@code query} asked, so the answers to those before it are dropped; what was found before
         * stays offered until its answer comes.
         */
        State asking(String query) {
            return new State(caret, draft, typing, picks, Optional.of(query), chosen, closed, asked + 1, placed, at);
        }

        /** With the answer {@code found} to search {@code ask} of {@code query}, unless a later one was asked. */
        State answered(int ask, String query, List<Pick> found) {
            return ask == asked ? found(query, found) : this;
        }

        /** With the chosen row {@code by} rows on among {@code rows}, going round at either end. */
        State move(int by, int rows) {
            return rows <= 0 ? this : chosen(Math.floorMod(chosen + by, rows));
        }

        /** With row {@code row} chosen. */
        State chosen(int row) {
            return new State(caret, draft, typing, picks, searched, row, closed, asked, placed, at);
        }

        /** With the popup over what is typed now closed, until the caret leaves it. */
        State close() {
            return new State(caret, draft, typing, picks, searched, chosen, start(draft, typing), asked, placed, at);
        }

        /**
         * For another session's composer: the popup closed and nothing read, the search asked so far left unanswered
         * ({@code asked} goes on, so its answer is dropped) and the carets placed still counted, so the next one is new.
         */
        State elsewhere() {
            return new State(0, "", Optional.empty(), List.of(), Optional.empty(), 0, -1, asked + 1, placed, -1);
        }

        /** With the composer's caret to go to {@code index} once. */
        State place(int index) {
            return new State(caret, draft, typing, picks, searched, chosen, closed, asked, placed + 1, index);
        }

        /** With the caret placed: the editor told it is at {@code index}, where it was to go. */
        State arrived(int index) {
            return at < 0 || index != at ? this : new State(caret, draft, typing, picks, searched, chosen, closed,
                    asked, placed, -1);
        }

        /** Whether the commands are offered over {@code text}: a {@code /} and a name, not closed. */
        boolean offersCommands(String text) {
            return slashing(text) && closed != 0;
        }

        /**
         * Whether the files are offered over {@code text}: a mention typed at the caret of this very text, not
         * closed, with something found that is not just what is typed already.
         */
        boolean offersFiles(String text) {
            if (typing.isEmpty() || !text.equals(draft) || closed == typing.get().start() || searched.isEmpty()
                    || picks.isEmpty()) {
                return false;
            }
            var query = typing.get().query();
            return picks.stream().noneMatch(p -> !p.folder() && p.path().equals(query));
        }

        /** The chosen pick, if the files are offered. */
        Optional<Pick> pick() {
            return picks.isEmpty() ? Optional.empty() : Optional.of(picks.get(Math.clamp(chosen, 0, picks.size() - 1)));
        }
    }

    /** Whether {@code draft} is a {@code /} and a name so far: what the commands are offered for. */
    static boolean slashing(String draft) {
        return draft.startsWith("/") && draft.chars().noneMatch(Character::isWhitespace);
    }

    /** Where the popup over {@code draft} starts: 0 for a command, the {@code @} of a mention, -1 for none. */
    private static int start(String draft, Optional<Mentions.Typing> typing) {
        return slashing(draft) ? 0 : typing.map(Mentions.Typing::start).orElse(-1);
    }

    /**
     * The files and folders of {@code index} (files under {@code root}) that match {@code query}, best first, at most
     * {@code limit}. With an empty query, {@code open} (paths in the project, the newest first) come first.
     */
    static List<Pick> find(Path root, List<Path> index, List<String> open, String query, int limit) {
        var all = Candidates.of(root, index);
        var q = query.toLowerCase(Locale.ROOT);
        var out = new ArrayList<Pick>(limit);
        var taken = new HashSet<String>();
        if (q.isEmpty()) {
            for (var path : open) {
                if (out.size() < limit && taken.add(path)) {
                    out.add(new Pick(path, false));
                }
            }
        }
        int room = limit - out.size();
        if (room <= 0) {
            return List.copyOf(out);
        }
        var best = new int[room + taken.size()];
        var ranks = new int[best.length];
        int n = 0;
        int scanned = Math.min(all.size(), SCAN);
        for (int i = 0; i < scanned; i++) {
            var lower = all.lower[i];
            if (!Search.subsequence(lower, q) || all.folder[i] && lower.equals(q)) {
                continue;
            }
            int rank = rank(lower, all.nameAt[i], q, all.folder[i]);
            if (n == best.length && rank >= ranks[n - 1]) {
                continue;
            }
            int j = n == best.length ? n - 1 : n++;
            while (j > 0 && ranks[j - 1] > rank) {
                best[j] = best[j - 1];
                ranks[j] = ranks[j - 1];
                j--;
            }
            best[j] = i;
            ranks[j] = rank;
        }
        for (int i = 0; i < n && out.size() < limit; i++) {
            var path = all.paths[best[i]];
            if (taken.add(path)) {
                out.add(new Pick(path, all.folder[best[i]]));
            }
        }
        return List.copyOf(out);
    }

    /** Lower is better: the path starts with the query, then its name's tier, then the shorter path. */
    private static int rank(String lower, int nameAt, String q, boolean folder) {
        int nameEnd = folder ? lower.length() - 1 : lower.length();
        int tier;
        if (lower.startsWith(q)) {
            tier = 0;
        } else if (lower.startsWith(q, nameAt)) {
            tier = 1;
        } else if (contains(lower, nameAt, nameEnd, q)) {
            tier = 2;
        } else if (inOrder(lower, nameAt, nameEnd, q)) {
            tier = 3;
        } else {
            tier = 4;
        }
        return tier * 10_000 + Math.min(lower.length(), 9_999);
    }

    private static boolean contains(String s, int from, int to, String q) {
        int at = s.indexOf(q, from);
        return at >= 0 && at + q.length() <= to;
    }

    private static boolean inOrder(String s, int from, int to, String q) {
        int j = 0;
        for (int i = from; i < to && j < q.length(); i++) {
            if (s.charAt(i) == q.charAt(j)) {
                j++;
            }
        }
        return j == q.length();
    }

    /**
     * The index as the popup matches it, made once per index: each file and each folder over one, by its path in
     * the project ({@code /} between names, a folder's lower-case form ending in {@code /}), in the index's order
     * with each folder before what is in it.
     */
    private static final class Candidates {

        private static final AtomicReference<Candidates> LAST = new AtomicReference<>();

        final Path root;
        final List<Path> index;
        final String[] paths;
        final String[] lower;
        final int[] nameAt;
        final boolean[] folder;

        private Candidates(Path root, List<Path> index, List<String> paths, List<Boolean> folders) {
            this.root = root;
            this.index = index;
            int n = paths.size();
            this.paths = paths.toArray(String[]::new);
            this.lower = new String[n];
            this.nameAt = new int[n];
            this.folder = new boolean[n];
            for (int i = 0; i < n; i++) {
                folder[i] = folders.get(i);
                var p = this.paths[i];
                lower[i] = (folder[i] ? p + "/" : p).toLowerCase(Locale.ROOT);
                nameAt[i] = p.lastIndexOf('/') + 1;
            }
        }

        int size() {
            return paths.length;
        }

        static Candidates of(Path root, List<Path> index) {
            var last = LAST.get();
            if (last != null && last.index == index && last.root.equals(root)) {
                return last;
            }
            var paths = new ArrayList<String>(index.size() * 2);
            var folders = new ArrayList<Boolean>(index.size() * 2);
            var seen = new HashSet<String>();
            for (var file : index) {
                if (!file.startsWith(root) || file.equals(root)) {
                    continue;
                }
                var rel = Harness.relative(root, file);
                for (int slash = rel.indexOf('/'); slash > 0; slash = rel.indexOf('/', slash + 1)) {
                    var dir = rel.substring(0, slash);
                    if (seen.add(dir)) {
                        paths.add(dir);
                        folders.add(true);
                    }
                }
                paths.add(rel);
                folders.add(false);
            }
            var made = new Candidates(root, index, paths, folders);
            LAST.set(made);
            return made;
        }
    }
}
