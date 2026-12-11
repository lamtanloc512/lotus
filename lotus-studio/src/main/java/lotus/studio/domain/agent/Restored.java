package lotus.studio.domain.agent;

import java.util.List;

/**
 * What putting back the files of a revert did: the files put back as they were, those merged with
 * the user's later edits, and those kept as they are because the user's edits meet the agent's.
 * Value type.
 *
 * @param restored the files put back as they were before the request
 * @param merged the files put back with the user's later edits kept in them
 * @param conflicts the files left as they are
 */
public record Restored(List<String> restored, List<String> merged, List<String> conflicts) {

  public Restored {
    restored = List.copyOf(restored);
    merged = List.copyOf(merged);
    conflicts = List.copyOf(conflicts);
  }
}
