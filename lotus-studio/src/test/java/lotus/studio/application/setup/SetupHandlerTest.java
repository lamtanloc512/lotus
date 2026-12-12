package lotus.studio.application.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.McpServers;
import lotus.agent.McpStatus;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Import;
import lotus.agent.setup.Importer;
import lotus.agent.setup.Item;
import lotus.agent.setup.Ledger;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Origin;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Switches;
import lotus.agent.setup.Target;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.setup.SetupMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import org.junit.jupiter.api.Test;

/**
 * What the Skills &amp; MCP page asks for: a read as it opens, a write for a switch, a probe and
 * then a write for a server, a removal after asking; and what it refuses: the project's layer with
 * no folder open, a server that is part of a plugin, an answer to an older attempt, an answer for a
 * folder the page moved on from.
 */
class SetupHandlerTest {

  private final SetupHandler handler = new SetupHandler();

  private static Snapshot snapshot() {
    var server =
        new McpServers.Server(
            "github",
            McpServers.Kind.STDIO,
            "npx",
            List.of("-y", "@acme/github"),
            Map.of(),
            "",
            Map.of());
    var mine =
        new McpServers.Server(
            "mine", McpServers.Kind.STDIO, "node", List.of("server.js"), Map.of(), "", Map.of());
    var inPlugin =
        new McpServers.Server(
            "plugin:acme:db", McpServers.Kind.STDIO, "db", List.of(), Map.of(), "", Map.of());
    return new Snapshot(
        List.of(
            new Effective.Entry(
                Item.mcp("github"), Origin.LOTUS, "", new Effective.Payload.Server(server)),
            new Effective.Entry(
                Item.mcp("mine"), Origin.PROJECT, "", new Effective.Payload.Server(mine)),
            new Effective.Entry(
                Item.mcp("plugin:acme:db"),
                Origin.PLUGIN,
                "acme@official",
                new Effective.Payload.Server(inPlugin)),
            new Effective.Entry(
                Item.skill("review"),
                Origin.CLAUDE_CODE,
                "",
                new Effective.Payload.Folder(Path.of("/tmp/skills/review")))),
        Switches.EMPTY,
        Switches.EMPTY,
        Switches.EMPTY,
        Switches.EMPTY,
        List.of());
  }

