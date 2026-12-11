package lotus.studio.ui.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.TrustMessage;

/**
 * The question asked before a project's server settings run a program: in the middle of the window,
 * each file with what it would run, then Not now and Trust. Escape, the close button or a press
 * beside it answers Not now. Pure view.
 */
public final class TrustView {

  private TrustView() {}

  /** The question as a layer over everything, while it is asked. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var asked = s.lsp().trust().asked();
    if (asked.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var root = s.folder().root();
    var files = new ArrayList<Node.Keyed<Message>>();
    for (var q : asked) {
      var rows = new ArrayList<Node.Keyed<Message>>();
      rows.add(
          k.text(shown(root, q.source().file()), Type.SM)
              .fontWeight(FontWeight.SEMI_BOLD)
              .color(t.foreground())
              .keepEnd()
              .key("file"));
      for (int i = 0; i < q.programs().size(); i++) {
        var p = q.programs().get(i);
        rows.add(
            ui.column(
                    k.text(p.where(), Type.XS).color(t.mutedForeground()),
                    k.text(p.what(), Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()))
                .gap(t.space(0.5f))
                .key("p" + i));
      }
      files.add(ui.column(rows).gap(t.space(2)).key(q.source().file().toString()));
    }
    Message none = new TrustMessage.NotNow(asked);
    long projects = asked.stream().map(q -> q.source().file().getParent()).distinct().count();
    var title =
        projects == 1 ? "Trust this project's settings?" : "Trust these projects' settings?";
    var panel =
        ui.column(
                ui.row(
                        k.text(title, Type.LG)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground())
                            .grow(1),
                        k.iconButton(Icons.X, none, Kit.Size.SM))
                    .gap(t.space(3))
                    .align(Align.START),
                k.text(
                        "These settings start programs on your computer. Trust them only if you"
                            + " know where this project comes from.",
                        Type.SM)
                    .color(t.mutedForeground()),
                ui.column(files)
                    .gap(t.space(4))
                    .padding(Insets.of(0, t.space(4), 0, 0))
                    .maxHeight(260)
                    .scrollY(),
                k.text(
                        "Until you trust them, Lotus Studio uses the project's other settings, your"
                            + " own servers, and the agent loads only your own hooks and MCP servers.",
                        Type.SM)
                    .color(t.mutedForeground()),
                ui.row(
                        ui.spacer(),
                        k.button("Not now", none, Kit.Variant.GHOST),
                        k.button(
                            "Trust", (Message) new TrustMessage.Grant(asked), Kit.Variant.PRIMARY))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .gap(t.space(4))
            .padding(Insets.all(t.space(6)))
            .width(520)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", none);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(none);
    return Optional.of(k.modal(scrim, panel));
  }

  /** {@code file} as the user knows it: below the open folder, from there. */
  private static String shown(Optional<Path> root, Path file) {
    return root.filter(file::startsWith)
        .map(r -> r.relativize(file).toString())
        .orElse(file.toString());
  }
}
