package lotus.studio.ui.merges;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Border;
import lotus.api.Color;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Node;
import lotus.api.Style;
import lotus.git.Conflicts;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.merges.Merges;
import lotus.studio.domain.merges.MergesMessage;

/**
 * What merge conflicts add to the editor (ADR 0117): each region's sides on tints of their own, the
 * current change (ours) in the theme's {@code success}, the incoming one (theirs) in {@code info}
 * and a diff3 base in the muted foreground, each marker line stronger than its side; above each
 * region a row of buttons ({@link InlineBlock}) that accepts the current change, the incoming one
 * or both, or compares the two sides. Pure view.
 *
 * <p>Cost: the look of a document's regions is made once per list of regions and theme, kept by
 * their identity, and the regions are followed through edits ({@link Merges#of}), so a frame costs
 * the same however long the file.
 */
public final class MergeMarks {

  private MergeMarks() {}

  /** How strong a side's tint is, and its marker line's. */
  static final double VEIL = 0.16, MARKER = 0.34;

  /** What a document's conflicts add to its editor. */
  private record Look(List<InlineBlock<Message>> blocks, List<LineTint> tints) {}

  /** The look of a document's regions in a theme, by identity of the regions and the theme. */
  private record LookKey(List<Conflicts.Region> regions, Theme theme, Path doc, boolean buttons) {
    @Override
    public boolean equals(Object o) {
      return o instanceof LookKey k
          && k.regions == regions
          && k.theme == theme
          && k.doc.equals(doc)
          && k.buttons == buttons;
    }

    @Override
    public int hashCode() {
      return (System.identityHashCode(regions) * 31 + System.identityHashCode(theme)) * 31
          + doc.hashCode() * 2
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
  public static Node.Editor<Message> decorate(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Theme t) {
    var regions = Merges.of(d);
    if (regions.isEmpty()) {
      return editor;
    }
    boolean buttons = !Merges.readOnly(s, d);
    var look =
        LOOKS.get(
            new LookKey(regions, t, d.file(), buttons),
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

  private static Look look(List<Conflicts.Region> regions, Path doc, boolean buttons, Theme t) {
    var bar =
        Style.empty()
            .background(t.card())
            .border(Border.of(1, t.border()))
            .color(t.cardForeground())
            .fontFamily(t.fonts().sans())
            .fontSize(Type.XS.size() * t.textScale())
            .hover(Style.empty().background(Kit.<Message>of(t).hover()));
    var ours = t.success();
    var theirs = t.info();
    var base = t.mutedForeground();
    var blocks = new ArrayList<InlineBlock<Message>>();
    var tints = new ArrayList<LineTint>();
    for (var r : regions) {
      int from = r.whole().from();
      if (buttons) {
        blocks.add(
            InlineBlock.<Message>of(from, List.of(), Style.empty())
                .actions(
                    List.of(
                        InlineBlock.Action.of(
                            "Accept Current",
                            new MergesMessage.Accept(doc, from, Conflicts.Choice.OURS)),
                        InlineBlock.Action.of(
                            "Accept Incoming",
                            new MergesMessage.Accept(doc, from, Conflicts.Choice.THEIRS)),
                        InlineBlock.Action.of(
                            "Accept Both",
                            new MergesMessage.Accept(doc, from, Conflicts.Choice.BOTH)),
                        InlineBlock.Action.of("Compare", new MergesMessage.Compare(doc, from))),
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
