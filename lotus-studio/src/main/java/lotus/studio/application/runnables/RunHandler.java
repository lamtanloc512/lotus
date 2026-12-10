package lotus.studio.application.runnables;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.runnables.RunMessage;
import lotus.studio.domain.runnables.Runnables;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.domain.tasks.Task;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * The run buttons: a press reads the build around the file ({@link ReadProject}), works out the
 * command ({@link Runnables#plan}) and sends it to the terminal panel as {@link
 * TerminalMessage.Run} in the plan's folder, kept as the last task so Rerun Last Task runs it
 * again. When the command cannot be told, a notification says why.
 */
@Singleton
public final class RunHandler implements Handler<RunMessage> {

  @Override
  public Class<RunMessage> owns() {
    return RunMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadProject.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, RunMessage msg) {
    return switch (msg) {
      case RunMessage.Run(var file, var r) -> {
        var root = s.folder().root().orElse(file.getParent());
        var language = Languages.of(file.getFileName().toString()).name();
        yield Next.of(
            s,
            Requests.ask(
                new ReadProject(root, file),
                project ->
                    new RunMessage.Planned(
                        file, r, project.map(p -> Runnables.plan(language, file, r, p)))));
      }
      case RunMessage.Planned(var file, var r, var result) ->
          result.fold(
              plan -> plan.map(p -> run(s, file, p)).orElseGet(() -> unknown(s, file, r)),
              err -> Notify.show(s, Kit.Tone.ERROR, "Could not run " + r.name(), err));
    };
  }

  private static Next<Studio, Message> run(Studio s, Path file, Runnables.Plan p) {
    var root = s.folder().root().orElse(p.folder());
    var task = new Task(p.title(), Runnables.rel(root, file), p.line(), p.test());
    return Next.of(
        s.tasks(s.tasks().last(Optional.of(task))),
        Requests.send(new TerminalMessage.Run(p.title(), p.line(), Optional.of(p.folder()))));
  }

  private static Next<Studio, Message> unknown(Studio s, Path file, Runnables.Runnable r) {
    return Notify.show(
        s,
        Kit.Tone.INFO,
        "Lotus Studio cannot tell how to run this",
        r.kind() == Runnables.Kind.MAIN
            ? "No build file or launcher was found for " + file.getFileName() + "."
            : "Tests need a build: Maven, Gradle, Cargo, go.mod, pytest or a package.json.");
  }
}
