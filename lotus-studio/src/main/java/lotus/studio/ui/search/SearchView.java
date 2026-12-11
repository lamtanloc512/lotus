package lotus.studio.ui.search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.search.FileHits;
import lotus.studio.domain.search.Hit;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.ProjectSearchRules;
import lotus.studio.domain.search.Search;

/**
 * The sidebar's Search page, in the folder panel's place while shown: the query with its match
 * case, whole word and regular expression switches, the replacement with Replace All, the files to
 * include and to exclude (globs, Enter runs the query as in the query's field), a line on how
 * the search went, and the matches grouped by file, each file's row folding its matches and each
 * match's row opening its file with the match selected. The rows are made once per set of results
 * ({@link #rows}, compared by identity) and placed only near what is in view, so a frame costs the
 * same at five matches and at five thousand. Pure view.
 */
public final class SearchView {

  private SearchView() {}

  /** The page for {@code s}, while shown. */
  public static Optional<Node<Message>> panel(Studio s, Kit<Message> k) {
    var p = s.find().project();
    if (!p.shown()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var header =
        ui.row(
                k.text("SEARCH", Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .grow(1),
                k.iconButton(
                    Icons.X,
                    (Message) new ProjectSearchMessage.Hide(),
                    Kit.Size.SM,
                    "Back to the files"))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var query =
        k.input(p.query(), "Search", ProjectSearchMessage.Query::new, true, Kit.Size.SM, "Search")
            .width(0)
            .grow(1);
    if (p.phase() instanceof Phase.Failed) {
      query = query.border(1, t.destructive());
    }
    var o = p.options();
    var options =
        k.segmented(
            k.segment(
                "Aa",
                o.matchCase(),
                (Message) new ProjectSearchMessage.Toggle(Search.Option.MATCH_CASE),
                Kit.Size.SM),
            k.segment(
                "ab",
                o.wholeWord(),
                (Message) new ProjectSearchMessage.Toggle(Search.Option.WHOLE_WORD),
                Kit.Size.SM),
            k.segment(
                ".*",
                o.regex(),
                (Message) new ProjectSearchMessage.Toggle(Search.Option.REGEX),
                Kit.Size.SM));
    var replace =
        ui.row(
                k.input(
                        p.replace(),
                        "Replace",
                        ProjectSearchMessage.ReplaceTyped::new,
                        Kit.Size.SM,
                        "Replace")
                    .width(0)
                    .grow(1),
                k.button(
                    "Replace All",
                    (Message) new ProjectSearchMessage.ReplaceAll(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM))
            .gap(t.space(1))
            .align(Align.CENTER);
    var include =
        k.input(p.include(), "Files to include", ProjectSearchMessage.Include::new, Kit.Size.SM)
            .width(0)
            .grow(1);
    var exclude =
        k.input(p.exclude(), "Files to exclude", ProjectSearchMessage.Exclude::new, Kit.Size.SM)
            .width(0)
            .grow(1);
    var head =
        ui.column(
                ui.row(query).onKey("enter", (Message) new ProjectSearchMessage.Run()),
                ui.row(options),
                replace,
                ui.column(
                        k.text("files to include", Type.XS).color(t.mutedForeground()),
                        ui.row(include).onKey("enter", (Message) new ProjectSearchMessage.Run()))
                    .gap(t.space(1)),
                ui.column(
                        k.text("files to exclude", Type.XS).color(t.mutedForeground()),
                        ui.row(exclude).onKey("enter", (Message) new ProjectSearchMessage.Run()))
                    .gap(t.space(1)),
                k.text(ProjectSearchRules.summary(p), Type.XS)
                    .color(
                        p.phase() instanceof Phase.Failed ? t.destructive() : t.mutedForeground())
                    .maxLines(2))
            .gap(t.space(2))
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var list =
        ui.column(rows(p, s.folder().root(), k))
            .padding(Insets.symmetric(t.space(1), t.space(1)))
            .windowed()
            .access(Access.of(Role.TREE).label("Search results"));
    return Optional.of(ui.column(header, head, k.separator(), ui.column(list).grow(1).scrollY()));
  }

  private record Made(
      List<FileHits> results,
      Set<Path> folded,
      Optional<Path> root,
      Theme theme,
      List<Node.Keyed<Message>> rows) {}

  private static Made made;

  /**
   * The rows of {@code p}'s results: the same list while its results (by identity), folds, folder
   * and theme stay.
   */
  static synchronized List<Node.Keyed<Message>> rows(
      ProjectSearch p, Optional<Path> root, Kit<Message> k) {
    var m = made;
    if (m != null
        && m.results() == p.results()
        && m.folded().equals(p.folded())
        && m.root().equals(root)
        && m.theme().equals(k.theme())) {
      return m.rows();
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var f : p.results()) {
      boolean folded = p.folded().contains(f.file());
      rows.add(file(f, folded, root, k));
      if (!folded) {
        for (var h : f.hits()) {
          rows.add(hit(f.file(), h, k));
        }
      }
    }
    var out = List.copyOf(rows);
    made = new Made(p.results(), p.folded(), root, k.theme(), out);
    return out;
  }

  private static Node.Keyed<Message> file(
      FileHits f, boolean folded, Optional<Path> root, Kit<Message> k) {
    var t = k.theme();
    var name =
        f.file().getFileName() == null ? f.file().toString() : f.file().getFileName().toString();
    var parent = f.file().getParent();
    var folder =
        parent == null || root.isEmpty() || !parent.startsWith(root.get())
            ? ""
            : root.get().relativize(parent).toString();
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.icon(folded ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN, 12)
                    .color(t.mutedForeground()),
                k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
                k.text(folder, Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .keepEnd()
                    .giveUp(1)
                    .grow(1),
                k.badge(String.valueOf(f.hits().size()), Kit.Variant.SECONDARY)))
        .onPress(new ProjectSearchMessage.Fold(f.file()))
        .access(Access.of(Role.TREE_ITEM).level(1).expanded(!folded))
        .key(f.file().toString());
  }

  private static Node.Keyed<Message> hit(Path file, Hit h, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var p = h.preview();
    var shown =
        ui.row(
                k.text(p.substring(0, h.from()), Type.SM)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .keepEnd()
                    .giveUp(1),
                ui.row(
                        k.text(p.substring(h.from(), h.to()), Type.SM)
                            .color(t.foreground())
                            .maxLines(1))
                    .background(t.warning().withAlpha(0.3))
                    .radius(t.radiusSm()),
                k.text(p.substring(h.to()), Type.SM)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .giveUp(2)
                    .grow(1))
            .align(Align.CENTER);
    return k.item(Kit.Size.SM, false, List.of(ui.row().width(t.space(3)), shown.grow(1)))
        .onPress(new ProjectSearchMessage.Open(file, h))
        .access(Access.of(Role.TREE_ITEM).level(2).label("Line " + h.line() + ": " + p))
        .key(file + ":" + h.range().start());
  }
}
