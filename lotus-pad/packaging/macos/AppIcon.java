import io.github.humbleui.skija.*;
import io.github.humbleui.types.*;
import java.nio.file.Files;

/**
 * Lotuspad's app icon: a lotus of five petals on a dark rounded square, as macOS icons are framed.
 */
public class AppIcon {
  public static void main(String[] a) throws Exception {
    int n = 1024;
    try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(n, n))) {
      var c = surface.getCanvas();
      c.clear(0x00000000);
      // the macOS grid: an 824 px squircle-ish rounded square, centred, with a soft shadow
      var body = RRect.makeXYWH(100, 100, 824, 824, 185);
      try (var shadow =
          new Paint()
              .setColor(0x55000000)
              .setMaskFilter(MaskFilter.makeBlur(FilterBlurMode.NORMAL, 18))) {
        c.drawRRect(RRect.makeXYWH(100, 112, 824, 824, 185), shadow);
      }
      try (var bg =
          new Paint()
              .setShader(
                  Shader.makeLinearGradient(
                      512, 100, 512, 924, new int[] {0xFF2B2B35, 0xFF0E0E12}))) {
        c.drawRRect(body, bg);
      }
      try (var rim = new Paint().setMode(PaintMode.STROKE).setStrokeWidth(3).setColor(0x22FFFFFF)) {
        c.drawRRect(RRect.makeXYWH(101.5f, 101.5f, 821, 821, 184), rim);
      }
      float bx = 512, by = 690;
      // petals: back ones first, from outer to centre
      float[][] petals = {
        {-62, 250, 118}, {62, 250, 118}, {-31, 318, 128}, {31, 318, 128}, {0, 360, 134}
      };
      int[][] colours = {
        {0xFFB03A6E, 0xFFF08DB5},
        {0xFFB03A6E, 0xFFF08DB5},
        {0xFFD9558C, 0xFFFFB3CF},
        {0xFFD9558C, 0xFFFFB3CF},
        {0xFFF06A9E, 0xFFFFE3EE}
      };
      for (int i = 0; i < petals.length; i++) {
        float angle = petals[i][0], len = petals[i][1], w = petals[i][2];
        try (var b = new PathBuilder();
            var p =
                b.moveTo(0, 0)
                    .cubicTo(-w, -len * 0.35f, -w * 0.55f, -len * 0.85f, 0, -len)
                    .cubicTo(w * 0.55f, -len * 0.85f, w, -len * 0.35f, 0, 0)
                    .closePath()
                    .build()) {
          int save = c.save();
          c.translate(bx, by);
          c.rotate(angle);
          try (var fill =
              new Paint()
                  .setAntiAlias(true)
                  .setShader(Shader.makeLinearGradient(0, 0, 0, -len, colours[i]))) {
            c.drawPath(p, fill);
          }
          try (var edge =
              new Paint()
                  .setAntiAlias(true)
                  .setMode(PaintMode.STROKE)
                  .setStrokeWidth(5)
                  .setColor(0x40FFFFFF)) {
            c.drawPath(p, edge);
          }
          c.restoreToCount(save);
        }
      }
      // water: two calm lines under the flower
      try (var water =
          new Paint()
              .setAntiAlias(true)
              .setMode(PaintMode.STROKE)
              .setStrokeWidth(14)
              .setStrokeCap(PaintStrokeCap.ROUND)
              .setColor(0xFF6E8BFF)) {
        c.drawLine(330, 750, 694, 750, water);
        water.setColor(0x996E8BFF);
        c.drawLine(400, 800, 624, 800, water);
      }
      try (var img = surface.makeImageSnapshot()) {
        for (int size : new int[] {16, 32, 64, 128, 256, 512, 1024}) {
          try (var s2 = Surface.makeRaster(ImageInfo.makeN32Premul(size, size))) {
            s2.getCanvas().clear(0);
            s2.getCanvas()
                .drawImageRect(
                    img,
                    Rect.makeWH(n, n),
                    Rect.makeWH(size, size),
                    SamplingMode.MITCHELL,
                    null,
                    true);
            try (var out = s2.makeImageSnapshot();
                var d = EncoderPNG.encode(out)) {
              Files.write(java.nio.file.Path.of(a[0], "icon_" + size + ".png"), d.getBytes());
            }
          }
        }
      }
    }
  }
}
