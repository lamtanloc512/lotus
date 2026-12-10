package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Map;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.GitState;

/**
 * Asking for the open folder's status through the machine of {@link GitRules#want}: at most one
 * read at a time, a burst of changes one wait and at most one more read. Pure.
 */
final class StatusReads {

  private StatusReads() {}

  /** {@code s} with a status wanted, at once ({@code now}) or once things stay quiet. */
  static Next<Studio, Message> want(Studio s, boolean now) {
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s);
    }
    return step(s, GitRules.want(s.git().run(), now), root.get());
  }

  /** {@code next} with a status wanted as well. */
  static Next<Studio, Message> also(Next<Studio, Message> next, boolean now) {
    var wanted = want(next.state(), now);
    return Next.of(wanted.state(), next.cmd().combine(wanted.cmd()));
  }

  /** {@code s} taking {@code step}: its next run, and the wait or the read it asks for. */
  static Next<Studio, Message> step(
      Studio s, Map.Entry<GitState.Run, GitRules.Step> step, Path root) {
    var next = s.git().run() == step.getKey() ? s : s.git(s.git().run(step.getKey()));
    Cmd<Message> cmd =
        switch (step.getValue()) {
          case NOTHING -> Cmd.none();
          case WAIT -> Cmd.after(GitRules.QUIET, new ChangesMessage.StatusDue());
          case READ ->
              Requests.ask(new ReadStatus(root), r -> new ChangesMessage.StatusRead(root, r));
        };
    return Next.of(next, cmd);
  }
}
