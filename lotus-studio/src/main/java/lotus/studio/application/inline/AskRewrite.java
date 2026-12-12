package lotus.studio.application.inline;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Asking the model once, with no tools, to rewrite lines in {@code root} as {@code prompt} says;
 * the answer is its text. Value type; its text hides the prompt, which holds the file's code.
 */
public record AskRewrite(Path root, String prompt) implements Request<String> {

  public AskRewrite {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(prompt, "prompt");
  }

  @Override
  public String toString() {
    return "AskRewrite[root=" + root + ", prompt=" + prompt.length() + " characters]";
  }
}
