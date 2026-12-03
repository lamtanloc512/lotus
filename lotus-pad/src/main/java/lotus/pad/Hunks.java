package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lotus.api.Cmd;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.git.GitPort;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * Changes shown where they are: a press on a bar of the editor's gutter opens the change inline, as Zed expands a
 * diff hunk. The base lines it removed show above its lines as rows of their own ({@link InlineBlock}: read-only, on
 * a red veil, coloured as code), its own lines on a green veil ({@link LineTint}), and a small bar of buttons on its
 * first row, shown while the pointer is on the change or the caret in it, stages it, restores the base lines, goes
 * to the change before or after, or closes it. Several can be open; Expand All and Collapse All open and close every change of the file.
 *
 * <p>An open change is known by the first base line of its {@link Gutter.Mark} ({@link Changes.State#open}), which
 * typing elsewhere in the file does not move; when marks follow an edit or a diff makes them exact, {@link #carry}
 * keeps each open change open as long as a mark still stands for its base line. Restoring is an edit of the buffer
 * (one undo brings the change back); staging applies a patch of that change alone to the index. State and update
 * are pure; git runs in a command.
 *
 * <p>Laws ({@code HunksLawsTest}): restoring every change, last first, gives the base; restoring one change leaves
 * the others; the patch that stages a change, applied to the base, gives the base with that change alone; an open
 * change stays open while a mark stands for it and is dropped when none does.
 */
final class Hunks {

    private Hunks() {
    }

    // ---- the text -------------------------------------------------------------------------------

    /** {@code text}'s lines with their breaks: a final break makes no empty line, as the marks count lines. */
    static List<String> chunks(CharSequence text) {
        var out = new ArrayList<String>();
        var s = text.toString();
        int start = 0;
        while (start < s.length()) {
            int end = s.indexOf('\n', start);
            int to = end < 0 ? s.length() : end + 1;
            out.add(s.substring(start, to));
            start = to;
        }
        return out;
    }

    /** A text as the marks count it: its lines without their breaks, and whether it ends in a break. */
    record Lines(List<String> lines, boolean broken) {
        static Lines of(CharSequence text) {
            var out = new ArrayList<String>();
            for (var chunk : chunks(text)) {
                out.add(chunk.endsWith("\n") ? chunk.substring(0, chunk.length() - 1) : chunk);
            }
            return new Lines(out, text.length() == 0 || text.charAt(text.length() - 1) == '\n');
        }
    }

    /**
     * {@code text} with {@code mark}'s lines replaced by the base lines it stands for. The result ends in a break
     * as the text does, unless the change reaches the text's end, when it ends as the base does.
     */
    static String restored(CharSequence text, CharSequence base, Gutter.Mark mark) {
        var t = Lines.of(text);
        var b = Lines.of(base);
        int from = Math.min(mark.from(), t.lines().size());
        int to = Math.min(mark.to(), t.lines().size());
        int baseFrom = Math.min(mark.baseFrom(), b.lines().size());
        int baseTo = Math.min(mark.baseTo(), b.lines().size());
        var out = new ArrayList<>(t.lines().subList(0, from));
        out.addAll(b.lines().subList(baseFrom, baseTo));
        out.addAll(t.lines().subList(to, t.lines().size()));
        boolean broken = to < t.lines().size() ? t.broken() : baseTo < b.lines().size() || b.broken();
        return out.isEmpty() ? "" : String.join("\n", out) + (broken ? "\n" : "");
    }

    /** The base lines {@code mark} stands for, without their breaks. */
    static List<String> removed(CharSequence base, Gutter.Mark mark) {
        var b = chunks(base);
        var out = new ArrayList<String>();
        for (var line : b.subList(Math.min(mark.baseFrom(), b.size()), Math.min(mark.baseTo(), b.size()))) {
            out.add(line.endsWith("\n") ? line.substring(0, line.length() - 1) : line);
        }
        return out;
    }

    /**
     * The patch that stages {@code mark} alone: the base's lines it stands for removed and the buffer's lines it
     * covers added, with three lines of the base around them, as {@code git apply --cached} takes it.
     */
    static Patch stagePatch(String base, String text, Gutter.Mark mark) {
        var b = Patch.lines(base);
        var t = Patch.lines(text);
        var script = new ArrayList<Patch.Line>();
        int baseFrom = Math.min(mark.baseFrom(), b.size());
        int baseTo = Math.min(mark.baseTo(), b.size());
        var head = new ArrayList<>(b.subList(0, baseFrom));
        int from = Math.min(mark.from(), t.size());
        boolean textEnds = !text.isEmpty() && text.charAt(text.length() - 1) == '\n';
        boolean endsAtHead = mark.to() == mark.from() && baseTo == b.size() && from == t.size() && from > 0;
        if (endsAtHead && !head.isEmpty() && head.getLast().newline() != textEnds) {
            var last = head.removeLast(); // the text ends on it: it ends as the text does
            script.addAll(head);
            script.add(new Patch.Line(Patch.Kind.REMOVED, last.text(), last.newline()));
            for (var l : b.subList(baseFrom, baseTo)) {
                script.add(new Patch.Line(Patch.Kind.REMOVED, l.text(), l.newline()));
            }
            script.add(new Patch.Line(Patch.Kind.ADDED, t.get(from - 1).text(), textEnds));
            return Patch.of(script, 3);
        }
        if (!head.isEmpty() && !head.getLast().newline() && from > 0 && mark.to() > mark.from()) {
            var last = head.removeLast(); // its line gains a break on the new side: a change of its own
            script.addAll(head);
            script.add(new Patch.Line(Patch.Kind.REMOVED, last.text(), false));
            script.add(new Patch.Line(Patch.Kind.ADDED, t.get(from - 1).text(), true));
        } else {
            script.addAll(head);
        }
        for (var l : b.subList(baseFrom, baseTo)) {
            script.add(new Patch.Line(Patch.Kind.REMOVED, l.text(), l.newline()));
        }
        var added = t.subList(Math.min(mark.from(), t.size()), Math.min(mark.to(), t.size()));
        for (int i = 0; i < added.size(); i++) {
            var l = added.get(i);
            boolean last = i == added.size() - 1;
            boolean newline = l.newline() || last && baseTo < b.size(); // more base lines follow: it ends in a break
            script.add(new Patch.Line(Patch.Kind.ADDED, l.text(), newline));
        }
        script.addAll(b.subList(baseTo, b.size()));
        return Patch.of(script, 3);
    }

    /** The mark the caret's line (from 0) is in: on its lines, or just below a removal. */
    static Optional<Gutter.Mark> at(List<Gutter.Mark> marks, int line) {
        for (var mark : marks) {
            if (mark.from() == mark.to() ? line == mark.from() || line == mark.from() - 1 : line >= mark.from() && line < mark.to()) {
                return Optional.of(mark);
            }
        }
        return Optional.empty();
    }

    /**
     * {@code open} kept for {@code files}' marks: each key moves to the first base line of the mark whose base lines
     * hold it (a mark that merged with an edit begins earlier), and is dropped when no mark does. Files with no marks
     * of their own keep none open.
     */
    static Map<Path, Set<Integer>> carry(Map<Path, Set<Integer>> open, Map<Path, Changes.File> files) {
        if (open.isEmpty()) {
            return Map.of();
        }
        var out = new HashMap<Path, Set<Integer>>();
        for (var e : open.entrySet()) {
            var file = files.get(e.getKey());
            var marks = file instanceof Changes.Based b ? b.marks()
                    : file instanceof Changes.New ? List.of(new Gutter.Mark(0, 1, 0, 0)) : List.<Gutter.Mark>of();
            var kept = carry(e.getValue(), marks);
            if (!kept.isEmpty()) {
                out.put(e.getKey(), kept);
            }
        }
        return Map.copyOf(out);
    }

    /** {@link #carry(Map, Map)} for one file's marks. */
    static Set<Integer> carry(Set<Integer> open, List<Gutter.Mark> marks) {
        var kept = new TreeSet<Integer>();
        for (int key : open) {
            for (var mark : marks) {
                if (mark.baseFrom() == key || mark.baseFrom() <= key && key < mark.baseTo()) {
                    kept.add(mark.baseFrom());
                    break;
                }
            }
        }
        return Set.copyOf(kept);
    }

    // ---- messages -------------------------------------------------------------------------------

    /** Messages of the inline changes. */
    sealed interface Msg extends Pad.Msg permits Toggle, ToggleAtCaret, ExpandAll, CollapseAll, Restore,
            RestoreAtCaret, Stage, StageAtCaret, Staged, Step {
    }

    /** Opens the change of {@code file} known by base line {@code base}, or closes it. */
    record Toggle(Path file, int base) implements Msg {
    }

    /** Opens or closes the change at the caret. */
    record ToggleAtCaret() implements Msg {
    }

    /** Opens every change of the file shown. */
    record ExpandAll() implements Msg {
    }

    /** Closes every change of the file shown. */
    record CollapseAll() implements Msg {
    }

    /** Puts the base lines of the change back in the buffer. */
    record Restore(Path file, int base) implements Msg {
    }

    /** {@link Restore} for the change at the caret. */
    record RestoreAtCaret() implements Msg {
    }

    /** Stages the change alone. */
    record Stage(Path file, int base) implements Msg {
    }

    /** {@link Stage} for the change at the caret. */
    record StageAtCaret() implements Msg {
    }

    /** Staging {@code lines} of {@code file} ended. */
    record Staged(Path file, String lines, Result<Boolean> result) implements Msg {
    }

    /** Goes to the change after the one known by {@code base} ({@code next}), or before it, and opens it. */
    record Step(Path file, int base, boolean next) implements Msg {
    }

    // ---- update ---------------------------------------------------------------------------------

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        return switch (msg) {
            case Toggle(var file, var base) -> {
                var keys = new TreeSet<>(opened(m, file));
                if (!keys.remove(base)) {
                    keys.add(base);
                }
                yield Next.of(withOpen(m, file, keys));
            }
            case ToggleAtCaret() -> atCaret(m).map(h -> update(m, new Toggle(h.file(), h.mark().baseFrom()), env))
                    .orElseGet(() -> Next.of(m.notice("No change at the caret")));
            case ExpandAll() -> shown(m).map(d -> {
                var keys = new TreeSet<Integer>();
                Changes.marks(m.projects().changes(), d).forEach(k -> keys.add(k.baseFrom()));
                return Next.<Pad.Model, Pad.Msg>of(withOpen(m, d.path().orElseThrow(), keys));
            }).orElseGet(() -> Next.of(m));
            case CollapseAll() -> shown(m).map(d -> Next.<Pad.Model, Pad.Msg>of(withOpen(m, d.path().orElseThrow(),
                    Set.of()))).orElseGet(() -> Next.of(m));
            case Restore(var file, var base) -> restore(m, file, base);
            case RestoreAtCaret() -> atCaret(m).map(h -> restore(m, h.file(), h.mark().baseFrom()))
                    .orElseGet(() -> Next.of(m.notice("No change at the caret")));
            case Stage(var file, var base) -> stage(m, file, base, env);
            case StageAtCaret() -> atCaret(m).map(h -> stage(m, h.file(), h.mark().baseFrom(), env))
                    .orElseGet(() -> Next.of(m.notice("No change at the caret")));
            case Staged(var file, var lines, var result) -> {
                var reread = GitPanel.reread(m, env);
                yield result instanceof Result.Err<Boolean>(var why)
                        ? Toasts.also(reread, Kit.Tone.ERROR, "Could not stage the change", why)
                        : Next.of(reread.state().notice("Staged " + lines + " of " + file.getFileName()), reread.cmd());
            }
            case Step(var file, var base, var next) -> step(m, file, base, next, env);
        };
    }

    /**
     * {@code msg} when the file shown has changes ({@code atCaret}: one at the caret), for the command palette and the
     * keys, which offer only what does something now.
     */
    static Optional<Pad.Msg> command(Pad.Model m, Pad.Msg msg, boolean atCaret) {
        boolean some = atCaret ? atCaret(m).isPresent()
                : shown(m).filter(d -> !Changes.marks(m.projects().changes(), d).isEmpty()).isPresent();
        return some ? Optional.of(msg) : Optional.empty();
    }

    /** A change and the file it is in. */
    record Here(Path file, Gutter.Mark mark) {
    }

    /** The text file shown, when it has a path. */
    private static Optional<Pad.Doc> shown(Pad.Model m) {
        return m.doc().filter(d -> d.path().isPresent());
    }

    private static Optional<Here> atCaret(Pad.Model m) {
        return shown(m).flatMap(d -> at(Changes.marks(m.projects().changes(), d), Math.max(0, d.caret().line() - 1))
                .map(mark -> new Here(d.path().get(), mark)));
    }

    private static Set<Integer> opened(Pad.Model m, Path file) {
        return m.projects().changes().open().getOrDefault(file, Set.of());
    }

    private static Pad.Model withOpen(Pad.Model m, Path file, Set<Integer> keys) {
        var c = m.projects().changes();
        var open = new HashMap<>(c.open());
        if (keys.isEmpty()) {
            open.remove(file);
        } else {
            open.put(file, Set.copyOf(keys));
        }
        return m.projects(m.projects().changes(c.open(open)));
    }

    private static Optional<Pad.Doc> doc(Pad.Model m, Path file) {
        return m.texts().stream().filter(d -> d.path().equals(Optional.of(file))).findFirst();
    }

    private static Optional<Gutter.Mark> mark(Pad.Model m, Pad.Doc d, int base) {
        return Changes.marks(m.projects().changes(), d).stream().filter(k -> k.baseFrom() == base).findFirst();
    }

    private static Next<Pad.Model, Pad.Msg> restore(Pad.Model m, Path file, int base) {
        var d = doc(m, file);
        var b = m.projects().changes().files().get(file);
        if (d.isEmpty() || d.get().readOnly()) {
            return d.isPresent() ? Pad.refuse(m) : Next.of(m);
        }
        if (!(b instanceof Changes.Based based)) {
            return Next.of(m.notice("Only a change to a file git knows can be restored"));
        }
        var found = mark(m, d.get(), base);
        if (found.isEmpty()) {
            return Next.of(m);
        }
        var docs = new ArrayList<>(m.docs());
        int at = docs.indexOf(d.get());
        docs.set(at, d.get().text(restored(d.get().text(), based.base(), found.get())));
        return Next.of(withOpen(m.docs(docs, m.active()), file,
                without(opened(m, file), base)).notice("Restored " + lines(found.get())));
    }

    private static Set<Integer> without(Set<Integer> keys, int key) {
        var out = new TreeSet<>(keys);
        out.remove(key);
        return out;
    }

    /** The lines a change covers, as people count them. */
    static String lines(Gutter.Mark mark) {
        int from = mark.from() + 1;
        return switch (mark.kind()) {
            case REMOVED -> "the lines removed above line " + from;
            case ADDED, MODIFIED -> mark.to() - mark.from() == 1 ? "line " + from : "lines " + from + "\u2013" + mark.to();
        };
    }

    private static Next<Pad.Model, Pad.Msg> stage(Pad.Model m, Path file, int base, Pad.Env env) {
        var d = doc(m, file);
        var repo = m.projects().changes().repo();
        var rel = repo.flatMap(r -> r.relative(file));
        if (d.isEmpty() || rel.isEmpty() || env.git() == GitPort.NONE) {
            return Next.of(m.notice("Not in a git repository"));
        }
        var found = mark(m, d.get(), base);
        if (found.isEmpty()) {
            return Next.of(m);
        }
        var git = env.git();
        var top = repo.get().top();
        var path = rel.get();
        var file1 = m.projects().changes().files().get(file);
        var text = d.get().text().toString();
        var what = lines(found.get());
        Cmd<Pad.Msg> cmd;
        if (file1 instanceof Changes.Based b) {
            var patch = stagePatch(b.base().toString(), text, found.get());
            cmd = Cmd.perform(() -> {
                git.apply(top, path, patch, GitPort.Apply.STAGE);
                return true;
            }, r -> new Staged(file, what, r));
        } else {
            cmd = Cmd.perform(() -> {
                git.stage(top, List.of(path));
                return true;
            }, r -> new Staged(file, "the new file", r));
        }
        return Next.of(withOpen(m, file, without(opened(m, file), base)), cmd);
    }

    private static Next<Pad.Model, Pad.Msg> step(Pad.Model m, Path file, int base, boolean next, Pad.Env env) {
        var d = doc(m, file);
        if (d.isEmpty()) {
            return Next.of(m);
        }
        var marks = Changes.marks(m.projects().changes(), d.get());
        int i = 0;
        while (i < marks.size() && marks.get(i).baseFrom() != base) {
            i++;
        }
        if (marks.isEmpty() || i == marks.size()) {
            return Next.of(m);
        }
        var target = marks.get(Math.floorMod(i + (next ? 1 : -1), marks.size()));
        var keys = new TreeSet<>(opened(m, file));
        keys.add(target.baseFrom());
        int line = Math.min(target.from(), Math.max(0, d.get().text().lineCount() - 1));
        var pos = new Lsp.Pos(line, 0);
        return Code.update(withOpen(m, file, keys), new Code.GoTo(file, new Lsp.Span(pos, pos)), env);
    }

    // ---- the view -------------------------------------------------------------------------------

    /**
     * {@code editor} showing {@code d}'s open changes: their removed lines above them, their own lines tinted, the
     * buttons on their first row; a press on a bar opens or closes its change, and Escape closes the one at the
     * caret.
     */
    static Node.Editor<Pad.Msg> decorate(Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
        if (d.path().isEmpty() || d.readOnly()) {
            return editor;
        }
        var file = d.path().get();
        var c = m.projects().changes();
        var marks = Changes.marks(c, d);
        if (marks.isEmpty()) {
            return editor;
        }
        editor = editor.onGutterMark(g -> marks.stream().filter(k -> k.from() == g.from() && k.to() == g.to())
                .findFirst().<Pad.Msg>map(k -> new Toggle(file, k.baseFrom())).orElse(new Pad.Remembered()));
        var keys = c.open().getOrDefault(file, Set.of());
        if (keys.isEmpty()) {
            return editor;
        }
        var based = c.files().get(file) instanceof Changes.Based b ? Optional.of(b.base()) : Optional.<lotus.api.Rope>empty();
        var removedLook = Style.empty().background(t.destructive().withAlpha(VEIL));
        var buttons = Style.empty().background(t.card()).border(lotus.api.Border.of(1, t.border()))
                .color(t.cardForeground()).fontFamily(t.fonts().sans()).fontSize(Type.XS.size() * t.textScale())
                .hover(Style.empty().background(Kit.<Pad.Msg>of(t).hover()));
        int line = Math.max(0, d.caret().line() - 1);
        var blocks = new ArrayList<InlineBlock<Pad.Msg>>();
        var tints = new ArrayList<LineTint>();
        for (var mark : marks) {
            if (!keys.contains(mark.baseFrom())) {
                continue;
            }
            var actions = new ArrayList<InlineBlock.Action<Pad.Msg>>();
            actions.add(InlineBlock.Action.of("Stage", new Stage(file, mark.baseFrom())));
            if (based.isPresent()) {
                actions.add(InlineBlock.Action.of("Restore", new Restore(file, mark.baseFrom())));
            }
            if (marks.size() > 1) {
                actions.add(InlineBlock.Action.icon(Icons.ARROW_UP, "Previous change",
                        new Step(file, mark.baseFrom(), false)));
                actions.add(InlineBlock.Action.icon(Icons.ARROW_DOWN, "Next change",
                        new Step(file, mark.baseFrom(), true)));
            }
            actions.add(InlineBlock.Action.icon(Icons.X, "Close", new Toggle(file, mark.baseFrom())));
            var removed = based.map(b -> removed(b, mark)).orElse(List.of());
            boolean caretIn = at(marks, line).filter(mark::equals).isPresent();
            blocks.add(InlineBlock.<Pad.Msg>of(mark.from(), removed, removedLook).actions(actions, buttons)
                    .onHover(mark.to() - mark.from(), caretIn));
            if (mark.to() > mark.from()) {
                tints.add(new LineTint(mark.from(), mark.to(), t.success().withAlpha(VEIL)));
            }
        }
        editor = editor.blocks(blocks).lineTints(tints);
        var here = at(marks, line).filter(k -> keys.contains(k.baseFrom()));
        if (here.isPresent() && !editor.assist().captures().containsKey("escape")) {
            var keysNow = new HashMap<>(editor.assist().captures());
            keysNow.put("escape", new Toggle(file, here.get().baseFrom()));
            editor = editor.captures(keysNow);
        }
        return editor;
    }

    /** How strong the red and green veils behind an open change's lines are. */
    static final double VEIL = 0.16;
}
