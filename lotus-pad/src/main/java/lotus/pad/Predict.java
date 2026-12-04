package lotus.pad;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Ghost;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.kit.Theme;

/**
 * Edit prediction (task 6.6): when the user stops typing at the end of a line, the model is asked how the line goes
 * on, and its answer shows faintly after the caret ({@link Ghost}); Tab puts it in the text, Escape or any other
 * key leaves it. It is one line at a time: a ghost of several lines waits for an editor that can push lines down
 * (the display map, task 1.7). It is off until the user turns it on (Settings: "Predict the rest of the line"),
 * as each prediction is a request to the model ({@link AgentPort#summarize}, one call without tools).
 *
 * <p>The update and the prompt are pure; the asking is a command. A prediction holds the text and caret it was
 * asked for and shows only while the document still has them, so it never lands in a text it was not made for.
 */
final class Predict {

    private Predict() {
    }

    /** How long typing must rest before the model is asked. */
    static final Duration REST = Duration.ofMillis(600);

    /** How much of the file before and after the caret the model sees. */
    static final int BEFORE = 4000, AFTER = 1500;

    /**
     * A prediction to show.
     *
     * @param file  the document's file
     * @param text  the document's text it was made for
     * @param at    the caret it was made for
     * @param ghost what goes after the caret: one line
     */
    record Shown(Path file, lotus.api.Rope text, int at, String ghost) {
        Shown {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(ghost, "ghost");
        }

        /** Whether {@code d} still has the text and the caret this was made for, with nothing selected. */
        boolean fits(Pad.Doc d) {
            return d.path().equals(Optional.of(file)) && d.caret().index() == at && d.caret().selected() == 0
                    && d.text().equals(text);
        }
    }

    /** Messages of edit prediction. */
    sealed interface Msg extends Pad.Msg permits Due, Answered, Accept, Dismiss {
    }

    /** Typing rested in {@code file} with {@code text}: ask, if nothing changed since. */
    record Due(Path file, lotus.api.Rope text) implements Msg {
    }

    /** The model's answer for {@code text} with the caret at {@code at}, or why there is none. */
    record Answered(Path file, lotus.api.Rope text, int at, Result<String> answer) implements Msg {
    }

    /** Put the prediction in the text (Tab). */
    record Accept() implements Msg {
    }

    /** Drop the prediction (Escape). */
    record Dismiss() implements Msg {
    }

    /**
     * Whether the caret at {@code at} in {@code text} is a place to predict: at the end of its line (only blanks
     * after it), with something written before it on the line. Pure.
     */
    static boolean wanted(CharSequence text, int at) {
        if (at < 0 || at > text.length()) {
            return false;
        }
        int start = Chars.lastIndexOf(text, '\n', at - 1) + 1;
        int nl = Chars.indexOf(text, '\n', at);
        int end = nl < 0 ? text.length() : nl;
        return Chars.substring(text, at, end).isBlank() && !Chars.substring(text, start, at).isBlank();
    }

    /** Where on a line the caret can be, as {@link GitAiSettings#PREDICT_SCOPES} names it. */
    enum Scope { CODE, COMMENT, STRING }

