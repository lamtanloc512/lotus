package io.github.humbleui.jwm;

import io.github.humbleui.jwm.impl.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import lombok.*;
import org.jetbrains.annotations.*;

public class Clipboard {
  @ApiStatus.Internal
  public static Map<String, ClipboardFormat> _formats =
      Collections.synchronizedMap(new HashMap<String, ClipboardFormat>());

  /**
   * Set the system clipboard content.
   *
   * <p>Previse clipboard content is cleared automatically.
   *
   * <p>If provided entries list is emtpy, then this function is equivalent to clear call.
   *
   * <p>If provided list contains several entries with the same format, then the last will be set.
   *
   * @param entries List if clipboard entries to set
   */
  public static void set(ClipboardEntry... entries) {
    assert _onUIThread() : "Should be run on UI thread";
    assert entries.length > 0;
    _nSet(entries);
  }

  /**
   * Get the system clipboard content.
   *
   * <p>Clipboard content returned as an entry with specified format and serialized byte data.
   *
   * <p>Uses provided formats list to extract preferred clipboard data. First format has the highest
   * priority, last specified format has the lowest priority.
   *
   * <p>If formats list empty or there is no available data with one of specified formats, method
   * returns null.
   *
   * @param formats List of clipboard formats to extract
   * @return Extracted clipboard entry; may be null
   */
  @Nullable
  public static ClipboardEntry get(ClipboardFormat... formats) {
    assert _onUIThread() : "Should be run on UI thread";
    assert formats.length > 0 : "must contain at least one format entry";
    return _nGet(formats);
  }

  /**
   * Get list of currently available clipboard data formats.
   *
   * <p>If there is no data in the system clipboard, this function returns null.
   *
   * <p>If there is in the system clipboard some data in formats, which are not predefined or are
   * not manually registered by the user, then the implementation will automatically register this
   * formats and make its data available to the user.
   *
   * @return List of available formats; may be null
   */
  @Nullable
  public static ClipboardFormat[] getFormats() {
    assert _onUIThread() : "Should be run on UI thread";
    return _nGetFormats();
  }

  /** Clear system clipboard content. */
  public static void clear() {
    assert _onUIThread() : "Should be run on UI thread";
    _nClear();
  }

  /**
   * Register custom user-defined clipboard format.
   *
   * <p>Registers global system-wide clipboard format, which can be used across different
   * applications.
   *
   * <p>If format with the same string formatId already registered, then returns existing clipboard
   * format instance.
   *
   * <p>If format with provided string formatId cannot be used as id, throws exception.
   *
   * @param formatId Clipboard format string id
   * @return Clipboard format instance
   */
  @NotNull
  @SneakyThrows
  public static ClipboardFormat registerFormat(String formatId) {
    assert _onUIThread() : "Should be run on UI thread";
    return _registerFormatInternal(formatId, true);
  }

  @ApiStatus.Internal
  @NotNull
  @SneakyThrows
  public static ClipboardFormat _registerPredefinedFormat(String formatId) {
    return _registerFormatInternal(formatId, false);
  }

  @ApiStatus.Internal
  @NotNull
  @SneakyThrows
  public static ClipboardFormat _registerFormatInternal(String formatId, boolean needRegistration) {
    ClipboardFormat format = _formats.get(formatId);

    if (format != null) return format;
    if (needRegistration && !_nRegisterFormat(formatId))
      throw new RuntimeException("Failed to register format: " + formatId);

    return _cacheFormatEntry(formatId);
  }

  @ApiStatus.Internal
  @NotNull
  public static ClipboardFormat _cacheFormatEntry(String formatId) {
    ClipboardFormat format = new ClipboardFormat(formatId);
    _formats.put(formatId, format);
    return format;
  }

  @ApiStatus.Internal
  public static boolean _onUIThread() {
    return App._onUIThread();
  }

  @ApiStatus.Internal
  public static native void _nSet(ClipboardEntry[] entries);

  @ApiStatus.Internal
  public static native ClipboardEntry _nGet(ClipboardFormat[] formats);

  @ApiStatus.Internal
  public static native ClipboardFormat[] _nGetFormats();

  @ApiStatus.Internal
  public static native void _nClear();

  @ApiStatus.Internal
  public static native boolean _nRegisterFormat(String formatId);
}
