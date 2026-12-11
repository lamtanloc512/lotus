package lotus.studio.domain.agent;

import java.util.Objects;
import java.util.Optional;
import lotus.agent.Replay;
import lotus.agent.Session;

/**
 * A summary of a session's conversation the user asked for (Compact Conversation): of the first
 * {@code upTo} items, made by the model in the background while the session goes on, then taken in
 * when the session is idle, so the model reads the summary and what follows it from then on. The
 * items it sums up stay for the user. Value type; every rule is pure.
 *
 * <p>Laws ({@code CompactionLawsTest}): a summary sums up exactly the items before the place it is
 * put, which is where the conversation stood when it was asked for, leaving out the steers the
 * model has not read; it is asked only when a request was made since the last summary; it goes in
 * only while those items are unchanged, adding one item and moving nothing; one whose items changed
 * (a rewind) leaves the session as it was.
 *
 * @param upTo how many of the session's first items it sums up
 * @param last the item before the place it goes, by identity, to tell the conversation is still
 *     there
 * @param summary the summary once the model made it; empty while it is being made
 */
public record Compaction(int upTo, Session.Item last, Optional<String> summary) {

  public Compaction {
    Objects.requireNonNull(last, "last");
    Objects.requireNonNull(summary, "summary");
    if (upTo < 1) {
      throw new IllegalArgumentException("a summary sums up at least one item");
    }
  }

  /**
   * A summary of {@code s} as it stands: of every item but the steers not read yet, which the model
   * has still to see; empty when nothing was asked since the last summary.
   */
  public static Optional<Compaction> start(Session s) {
    int upTo = s.items().size() - s.waiting().size();
    return said(s, upTo)
        ? Optional.of(new Compaction(upTo, s.items().get(upTo - 1), Optional.empty()))
        : Optional.empty();
  }

  /** Whether the first {@code upTo} items of {@code s} hold a request after their last summary. */
  public static boolean said(Session s, int upTo) {
    var items = s.items();
    for (int i = Math.min(upTo, items.size()) - 1; i >= 0; i--) {
      switch (items.get(i)) {
        case Session.Summary x -> {
          return false;
        }
        case Session.User x -> {
          return true;
        }
        default -> {}
      }
    }
    return false;
  }

  /** What the model is asked to sum up: the conversation of the items this covers in {@code s}. */
  public String request(Session s) {
    return Replay.summaryRequest(s.first(upTo));
  }

  /** Whether the items this sums up are still the first of {@code s}. */
  public boolean fits(Session s) {
    return upTo <= s.items().size() && s.items().get(upTo - 1) == last;
  }

  /** This once the model wrote {@code text}. */
  public Compaction made(String text) {
    return new Compaction(upTo, last, Optional.of(text.strip()));
  }

  /** Whether it goes into {@code s} now: made, still fitting, and {@code s} idle. */
  public boolean due(Session s) {
    return summary.isPresent() && !s.busy() && fits(s);
  }

  /** {@code s} with the summary taken in, or as it is when it is not made or no longer fits. */
  public Session take(Session s) {
    return summary.isPresent() && fits(s) ? s.summedUp(summary.get(), upTo) : s;
  }
}
