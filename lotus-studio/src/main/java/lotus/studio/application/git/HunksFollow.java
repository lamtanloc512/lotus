package lotus.studio.application.git;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.Hunks;

/**
 * The changes shown inline follow their marks after every message ({@link Hunks#carry}): a change
 * whose mark moved stays open, one no mark stands for any more closes, and a file closed keeps none
 * open.
 *
 * <p>Law: a message that changes neither the open files nor what git knows of them leaves the open
 * changes as they were, and so does any message while none is open.
 */
@Singleton
public final class HunksFollow implements Reaction {

  @Override
  public int priority() {
    return 7220;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var g = s.git();
    if (g.open().isEmpty()
        || before.git().files() == g.files() && before.editors().tabs() == s.editors().tabs()) {
      return next;
    }
    var out = new HashMap<Path, Set<Integer>>();
    for (var e : g.open().entrySet()) {
      if (s.editors().tab(e.getKey()).orElse(null) instanceof Tab.Doc d) {
        var kept = Hunks.carry(e.getValue(), GitRules.marks(g, d));
        if (!kept.isEmpty()) {
          out.put(e.getKey(), kept);
        }
      }
    }
    return out.equals(g.open()) ? next : Next.of(s.git(g.open(out)), next.cmd());
  }
}
