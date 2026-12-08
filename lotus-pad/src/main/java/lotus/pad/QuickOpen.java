package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.text.Search;

/**
 * Go to File, as IntelliJ draws it: a field, and under it the files that match, each its file's
 * icon, its name with what the search found marked, and its folder dimmed after it; ↑ ↓ choose,
 * Enter opens, and with nothing typed the open files come first, the newest tab first. Pure
 * functions of the model.
 */
final class QuickOpen {

  private QuickOpen() {}

  /** The most matches the list holds; it draws a window of them that follows the chosen one. */
  static final int MAX = 200;

  /** The files Go to File lists for {@code m}: what matches its query, best first. */
  static List<Path> hits(Pad.Model m) {
    var found = Search.files(m.root(), Workbench.index(m), m.query(), MAX);
    if (!m.query().isBlank()) {
      return found;
    }
    var open = new LinkedHashSet<Path>();
    for (int i = m.docs().size() - 1; i >= 0; i--) {
      m.docs().get(i).path().filter(p -> p.startsWith(m.root())).ifPresent(open::add);
    }
    m.tab()
        .flatMap(Pad.Tab::path)
        .ifPresent(open::remove); // the shown file last: Enter goes to another
    m.tab().flatMap(Pad.Tab::path).filter(p -> p.startsWith(m.root())).ifPresent(open::add);
    var list = new ArrayList<>(open);
    found.stream().filter(p -> !open.contains(p)).forEach(list::add);
    return list.size() > MAX ? list.subList(0, MAX) : list;
  }

  /**
   * Where {@code query} is found in {@code name}, ignoring case: the one place it stands whole,
   * else each of its characters in order, earliest first; nothing when the name holds neither (the
   * match is in the folders).
   */
  static List<ModelMenu.Span> marks(String name, String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    var n = name.toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      return List.of();
    }
    int whole = n.indexOf(q);
    if (whole >= 0) {
      return List.of(new ModelMenu.Span(whole, whole + q.length()));
    }
    var spans = new ArrayList<ModelMenu.Span>();
    int j = 0;
    for (int i = 0; i < n.length() && j < q.length(); i++) {
      if (n.charAt(i) == q.charAt(j)) {
        j++;
        if (!spans.isEmpty() && spans.getLast().to() == i) {
          spans.set(spans.size() - 1, new ModelMenu.Span(spans.getLast().from(), i + 1));
        } else {
          spans.add(new ModelMenu.Span(i, i + 1));
        }
      }
    }
    return j == q.length() ? spans : List.of();
  }

  /** The bar: the field with its count and close button, then the rows. */
  static Node<Pad.Msg> bar(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var hits = hits(m);
    int chosen = hits.isEmpty() ? 0 : Math.clamp(m.quick(), 0, hits.size() - 1);
    var field =
        Picking.field(
            k,
            m.query(),
            "Go to file…",
            Pad.Query::new,
            Map.<String, Pad.Msg>of(
                "up",
                new Pad.QuickMove(-1),
                "down",
                new Pad.QuickMove(1),
                "enter",
                new Pad.QuickFirst(),
                "escape",
                new Pad.PanelClose()),
            "quick-text");
    var count =
        hits.isEmpty()
            ? ""
            : hits.size() >= MAX
                ? MAX + "+ files"
                : hits.size() + (hits.size() == 1 ? " file" : " files");
    Node<Pad.Msg> body =
        hits.isEmpty()
            ? k.muted(m.index().isEmpty() ? "Indexing…" : "No file matches")
            : Picking.list(k, hits.size(), chosen, (i, on) -> row(m, hits.get(i), on, k));
    return ui.column(
            ui.row(
                    field.grow(1),
                    k.text(count, Type.XS).color(t.mutedForeground()).maxLines(1),
                    k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER),
            body)
        .gap(t.space(2));
  }

  /**
   * One file: its icon, its name with the found characters marked, its folder dimmed, a dot when it
   * is open.
   */
  private static Node<Pad.Msg> row(Pad.Model m, Path file, boolean chosen, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var name = file.getFileName().toString();
    var parent = m.root().relativize(file).getParent();
    var folder = parent == null ? "" : parent.toString();
    var parts = new ArrayList<Node<Pad.Msg>>();
    parts.add(PadView.fileGlyph(k, name, PadView.GLYPH));
    parts.add(named(k, name, marks(name, m.query())));
    parts.add(k.text(folder, Type.XS).color(t.mutedForeground()).keepEnd().giveUp(1));
    parts.add(ui.spacer());
    boolean open = m.docs().stream().anyMatch(d -> d.path().filter(file::equals).isPresent());
    if (open) {
      parts.add(k.text("open", Type.XS).color(t.mutedForeground()).noWrap());
    }
    return k.item(Kit.Size.DEFAULT, chosen, parts).onPress(new Pad.QuickPick(file));
  }

  /** {@code name} in one line, with {@code spans} on the info colour in medium weight. */
  static Node<Pad.Msg> named(Kit<Pad.Msg> k, String name, List<ModelMenu.Span> spans) {
    var t = k.theme();
    var ui = k.ui();
    if (spans.isEmpty()) {
      return k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1);
    }
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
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
