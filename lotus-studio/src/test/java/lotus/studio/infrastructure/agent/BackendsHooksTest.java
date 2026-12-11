package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.scope.AgentOptions;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.domain.settings.Settings;
import lotus.studio.infrastructure.lsp.TrustFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The hooks Studio's own agent runs in a folder: the commands after an edit and the lifecycle hooks
 * of Studio's {@code hooks.json}, and a project's own lifecycle hooks only once its files are
 * trusted as they are.
 */
class BackendsHooksTest {

  @TempDir Path home;
  @TempDir Path root;

  private static final Lifecycle.Command GUARD =
      new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", "./guard", 5);

  private static final Lifecycle.Command DONE =
      new Lifecycle.Command(Lifecycle.Event.STOP, "", "./done", 0);

  private Backends backends() {
    return new Backends(
        new KeyFile(home),
        () -> Model.of(Settings.DEFAULT),
        () -> AgentOptions.DEFAULT,
        List.of(),
        home,
        name -> Optional.empty());
  }

  @Test
  void studiosHooksFileGivesTheCommandsAfterAnEditAndTheLifecycleHooks() throws IOException {
    Files.writeString(
        home.resolve(Hooks.FILE),
        "{\"afterEdit\": [{\"match\": \"*.ts\", \"command\": \"npx prettier --write {file}\"}],"
            + " \"hooks\": {\"PreToolUse\": [{\"matcher\": \"Bash\", \"hooks\": [{\"type\":"
            + " \"command\", \"command\": \"./guard\", \"timeout\": 5}]}]}}");
    var hooked = backends().hooks(root);
    assertThat(hooked.afterEdit())
        .containsExactly(new Hooks.Hook("*.ts", "npx prettier --write {file}"));
    assertThat(hooked.lifecycle()).containsExactly(GUARD);
    assertThat(hooked.problems()).isEmpty();
  }

  @Test
  void aProjectsOwnHooksRunOnlyOnceItsFilesAreTrusted() throws IOException {
    Files.createDirectories(root.resolve(".claude"));
    Files.writeString(
        root.resolve(".claude/settings.local.json"),
        "{\"hooks\": {\"Stop\": [{\"hooks\": [{\"type\": \"command\", \"command\":"
            + " \"./done\"}]}]}}");
    var backends = backends();
    assertThat(backends.hooks(root).lifecycle()).doesNotContain(DONE);
    var asked = backends.untrusted(root);
    assertThat(asked).isNotEmpty();
    TrustFile.grant(home, asked.stream().map(Trust.Question::source).toList());
    assertThat(backends.hooks(root).lifecycle()).contains(DONE);
  }

  @Test
  void aHooksFileThatCannotBeReadIsSaidAndRunsNothing() throws IOException {
    Files.writeString(home.resolve(Hooks.FILE), "{\"afterEdit\": [{\"match\": \"*.ts\"}]}");
    var hooked = backends().hooks(root);
    assertThat(hooked.afterEdit()).isEmpty();
    assertThat(hooked.problems()).anyMatch(p -> p.startsWith("hooks.json: "));
  }
}
