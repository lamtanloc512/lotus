package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Context;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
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

  /** What session {@code v.session()} carries: the backend's parts and the session's own. */
  static Context of(Pad.Model m, Harness.ContextView v, Context backend) {
    var h = m.harness();
    return h.byId(v.session())
        .map(s -> backend.with(Context.conversation(s, h.library().reopened().contains(s.id()))))
        .orElse(backend);
  }

  static Node<Pad.Msg> dialog(
      Pad.Model m, Harness.ContextView v, Kit<Pad.Msg> k, lotus.kit.Theme theme) {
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
        scrim
            .enter(lotus.api.Offstage.fade(lotus.kit.Motion.ENTER))
            .exit(lotus.kit.Motion.fadeOut()),
        ui.column(
                panel
                    .enter(lotus.kit.Motion.dialog())
                    .exit(lotus.kit.Motion.leave(lotus.kit.Motion.dialog())))
            .padding(Insets.symmetric(t.space(8), t.space(12))));
  }

  /**
   * The whole: about how many tokens the next request carries, of the window, and how it is cached.
   */
  private static Node.Box<Pad.Msg> whole(Pad.Model m, Context c, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    long tokens = Context.tokens(c.chars());
    var use = ContextUse.of(m.harness());
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    lines.add(
        ui.row(
                k.text(
                        "≈ "
                            + HarnessView.tokens((int) Math.min(tokens, Integer.MAX_VALUE))
                            + " tokens",
                        Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(
                        use.known()
                            ? "with the next request, of a "
                                + HarnessView.tokens(use.window())
                                + " window ("
                                + Math.round(100.0 * tokens / use.window())
                                + "%)"
                            : "with the next request",
                        Type.SM)
                    .color(t.mutedForeground()))
            .gap(t.space(2))
            .align(Align.END)
            .key("total"));
    if (c.partial()) {
      lines.add(
          k.text(
                  "Parts the backend writes itself are not measured, so the request is larger than"
                      + " this.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("partial"));
    }
    if (use.used() > 0) {
      lines.add(
          k.text(
                  "The model's last count: "
                      + HarnessView.tokens(use.used())
                      + " tokens in the window"
                      + (use.usage().cached() > 0
                          ? ", " + HarnessView.tokens(use.usage().cached()) + " read from the cache"
                          : "")
                      + ".",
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
    lines.add(
        k.text(
                "Sizes are characters divided by four, about what a model's tokenizer makes of"
                    + " English and code.",
                Type.XS)
            .color(t.mutedForeground())
            .key("estimate"));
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
                        g.chars() == 0
                            ? ""
                            : "≈ "
                                + HarnessView.tokens(
                                    (int) Math.min(Context.tokens(g.chars()), Integer.MAX_VALUE)),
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
            : p.chars() == 0
                ? "0"
                : HarnessView.tokens((int) Math.min(Context.tokens(p.chars()), Integer.MAX_VALUE));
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
        .hover(lotus.api.Style.empty().background(k.hover()))
        .transition(Kit.COLORS);
  }
}
