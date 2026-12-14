/**
 * Draws placed lotus-ui trees with Skia through Skija: text measuring, painting and PNG snapshots.
 *
 * <p>The native Skia library comes from a per-OS Skija jar ({@code
 * io.github.humbleui.skija.linux.x64} and so on) that must be on the module or class path at run
 * time.
 */
module lotus.render {
  requires transitive lotus.core;
  // Painter.paint takes a Skija Canvas, so readers of lotus.render must read Skija too (implied
  // readability)
  requires transitive io.github.humbleui.skija.shared;
  // Skija's own signatures name its geometry (Path.computeTightBounds gives a Rect), so the same
  requires transitive io.github.humbleui.types;

  // the tests read the PNGs back with ImageIO; compile time only, so the language server's
  // module view of them compiles too
  requires static java.desktop;

  exports lotus.render;
}
