package lotus.studio.domain.inline;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** Messages of Inline Assist: the lines of the shown file rewritten by the model as asked. */
public sealed interface InlineMessage extends Message {

  /** The assist begun on the lines the shown file's selection touches, or the caret's line. */
  record Show() implements InlineMessage {}

  /** What the user asks changed. */
  record Text(String text) implements InlineMessage {
    public Text {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The model asked. */
  record Ask() implements InlineMessage {}

  /** The model's answer, or why there is none. */
  record Answered(Result<String> text) implements InlineMessage {
    public Answered {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The model's lines put in the file, as one edit undone at once. */
  record Accept() implements InlineMessage {}

  /** The assist closed, the file as it was. */
  record Discard() implements InlineMessage {}
}
