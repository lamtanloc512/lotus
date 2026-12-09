package lotus.studio.domain.editor;

import java.util.Objects;
import lotus.api.Image;
import lotus.api.Rope;

/** What a file read from disk holds. Value types. */
public sealed interface Contents {

  /**
   * Text.
   *
   * @param text the text, lines split by {@code \n}
   * @param eol the line break the file used: {@code \n}, {@code \r\n} or {@code \r}
   * @param charset the Java name of the character set it was read in, and is written back in
   */
  record Text(Rope text, String eol, String charset) implements Contents {
    public Text {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(eol, "eol");
      Objects.requireNonNull(charset, "charset");
    }
  }

  /**
   * A picture: a PNG, JPEG, GIF, WebP or BMP, told by its first bytes, whatever its name.
   *
   * @param image the picture, read once
   * @param size the file's size in bytes
   */
  record Picture(Image image, long size) implements Contents {
    public Picture {
      Objects.requireNonNull(image, "image");
    }
  }

  /**
   * Something the editor does not show.
   *
   * @param why what it is (binary, too large)
   */
  record Unreadable(String why) implements Contents {
    public Unreadable {
      Objects.requireNonNull(why, "why");
    }
  }
}
