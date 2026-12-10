package lotus.studio.domain.git;

import java.util.Objects;

/**
 * The fetch that runs by itself ({@code git.auto_fetch.enabled}): the timer {@code chain} (0 for
 * none; each new timer counts on, so an old one's tick is told from the live one's), and what it
 * runs for ({@code key}: the repository and the interval, {@code ""} when none runs). Value type.
 */
public record AutoFetch(int chain, String key) {

  /** No timer ever started. */
  public static final AutoFetch NONE = new AutoFetch(0, "");

  public AutoFetch {
    Objects.requireNonNull(key, "key");
  }

  /** No timer, keeping the count. */
  public AutoFetch stopped() {
    return new AutoFetch(chain, "");
  }

  /** Whether a timer runs. */
  public boolean running() {
    return !key.isEmpty();
  }
}
