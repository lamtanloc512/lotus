package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.Optional;
import lotus.agent.Context;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Carried;
import lotus.studio.domain.agent.ContextUse;

/**
 * The dialog that shows what a request of a session carries (view): a card with the whole, how it
 * is cached, and a table with a group per {@link Context.Kind} (the system prompt, instruction
 * files, memory, skills, subagents, slash commands, tools, MCP servers, plugins and hooks, and the
 * conversation), each row a part with where it comes from, when it is sent and about how many
 * tokens it is. Escape, the close button or the dimmed page closes it.
 */
public final class CarriedView {

  private CarriedView() {}

  /** The width of the source, sent and size columns. */
  static final float SOURCE = 260;

  static final float SENT = 150;
  static final float SIZE = 72;

  /** The dialog over the window while it is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.agent().inspect().carried().map(c -> dialog(s, c, k));
  }

  /** What Escape sends while the dialog is open: it shuts it. */
  public static Optional<Message> escape(Studio s) {
    return s.agent().inspect().carried().map(c -> new AgentMessage.CloseContext());
  }

  private static Node<Message> dialog(Studio s, Carried v, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    Message close = new AgentMessage.CloseContext();
    var title =
        ui.column(
                k.text("What a request carries", Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(
                        "Everything that goes to "
                            + (a.model().isBlank() ? "the model" : AgentView.modelName(a.model()))
                            + " with your next message, and what it can read when it needs to",
                        Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .gap(t.space(0.5f))
            .grow(1)
            .width(0);
    var header =
        ui.row(title, k.iconButton(Icons.X, close, Kit.Size.SM))
            .gap(t.space(3))
            .align(Align.CENTER)
            .height(t.space(14))
            .padding(Insets.symmetric(0, t.space(4)));
    Node.Box<Message> body;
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
      var session = a.find(v.session());
      var c = session.map(x -> Carried.shown(x, v.context().get())).orElse(v.context().get());
      var use =
          session
              .map(x -> ContextUse.of(x.usage(), a.model()))
              .orElse(ContextUse.of(a.session().usage(), a.model()));
      var parts = new ArrayList<Node.Keyed<Message>>();
      parts.add(whole(c, use, k).key("whole"));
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
        ui.column(header.key("header"), k.separator().key("rule"), body.key("context-body"))
            .grow(1)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", close);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(close);
    return k.modal(scrim, panel, Align.STRETCH);
  }

  /** The whole: about how many tokens the next request carries, of the window, and its cache. */
  private static Node.Box<Message> whole(Context c, ContextUse use, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    long tokens = c.size();
    boolean counted = c.counted() > 0;
    var lines = new ArrayList<Node.Keyed<Message>>();
    lines.add(
        ui.row(
                k.text((counted ? "" : "≈ ") + tokens(tokens) + " tokens", Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(
                        (counted ? "in the window now" : "with the next request")
                            + (use.known()
                                ? ", of a "
                                    + ContextUse.tokens(use.window())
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
                      + ContextUse.tokens(use.usage().cached())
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

  private static Node.Box<Message> columns(Kit<Message> k) {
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

  private static Node.Text<Message> head(String label, Kit<Message> k) {
    return k.text(label, Type.XS)
        .fontWeight(FontWeight.MEDIUM)
        .color(k.theme().mutedForeground())
        .maxLines(1);
  }

  /** A group: its title with its count and size, then a row per part. */
  private static Node.Box<Message> group(Context.Group g, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean exact = g.parts().stream().filter(p -> p.sent().counts()).allMatch(Context.Part::exact);
    var rows = new ArrayList<Node.Keyed<Message>>();
    rows.add(
        ui.row(
                k.text(g.kind().title, Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()),
                k.text(String.valueOf(g.parts().size()), Type.XS)
                    .color(t.mutedForeground())
                    .grow(1),
                k.text(g.size() == 0 ? "" : (exact ? "" : "≈ ") + tokens(g.size()), Type.XS)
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

  private static Node.Box<Message> row(Context.Part p, Kit<Message> k) {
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
        !p.measured() ? "—" : p.size() == 0 ? "0" : (p.exact() ? "" : "≈ ") + tokens(p.size());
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

  private static String tokens(long n) {
    return ContextUse.tokens((int) Math.min(n, Integer.MAX_VALUE));
  }
}