  /** A studio with the folder {@code root} open, its setup page as given. */
  private static Studio at(Optional<Path> root, Setup setup) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            root, Map.of(), Set.of(), Optional.empty(), s.folder().facts(), s.folder().panel());
    return s.folder(folder).setup(setup.snapshot(snapshot()));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return switch (next.cmd()) {
      case Cmd.None<Message> n -> List.of();
      case Cmd.Leaf<Message> leaf -> List.of(leaf);
      case Cmd.Batch<Message>(var leaves) -> List.copyOf(leaves);
    };
  }

  /** The one request {@code next} asks, as {@code type}. */
  private static <T> T request(Next<Studio, Message> next, Class<T> type) {
    var asked = asked(next);
    assertThat(asked).hasSize(1);
    assertThat(asked.getFirst()).isInstanceOf(Cmd.Perform.class);
    var work = ((Cmd.Perform<?, ?>) asked.getFirst()).work();
    assertThat(work).isInstanceOf(Requests.Ask.class);
    var request = ((Requests.Ask<?>) work).request();
    assertThat(request).isInstanceOf(type);
    return type.cast(request);
  }

  @Test
  void openingTheSectionAsksForTheStore() {
    var next =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE), new SetupMessage.Show());

    assertThat(next.state().setup().reading()).isTrue();
    assertThat(request(next, SetupRequest.Read.class)).isNotNull();
  }

  @Test
  void theStoreReadBecomesThePagesAndAReadForAnotherFolderChangesOnlyReading() {
    var root = Optional.of(Path.of("/tmp/project"));
    var open = at(root, Setup.NONE).setup(Setup.NONE.reading(true));

    var read = handler.update(open, new SetupMessage.Read(root, Result.ok(snapshot())));

    assertThat(read.state().setup().reading()).isFalse();
    assertThat(read.state().setup().rows()).hasSize(3);

    var elsewhere =
        handler.update(
            open, new SetupMessage.Read(Optional.of(Path.of("/tmp/x")), Result.ok(snapshot())));

    assertThat(elsewhere.state().setup().snapshot().inventory()).isEmpty();
    assertThat(elsewhere.state().setup().reading()).isFalse();
  }

  @Test
  void aReadThatFailedIsShownAndAsksNothingElse() {
    var root = Optional.of(Path.of("/tmp/project"));
    var open = at(root, Setup.NONE).setup(Setup.NONE.reading(true));

    var next = handler.update(open, new SetupMessage.Read(root, Result.err("no such folder")));

    assertThat(next.state().setup().error()).isEqualTo("no such folder");
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void aSwitchInTheGlobalScopeIsWrittenForEveryProject() {
    var next =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE),
            new SetupMessage.Toggle(Item.skill("review"), Target.CLAUDE_CODE, false));

    var write = request(next, SetupRequest.WriteSwitch.class);
    assertThat(write.project()).isFalse();
    assertThat(write.target()).contains(Target.CLAUDE_CODE);
    assertThat(write.on()).contains(false);
  }

  @Test
  void theProjectsLayerNeedsAFolder() {
    var next =
        handler.update(
            at(Optional.empty(), Setup.NONE.scope(Setup.Scope.PROJECT)),
            new SetupMessage.Toggle(Item.skill("review"), Target.LOTUS, false));

    assertThat(next.state().notice()).isEqualTo(SetupHandler.NO_FOLDER);
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void inheritingClearsTheSwitchInTheProjectsLayer() {
    var next =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE.scope(Setup.Scope.PROJECT)),
            new SetupMessage.Inherit(Item.skill("review")));

    var write = request(next, SetupRequest.WriteSwitch.class);
    assertThat(write.target()).isEmpty();
    assertThat(write.on()).isEmpty();
    assertThat(write.project()).isTrue();
  }

  @Test
  void addingOpensTheDialogAndAsksWhereSecretsAreKept() {
    var next =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE), new SetupMessage.Add());

    assertThat(next.state().setup().form()).isPresent();
    assertThat(request(next, SetupRequest.SecretsPlace.class)).isNotNull();
  }

  @Test
  void editingLoadsTheServerAndAddingAPluginsServerIsRefused() {
    var next =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE), new SetupMessage.Edit("github"));

    assertThat(next.state().setup().form()).isPresent();
    var form = next.state().setup().form().orElseThrow();
    assertThat(form.draft().name()).isEqualTo("github");
    assertThat(form.draft().command()).isEqualTo("npx");
    assertThat(form.editing()).contains("github");

    var refused =
        handler.update(
            at(Optional.of(Path.of("/tmp/project")), Setup.NONE),
            new SetupMessage.Edit("plugin:acme:db"));

    assertThat(refused.state().setup().form()).isEmpty();
    assertThat(refused.state().notice()).contains("plugin");
  }

  @Test
  void aPasteFillsTheFieldsAndLeavesNoSecretInThePasteField() {
    var open = at(Optional.of(Path.of("/tmp/project")), Setup.NONE.form(Setup.Form.EMPTY));
    var next =
        handler.update(
            open,
            new SetupMessage.Paste("GITHUB_TOKEN=ghp_abcdefghijklmnopqrstuvwxyz npx -y @acme/gh"));

    var form = next.state().setup().form().orElseThrow();
    assertThat(form.draft().command()).isEqualTo("npx");
    assertThat(form.draft().rows()).extracting(McpDraft.Row::key).contains("GITHUB_TOKEN");
    assertThat(form.paste()).isEmpty();
  }

  @Test
  void aTypedNameStartsANewAttemptAndAStaleAnswerChangesNothing() {
    var open = at(Optional.of(Path.of("/tmp/project")), Setup.NONE.form(Setup.Form.EMPTY));
    var named = handler.update(open, new SetupMessage.Name("github"));
    var command = handler.update(named.state(), new SetupMessage.Command("npx"));
    var probing = handler.update(command.state(), new SetupMessage.Save());
    var attempt = probing.state().setup().form().orElseThrow().attempt();

    var connected =
        handler.update(
            probing.state(),
            new SetupMessage.Probed(attempt, new McpProbe.Outcome.Connected(List.of("search"))));
    var stale =
        handler.update(
            probing.state(),
            new SetupMessage.Probed(attempt - 1, new McpProbe.Outcome.Connected(List.of())));

    assertThat(request(connected, SetupRequest.SaveServer.class).draft().name())
        .isEqualTo("github");
    assertThat(stale.state()).isSameAs(probing.state());
  }

  @Test
  void savingChecksTheFieldsThenProbesTheServer() {
    var open = at(Optional.of(Path.of("/tmp/project")), Setup.NONE.form(Setup.Form.EMPTY));

    var noName = handler.update(open, new SetupMessage.Save());
    assertThat(noName.state().setup().form().orElseThrow().error()).contains("name");
    assertThat(asked(noName)).isEmpty();

    var named = handler.update(open, new SetupMessage.Name("github"));
    var command = handler.update(named.state(), new SetupMessage.Command("npx"));
    var probe = handler.update(command.state(), new SetupMessage.Save());

    assertThat(request(probe, SetupRequest.ProbeServer.class)).isNotNull();
    assertThat(probe.state().setup().form().orElseThrow().testing()).isTrue();
  }

  @Test
  void aConnectionThatFailedKeepsTheDialogAndAVeryTakingOneSavesAnyway() {
    var open = at(Optional.of(Path.of("/tmp/project")), Setup.NONE.form(Setup.Form.EMPTY));
    var named = handler.update(open, new SetupMessage.Name("github"));
    var command = handler.update(named.state(), new SetupMessage.Command("npx"));
    var probe = handler.update(command.state(), new SetupMessage.Save());
    var attempt = probe.state().setup().form().orElseThrow().attempt();

    var failed =
        handler.update(
            probe.state(),
            new SetupMessage.Probed(attempt, new McpProbe.Outcome.Failed("no", List.of("boom"))));
    assertThat(failed.state().setup().form().orElseThrow().failed()).isTrue();

    var anyway = handler.update(failed.state(), new SetupMessage.SaveAnyway());
    assertThat(request(anyway, SetupRequest.SaveServer.class)).isNotNull();
  }

  @Test
  void savingWritesSecretsForTheProjectsNamespace() {
    var open =
        at(
            Optional.of(Path.of("/tmp/project")),
            Setup.NONE.form(Setup.Form.EMPTY.draft(McpDraft.EMPTY.scope(McpScope.PROJECT))));
    var named = handler.update(open, new SetupMessage.Name("github"));
    var command = handler.update(named.state(), new SetupMessage.Command("npx"));
    var anyway = handler.update(command.state(), new SetupMessage.SaveAnyway());

    var save = request(anyway, SetupRequest.SaveServer.class);
    assertThat(save.scope()).isEqualTo(McpScope.PROJECT);
    assertThat(save.root()).contains(Path.of("/tmp/project"));
  }

  @Test
  void removingAsksFirstAndThenForgetsTheServer() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);

    var asking = handler.update(opened, new SetupMessage.AskRemove("github"));
    assertThat(asking.state().setup().removing()).contains("github");
    assertThat(asked(asking)).isEmpty();

    var no = handler.update(asking.state(), new SetupMessage.Remove(false));
    assertThat(no.state().setup().removing()).isEmpty();
    assertThat(asked(no)).isEmpty();

    var yes = handler.update(asking.state(), new SetupMessage.Remove(true));
    var remove = request(yes, SetupRequest.RemoveServer.class);
    assertThat(remove.name()).isEqualTo("github");
    assertThat(remove.scope()).isEqualTo(McpScope.USER);
  }

  @Test
  void aServersOfAPluginIsNotRemovedHere() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var asking = opened.setup(opened.setup().removing(Optional.of("plugin:acme:db")));

    var next = handler.update(asking, new SetupMessage.Remove(true));

    assertThat(asked(next)).isEmpty();
    assertThat(next.state().setup().removing()).isEmpty();
  }

  @Test
  void importingIsPlannedFirstAndAppliedOnlyWhenThePlanIsShown() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);

    var asked = handler.update(opened, new SetupMessage.AskImport());
    assertThat(request(asked, SetupRequest.PlanImport.class)).isNotNull();
    assertThat(asked.state().setup().plan()).isEmpty();

    var plan =
        new Import.Plan(
            List.of(
                Import.Found.of(Origin.CLAUDE_CODE, Item.skill("review")),
                Import.Found.of(Origin.CODEX, Item.mcp("context7"))),
            Ledger.EMPTY);
    var shown = handler.update(asked.state(), new SetupMessage.PlanImported(Result.ok(plan)));
    assertThat(shown.state().setup().plan()).contains(plan);

    var applied = handler.update(shown.state(), new SetupMessage.ApplyImport());
    assertThat(applied.state().setup().plan()).isEmpty();
    assertThat(request(applied, SetupRequest.RunImport.class)).isNotNull();

    var cancelled = handler.update(shown.state(), new SetupMessage.CancelImport());
    assertThat(cancelled.state().setup().plan()).isEmpty();
    assertThat(asked(cancelled)).isEmpty();
  }

  @Test
  void anImportThatCopiedSomethingSaysSoAndThePageReadsAgain() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var next =
        handler.update(
            opened,
            new SetupMessage.Imported(
                Result.ok(new Importer.Result(List.of("claude:skill:review"), List.of()))));

    assertThat(next.state().toasts().shown()).anyMatch(t -> t.title().equals("Imported 1 item"));
    assertThat(
            ((Cmd.Batch<Message>) next.cmd())
                .commands().stream().filter(Cmd.Perform.class::isInstance))
        .anySatisfy(leaf ->
            assertThat((Object) ((Requests.Ask<?>) ((Cmd.Perform<?, ?>) leaf).work()).request())
                .isInstanceOf(SetupRequest.Read.class));
  }

  @Test
  void anImportThatCopiedNothingSaysSoToo() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var next =
        handler.update(
            opened,
            new SetupMessage.Imported(Result.ok(new Importer.Result(List.of(), List.of()))));

    assertThat(next.state().toasts().shown())
        .anyMatch(t -> t.title().equals("Nothing new to import"));
  }

  @Test
  void checkingSignInsAsksClaudeCodeAndSaysOnceItAnswered() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);

    var asking = handler.update(opened, new SetupMessage.CheckSignIns());
    assertThat(request(asking, SetupRequest.CheckSignIns.class)).isNotNull();
    assertThat(asking.state().setup().signIns().checking()).isTrue();

    var twice = handler.update(asking.state(), new SetupMessage.CheckSignIns());
    assertThat(asked(twice)).isEmpty();

    var answered =
        handler.update(
            asking.state(),
            new SetupMessage.SignInsChecked(
                Result.ok(
                    Optional.of(
                        List.of(
                            new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""),
                            new McpStatus("github", McpStatus.State.CONNECTED, ""))))));

    assertThat(answered.state().setup().signIns().checking()).isFalse();
    assertThat(answered.state().setup().signIns().waiting())
        .extracting(McpStatus::server)
        .containsExactly("sentry");
  }

  @Test
  void aSignInAsksClaudeCodeWithTheReachOfTheServersOrigin() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);

    var global = handler.update(opened, new SetupMessage.SignIn("github", ClaudeCode.Reach.USER));
    assertThat(request(global, SetupRequest.SignIn.class).reach()).isEqualTo(ClaudeCode.Reach.USER);
    assertThat(global.state().setup().signIns().busy()).contains("github");

    var busy =
        handler.update(global.state(), new SetupMessage.SignIn("sentry", ClaudeCode.Reach.FOLDER));
    assertThat(asked(busy)).isEmpty();
  }

  @Test
  void aSignInThatConnectedSaysSoAndOneThatDidNotSaysWhy() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var checked =
        opened.setup(
            opened
                .setup()
                .signIns(
                    new Setup.SignIns(
                        Optional.of(
                            List.of(new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""))),
                        false,
                        Optional.of("sentry"))));

    var connected =
        handler.update(
            checked,
            new SetupMessage.SignedIn(
                "sentry",
                Result.ok(Optional.of(new McpStatus("sentry", McpStatus.State.CONNECTED, "")))));
    assertThat(connected.state().setup().signIns().busy()).isEmpty();
    assertThat(connected.state().setup().signIns().waiting()).isEmpty();
    assertThat(connected.state().toasts().shown())
        .anyMatch(t -> t.title().equals("Signed in to sentry"));

    var failed =
        handler.update(checked, new SetupMessage.SignedIn("sentry", Result.err("no browser")));
    assertThat(failed.state().toasts().shown())
        .anyMatch(t ->
            t.message().equals("no browser")
                && t.action()
                    .map(a -> a.message().equals(new SetupMessage.LoginInTerminal("sentry")))
                    .orElse(false));

    var waits =
        handler.update(
            checked,
            new SetupMessage.SignedIn(
                "sentry",
                Result.ok(Optional.of(new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, "")))));
    assertThat(waits.state().toasts().shown())
        .anyMatch(t ->
            t.title().equals("sentry still waits for a sign-in")
                && t.action().map(a -> a.label().equals("Sign in in a terminal")).orElse(false));
  }

  @Test
  void aSignInInATerminalRunsClaudeMcpLoginInTheFolderOrSaysWhyNot() {
    var root = Path.of("/tmp/project");
    var opened = at(Optional.of(root), Setup.NONE);

    var none =
        handler.update(
            at(Optional.empty(), Setup.NONE), new SetupMessage.LoginInTerminal("sentry"));
    assertThat(none.state().notice()).contains(SetupHandler.NO_FOLDER_LOGIN);
    assertThat(asked(none)).isEmpty();

    var asking = handler.update(opened, new SetupMessage.LoginInTerminal("sentry"));
    assertThat(request(asking, SetupRequest.TerminalLogin.class))
        .isEqualTo(new SetupRequest.TerminalLogin(root, "sentry"));

    var runs =
        handler.update(
            opened, new SetupMessage.LoginLine("sentry", Result.ok("claude mcp login sentry")));
    assertThat(sent(runs))
        .containsExactly(
            new SettingsMessage.Close(),
            new TerminalMessage.Run(
                "Sign in to sentry", "claude mcp login sentry", Optional.of(root)));

    var refused =
        handler.update(opened, new SetupMessage.LoginLine("sentry", Result.err("set up alone")));
    assertThat(sent(refused)).isEmpty();
    assertThat(refused.state().toasts().shown())
        .anyMatch(t ->
            t.title().equals("Studio cannot run claude mcp login for sentry")
                && t.message().equals("set up alone"));
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  @Test
  void cancellingASignInAsksClaudeCodeToStopItOnlyWhileItRuns() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);

    assertThat(asked(handler.update(opened, new SetupMessage.CancelSignIn("sentry")))).isEmpty();

    var running =
        opened.setup(opened.setup().signIns(Setup.SignIns.NONE.busy(Optional.of("sentry"))));
    assertThat(
            request(
                handler.update(running, new SetupMessage.CancelSignIn("sentry")),
                SetupRequest.CancelSignIn.class))
        .isNotNull();
  }

  @Test
  void aServerWrittenSaysSoAndThePageReadsAgain() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var form = Setup.Form.EMPTY.draft(McpDraft.EMPTY.name("github").command("npx"));
    var saving = opened.setup(opened.setup().form(form));

    var next =
        handler.update(
            saving, new SetupMessage.Saved("github", Result.ok(Path.of("/tmp/mcp.json"))));

    assertThat(next.state().setup().form()).isEmpty();
    assertThat(next.state().toasts().shown()).anyMatch(t -> t.title().equals("Saved github"));
    assertThat(
            ((Cmd.Batch<Message>) next.cmd())
                .commands().stream().filter(Cmd.Perform.class::isInstance))
        .anySatisfy(leaf ->
            assertThat((Object) ((Requests.Ask<?>) ((Cmd.Perform<?, ?>) leaf).work()).request())
                .isInstanceOf(SetupRequest.Read.class));
  }

  @Test
  void aServerThatCouldNotBeWrittenSaysWhyInTheDialog() {
    var opened = at(Optional.of(Path.of("/tmp/project")), Setup.NONE);
    var form = Setup.Form.EMPTY.draft(McpDraft.EMPTY.name("github").command("npx"));
    var saving = opened.setup(opened.setup().form(form));

    var next = handler.update(saving, new SetupMessage.Saved("github", Result.err("read only")));

    assertThat(next.state().setup().form().orElseThrow().error()).isEqualTo("read only");
    assertThat(next.state().setup().form().orElseThrow().saving()).isFalse();
  }
}
