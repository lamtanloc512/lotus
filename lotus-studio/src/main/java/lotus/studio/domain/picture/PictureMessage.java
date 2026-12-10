package lotus.studio.domain.picture;

import java.nio.file.Path;
import lotus.studio.domain.Message;

/** What happens to a picture shown in a tab. Value types. */
public sealed interface PictureMessage extends Message {

  /** Step {@code file}'s scale up ({@code 1}) or down ({@code -1}). */
  record Zoom(Path file, int step) implements PictureMessage {}

  /** Set {@code file}'s scale: {@link PictureRules#FIT}, or a scale of its own size. */
  record Scale(Path file, float scale) implements PictureMessage {}

  /**
   * A zoom gesture over {@code file} (a pinch, or the wheel with the command key): its scale,
   * fitted meaning {@code fitted}, grows by {@code factor}; below {@code fitted} it fits again.
   */
  record Magnify(Path file, float factor, float fitted) implements PictureMessage {}
}
