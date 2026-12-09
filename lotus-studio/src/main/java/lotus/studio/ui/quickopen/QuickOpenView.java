package lotus.studio.ui.quickopen;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.quickopen.Fuzzy;
import lotus.studio.domain.quickopen.QuickOpen;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.quickopen.QuickOpenRules;
import lotus.studio.ui.common.Picking;

/**
 * Go to File drawn over the window while it is open: a field with the count of matches, and under
 * it the files that match, each its name with the typed letters marked and its folder dimmed after
 * it, and "open" when it has a tab. Draws only the rows in view, so a frame costs the same however
 * many files the folder holds. Pure view.
 */
public final class QuickOpenView {

  private QuickOpenView() {}

  /** How wide the card is. */
  static final float WIDTH = 640;

  /** The layer over the window, while Go to File is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var open = s.quickOpen().finder();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var finder = open.get();
    var hits = QuickOpenRules.hits(s);
    int chosen = hits.isEmpty() ? 0 : Math.clamp(finder.selected(), 0, hits.size() - 1);
    var field =
        Picking.<Message>field(
            k,
            finder.typed(),
            "Go to file…",
            QuickOpenMessage.Typed::new,
            Map.of(
                "up", new QuickOpenMessage.Move(-1),
                "down", new QuickOpenMessage.Move(1),
                "enter", new QuickOpenMessage.Confirm(),
                "escape", new QuickOpenMessage.Close()),
            "quick-open-text");
    var count =
        hits.isEmpty()
            ? ""
            : hits.size() >= QuickOpen.MAX
                ? QuickOpen.MAX + "+ files"
                : hits.size() + (hits.size() == 1 ? " file" : " files");
    Node<Message> body =
        hits.isEmpty()
            ? k.muted(s.quickOpen().index().isEmpty() ? "Indexing…" : "No file matches")
            : Picking.list(k, hits.size(), chosen, (i, on) -> row(s, k, hits.get(i), on));
    var card =
        ui.column(
                ui.row(field.grow(1), k.text(count, Type.XS).color(t.mutedForeground()).maxLines(1))
                    .gap(t.space(2))
                    .align(Align.CENTER),
                body)
            .gap(t.space(2))
            .width(WIDTH)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip()
            .passThrough(false)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var placed =
        ui.column(ui.row(card))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(16), 0, 0, 0))
            .passThrough(true);
    var scrim = ui.row().onPress((Message) new QuickOpenMessage.Close()).role(Role.NONE);
    return Optional.of(ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Go to file")));
  }

  private static Node<Message> row(Studio s, Kit<Message> k, Path file, boolean chosen) {
    var ui = k.ui();
    var t = k.theme();
    var name = file.getFileName() == null ? file.toString() : file.getFileName().toString();
    var parent =
        s.folder().root().filter(file::startsWith).map(r -> r.relativize(file).getParent());
    var folder = parent.map(Path::toString).orElse("");
    var parts = new ArrayList<Node<Message>>();
    parts.add(k.icon(Icons.FILE, 14));
    parts.add(named(k, name, Fuzzy.marks(name, s.quickOpen().finder().orElseThrow().typed())));
    parts.add(k.text(folder, Type.XS).color(t.mutedForeground()).keepEnd().giveUp(1));
    parts.add(ui.spacer());
    if (s.editors().tab(file).isPresent()) {
      parts.add(k.text("open", Type.XS).color(t.mutedForeground()).noWrap());
    }
    return k.item(Kit.Size.DEFAULT, chosen, parts).onPress(new QuickOpenMessage.Pick(file));
  }

  /** {@code name} in one line, with {@code spans} on the info colour in a heavier weight. */
  private static Node<Message> named(Kit<Message> k, String name, List<Fuzzy.Span> spans) {
    var t = k.theme();
    var ui = k.ui();
    if (spans.isEmpty()) {
      return k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1);
    }
    var parts = new ArrayList<Node.Keyed<Message>>();
    int at = 0;
    for (var span : spans) {
      if (span.from() > at) {
        parts.add(
            k.text(name.substring(at, span.from()), Type.SM)
                .fontWeight(FontWeight.MEDIUM)
                .noWrap()
                .key("t" + at));
      }
      parts.add(
          ui.row(
                  k.text(name.substring(span.from(), span.to()), Type.SM)
                      .fontWeight(FontWeight.SEMI_BOLD)
                      .color(t.foreground())
                      .noWrap())
              .background(t.info().withAlpha(0.28))
              .radius(t.radiusSm())
              .key("m" + span.from()));
      at = span.to();
    }
    if (at < name.length()) {
      parts.add(
          k.text(name.substring(at), Type.SM).fontWeight(FontWeight.MEDIUM).noWrap().key("t" + at));
    }
    return ui.row(parts);
  }
}
