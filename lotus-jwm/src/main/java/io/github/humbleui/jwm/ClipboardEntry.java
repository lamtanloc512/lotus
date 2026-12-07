package io.github.humbleui.jwm;

import lombok.*;
import org.jetbrains.annotations.*;

@Data
public class ClipboardEntry {
  @ApiStatus.Internal public final ClipboardFormat _format;
  @ApiStatus.Internal public final byte[] _data;

  /**
   * Make new clipboard entry from format and raw byte data.
   *
   * @param format clipboard entry format
   * @param data raw byte data
   * @return clipboard entry
   */
  @NotNull
  public static ClipboardEntry make(ClipboardFormat format, byte[] data) {
    return new ClipboardEntry(format, data);
  }

  /**
   * Make new plain text entry from plain text.
   *
   * @param text raw string text
   * @return clipboard entry
   */
  @NotNull
  @SneakyThrows
  public static ClipboardEntry makePlainText(String text) {
    return makeString(ClipboardFormat.TEXT, text);
  }

  /**
   * Make new html entry from plain text.
   *
   * @param text raw string text
   * @return clipboard entry
   */
  @NotNull
  @SneakyThrows
  public static ClipboardEntry makeHTML(String text) {
    return makeString(ClipboardFormat.HTML, text);
  }

  /**
   * Make new rtf entry from plain text.
   *
   * @param text raw string text
   * @return clipboard entry
   */
  @NotNull
  @SneakyThrows
  public static ClipboardEntry makeRTF(String text) {
    return makeString(ClipboardFormat.RTF, text);
  }

  /**
   * Make new clipboard entry from format and plain text.
   *
   * @param format clipboard entry format
   * @param text raw string text
   * @return clipboard entry
   */
  @NotNull
  @SneakyThrows
  public static ClipboardEntry makeString(ClipboardFormat format, String text) {
    if (Platform.CURRENT == Platform.X11 || Platform.CURRENT == Platform.MACOS) {
      return make(format, text.getBytes("UTF-8"));
    }
    return make(format, text.getBytes("UTF-16LE"));
  }

  /**
   * Get clipboard entry content as string text.
   *
   * <p>If data cannot be converted to the string, this function throws exception.
   *
   * @return clipboard data converted to the string
   */
  @NotNull
  @SneakyThrows
  public String getString() {
    if (Platform.CURRENT == Platform.X11 || Platform.CURRENT == Platform.MACOS) {
      return new String(_data, "UTF-8");
    }
    return new String(_data, "UTF-16LE");
  }
}
