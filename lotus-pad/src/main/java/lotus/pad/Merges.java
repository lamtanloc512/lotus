package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.api.Border;
import lotus.api.Color;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Rope;
import lotus.api.Style;
import lotus.git.Conflicts;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.Memo;

/**
 * Merge conflicts shown where they are (ADR 0117): an open document whose text holds git's conflict
 * markers ({@link Conflicts#regions}) draws each region's sides on tints of their own, the current
 * change (ours) in the theme's {@code success}, the incoming one (theirs) in {@code info} and a
 * diff3 base in the muted foreground, each marker line stronger than its side; above each region a
 * row of buttons ({@link InlineBlock}) accepts the current change, the incoming one or both, or
 * compares the two sides in a dialog ({@link Harness.ConflictView}). Accepting replaces the region
 * in the document as one program edit, so one undo brings it back. Go to Next and Previous Conflict
 * jump between regions, and the status bar counts them.
 *
 * <p>The regions of a text are worked out once per text and kept by document ({@link #of}): a new
 * version of a document's text is compared with the last one kept, and when the edit touched no
 * marker line the regions are moved rather than read again ({@link Conflicts#follow}), so a
 * keystroke costs the lines it touched, not the file. Update and view are pure from outside.
 */
final class Merges {

  private Merges() {}

  /** How strong a side's tint is, and its marker line's. */
  static final double VEIL = 0.16, MARKER = 0.34;

  /** How many documents' regions are kept. */
  static final int KEPT = 64;

  // ---- the regions of a document --------------------------------------------------------------

  /** The last text of a document whose regions were worked out, and them. */
  private record Kept(Rope text, List<Conflicts.Region> regions) {}

