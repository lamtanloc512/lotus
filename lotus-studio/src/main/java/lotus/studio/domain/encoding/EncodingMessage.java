package lotus.studio.domain.encoding;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.Message;
import lotus.studio.domain.editor.Contents;

/** What happens in Reopen with Encoding and Save with Encoding. Value types. */
public sealed interface EncodingMessage extends Message {

  /** Open the picker in {@code mode} on the text file shown, or switch the open one to it. */
  record Show(EncodingPicker.Mode mode) implements EncodingMessage {
    public Show {
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** The field's text changed: the first matching row is chosen. */
  record Typed(String text) implements EncodingMessage {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements EncodingMessage {}

  /** Reopen or save in the clicked row's encoding. */
  record Pick(Encodings.Encoding encoding) implements EncodingMessage {
    public Pick {
      Objects.requireNonNull(encoding, "encoding");
    }
  }

  /** Reopen or save in the chosen row's encoding (Enter). */
  record Confirm() implements EncodingMessage {}

  /** Close without doing anything (Escape, a click outside). */
  record Close() implements EncodingMessage {}

  /** {@code file} read again in {@code charset}. */
  record Reopened(Path file, String charset, Result<Contents> read) implements EncodingMessage {}

  /** {@code file} written in {@code charset}: the text now on disk, or why not. */
  record Saved(Path file, String charset, Result<Rope> written) implements EncodingMessage {}
}
