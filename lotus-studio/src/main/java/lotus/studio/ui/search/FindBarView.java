package lotus.studio.ui.search;

import java.util.List;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.search.Search;

/**
 * The find bar over the shown file while it is open: the find field with the count of matches, the
 * match case, whole word and regular expression switches, previous and next, and, for Replace, the
 * replace field with Replace and All. Enter finds the next match, Shift-Enter the previous, Escape
 * closes it. The editor under it marks the matches (at most {@link FindRules#MARKED}) and selects
 * the one found. Pure view; the matches are worked out once per text and find ({@link FindMarks}).
 */
public final class FindBarView {

  private FindBarView() {}

  /** The bar over {@code s}'s shown file, while open. */
  public static Optional<Node<Message>> bar(Studio s, Kit<Message> k) {
    var bar = s.find().bar();
    var shown = FindRules.doc(s);
    if (!bar.open() || shown.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var find = bar.find();
    var found = FindMarks.of(shown.get().text(), find);
    var error = found instanceof Result.Err<List<TextRange>>(var why) ? why : null;
    int count = found instanceof Result.Ok<List<TextRange>>(var list) ? list.size() : 0;
    var counted =
        find.isEmpty()
            ? ""
            : error != null
                ? error
                : count == 0
                    ? "No results"
                    : count >= FindRules.COUNTED
                        ? FindRules.COUNTED + "+ matches"
                        : count + (count == 1 ? " match" : " matches");
    var input =
        k.input(find.text(), "Find", FindMessage.Typed::new, true, Kit.Size.SM, "Find")
            .width(0)
            .grow(1);
    if (error != null) {
      input = input.border(1, t.destructive());
    }
    var o = find.options();
    var options =
        k.segmented(
            k.segment(
                "Aa",
                o.matchCase(),
                (Message) new FindMessage.Toggle(Search.Option.MATCH_CASE),
                Kit.Size.SM),
            k.segment(
                "ab",
                o.wholeWord(),
                (Message) new FindMessage.Toggle(Search.Option.WHOLE_WORD),
                Kit.Size.SM),
            k.segment(
                ".*",
                o.regex(),
                (Message) new FindMessage.Toggle(Search.Option.REGEX),
                Kit.Size.SM));
    var findRow =
        ui.row(
                input,
                k.text(counted, Type.XS)
                    .color(error != null ? t.destructive() : t.mutedForeground())
                    .maxLines(1)
                    .width(110),
                options,
                k.iconButton(
                    Icons.ARROW_UP,
                    (Message) new FindMessage.Previous(),
                    Kit.Size.SM,
                    "Previous Match (⇧⌘G)"),
                k.iconButton(
                    Icons.ARROW_DOWN,
                    (Message) new FindMessage.Next(),
                    Kit.Size.SM,
                    "Next Match (⌘G)"),
                k.iconButton(Icons.X, (Message) new FindMessage.Close(), Kit.Size.SM, "Close"))
            .gap(t.space(1))
            .align(Align.CENTER);
    var rows = ui.column(findRow).gap(t.space(1));
    if (bar.replacing()) {
      rows =
          ui.column(
                  findRow,
                  ui.row(
                          k.input(
                                  bar.replace(),
                                  "Replace",
                                  FindMessage.ReplaceTyped::new,
                                  Kit.Size.SM,
                                  "Replace")
                              .width(0)
                              .grow(1),
                          k.button(
                              "Replace",
                              (Message) new FindMessage.ReplaceOne(),
                              Kit.Variant.SECONDARY,
                              Kit.Size.SM),
                          k.button(
                              "All",
                              (Message) new FindMessage.ReplaceAll(),
                              Kit.Variant.SECONDARY,
                              Kit.Size.SM))
                      .gap(t.space(1))
                      .align(Align.CENTER))
              .gap(t.space(1));
    }
    return Optional.of(
        rows.padding(Insets.symmetric(t.space(1), t.space(2)))
            .background(t.card())
            .border(1, t.border())
            .onKey("enter", (Message) new FindMessage.Next())
            .onKey("shift-enter", (Message) new FindMessage.Previous())
            .onKey("escape", (Message) new FindMessage.Close())
            .access(Access.of(Role.GROUP).label("Find")));
  }

  /**
   * {@code editor} of {@code d} with the bar's matches marked while it is open, and the range a
   * find or a project search result asked for selected, once.
   */
  public static Node.Editor<Message> decorate(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Kit<Message> k) {
    var f = s.find();
    if (f.bar().open() && !f.bar().find().isEmpty()) {
      var found = FindMarks.of(d.text(), f.bar().find());
      if (found instanceof Result.Ok<List<TextRange>>(var list) && !list.isEmpty()) {
        editor =
            editor.marks(
                list.size() > FindRules.MARKED ? list.subList(0, FindRules.MARKED) : list,
                Style.empty().background(k.theme().warning().withAlpha(0.25)));
      }
    }
    var reveal = f.reveal().filter(r -> r.file().equals(d.file()));
    if (reveal.isPresent() && reveal.get().range().end() <= d.text().length()) {
      editor = editor.select(reveal.get().range(), reveal.get().token());
    }
    return editor;
  }
}
