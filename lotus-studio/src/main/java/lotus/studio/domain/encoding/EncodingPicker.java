package lotus.studio.domain.encoding;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Reopen with Encoding or Save with Encoding while it is open, for one file. Value type.
 *
 * @param mode whether a pick reads the file again or writes it
 * @param file the file it is for
 * @param typed the field's text
 * @param selected the chosen row among those that match
 */
public record EncodingPicker(Mode mode, Path file, String typed, int selected) {

  /** What picking an encoding does. */
  public enum Mode {
    /** Read the file again in it. */
    REOPEN,
    /** Write the file in it. */
    SAVE
  }

  public EncodingPicker {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(typed, "typed");
  }

  /** The encodings that match what was typed ({@link Encodings#matching}). */
  public List<Encodings.Encoding> rows() {
    return Encodings.matching(typed);
  }
}
