package io.github.humbleui.jwm;

import java.util.*;
import lombok.*;
import org.jetbrains.annotations.*;

@Data
public class ClipboardFormat {
  /**
   * Represents a plain string.
   *
   * <p>Uses system built-in format and encoding for proper text transfer.
   *
   * <p>On Windows uses utf-16 for unicode text encoding.
   *
   * <p>On Linux/macOS uses utf-8 for unicode text encoding.
   */
  public static ClipboardFormat TEXT = Clipboard._registerPredefinedFormat("text/plain");

  /**
   * Represents a rich text formatted string.
   *
   * <p>Uses system built-in format (if present) and encoding for proper text transfer.
   */
  public static ClipboardFormat RTF = Clipboard._registerPredefinedFormat("text/rtf");

  /**
   * Represents an HTML formatted string.
   *
   * <p>Uses system built-in format (if present) and encoding for proper text transfer.
   */
  public static ClipboardFormat HTML = Clipboard._registerPredefinedFormat("text/html");

  /**
   * Represents URL, encoded as string.
   *
   * <p>Uses system built-in format (if present) and encoding for proper text transfer.
   */
  public static ClipboardFormat URL = Clipboard._registerPredefinedFormat("text/url");

  /** Note: not supported yet. */
  public static ClipboardFormat WIN_BITMAP = Clipboard._registerPredefinedFormat("win/bitmap");

  /** Note: not supported yet. */
  public static ClipboardFormat WIN_TIFF = Clipboard._registerPredefinedFormat("win/tiff");

  /** Note: not supported yet. */
  public static ClipboardFormat MAC_PNG = Clipboard._registerPredefinedFormat("mac/png");

  /** Note: not supported yet. */
  public static ClipboardFormat MAC_PDF = Clipboard._registerPredefinedFormat("mac/pdf");

  /** Note: not supported yet. */
  public static ClipboardFormat MAC_COLOR = Clipboard._registerPredefinedFormat("mac/color");

  @ApiStatus.Internal public final String _formatId;
}
