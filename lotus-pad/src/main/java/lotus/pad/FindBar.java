package lotus.pad;

import java.util.Optional;
import lotus.api.Align;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.TextRange;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Panel;

/**
 * The find and replace bar: the four options (regular expression, match case, whole word, in selection), what
 * find, replace and replace all do with them, and the bar itself. Pure: a state and a message give the next state.
 */
final class FindBar {

    private FindBar() {
    }

    /** A switch of the find, as the bar and its keys name it. */
    enum Option {
        REGEX, MATCH_CASE, WHOLE_WORD, IN_SELECTION
    }

    /** Messages of the bar. */
    sealed interface Msg extends Pad.Msg permits Switch {
    }

    /** Turn {@code option} on or off; the bar opens if it was closed. */
    record Switch(Option option) implements Msg {
    }

    /** At most this many matches are counted and marked in the text. */
    static final int COUNTED = 10_000;


    static Next<Model, Pad.Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Switch(var option) -> Next.of(flip(m, option));
        };
    }

    private static Model flip(Model m, Option option) {
        var shown = m.panel() == Panel.FIND ? m : m.panel(Panel.FIND).notice("");
        var o = m.find().options();
        var next = switch (option) {
            case REGEX -> o.regex(!o.regex());
            case MATCH_CASE -> o.matchCase(!o.matchCase());
            case WHOLE_WORD -> o.wholeWord(!o.wholeWord());
            case IN_SELECTION -> o.within().isPresent() ? o.within(Optional.empty()) : o.within(selection(m));
        };
        if (option == Option.IN_SELECTION && next.within().isEmpty() && o.within().isEmpty()) {
            return shown.notice("Select some text first to search in it");
        }
        return search(shown.texts(m.find().options(next), m.replace(), m.query(), m.saveAs()));
    }

    /** The selected text of the shown document, unless it is only the match find selected. */
    private static Optional<TextRange> selection(Model m) {
        return m.doc().filter(d -> d.caret().selected() > 0)
                .map(d -> new TextRange(Math.max(0, d.caret().index() - d.caret().selected()), d.caret().index()))
                .filter(r -> !Optional.of(r).equals(m.found()));
    }

    /** The find text became {@code text}: select the first match from the selection's start, so typing refines in place. */
    static Model text(Model m, String text) {
        return search(m.texts(m.find().text(text), m.replace(), m.query(), m.saveAs()));
    }

    private static Model search(Model m) {
        return m.doc().map(d -> Search.next(d.text(), m.find(), start(d)).fold(
                r -> m.found(r), err -> m.found(Optional.empty()))).orElse(m.found(Optional.empty()));
    }

    private static int start(Pad.Doc d) {
        return d.caret().index() - d.caret().selected();
    }

    /** Select the next match after the caret. */
    static Model next(Model m) {
        return m.doc().map(d -> Search.next(d.text(), m.find(), d.caret().index())
                .fold(r -> found(m, r), err -> m)).orElse(m);
    }

    /** Select the match before the selection. */
    static Model previous(Model m) {
        return m.doc().map(d -> Search.previous(d.text(), m.find(), d.caret().index() - d.caret().selected() - 1)
                .fold(r -> found(m, r), err -> m)).orElse(m);
    }

    private static Model found(Model m, Optional<TextRange> r) {
        return r.map(x -> m.found(Optional.of(x))).orElse(m.notice(m.find().isEmpty() ? "" : "No match"));
    }

    /** Replace the selected match and select the next one. */
    static Model replaceOne(Model m) {
        if (m.doc().isEmpty() || m.found().isEmpty()) {
            return next(m);
        }
        var d = m.doc().get();
        var r = m.found().get();
        return Search.replaceOne(d.text(), m.find(), r, m.replace()).fold(replaced -> replaced.map(text -> {
            int delta = text.length() - d.text().length();
            var after = m.doc(d.text(text)).texts(m.find().options(shift(m.find().options(), delta)), m.replace(),
                    m.query(), m.saveAs());
            return Search.next(text, after.find(), r.start() + r.length() + delta)
                    .fold(n -> after.found(n), err -> after.found(Optional.empty()));
        }).orElseGet(() -> next(m)), err -> m.notice("Cannot replace: " + err));
    }

    /** Replace every match. */
    static Model replaceAll(Model m) {
        if (m.doc().isEmpty() || m.find().isEmpty()) {
            return m;
        }
        var d = m.doc().get();
        return Search.replaceAll(d.text(), m.find(), m.replace()).fold(done -> {
            int delta = done.text().length() - d.text().length();
            return m.doc(d.text(done.text())).texts(m.find().options(shift(m.find().options(), delta)), m.replace(),
                            m.query(), m.saveAs()).found(Optional.empty())
                    .notice("Replaced " + done.count() + (done.count() == 1 ? " match" : " matches"));
        }, err -> m.notice("Cannot replace: " + err));
    }

    /** The options for a text that grew by {@code delta} inside the span searched. */
    static Search.Options shift(Search.Options o, int delta) {
        return o.within(o.within().map(w -> new TextRange(w.start(), Math.max(w.start(), w.end() + delta))));
    }

    // ---- the bar ---------------------------------------------------------------------------------

    static Node<Pad.Msg> view(Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var o = m.find().options();
        var found = m.doc().map(d -> Search.all(d.text(), m.find(), COUNTED))
                .orElse(lotus.api.Result.ok(java.util.List.of()));
        var error = found instanceof lotus.api.Result.Err<java.util.List<TextRange>>(var message) ? message : null;
        int count = found instanceof lotus.api.Result.Ok<java.util.List<TextRange>>(var list) ? list.size() : 0;
        var counted = m.find().isEmpty() || error != null ? "" : count == 0 ? "No matches"
                : count >= COUNTED ? COUNTED + "+ matches" : count + (count == 1 ? " match" : " matches");
        var input = k.input(m.find().text(), "Find", Pad.FindText::new, true).width(0).grow(1);
        if (error != null) {
            input = input.border(1, t.destructive());
        }
        var options = k.segmented(
                k.segment("Aa", o.matchCase(), new Switch(Option.MATCH_CASE)),
                k.segment("Word", o.wholeWord(), new Switch(Option.WHOLE_WORD)),
                k.segment(".*", o.regex(), new Switch(Option.REGEX)),
                k.segment("Selection", o.within().isPresent(), new Switch(Option.IN_SELECTION)));
        var inputs = ui.row(input, k.input(m.replace(), "Replace with", Pad.ReplaceText::new).width(0).grow(1))
                .gap(t.space(2)).align(Align.CENTER);
        var actions = ui.row(options,
                        k.button("Previous", new Pad.FindPrev(), Kit.Variant.OUTLINE, Kit.Size.SM),
                        k.button("Next", new Pad.FindNext(), Kit.Variant.SECONDARY, Kit.Size.SM),
                        k.button("Replace", new Pad.ReplaceOne(), Kit.Variant.OUTLINE, Kit.Size.SM),
                        k.button("All", new Pad.ReplaceAll(), Kit.Variant.OUTLINE, Kit.Size.SM),
                        error != null ? k.text(error, Type.XS).color(t.destructive()).maxLines(1).grow(1)
                                : k.text(counted, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1),
                        k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER);
        return ui.column(inputs, actions).gap(t.space(2))
                .onKey("enter", new Pad.FindNext()).onKey("shift-enter", new Pad.FindPrev());
    }

    /** The keys of the options, as macOS editors have them: ⌥⌘C, ⌥⌘W, ⌥⌘R and ⌥⌘L. */
    static Node.Box<Pad.Msg> keys(Node.Box<Pad.Msg> box) {
        return box.onKey("mod-alt-c", new Switch(Option.MATCH_CASE)).onKey("mod-alt-w", new Switch(Option.WHOLE_WORD))
                .onKey("mod-alt-r", new Switch(Option.REGEX)).onKey("mod-alt-l", new Switch(Option.IN_SELECTION));
    }
}