    /**
     * Where the end of the text before {@code at} on its line is: in a string (a quote of {@code syntax} opened and not
     * closed, a backslash escaping the next character), after the line's comment token outside a string, in a block
     * comment opened on the line and not closed, or in code. A string or comment that began on an earlier line is not
     * seen. Pure.
     */
    static Scope scope(CharSequence text, int at, lotus.api.Syntax syntax) {
        int end = Math.clamp(at, 0, text.length());
        int start = Chars.lastIndexOf(text, '\n', end - 1) + 1;
        var line = Chars.substring(text, start, end);
        var comment = syntax.comment();
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (comment instanceof lotus.api.Syntax.Comment.Line(var token) && line.startsWith(token, i)) {
                return Scope.COMMENT;
            }
            if (comment instanceof lotus.api.Syntax.Comment.Block(var open, var close) && line.startsWith(open, i)) {
                int closed = line.indexOf(close, i + open.length());
                if (closed < 0) {
                    return Scope.COMMENT;
                }
                i = closed + close.length() - 1;
                continue;
            }
            if (syntax.isQuote(c)) {
                quote = c;
            }
        }
        return quote != 0 ? Scope.STRING : Scope.CODE;
    }

    /**
     * Whether the settings let {@code file} under {@code root} have a prediction at {@code at} of {@code text}: its
     * path matches none of {@link GitAiSettings#PREDICT_GLOBS}, and the caret is in none of the scopes
     * {@link GitAiSettings#PREDICT_SCOPES} names.
     */
    static boolean allowed(Options o, java.nio.file.Path root, java.nio.file.Path file, CharSequence text, int at) {
        if (matches(o.text(GitAiSettings.PREDICT_GLOBS), root, file)) {
            return false;
        }
        var off = java.util.Arrays.stream(o.text(GitAiSettings.PREDICT_SCOPES).split(",")).map(String::strip)
                .map(x -> x.toLowerCase(java.util.Locale.ROOT)).toList();
        if (off.isEmpty() || off.equals(java.util.List.of(""))) {
            return true;
        }
        var where = scope(text, at, Languages.of(file.getFileName().toString()).syntax(true));
        return !off.contains(where.name().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * Whether {@code file} matches one of {@code globs} (a list written with commas): by its path under {@code root}
     * with {@code /} between names, or by its whole path; {@code **}{@code /} also matches no folder at all.
     */
    static boolean matches(String globs, java.nio.file.Path root, java.nio.file.Path file) {
        var rel = (file.startsWith(root) ? root.relativize(file) : file).toString().replace('\\', '/');
        var whole = file.toString().replace('\\', '/');
        for (var g : globs.split(",")) {
            var glob = g.strip();
            if (glob.isEmpty()) {
                continue;
            }
            var fs = java.nio.file.FileSystems.getDefault();
            java.nio.file.PathMatcher plain;
            java.nio.file.PathMatcher top;
            try {
                plain = fs.getPathMatcher("glob:" + glob);
                top = glob.startsWith("**/") ? fs.getPathMatcher("glob:" + glob.substring(3)) : plain;
            } catch (IllegalArgumentException e) {
                continue; // a glob that does not parse matches nothing
            }
            for (var p : java.util.List.of(rel, whole)) {
                var path = java.nio.file.Path.of(p);
                if (plain.matches(path) || top.matches(path)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** What the model is asked: the file around the caret, and to answer with the rest of the line only. Pure. */
    static String prompt(String path, String text, int at) {
        var before = text.substring(Math.max(0, at - BEFORE), at);
        var after = text.substring(at, Math.min(text.length(), at + AFTER));
        return """
                You complete code in %s as the user types. The caret is at <caret/>. Answer with the text that \
                should follow the caret on the same line, and nothing else: no explanation, no code fences, no line \
                break, and not the text already before the caret. If nothing fits, answer with nothing.

                %s<caret/>%s""".formatted(path, before, after);
    }

    /**
     * The model's answer as what goes after the caret: its first line, without a code fence, without the line's
     * text before the caret when the model repeated it, and without blanks at its end; empty when nothing is left.
     * Pure; the result never holds a line break.
     */
    static String clean(String answer, CharSequence text, int at) {
        var t = answer.replace("\r", "");
        var fenced = t.strip();
        if (fenced.startsWith("```")) {
            int nl = fenced.indexOf('\n');
            t = nl < 0 ? "" : fenced.substring(nl + 1);
        }
        t = t.replaceFirst("^\\n+", "");
        int nl = t.indexOf('\n');
        if (nl >= 0) {
            t = t.substring(0, nl);
        }
        if (t.startsWith("```")) {
            t = "";
        }
        int start = Chars.lastIndexOf(text, '\n', Math.min(at, text.length()) - 1) + 1;
        var line = Chars.substring(text, start, Math.min(at, text.length()));
        var typed = line.stripLeading();
        if (!typed.isEmpty() && t.stripLeading().startsWith(typed)) { // the model began the line again
            t = t.stripLeading().substring(typed.length());
        }
        return t.stripTrailing();
    }

    /** What typing schedules: the check after {@link #REST}, when predictions are on and the file has a name. */
    static Cmd<Pad.Msg> typed(Pad.Model m) {
        if (!m.prefs().predict()) {
            return Cmd.none();
        }
        return m.doc().flatMap(d -> d.path().map(p -> Cmd.<Pad.Msg>after(REST, new Due(p, d.text()))))
                .orElse(Cmd.none());
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var code = m.code();
        return switch (msg) {
            case Due(var file, var text) -> {
                var d = m.doc().filter(x -> x.path().equals(Optional.of(file)) && x.text().equals(text)
                        && x.caret().selected() == 0);
                if (!m.prefs().predict() || d.isEmpty() || !wanted(text, d.get().caret().index())
                        || !allowed(m.prefs().options(), m.root(), file, text, d.get().caret().index())) {
                    yield Next.of(m);
                }
                int at = d.get().caret().index();
                var rel = file.startsWith(m.root()) ? m.root().relativize(file).toString() : file.toString();
                var prompt = prompt(rel, text.toString(), at);
                var port = env.agent();
                var root = m.root();
                yield Next.of(m.code(code.predict(Optional.empty())),
                        Cmd.perform(() -> port.summarize(root, prompt), r -> new Answered(file, text, at, r)));
            }
            case Answered(var file, var text, var at, var answer) -> {
                var ghost = answer.fold(a -> clean(a, text, at), e -> ""); // a failed guess says nothing
                var shown = new Shown(file, text, at, ghost);
                if (ghost.isEmpty() || m.doc().filter(shown::fits).isEmpty()) {
                    yield Next.of(m);
                }
                yield Next.of(m.code(code.predict(Optional.of(shown))));
            }
            case Accept() -> {
                var shown = code.predict().filter(s -> m.doc().filter(s::fits).isPresent());
                var cleared = m.code(code.predict(Optional.empty()));
                if (shown.isEmpty()) {
                    yield Next.of(cleared);
                }
                var s = shown.get();
                var d = cleared.doc().orElseThrow();
                var text = s.text().replace(s.at(), s.at(), lotus.api.Rope.of(s.ghost()));
                int end = s.at() + s.ghost().length();
                var next = cleared.doc(d.text(text)).found(Optional.of(new TextRange(end, end)));
                yield Next.of(next, typed(next));
            }
            case Dismiss() -> Next.of(m.code(code.predict(Optional.empty())));
        };
    }

    /**
     * {@code editor} showing the prediction for {@code d}, if one fits it: the ghost after the caret, Tab to take it
     * and Escape to drop it, unless a completion list is open (it has those keys).
     */
    static Node.Editor<Pad.Msg> decorate(Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
        var shown = m.code().predict().filter(s -> s.fits(d));
        if (shown.isEmpty() || m.code().popup().filter(p -> !(p instanceof Code.Hover h) || h.visible()).isPresent()) {
            return editor;
        }
        var keys = new java.util.HashMap<String, Pad.Msg>(editor.assist().captures());
        keys.putIfAbsent("tab", new Accept());
        keys.putIfAbsent("escape", new Dismiss());
        return editor.ghost(Optional.of(new Ghost(shown.get().at(), shown.get().ghost(), t.mutedForeground())))
                .captures(Map.copyOf(keys));
    }
}
