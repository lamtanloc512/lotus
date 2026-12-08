package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.files.Disk;

/**
 * Reopen with Encoding and Save with Encoding (task 1.13): a bar above the editor lists the
 * character sets ({@link Disk#ENCODINGS}), filtered by its field, with a switch between reading the
 * file again in one and writing it in one. The status bar's encoding opens it.
 */
final class Encodings {

  private Encodings() {}

  sealed interface Msg extends Pad.Msg permits Show, Pick, First, Reopened {}

  /**
   * Show the bar as {@code panel}: {@link Pad.Panel#REOPEN_ENCODING} or {@link
   * Pad.Panel#SAVE_ENCODING}.
   */
  record Show(Pad.Panel panel) implements Msg {}

  /** Reopen or save the active document in {@code encoding}, as the bar shows. */
  record Pick(Disk.Encoding encoding) implements Msg {}

  /** Enter: the first encoding the field matches. */
  record First() implements Msg {}

  /** Document {@code id}'s file read again in {@code charset}. */
  record Reopened(int id, String charset, Result<Disk.Contents> read) implements Msg {}

  static boolean background(Msg msg) {
    return msg instanceof Reopened;
  }

  /**
   * The encodings whose label or charset holds {@code query}, ignoring case, in their order. Pure.
   */
  static List<Disk.Encoding> matching(String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    return Disk.ENCODINGS.stream()
        .filter(e ->
            e.label().toLowerCase(Locale.ROOT).contains(q)
                || e.charset().toLowerCase(Locale.ROOT).contains(q))
        .toList();
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Show(var panel) ->
          m.doc().isEmpty()
              ? Next.of(m)
              : Next.of(
                  m.panel(panel)
                      .texts(m.find(), m.replace(), "", m.saveAs())
                      .harness(m.harness().view(Harness.View.EDITOR)));
      case First() -> {
        var hits = matching(m.query());
        yield hits.isEmpty() ? Next.of(m) : update(m, new Pick(hits.getFirst()), env);
      }
      case Pick(var encoding) ->
          m.doc()
              .map(d -> pick(m.panel(Pad.Panel.NONE), d, encoding, m.panel(), env))
              .orElse(Next.of(m.panel(Pad.Panel.NONE)));
      case Reopened(var id, var charset, var read) ->
          read.fold(
              contents ->
                  switch (contents) {
                    case Disk.Text(var text, var eol, var _) -> {
                      var docs = new ArrayList<Pad.Tab>();
                      for (var t : m.docs()) {
                        docs.add(
                            t.id() == id
                                ? t.asText()
                                    .<Pad.Tab>map(d -> reopened(d, text, eol, charset))
                                    .orElse(t)
                                : t);
                      }
                      yield Next.of(
                          m.docs(docs, m.active())
                              .notice("Reopened in " + Disk.shortLabel(charset)));
                    }
                    case Disk.Picture _, Disk.Other _ ->
                        Toasts.show(
                            m,
                            Kit.Tone.WARNING,
                            "Not text in " + Disk.shortLabel(charset),
                            "The file's bytes do not read as "
                                + Disk.shortLabel(charset)
                                + " text; it is left as it was.");
                  },
              err -> Toasts.show(m, Kit.Tone.ERROR, "Could not reopen the file", err));
    };
  }

  private static Next<Pad.Model, Pad.Msg> pick(
      Pad.Model m, Pad.Doc d, Disk.Encoding encoding, Pad.Panel mode, Pad.Env env) {
    if (mode == Pad.Panel.SAVE_ENCODING && Pad.readOnly(m, d)) {
      return Pad.refuse(m);
    }
    if (mode == Pad.Panel.SAVE_ENCODING) {
      var chosen = d.encoding(encoding.charset());
      var next = m.doc(chosen);
      return chosen.path().isPresent()
          ? Saves.save(next, chosen, chosen.path().get())
          : Pad.saveAsShow(next, chosen);
    }
    if (d.path().isEmpty()) {
      return Toasts.show(
          m, Kit.Tone.INFO, "Nothing to reopen", "This file has not been saved yet.");
    }
    if (d.dirty()) {
      return Toasts.show(
          m,
          Kit.Tone.WARNING,
          "Unsaved changes",
          "Save or undo them before reading the file again in another encoding.");
    }
    var file = d.path().get();
    var charset = encoding.charset();
    return Next.of(
        m, Cmd.perform(() -> Disk.read(file, charset), r -> new Reopened(d.id(), charset, r)));
  }

  /**
   * {@code d} with its file's text as read in {@code charset}, the caret kept as near as the text
   * allows.
   */
  static Pad.Doc reopened(Pad.Doc d, Rope text, Disk.Eol eol, String charset) {
    var caret = HotExit.at(text, d.caret().index());
    return new Pad.Doc(
        d.id(),
        d.path(),
        d.name(),
        text,
        text,
        eol,
        caret,
        d.indent(),
        d.preview(),
        d.pinned(),
        charset);
  }

  // ---- view
  // -----------------------------------------------------------------------------------------

  /**
   * The bar: Reopen or Save, a field that filters the encodings, and the encodings; Enter takes the
   * first.
   */
  static Node<Pad.Msg> bar(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean save = m.panel() == Pad.Panel.SAVE_ENCODING;
    var current = m.doc().map(Pad.Doc::encoding).orElse(Disk.UTF_8);
    var hits = matching(m.query());
    var shown = hits.subList(0, Math.min(hits.size(), 12));
    var list =
        ui.column(
                ui.each(
                    shown,
                    Disk.Encoding::charset,
                    e ->
                        k.sidebarItem(
                            k.text(e.label(), Type.SM).fontWeight(FontWeight.MEDIUM),
                            e.charset(),
                            e.charset().equalsIgnoreCase(current) ? "current" : "",
                            false,
                            new Pick(e))))
            .gap(t.space(0.25f));
    var mode =
        k.segmented(
            k.segment("Reopen", !save, new Show(Pad.Panel.REOPEN_ENCODING)),
            k.segment("Save", save, new Show(Pad.Panel.SAVE_ENCODING)));
    return ui.column(
            ui.row(
                    mode,
                    k.input(
                            m.query(),
                            save ? "Save with encoding…" : "Reopen with encoding…",
                            Pad.Query::new,
                            true,
                            Kit.Size.SM)
                        .grow(1),
                    k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER),
            hits.isEmpty() ? k.muted("No encoding matches") : list)
        .gap(t.space(2))
        .onKey("enter", new First());
  }
}
