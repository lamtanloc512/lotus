package lotus.studio.ui.picture;

import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.picture.PictureMessage;
import lotus.studio.domain.picture.PictureRules;

/**
 * A picture in its tab: fitted to its room (never past its own size), or drawn at a scale of its
 * own size in a box that scrolls both ways, under a bar that steps the scale, fits it or shows it
 * at its own size; a double press goes between fitted and its own size, and a pinch zooms it. It
 * lies on a grey midway between the page and the text, so transparent parts of dark and light
 * pictures both read. Pure view.
 */
public final class PictureView {

  private PictureView() {}

  /** The tab's body for picture {@code p}. */
  public static Node<Message> view(Tab.Picture p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var file = p.file();
    var image = p.image();
    var ground = t.mutedForeground().withAlpha(0.4);
    float scale = p.scale();
    boolean fit = scale == PictureRules.FIT;
    var bar =
        ui.row(
                k.text(image.width() + " × " + image.height(), Type.XS).color(t.mutedForeground()),
                ui.spacer(),
                k.iconButton(
                    Icons.MINUS, new PictureMessage.Zoom(file, -1), Kit.Size.XS, "Zoom Out"),
                k.text(PictureRules.label(scale), Type.XS).color(t.foreground()).width(t.space(10)),
                k.iconButton(Icons.PLUS, new PictureMessage.Zoom(file, 1), Kit.Size.XS, "Zoom In"),
                k.button(
                    "Fit",
                    (Message) new PictureMessage.Scale(file, PictureRules.FIT),
                    fit ? Kit.Variant.SECONDARY : Kit.Variant.GHOST,
                    Kit.Size.XS),
                k.button(
                    "100%",
                    (Message) new PictureMessage.Scale(file, 1),
                    scale == 1 ? Kit.Variant.SECONDARY : Kit.Variant.GHOST,
                    Kit.Size.XS))
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(3)));
    Message toggle = new PictureMessage.Scale(file, scale == 1 ? PictureRules.FIT : 1);
    float pad = t.space(6);
    Node.Box<Message> body;
    if (fit) {
      body =
          ui.column(ui.picture(image).fit(Node.Picture.Fit.SCALE_DOWN).grow(1).background(ground))
              .padding(pad)
              .grow(1);
    } else {
      var picture =
          ui.row(
              ui.picture(image)
                  .size(image.width() * scale, image.height() * scale)
                  .background(ground));
      body =
          ui.column(ui.spacer(), ui.row(ui.spacer(), picture, ui.spacer()), ui.spacer())
              .padding(pad)
              .grow(1)
              .scrollY()
              .scrollX()
              .pans();
    }
    body =
        body.onZoom(z ->
            new PictureMessage.Magnify(
                file,
                z.factor(),
                PictureRules.fitted(
                    image.width(), image.height(), z.width() - 2 * pad, z.height() - 2 * pad)));
    return ui.column(
            bar,
            k.separator(),
            body.onDoublePress(toggle).key("zoom-" + file + (fit ? "-fit" : "-scaled")))
        .grow(1);
  }
}