  private static final Map<Integer, Kept> KEPT_BY_DOC =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Kept> eldest) {
          return size() > KEPT;
        }
      };

  /** The conflicts in {@code d}'s text, in order. */
  static List<Conflicts.Region> of(Pad.Doc d) {
    return of(d.id(), d.text());
  }

  /**
   * The conflicts in {@code text}, the text of document {@code id}: the same list while the text is
   * the same instance, followed from the document's last text when it is another. Law: the answer
   * is {@link Conflicts#regions}{@code (text)}.
   */
  static List<Conflicts.Region> of(int id, Rope text) {
    Kept last;
    synchronized (KEPT_BY_DOC) {
      last = KEPT_BY_DOC.get(id);
    }
    if (last != null && last.text() == text) {
      return last.regions();
    }
    List<Conflicts.Region> regions;
    if (last == null) {
      regions = Conflicts.regions(text);
    } else {
      var before = last.text();
      int prefix = before.commonPrefix(text);
      int suffix =
          Math.min(before.commonSuffix(text), Math.min(before.length(), text.length()) - prefix);
      regions =
          Conflicts.follow(
              last.regions(),
              before,
              text,
              prefix,
              before.length() - suffix,
              text.length() - suffix);
    }
    synchronized (KEPT_BY_DOC) {
      KEPT_BY_DOC.put(id, new Kept(text, regions));
    }
    return regions;
  }

  /** The region of {@code regions} that starts on line {@code line}. */
  private static Optional<Conflicts.Region> starting(List<Conflicts.Region> regions, int line) {
    for (var r : regions) {
      if (r.whole().from() == line) {
        return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  /** The region whose lines hold {@code line}, from 0. */
  static Optional<Conflicts.Region> at(List<Conflicts.Region> regions, int line) {
    for (var r : regions) {
      if (r.holds(line)) {
        return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  // ---- messages -------------------------------------------------------------------------------

  /** Messages of the conflicts in the editor. */
  sealed interface Msg extends Pad.Msg permits Accept, AcceptAtCaret, Compare, Go {}

  /** Resolve the region of document {@code doc} that starts on line {@code line} by {@code how}. */
  record Accept(int doc, int line, Conflicts.Choice how) implements Msg {
    Accept {
      Objects.requireNonNull(how, "how");
    }
  }

  /** {@link Accept} for the region at the caret of the shown document. */
  record AcceptAtCaret(Conflicts.Choice how) implements Msg {
    AcceptAtCaret {
      Objects.requireNonNull(how, "how");
    }
  }

  /**
   * Compare the two sides of the region of document {@code doc} that starts on line {@code line}.
   */
  record Compare(int doc, int line) implements Msg {}

  /** Go to the next region of the shown document after the caret, or the one before it. */
  record Go(boolean next) implements Msg {}

  // ---- update ---------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Accept(var id, var line, var how) -> accept(m, id, line, how);
      case AcceptAtCaret(var how) ->
          m.doc()
              .flatMap(d ->
                  at(of(d), Math.max(0, d.caret().line() - 1))
                      .map(r -> accept(m, d.id(), r.whole().from(), how)))
              .orElseGet(() -> Next.of(m.notice("No conflict at the caret")));
      case Compare(var id, var line) -> compare(m, id, line);
      case Go(var next) -> go(m, next, env);
    };
  }

  /**
   * {@code msg} when the shown document has conflicts ({@code atCaret}: one at the caret), for the
   * command palette, which offers only what does something now.
   */
  static Optional<Pad.Msg> command(Pad.Model m, Pad.Msg msg, boolean atCaret) {
    return m.doc()
        .filter(d ->
            atCaret ? at(of(d), Math.max(0, d.caret().line() - 1)).isPresent() : !of(d).isEmpty())
        .map(_ -> msg);
  }

  private static Optional<Pad.Doc> doc(Pad.Model m, int id) {
    for (var d : m.texts()) {
      if (d.id() == id) {
        return Optional.of(d);
      }
    }
    return Optional.empty();
  }

  private static Next<Pad.Model, Pad.Msg> accept(
      Pad.Model m, int id, int line, Conflicts.Choice how) {
    var found = doc(m, id);
    if (found.isEmpty()) {
      return Next.of(m);
    }
    var d = found.get();
    if (Pad.readOnly(m, d)) {
      return Pad.refuse(m);
    }
    var region = starting(of(d), line);
    if (region.isEmpty()) {
      return Next.of(m);
    }
    var r = region.get();
    var text = d.text();
    var resolved =
        text.replace(
            r.whole().start(), r.whole().end(), Rope.of(Conflicts.resolution(text, r, how)));
    var docs = new ArrayList<>(m.docs());
    docs.set(docs.indexOf(d), d.text(resolved));
    return Next.of(m.docs(docs, m.active()).notice(accepted(how)));
  }

  /** What the status line says once a region is resolved by {@code how}. */
  static String accepted(Conflicts.Choice how) {
    return switch (how) {
      case OURS -> "Accepted the current change";
      case THEIRS -> "Accepted the incoming change";
      case BOTH -> "Accepted both changes";
    };
  }

  private static Next<Pad.Model, Pad.Msg> compare(Pad.Model m, int id, int line) {
    var found = doc(m, id);
    if (found.isEmpty()) {
      return Next.of(m);
    }
    var d = found.get();
    var region = starting(of(d), line);
    if (region.isEmpty()) {
      return Next.of(m);
    }
    var r = region.get();
    var text = d.text();
    var ours = text.subSequence(r.ours().span().start(), r.ours().span().end()).toString();
    var theirs = text.subSequence(r.theirs().span().start(), r.theirs().span().end()).toString();
    var path = d.path().map(p -> shown(m.root(), p)).orElse(d.name());
    var view =
        new Harness.ConflictView(
            new FileChange(path, ours, theirs),
            r.ours().label().isEmpty() ? "ours" : r.ours().label(),
            r.theirs().label().isEmpty() ? "theirs" : r.theirs().label());
    return Next.of(m.harness(m.harness().dialog(Optional.of(view))));
  }

  /** {@code file} as the dialog names it: relative to the folder when it is inside. */
  private static String shown(Path root, Path file) {
    return file.startsWith(root)
        ? root.relativize(file).toString().replace('\\', '/')
        : file.toString();
  }

  private static Next<Pad.Model, Pad.Msg> go(Pad.Model m, boolean next, Pad.Env env) {
    var found = m.doc();
    if (found.isEmpty() || found.get().path().isEmpty()) {
      return Next.of(m);
    }
    var d = found.get();
    var starts = new ArrayList<Lsp.Pos>();
    for (var r : of(d)) {
      starts.add(new Lsp.Pos(r.whole().from(), 0));
    }
    var caret = new Lsp.Pos(Math.max(0, d.caret().line() - 1), Math.max(0, d.caret().column() - 1));
    var to = Hops.around(starts, caret, next);
    if (to.isEmpty()) {
      return Next.of(m.notice("No conflicts in this file"));
    }
    return Code.update(m, new Code.GoTo(d.path().get(), new Lsp.Span(to.get(), to.get())), env);
  }

  // ---- the view -------------------------------------------------------------------------------

  /** What a document's conflicts add to its editor. */
  private record Look(List<InlineBlock<Pad.Msg>> blocks, List<LineTint> tints) {}

  /** The look of a document's regions in a theme, by identity of the regions and the theme. */
  private record LookKey(List<Conflicts.Region> regions, Theme theme, int doc, boolean buttons) {
    @Override
    public boolean equals(Object o) {
      return o instanceof LookKey k
          && k.regions == regions
          && k.theme == theme
          && k.doc == doc
          && k.buttons == buttons;
    }

    @Override
    public int hashCode() {
      return (System.identityHashCode(regions) * 31 + System.identityHashCode(theme)) * 31
          + doc * 2
          + (buttons ? 1 : 0);
    }
  }

  private static final Memo<LookKey, Look> LOOKS =
      new Memo<>(32, 32 * 1024, k -> k.regions().size() + 1);

  /**
   * {@code editor} showing {@code d}'s conflicts: their sides and markers tinted, and above each
   * region its buttons, unless the document is read-only. The tints and blocks are added to those
   * the editor has.
   */
  static Node.Editor<Pad.Msg> decorate(
      Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
    var regions = of(d);
    if (regions.isEmpty()) {
      return editor;
    }
    boolean buttons = !Pad.readOnly(m, d);
    var look =
        LOOKS.get(
            new LookKey(regions, t, d.id(), buttons),
            k -> look(k.regions(), k.doc(), k.buttons(), t));
    var inline = editor.assist().inline();
    var blocks = look.blocks();
    if (!inline.blocks().isEmpty()) {
      var all = new ArrayList<>(inline.blocks());
      all.addAll(blocks);
      blocks = all;
    }
    var tints = look.tints();
    if (!inline.lineTints().isEmpty()) {
      var all = new ArrayList<>(inline.lineTints());
      all.addAll(tints);
      tints = all;
    }
    return editor.blocks(blocks).lineTints(tints);
  }

  private static Look look(List<Conflicts.Region> regions, int doc, boolean buttons, Theme t) {
    var bar =
        Style.empty()
            .background(t.card())
            .border(Border.of(1, t.border()))
            .color(t.cardForeground())
            .fontFamily(t.fonts().sans())
            .fontSize(Type.XS.size() * t.textScale())
            .hover(Style.empty().background(Kit.<Pad.Msg>of(t).hover()));
    var ours = t.success();
    var theirs = t.info();
    var base = t.mutedForeground();
    var blocks = new ArrayList<InlineBlock<Pad.Msg>>();
    var tints = new ArrayList<LineTint>();
    for (var r : regions) {
      int from = r.whole().from();
      if (buttons) {
        blocks.add(
            InlineBlock.<Pad.Msg>of(from, List.of(), Style.empty())
                .actions(
                    List.of(
                        InlineBlock.Action.of(
                            "Accept Current", new Accept(doc, from, Conflicts.Choice.OURS)),
                        InlineBlock.Action.of(
                            "Accept Incoming", new Accept(doc, from, Conflicts.Choice.THEIRS)),
                        InlineBlock.Action.of(
                            "Accept Both", new Accept(doc, from, Conflicts.Choice.BOTH)),
                        InlineBlock.Action.of("Compare", new Compare(doc, from))),
                    bar));
      }
      tints.add(new LineTint(from, from + 1, ours.withAlpha(MARKER)));
      tint(tints, r.ours().span(), ours.withAlpha(VEIL));
      r.base()
          .ifPresent(b -> {
            int marker = b.span().from() - 1;
            tints.add(new LineTint(marker, marker + 1, base.withAlpha(MARKER * 0.6)));
            tint(tints, b.span(), base.withAlpha(VEIL * 0.6));
          });
      tint(tints, r.theirs().span(), theirs.withAlpha(VEIL));
      int end = r.whole().to() - 1;
      tints.add(new LineTint(end, end + 1, theirs.withAlpha(MARKER)));
    }
    return new Look(List.copyOf(blocks), List.copyOf(tints));
  }

  private static void tint(List<LineTint> out, Conflicts.Span span, Color color) {
    if (span.to() > span.from()) {
      out.add(new LineTint(span.from(), span.to(), color));
    }
  }
}
