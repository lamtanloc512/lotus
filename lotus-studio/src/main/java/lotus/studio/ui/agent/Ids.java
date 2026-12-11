package lotus.studio.ui.agent;

/** Memo keys for the Agent view's tabs: a value compared by identity, or by a kept hash first. */
final class Ids {

  private Ids() {}

  /** A value compared by identity: a row or a list is the same instance frame to frame. */
  record Same(Object of) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same(var other) && other == of;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(of);
    }
  }

  /**
   * A value compared by its hash, then by identity, then by {@code equals}: a theme whose hash is
   * worked out once.
   */
  record Hashed(Object of, int hash) {
    Hashed(Object of) {
      this(of, of.hashCode());
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Hashed h && h.hash == hash && (h.of == of || h.of.equals(of));
    }

    @Override
    public int hashCode() {
      return hash;
    }
  }
}
