package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Context;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * The dialog that shows what a request of a session carries (view): a line with the whole, how it
 * is cached, and a table with a group per {@link Context.Kind} (the system prompt, instruction
 * files, memory, skills, subagents, slash commands, tools, MCP servers, plugins and hooks, and the
 * conversation), each row a part with where it comes from, when it is sent and about how many
 * tokens it is. Escape, the close button or the dimmed page closes it.
 */
final class ContextTable {

  private ContextTable() {}

  /** The width of the source, sent and size columns. */
  static final float SOURCE = 260;

  static final float SENT = 150;
  static final float SIZE = 72;

  /**
   * What session {@code v.session()} carries: the backend's parts, the session's own conversation
   * when the backend did not count one (the steers and pictures for the next request always), and
   * the whole settled to the model's count, the backend's when it counted, else the session's last.
   */
  static Context of(Pad.Model m, Harness.ContextView v, Context backend) {
    var h = m.harness();
    return h.byId(v.session())
        .map(s -> {
          boolean held =
              backend.parts().stream().anyMatch(p -> p.kind() == Context.Kind.CONVERSATION);
          var own =
              Context.conversation(s, h.library().reopened().contains(s.id())).stream()
                  .filter(p -> !held || p.sent() == Context.Sent.NEXT)
                  .toList();
          var c = backend.with(own);
          return backend.counted() > 0
              ? c.settled(Math.max(backend.counted(), c.size()), "The backend's count")
              : c.settled(s.usage().context(), "The model's last count");
        })
        .orElse(backend);
  }

