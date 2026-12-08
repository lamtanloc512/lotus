package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.markdown.Markdown;
import lotus.pad.markdown.Mermaid;
import lotus.pad.syntax.Languages;
import lotus.pad.text.Memo;

/**
 * A Markdown file drawn as a page in a tab of its own ({@link Pad.Preview}), as Zed's and VS Code's
 * previews are: the source's text as it is now, so it follows typing; fenced {@code mermaid} blocks
 * are drawn as diagrams ({@link Mermaid}), other fences as code in the look's colours, and links
 * open beside the source's folder. Pure: the source's text is read from the model, never from disk.
 */
final class MdPreview {

  private MdPreview() {}

  /** Messages. */
  sealed interface Msg extends Pad.Msg permits Open, OpenHere {}

  /**
   * The shown Markdown file's preview: in its own pane, or beside it ({@code side}), keeping the
   * keyboard there.
   */
  record Open(boolean side) implements Msg {}

  /**
   * The preview of tab {@code source} in the focused pane: shown again if open, else opened after
   * it.
   */
  record OpenHere(int source) implements Msg {}

  /** Whether {@code tab} is text whose language is Markdown. */
  static boolean markdown(Pad.Tab tab) {
    return tab instanceof Pad.Doc d && Languages.of(d.name()).name().equals("Markdown");
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Open(var side) -> {
        var shown = m.tab().filter(MdPreview::markdown);
        if (shown.isEmpty()) {
          yield Toasts.show(m, Kit.Tone.INFO, "Nothing to preview", "Open a Markdown file first.");
        }
        int source = shown.get().id();
        if (!side) {
          yield update(m, new OpenHere(source), env);
        }
        int from = m.panes().focusedLeaf().id();
        var beside = m.panes().beside(from);
        boolean fresh = beside.panes().leaves().size() > m.panes().leaves().size();
        var held = beside.panes().leaf(beside.leaf()).map(Panes.Leaf::tabs).orElse(List.of());
        var existing =
            m.docs().stream()
                .filter(t ->
                    t instanceof Pad.Preview p && p.source() == source && held.contains(p.id()))
                .findFirst();
        var withTab =
            existing.isPresent()
                ? m
                : m.added(new Pad.Preview(m.nextId(), source, shown.get().name(), false, false));
        int preview = existing.map(Pad.Tab::id).orElse(m.nextId());
        var panes =
            fresh
                ? beside.panes().only(beside.leaf(), preview)
                : beside.panes().show(beside.leaf(), preview);
        yield Next.of(
            withTab
                .notice("")
                .docs(withTab.docs(), indexOf(withTab, source))
                .panes(panes.focus(from)));
      }
      case OpenHere(var source) -> {
        var leaf = m.panes().focusedLeaf();
        for (int i = 0; i < m.docs().size(); i++) {
          if (m.docs().get(i) instanceof Pad.Preview p
              && p.source() == source
              && leaf.tabs().contains(p.id())) {
            yield Pad.update(m, new Pad.Show(i), env);
          }
        }
        var name =
            m.docs().stream()
                .filter(t -> t.id() == source)
                .findFirst()
                .map(Pad.Tab::name)
                .orElse("");
        yield Next.of(m.notice("").added(new Pad.Preview(m.nextId(), source, name, false, false)));
      }
    };
  }

  private static int indexOf(Pad.Model m, int id) {
    for (int i = 0; i < m.docs().size(); i++) {
      if (m.docs().get(i).id() == id) {
        return i;
      }
    }
    return -1;
  }

  /** The source's text, read once per version of it. */
  private record Key(CharSequence text) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Key k && k.text == text;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(text);
    }
  }

  private static final Memo<Key, List<Markdown.Block>> READ =
      new Memo<>(4, 8_000_000, k -> k.text().length());

  /**
   * What {@code text} reads as, kept for the text's identity, so a page drawn every frame is read
   * once.
   */
  static List<Markdown.Block> blocks(CharSequence text) {
    return READ.get(new Key(text), k -> Markdown.read(k.text().toString()));
  }

  /** The widest a page's text runs, in logical pixels, as a page reads best. */
  static final float MEASURE = 760;

  /**
   * The page: the source's blocks in a column that scrolls, as wide as {@link #MEASURE} at most.
   */
  static Node<Pad.Msg> view(Pad.Model m, Pad.Preview p, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var source =
        m.docs().stream().filter(d -> d.id() == p.source()).findFirst().flatMap(Pad.Tab::asText);
    if (source.isEmpty()) {
      return ui.column(
              ui.spacer(),
              ui.row(ui.spacer(), k.icon(Icons.FILE, 32).color(t.mutedForeground()), ui.spacer()),
              ui.row(
                  ui.spacer(),
                  k.muted(p.name() + " was closed, so there is nothing to preview."),
                  ui.spacer()),
              ui.spacer())
          .gap(t.space(3))
          .grow(1)
          .key("preview-" + p.id());
    }
    var d = source.get();
    var folder = d.path().map(Path::getParent).orElse(m.root());
    var syntax = m.colours(t);
    var look =
        new MarkdownView.Look(
            Type.BASE,
            (f, i) ->
                f.language().equalsIgnoreCase("mermaid")
                    ? HarnessView.mermaid(f.text(), k)
                    : HarnessView.codeBlock(f, syntax, k),
            target -> new Code.OpenLink(Harness.chatLink(folder, target)));
    var blocks = blocks(d.text());
    Node<Pad.Msg> body =
        blocks.isEmpty()
            ? k.muted("This file is empty.")
            : MarkdownView.blocks(blocks, look, k).gap(t.space(4));
    var page = ui.column(body).maxWidth(MEASURE).grow(1).selectable();
    return ui.column(
            ui.row(ui.spacer(), page, ui.spacer())
                .align(Align.START)
                .padding(Insets.symmetric(t.space(8), t.space(10))))
        .scrollY()
        .grow(1)
        .background(t.background())
        .key("preview-" + p.id());
  }
}
