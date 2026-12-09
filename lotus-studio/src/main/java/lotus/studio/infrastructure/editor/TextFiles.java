package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.domain.editor.Contents;

/**
 * Reads a file for the editor: UTF-8 text (a byte order mark dropped) with its line breaks made
 * {@code \n} and the one it used kept; a file larger than {@link #LIMIT}, holding a zero byte or
 * not UTF-8 is {@link Contents.Unreadable}. Performs {@link ReadFile}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class TextFiles implements Performer<ReadFile> {

  /** The largest file opened as text, in bytes. */
  static final long LIMIT = 20L * 1024 * 1024;

  @Override
  public Class<ReadFile> performs() {
    return ReadFile.class;
  }

  @Override
  public Contents perform(ReadFile request) throws IOException {
    var file = request.file();
    long size = Files.size(file);
    if (size > LIMIT) {
      return new Contents.Unreadable(
          "This file is too large to open (" + size / 1024 / 1024 + " MB).");
    }
    return contents(Files.readAllBytes(file));
  }

  /** What {@code bytes} hold. Pure. */
  static Contents contents(byte[] bytes) {
    int start =
        bytes.length >= 3
                && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb
                && (bytes[2] & 0xff) == 0xbf
            ? 3
            : 0;
    for (int i = start; i < bytes.length; i++) {
      if (bytes[i] == 0) {
        return new Contents.Unreadable("This file is binary.");
      }
    }
    String text;
    try {
      text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes, start, bytes.length - start))
              .toString();
    } catch (CharacterCodingException e) {
      return new Contents.Unreadable("This file is not UTF-8 text.");
    }
    var eol = text.contains("\r\n") ? "\r\n" : text.indexOf('\r') >= 0 ? "\r" : "\n";
    var lines = text.indexOf('\r') < 0 ? text : text.replace("\r\n", "\n").replace('\r', '\n');
    return new Contents.Text(Rope.of(lines), eol);
  }
}
