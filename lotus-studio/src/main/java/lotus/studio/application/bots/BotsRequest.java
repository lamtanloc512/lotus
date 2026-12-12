package lotus.studio.application.bots;

import java.util.List;
import lotus.studio.application.Request;
import lotus.studio.domain.bots.Bots;

/** What the bots ask of the disk (ADR 0076). Value types. */
public sealed interface BotsRequest<R> extends Request<R> {

  /** The bots kept on disk; none when no list was kept yet. */
  record ReadBots() implements BotsRequest<List<Bots.Bot>> {}

  /** {@code bots} kept on disk, in place of what was there. */
  record KeepBots(List<Bots.Bot> bots) implements BotsRequest<Boolean> {
    public KeepBots {
      bots = List.copyOf(bots);
    }
  }
}
