package io.github.humbleui.jwm;

public interface Layer extends AutoCloseable {
  /**
   * Attach window to the graphics layer for rendering.
   *
   * <p>Must be called once for single window right after layer is created.
   *
   * <p>If layer fails to attach window, this method throws LayerNotSupportedException.
   *
   * @param window window to attach
   */
  default void attach(Window window) {}

  /**
   * Reconfigure layer for attached window.
   *
   * <p>Must be called to recreate internal layer platform specific context if
   * window/environment/screen settings changed.
   */
  default void reconfigure() {}

  /**
   * Resize layer framebuffer/area for rendering.
   *
   * <p>Must be called for proper rendering if window content area is resized.
   *
   * @param width new framebuffer width in pixels
   * @param height new framebuffer height in pixels
   */
  default void resize(int width, int height) {}

  default void frame() {}

  /**
   * Get current layer framebuffer width in pixels.
   *
   * @return width in pixels
   */
  int getWidth();

  /**
   * Get current layer framebuffer height in pixels.
   *
   * @return height in pixels
   */
  int getHeight();

  /**
   * Request back-buffer swap for presentation on this layer.
   *
   * <p>Must be called after each accepted frame event for correct presentation.
   */
  default void swapBuffers() {}

  @Override
  default void close() {}
}