  static Node<Pad.Msg> dialog(Pad.Model m, Harness.ContextView v, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var close = k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM);
    var title =
        ui.column(
                k.text("What a request carries", Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(
                        "Everything that goes to "
                            + HarnessView.modelName(m.harness().model())
                            + " with your next message, and what it can read when it needs to",
                        Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .gap(t.space(0.5f))
            .grow(1);
    var header =
        ui.row(title, close)
            .gap(t.space(3))
            .align(Align.CENTER)
            .height(t.space(14))
            .padding(Insets.symmetric(0, t.space(4)));
    Node.Box<Pad.Msg> body;
    if (v.context().isEmpty()) {
      body =
          ui.column(
                  v.error().isEmpty()
                      ? ui.row(
                              k.spinner(14, t.mutedForeground()),
                              k.text("Reading what the agent loads…", Type.SM)
                                  .color(t.mutedForeground()))
                          .gap(t.space(2))
                          .align(Align.CENTER)
                      : k.text("Could not read it: " + v.error(), Type.SM).color(t.destructive()))
              .padding(Insets.all(t.space(6)));
    } else {
      var c = of(m, v, v.context().get());
      var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
      parts.add(whole(m, c, k).key("whole"));
      parts.add(columns(k).key("columns"));
      for (var g : c.groups()) {
        parts.add(group(g, k).key("group-" + g.kind()));
      }
      body =
          ui.column(
                  ui.column(parts)
                      .gap(t.space(4))
                      .maxWidth(1000)
                      .padding(Insets.symmetric(t.space(5), t.space(6)))
                      .selectable())
              .align(Align.CENTER)
              .grow(1)
              .height(0)
              .scrollY();
    }
    var panel =
        ui.column(
                List.of(header.key("header"), k.separator().key("rule"), body.key("context-body")))
            .grow(1)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    return ui.stack(
        scrim.enter(Offstage.fade(Motion.ENTER)).exit(Motion.fadeOut()),
        ui.column(panel.enter(Motion.dialog()).exit(Motion.leave(Motion.dialog())))
            .padding(Insets.symmetric(t.space(8), t.space(12))));
  }

  /**
   * The whole: about how many tokens the next request carries, of the window, and how it is cached.
   */
  private static Node.Box<Pad.Msg> whole(Pad.Model m, Context c, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    long tokens = c.size();
    boolean counted = c.counted() > 0;
    var use = ContextUse.of(m.harness());
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    lines.add(
        ui.row(
                k.text(
                        (counted ? "" : "≈ ")
                            + HarnessView.tokens((int) Math.min(tokens, Integer.MAX_VALUE))
                            + " tokens",
                        Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(
                        (counted ? "in the window now" : "with the next request")
                            + (use.known()
                                ? ", of a "
                                    + HarnessView.tokens(use.window())
                                    + " window ("
                                    + Math.round(100.0 * tokens / use.window())
                                    + "%)"
                                : ""),
                        Type.SM)
                    .color(t.mutedForeground()))
            .gap(t.space(2))
            .align(Align.END)
            .key("total"));
    if (c.partial() && !counted) {
      lines.add(
          k.text(
                  "Parts the backend writes itself are not measured, so the request is larger than"
                      + " this.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("partial"));
    }
    if (use.usage().cached() > 0) {
      lines.add(
          k.text(
                  "The model's last call read "
                      + HarnessView.tokens(use.usage().cached())
                      + " of its tokens from the cache.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("measured"));
    }
    if (!c.caching().isEmpty()) {
      lines.add(
          ui.row(
                  k.icon(Icons.ZAP, 14).color(t.info()),
                  k.text(c.caching(), Type.XS).color(t.foreground()).grow(1))
              .gap(t.space(1.5f))
              .align(Align.CENTER)
              .key("cache"));
    }
    if (!c.exact()) {
      lines.add(
          k.text(
                  counted
                      ? "The whole is the model's count. A size marked ≈ is characters divided by"
                          + " four, about what a tokenizer makes of English and code; text in"
                          + " other languages takes more."
                      : "Sizes are characters divided by four, about what a model's tokenizer"
                          + " makes of English and code; text in other languages takes more.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("estimate"));
    }
    return ui.column(lines)
        .gap(t.space(1.5f))
        .padding(Insets.symmetric(t.space(3), t.space(3.5f)))
        .radius(t.radiusLg())
        .background(t.muted());
  }

  private static Node.Box<Pad.Msg> columns(Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            head("Part", k).grow(1).width(0),
            head("From", k).width(SOURCE).giveUp(2),
            head("Sent", k).width(SENT).giveUp(1),
            ui.row(ui.row().grow(1), head("Tokens", k)).width(SIZE))
        .gap(t.space(3))
        .padding(Insets.symmetric(0, t.space(2)));
  }

  private static Node.Text<Pad.Msg> head(String label, Kit<Pad.Msg> k) {
    return k.text(label, Type.XS)
        .fontWeight(FontWeight.MEDIUM)
        .color(k.theme().mutedForeground())
        .maxLines(1);
  }

  /** A group: its title with its count and size, then a row per part. */
  private static Node.Box<Pad.Msg> group(Context.Group g, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    rows.add(
        ui.row(
                k.text(g.kind().title, Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(String.valueOf(g.parts().size()), Type.XS)
                    .color(t.mutedForeground())
                    .grow(1),
                k.text(
                        g.size() == 0
                            ? ""
                            : (g.parts().stream()
                                        .filter(p -> p.sent().counts())
                                        .allMatch(Context.Part::exact)
                                    ? ""
                                    : "≈ ")
                                + HarnessView.tokens((int) Math.min(g.size(), Integer.MAX_VALUE)),
                        Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(t.foreground())
                    .noWrap())
            .gap(t.space(2))
            .align(Align.END)
            .padding(Insets.of(0, t.space(2), t.space(1), t.space(2)))
            .key("title"));
    int i = 0;
    for (var p : g.parts()) {
      rows.add(row(p, k).key(i++ + ":" + p.name()));
    }
    return ui.column(rows).gap(t.space(0.5f));
  }

  private static Node.Box<Pad.Msg> row(Context.Part p, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var name =
        ui.column(
                k.text(p.name(), Type.SM).color(t.foreground()).maxLines(1),
                p.note().isEmpty()
                    ? ui.row()
                    : k.text(p.note(), Type.XS).color(t.mutedForeground()).maxLines(2))
            .gap(t.space(0.25f))
            .grow(1)
            .width(0);
    var size =
        !p.measured()
            ? "—"
            : p.size() == 0
                ? "0"
                : (p.exact() ? "" : "≈ ")
                    + HarnessView.tokens((int) Math.min(p.size(), Integer.MAX_VALUE));
    var sent = p.sent();
    return ui.row(
            name,
            k.text(p.source(), Type.XS)
                .fontFamily(t.fonts().mono())
                .color(t.mutedForeground())
                .maxLines(1)
                .keepEnd()
                .width(SOURCE)
                .giveUp(2),
            ui.row(
                    k.badge(
                        sent.label,
                        sent == Context.Sent.EVERY ? Kit.Variant.SECONDARY : Kit.Variant.OUTLINE))
                .width(SENT)
                .giveUp(1),
            ui.row(
                    ui.row().grow(1),
                    k.text(size, Type.XS)
                        .fontFamily(t.fonts().mono())
                        .color(sent.counts() ? t.foreground() : t.mutedForeground())
                        .noWrap())
                .width(SIZE))
        .gap(t.space(3))
        .align(Align.START)
        .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
        .radius(t.radiusSm())
        .hover(Style.empty().background(k.hover()))
        .transition(Kit.COLORS);
  }
}
