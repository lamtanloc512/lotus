package lotus.studio.ui.status;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lotus.api.Align;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspRules;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.ui.lsp.CodeView;

/**
 * What the status bar says of the language servers: the project's errors and warnings (a check when
 * a server serves the shown file and found none), the shown file's own beside them when they are
 * not all of them, the message of the problem on the caret's line, and what a server is doing that
 * takes a while. Pure view; the project's count is kept for the problems it was made of, so a frame
 * with the same problems counts nothing again.
 */
public final class ProblemsBar {

  private ProblemsBar() {}

  /** The ranks at which they give up their width: the highest first. */
  static final int ACTIVITY = 14, MESSAGE = 13, IN_FILE = 11;

  private record Tally(Map<Path, List<Lsp.Diagnostic>> of, LspRules.Counts project) {}

  private static final AtomicReference<Tally> TALLY = new AtomicReference<>();

  /** Errors and warnings in every file, counted again only when the problems are new. */
  public static LspRules.Counts project(Studio s) {
    var problems = s.lsp().problems();
    var last = TALLY.get();
    if (last != null && last.of() == problems) {
      return last.project();
    }
    int errors = 0;
    int warnings = 0;
    for (var list : problems.values()) {
      var c = LspRules.count(list);
      errors += c.errors();
      warnings += c.warnings();
    }
    var counts = new LspRules.Counts(errors, warnings);
    TALLY.set(new Tally(problems, counts));
    return counts;
  }

  /** Adds the problems' items to the bar's {@code row}. */
  static void items(Studio s, Kit<Message> k, List<Node.Keyed<Message>> row) {
    var all = project(s);
    var doc = FindRules.doc(s);
    if (all.any()) {
      row.add(press(k, numbers(k, all), 0).key("problems"));
    } else if (doc.filter(d -> CodeRules.served(s.lsp(), d)).isPresent()) {
      row.add(
          press(k, List.of(k.icon(Icons.CHECK, k.metrics(Kit.Size.XS).icon())), 0).key("problems"));
    }
    doc.map(d -> LspRules.count(s.lsp().of(d.file())))
        .filter(c -> c.any() && !c.equals(all))
        .ifPresent(c -> {
          var content = new ArrayList<Node<Message>>();
          content.add(k.icon(Icons.FILE_TEXT, k.metrics(Kit.Size.XS).icon()));
          content.addAll(numbers(k, c));
          row.add(press(k, content, IN_FILE).key("in-file"));
        });
    ConflictsBar.items(s, k, row);
    doc.flatMap(d -> CodeRules.atCaret(s.lsp(), d))
        .ifPresent(p -> row.add(message(k, p).key("message")));
  }

  /**
   * What a server is doing that takes a while, in its own words: starting or loading its project;
   * nothing when all is well.
   */
  static Optional<String> activity(Studio s) {
    var mine = FindRules.doc(s).flatMap(d -> CodeRules.serverFor(s.lsp(), d.language().name()));
    var key = mine.map(Map.Entry::getKey).orElse("");
    return s.lsp().status().entrySet().stream()
        .sorted(
            Comparator.comparing((Map.Entry<String, String> e) -> !e.getKey().equals(key))
                .thenComparing(Map.Entry::getKey))
        .map(Map.Entry::getValue)
        .filter(text -> {
          var state = Lsp.Status.stateOf(text);
          return state == Lsp.ServerState.STARTING || state == Lsp.ServerState.LOADING;
        })
        .findFirst();
  }

  private static List<Node<Message>> numbers(Kit<Message> k, LspRules.Counts c) {
    var t = k.theme();
    var xs = k.metrics(Kit.Size.XS).icon();
    var out = new ArrayList<Node<Message>>();
    if (c.errors() > 0) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.CIRCLE_X, xs).color(t.destructive()),
                  k.text(String.valueOf(c.errors()), Type.XS).color(t.foreground()).noWrap())
              .gap(t.space(0.5f))
              .align(Align.CENTER));
    }
    if (c.warnings() > 0) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.WARNING, xs).color(t.warning()),
                  k.text(String.valueOf(c.warnings()), Type.XS).color(t.foreground()).noWrap())
              .gap(t.space(0.5f))
              .align(Align.CENTER));
    }
    return out;
  }

  private static Node.Box<Message> message(Kit<Message> k, Lsp.Diagnostic p) {
    var t = k.theme();
    var line = p.message().lines().findFirst().orElse("");
    return press(
        k,
        List.of(
            k.icon(icon(p.severity()), k.metrics(Kit.Size.XS).icon())
                .color(CodeView.color(p.severity(), t)),
            k.text(line, Type.XS).color(t.mutedForeground()).maxLines(1)),
        MESSAGE);
  }

  private static Icon icon(Lsp.Severity s) {
    return switch (s) {
      case ERROR -> Icons.CIRCLE_X;
      case WARNING -> Icons.WARNING;
      case INFO, HINT -> Icons.INFO;
    };
  }

  /**
   * {@code content} as a quiet item of the bar, a veil under the pointer; a press shows the
   * Problems tab.
   */
  private static Node.Box<Message> press(Kit<Message> k, List<Node<Message>> content, int rank) {
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < content.size(); i++) {
      keyed.add(content.get(i).key(i));
    }
    var box =
        k.quiet(
                k.ui()
                    .row(keyed)
                    .gap(t.space(1))
                    .align(Align.CENTER)
                    .height(t.space(5))
                    .radius(t.radiusSm())
                    .padding(Insets.symmetric(0, t.space(1.5f))))
            .onPress(new ReferencesMessage.ShowProblems());
    return rank > 0 ? box.giveUp(rank).clip() : box;
  }
}
