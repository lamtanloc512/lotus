package lotus.pad;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The question asked before tabs with unsaved changes close: Save, Don't Save or Cancel, as every editor asks it.
 * Saving closes each tab once its file is written ({@link Pad.Model#closing}); a new file is named in the Save As bar
 * first. Pure.
 */
final class Unsaved {

    private Unsaved() {
    }

    /** The question about tabs {@code docs} (by id), each with unsaved changes. */
    record Ask(List<Integer> docs) implements Harness.Dialog {
        Ask {
            docs = List.copyOf(docs);
        }
    }

    /** Messages of the question. */
    sealed interface Msg extends Pad.Msg permits Save, Discard {
    }

    /** Save tabs {@code docs}, then close them. */
    record Save(List<Integer> docs) implements Msg {
        Save {
            docs = List.copyOf(docs);
        }
    }

    /** Close tabs {@code docs}, leaving their changes unsaved. */
    record Discard(List<Integer> docs) implements Msg {
        Discard {
            docs = List.copyOf(docs);
        }
    }

    /** {@code m} asking about the tabs {@code docs} that still have unsaved changes; nothing to ask, {@code m}. */
    static Next<Pad.Model, Pad.Msg> ask(Pad.Model m, List<Integer> docs) {
        var dirty = docs.stream().filter(id -> tab(m, id).filter(Pad.Tab::dirty).isPresent()).toList();
        return dirty.isEmpty() ? Next.of(m)
                : Next.of(m.harness(m.harness().dialog(Optional.of(new Ask(dirty)))).notice(""));
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var shut = m.harness(m.harness().dialog(Optional.empty()));
        return switch (msg) {
            case Discard(var docs) -> {
                var out = shut;
                for (var id : docs) {
                    out = index(out, id).map(at -> Pad.drop(at.model(), at.index())).orElse(out);
                }
                yield Next.of(out.notice(""));
            }
            case Save(var docs) -> {
                var closing = new HashSet<>(m.closing());
                var out = shut;
                Cmd<Pad.Msg> work = Cmd.none();
                Optional<Integer> unnamed = Optional.empty();
                for (var id : docs) {
                    var d = tab(out, id).flatMap(Pad.Tab::asText);
                    if (d.isEmpty()) {
                        continue;
                    }
                    if (d.get().path().isPresent()) {
                        closing.add(id);
                        var saved = Saves.save(out.closing(closing), d.get(), d.get().path().get());
                        out = saved.state();
                        work = work.combine(saved.cmd());
                    } else if (unnamed.isEmpty()) {
                        closing.add(id);
                        out = out.closing(closing);
                        unnamed = Optional.of(id);
                    }
                }
                if (unnamed.isPresent()) {
                    var at = index(out, unnamed.get()).orElseThrow();
                    var shown = at.model().docs(at.model().docs(), at.index());
                    var asked = Pad.saveAsShow(shown, shown.doc().orElseThrow());
                    yield Next.of(asked.state(), work.combine(asked.cmd()));
                }
                yield Next.of(out, work);
            }
        };
    }

    /** {@code next} with tab {@code id} closed, when it was saved as asked and nothing was typed since. */
    static Next<Pad.Model, Pad.Msg> closeSaved(Next<Pad.Model, Pad.Msg> next, int id) {
        var m = next.state();
        return index(m, id).filter(at -> !at.model().docs().get(at.index()).dirty())
                .map(at -> Next.of(Pad.drop(m, at.index()), next.cmd())).orElse(next);
    }

    private record At(Pad.Model model, int index) {
    }

    private static Optional<At> index(Pad.Model m, int id) {
        for (int i = 0; i < m.docs().size(); i++) {
            if (m.docs().get(i).id() == id) {
                return Optional.of(new At(m, i));
            }
        }
        return Optional.empty();
    }

    private static Optional<Pad.Tab> tab(Pad.Model m, int id) {
        return index(m, id).map(at -> m.docs().get(at.index()));
    }

    /** The question in the middle of the window. */
    static Node<Pad.Msg> dialog(Pad.Model m, Ask a, Kit<Pad.Msg> k, lotus.kit.Theme theme) {
        var ui = k.ui();
        var t = k.theme();
        var names = a.docs().stream().flatMap(id -> tab(m, id).stream()).map(Pad.Tab::name).toList();
        var title = names.size() == 1 ? "Do you want to save the changes you made to " + names.getFirst() + "?"
                : "Do you want to save the changes to " + names.size() + " files?";
        var body = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (names.size() > 1) {
            var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
            for (int i = 0; i < names.size(); i++) {
                rows.add(ui.row(PadView.fileGlyph(k, names.get(i), PadView.GLYPH),
                                k.text(names.get(i), Type.SM).color(t.foreground()).maxLines(1))
                        .gap(t.space(2)).align(Align.CENTER).key("f" + i));
            }
            body.add(ui.column(rows).gap(t.space(1)).maxHeight(200).scrollY().key("files"));
        }
        body.add(k.text("Your changes will be lost if you don't save them.", Type.SM).color(t.mutedForeground())
                .key("lost"));
        var panel = ui.column(
                        ui.row(k.text(title, Type.LG).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()).grow(1),
                                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM)).gap(t.space(3))
                                .align(Align.START),
                        ui.column(body).gap(t.space(3)),
                        ui.row(k.button("Don't Save", new Discard(a.docs()), Kit.Variant.GHOST), ui.spacer(),
                                k.button("Cancel", new Harness.CloseDialog(), Kit.Variant.GHOST),
                                k.button(names.size() == 1 ? "Save" : "Save All", new Save(a.docs()), Kit.Variant.PRIMARY))
                                .gap(t.space(2)).align(Align.CENTER))
                .gap(t.space(4)).padding(Insets.all(t.space(6))).width(460).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg()).clip()
                .onKey("escape", new Harness.CloseDialog()).onKey("enter", new Save(a.docs()));
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(new Harness.CloseDialog());
        return k.modal(scrim, panel);
    }
}
