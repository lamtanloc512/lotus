package lotus.studio.domain.review;

import java.util.Objects;
import java.util.Optional;

/**
 * What the model is asked to write for a review: its own review of the session's changes, and a
 * commit message. Each is asked once at a time; the review it wrote stays until it is dismissed or
 * asked again. Value type.
 *
 * @param reviewing whether the model is writing its review
 * @param review the review it wrote, as Markdown, or empty
 * @param suggesting whether the model is writing a commit message
 */
public record Assist(boolean reviewing, Optional<String> review, boolean suggesting) {

  /** Nothing asked, nothing written. */
  public static final Assist NONE = new Assist(false, Optional.empty(), false);

  public Assist {
    Objects.requireNonNull(review, "review");
    review = review.filter(r -> !r.isBlank());
  }

  /** This, the model writing its review or not. */
  public Assist reviewing(boolean on) {
    return new Assist(on, review, suggesting);
  }

  /** This, with {@code text} as the review the model wrote; nothing is being written. */
  public Assist wrote(String text) {
    return new Assist(false, Optional.of(text), suggesting);
  }

  /** This, with no review shown. */
  public Assist dismissed() {
    return new Assist(reviewing, Optional.empty(), suggesting);
  }

  /** This, the model writing a commit message or not. */
  public Assist suggesting(boolean on) {
    return new Assist(reviewing, review, on);
  }
}
